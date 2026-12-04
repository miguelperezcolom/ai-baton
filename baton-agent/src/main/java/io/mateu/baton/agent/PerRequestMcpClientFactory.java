package io.mateu.baton.agent;

import io.mateu.baton.agent.observability.AgentObservability;
import io.mateu.baton.agent.observability.TraceHeaders;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientSseClientTransport;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.spec.McpClientTransport;
import io.mateu.baton.agent.config.AgentConfig;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.spec.McpSchema;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.mcp.SyncMcpToolCallbackProvider;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * Creates a fresh set of McpSyncClient connections for every prompt.
 *
 * Why: Spring AI's auto-configured McpSyncClient holds a persistent SSE connection.
 * When that connection breaks the client is permanently broken and all subsequent
 * tool calls fail.  Opening a new connection per request avoids this: each prompt
 * gets a healthy transport, and the transport is discarded immediately afterwards.
 *
 * System prompt: after connecting to each server this factory reads the MCP Prompt
 * named "system-context" (if the server exposes it) and returns the combined text
 * via {@link PerRequestTools#getServerSystemContext()}.  The controller appends this
 * to the local base prompt to build the final system message for the LLM.
 *
 * Blocking issue: AnthropicChatModel invokes tool callbacks on the Netty event-loop
 * thread. Reactor forbids .block() there.  SyncMcpToolCallbackProvider.call()
 * internally calls McpSyncClient.callTool().block().
 * Fix: submit the actual call to a dedicated thread pool and wait with plain
 * Future.get() — no blocking check applies to plain Java futures.
 */
@Component
public class PerRequestMcpClientFactory {

    private static final Logger log = LoggerFactory.getLogger(PerRequestMcpClientFactory.class);
    private static final String SYSTEM_CONTEXT_PROMPT = "system-context";
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(5);
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(60);

    /** Where the trace headers ride from the calling thread to the transport's request builder. */
    private static final String TRACE_HEADERS = "baton.trace-headers";

    private final ExecutorService executor;
    private final ObservationRegistry observationRegistry;
    private final TraceHeaders traceHeaders;
    private final CallerTokens callerTokens;

    /** Forwarding the caller's token to every server, as the catalogue's default does. */
    public PerRequestMcpClientFactory(ObservationRegistry observationRegistry, TraceHeaders traceHeaders) {
        this(observationRegistry, traceHeaders, CallerTokens.forwardOnly());
    }

    @org.springframework.beans.factory.annotation.Autowired
    public PerRequestMcpClientFactory(ObservationRegistry observationRegistry, TraceHeaders traceHeaders,
                                      CallerTokens callerTokens) {
        this.observationRegistry = observationRegistry;
        this.traceHeaders = traceHeaders;
        this.callerTokens = callerTokens;
        this.executor = Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "mcp-tool-executor");
            t.setDaemon(true);
            return t;
        });
    }

    /**
     * Runs {@code work} on this thread as if it were still inside {@code observation} — the one
     * that was current where the work was handed to the executor. A thread pool does not carry
     * the trace context on its own, and without this every MCP call would start a trace of its
     * own, or none, instead of sitting under the prompt and the tool call that caused it.
     */
    private static <T> T inScope(Observation observation, Supplier<T> work) {
        return observation == null ? work.get() : observation.scoped(work);
    }

    /**
     * Opens a fresh connection to every configured MCP server, initialises the MCP
     * session, collects tool callbacks and the "system-context" prompt from each
     * server.  Callers MUST call {@link PerRequestTools#close()} when the prompt
     * finishes (use try-with-resources).
     *
     * <p>The server list is a parameter rather than a field because it is no longer this pod's to
     * know: it comes from the control plane with every prompt, so enabling a server in the console
     * takes effect on the next one without a restart.
     *
     * @param serverUrls          the MCP servers this agent is configured with, right now
     * @param authorizationHeader value of the incoming Authorization header (may be
     *                            null or blank); when present it is forwarded to every
     *                            MCP server so they can enforce their own authorization.
     */
    public PerRequestTools createTools(List<AgentConfig.Mcp> servers, String authorizationHeader) {
        return createTools(servers, authorizationHeader, ToolProgressListener.NONE);
    }

    /**
     * As {@link #createTools(List, String)}, and every call to one of the tools is reported to
     * {@code progress} as it starts and ends — the streaming endpoint's progress lines.
     */
    public PerRequestTools createTools(List<AgentConfig.Mcp> servers, String authorizationHeader,
                                       ToolProgressListener progress) {
        // Connect to all MCP servers in parallel so total wait = max(individual timeouts)
        // instead of sum(individual timeouts).
        Observation prompt = observationRegistry.getCurrentObservation();
        List<CompletableFuture<McpConnection>> futures = (servers == null ? List.<AgentConfig.Mcp>of() : servers).stream()
                .map(server -> CompletableFuture.supplyAsync(
                        () -> inScope(prompt, () -> connectToServer(server, authorizationHeader)),
                        executor))
                .toList();

        long timeoutSecs = CONNECT_TIMEOUT.toSeconds() + 5;
        List<McpSyncClient> clients = new ArrayList<>();
        List<String> serverContexts = new ArrayList<>();
        List<ToolCallback> rawCallbacks = new ArrayList<>();

        for (CompletableFuture<McpConnection> future : futures) {
            try {
                McpConnection conn = future.get(timeoutSecs, TimeUnit.SECONDS);
                if (conn != null) {
                    clients.add(conn.client());
                    // One provider per server, rather than one over all of them, so each tool
                    // still knows which server it came from when it is called — that server goes
                    // on the tool's span. The list is the same either way: the combined provider
                    // only walks the clients in this order.
                    for (ToolCallback callback : new SyncMcpToolCallbackProvider(List.of(conn.client()))
                            .getToolCallbacks()) {
                        rawCallbacks.add(new ServerToolCallback(callback, conn.url()));
                    }
                    if (conn.systemContext() != null) {
                        serverContexts.add(conn.systemContext());
                    }
                }
            } catch (Exception e) {
                log.warn("MCP connection timed out or failed: {}", e.getMessage());
            }
        }

        ToolCallback[] wrapped = wrapWithExecutor(dropDuplicateNames(rawCallbacks.toArray(ToolCallback[]::new)),
                progress);
        log.info("Per-request MCP tools ready: {} tools from {}/{} servers",
                wrapped.length, clients.size(), futures.size());
        return new PerRequestTools(clients, wrapped, serverContexts, futures.size());
    }

    private record McpConnection(McpSyncClient client, String systemContext, String url) {}

    /** A server's tool, and which server that is. Only a carrier: the call is the delegate's. */
    private record ServerToolCallback(ToolCallback delegate, String url) implements ToolCallback {
        @Override
        public ToolDefinition getToolDefinition() {
            return delegate.getToolDefinition();
        }

        @Override
        public org.springframework.ai.tool.metadata.ToolMetadata getToolMetadata() {
            return delegate.getToolMetadata();
        }

        @Override
        public String call(String toolInput) {
            return delegate.call(toolInput);
        }
    }

    /**
     * The transport the catalogue names, at the path its URL names: {@code /sse} or {@code /mcp}
     * when the URL is only an origin. The SDK resolves the endpoint against the origin, so a path
     * left in the base URL would be dropped — an api-mcp server at {@code /{id}/sse} would then be
     * looked for at {@code /sse}.
     */
    static McpClientTransport transportFor(AgentConfig.Mcp server,
                                           io.modelcontextprotocol.client.transport.customizer.McpSyncHttpClientRequestCustomizer customizer) {
        var uri = java.net.URI.create(server.url());
        var origin = uri.getScheme() + "://" + uri.getRawAuthority();
        var path = uri.getRawPath();
        boolean sse = "SSE".equalsIgnoreCase(server.transport());
        var endpoint = path == null || path.isBlank() || "/".equals(path) ? (sse ? "/sse" : "/mcp") : path;
        if (uri.getRawQuery() != null) {
            endpoint += "?" + uri.getRawQuery();
        }
        if (sse) {
            return HttpClientSseClientTransport.builder(origin).sseEndpoint(endpoint)
                    .customizeClient(cb -> cb.connectTimeout(CONNECT_TIMEOUT))
                    .httpRequestCustomizer(customizer).build();
        }
        return HttpClientStreamableHttpTransport.builder(origin).endpoint(endpoint)
                .customizeClient(cb -> cb.connectTimeout(CONNECT_TIMEOUT))
                .httpRequestCustomizer(customizer).build();
    }

    private McpConnection connectToServer(AgentConfig.Mcp server, String callerAuthorization) {
        var url = server.url();
        try {
            // What this server is given of the caller's token: as it came, exchanged for this
            // server only, or nothing — the catalogue says which (CallerTokens).
            var authorizationHeader = callerTokens.forServer(server, callerAuthorization);
            boolean forwardToken = authorizationHeader != null && !authorizationHeader.isBlank();
            // The customizer sees every request the transport makes — the SSE stream and each
            // message POST. Two things ride on it: the caller's token, for a server that enforces
            // its own authorization, and the trace headers, so a server that traces records the
            // call in this prompt's trace. The trace headers are not read here — this runs inside
            // the transport's reactive chain, on whatever thread that is — but taken from the
            // transport context, which the client below fills on the thread that made the call.
            io.modelcontextprotocol.client.transport.customizer.McpSyncHttpClientRequestCustomizer customizer =
                    (requestBuilder, method, uri, body, context) -> {
                        if (forwardToken) {
                            requestBuilder.header("Authorization", authorizationHeader);
                        }
                        if (context != null && context.get(TRACE_HEADERS) instanceof Map<?, ?> headers) {
                            headers.forEach((k, v) -> requestBuilder.setHeader(
                                    String.valueOf(k), String.valueOf(v)));
                        }
                    };
            McpSyncClient client = McpClient.sync(transportFor(server, customizer))
                    .transportContextProvider(() -> McpTransportContext.create(
                            Map.of(TRACE_HEADERS, traceHeaders.current())))
                    .requestTimeout(server.timeoutSeconds() > 0
                            ? Duration.ofSeconds(server.timeoutSeconds()) : REQUEST_TIMEOUT)
                    .clientInfo(new McpSchema.Implementation(clientNameFor(url), "1.0"))
                    .build();
            client.initialize();
            log.debug("MCP client connected: {}", url);
            return new McpConnection(client, readSystemContext(client, url), url);
        } catch (Exception e) {
            log.warn("Could not connect to MCP server {} — skipping: {}", url, e.getMessage());
            return null;
        }
    }

    private String readSystemContext(McpSyncClient client, String url) {
        try {
            boolean hasPrompt = client.listPrompts().prompts().stream()
                    .anyMatch(p -> SYSTEM_CONTEXT_PROMPT.equals(p.name()));
            if (!hasPrompt) {
                return null;
            }
            var result = client.getPrompt(
                    new McpSchema.GetPromptRequest(SYSTEM_CONTEXT_PROMPT, Map.of()));
            String text = result.messages().stream()
                    .filter(m -> m.content() instanceof McpSchema.TextContent)
                    .map(m -> ((McpSchema.TextContent) m.content()).text())
                    .findFirst()
                    .orElse(null);
            if (text != null) {
                log.debug("System context from {}: {} chars", url, text.length());
            }
            return text;
        } catch (Exception e) {
            log.warn("Could not read system-context prompt from {}: {}", url, e.getMessage());
            return null;
        }
    }

    /**
     * A name per server, and the reason is not cosmetic.
     *
     * <p>Spring AI builds every tool's name as {@code <client name>_<tool name>}, taken from the
     * CLIENT's info — see {@code SyncMcpToolCallback.getToolDefinition} — not from the server's.
     * One shared client name for every connection therefore erases the only thing that
     * distinguishes two servers, and two of them exposing a tool of the same name produce two
     * functions with one name in the request. Anthropic tolerated that; a Vertex model behind an
     * OpenAI-compatible gateway rejects the whole call with a 400 that names neither the tool nor
     * the reason, so every prompt fails and nothing says why.
     *
     * <p>The host is what actually distinguishes these servers — {@code http://crm:8108}
     * becomes {@code crm} — so the tool the model sees is {@code crm_findCustomers} rather
     * than {@code baton_agent_findCustomers}, which is also the more useful name.
     */
    static String clientNameFor(String url) {
        String host = null;
        try {
            host = URI.create(url).getHost();
        } catch (Exception e) {
            // A URL this malformed will fail at connection time with a better message than
            // anything this method could produce. Fall through to the raw string.
        }
        var basis = (host == null || host.isBlank()) ? url : host;
        var sanitised = basis.replaceAll("[^A-Za-z0-9]+", "_").replaceAll("^_+|_+$", "");
        return sanitised.isBlank() ? "mcp" : sanitised;
    }

    /**
     * Last line of defence for the same failure: two servers behind the same host, or a provider
     * stricter still. One tool missing is a degraded answer; a duplicate function name is every
     * prompt failing, so the first one wins and the collision is reported rather than hidden.
     */
    private ToolCallback[] dropDuplicateNames(ToolCallback[] callbacks) {
        var byName = new LinkedHashMap<String, ToolCallback>();
        for (ToolCallback callback : callbacks) {
            var name = callback.getToolDefinition().name();
            if (byName.putIfAbsent(name, callback) != null) {
                log.warn("Two MCP servers expose a tool named '{}'. Keeping the first and dropping"
                        + " the second — a duplicate function name is refused outright by some"
                        + " providers, which costs every prompt rather than one tool.", name);
            }
        }
        return byName.values().toArray(ToolCallback[]::new);
    }

    private ToolCallback[] wrapWithExecutor(ToolCallback[] callbacks, ToolProgressListener progress) {
        return Arrays.stream(callbacks)
                .map(cb -> (ToolCallback) new ToolCallback() {
                    private final String serverUrl = cb instanceof ServerToolCallback s ? s.url() : null;
                    private final String serverName = serverUrl == null ? null : clientNameFor(serverUrl);

                    @Override
                    public ToolDefinition getToolDefinition() {
                        return cb.getToolDefinition();
                    }

                    @Override
                    public String call(String toolInput) {
                        String toolName = cb.getToolDefinition().name();
                        // Which tool, from where and how long at INFO; what went in and came
                        // out at DEBUG only. The content belongs in the trace, where
                        // baton.observability.capture-content decides whether it is kept, redacted or left out.
                        log.info("MCP tool call: {} ({})", toolName, serverUrl);
                        log.debug("MCP tool call: {} input={}", toolName, toolInput);
                        long started = System.nanoTime();
                        ToolProgressListener.started(progress, toolName, serverName, "mcp");
                        // The spring.ai.tool observation Spring AI opened around this call. The
                        // failures below are answered to the model as text rather than thrown, so
                        // this is the only place that can mark the tool's span and metric as the
                        // error they are.
                        Observation current = observationRegistry.getCurrentObservation();
                        Observation toolCall = current != null
                                && "spring.ai.tool".equals(current.getContext().getName()) ? current : null;
                        if (toolCall != null) {
                            // High cardinality: on the span, not a label of spring_ai_tool_seconds,
                            // which the RAG tools share and could not fill in.
                            toolCall.highCardinalityKeyValue(AgentObservability.TOOL_SOURCE, "mcp");
                            if (serverUrl != null) {
                                toolCall.highCardinalityKeyValue(AgentObservability.MCP_SERVER, clientNameFor(serverUrl))
                                        .highCardinalityKeyValue(AgentObservability.MCP_SERVER_URL, serverUrl);
                            }
                        }
                        try {
                            String result = executor.submit(() -> inScope(current, () -> cb.call(toolInput)))
                                    .get(60, TimeUnit.SECONDS);
                            log.info("MCP tool result: {} in {} ms, {} chars", toolName,
                                    (System.nanoTime() - started) / 1_000_000, result == null ? 0 : result.length());
                            log.debug("MCP tool result: {} -> {}", toolName, result);
                            ToolProgressListener.ended(progress, toolName, serverName, "mcp", started, null);
                            return result;
                        } catch (ExecutionException e) {
                            String msg = e.getCause() != null ? e.getCause().getMessage() : e.getMessage();
                            log.error("MCP tool {} execution error: {}", toolName, msg);
                            if (toolCall != null) {
                                toolCall.error(e.getCause() != null ? e.getCause() : e);
                            }
                            ToolProgressListener.ended(progress, toolName, serverName, "mcp", started, msg);
                            return "{\"error\":true,\"tool\":\"" + toolName + "\","
                                    + "\"message\":\"TOOL UNAVAILABLE: " + toolName
                                    + " failed with the error: " + msg + ". "
                                    + "Do NOT make up data. Tell the user about this error.\"}";
                        } catch (Exception e) {
                            log.error("MCP tool {} call failed: {}", toolName, e.getMessage());
                            if (toolCall != null) {
                                toolCall.error(e);
                            }
                            ToolProgressListener.ended(progress, toolName, serverName, "mcp", started,
                                    e instanceof java.util.concurrent.TimeoutException
                                            ? "did not answer in time" : String.valueOf(e.getMessage()));
                            return "{\"error\":true,\"tool\":\"" + toolName + "\","
                                    + "\"message\":\"TOOL UNAVAILABLE: " + toolName
                                    + " did not answer in time or is not running. "
                                    + "Do NOT make up data. Tell the user about this error.\"}";
                        }
                    }
                })
                .toArray(ToolCallback[]::new);
    }

    /** Holds per-request MCP clients, wrapped tool callbacks and server system contexts. */
    public static class PerRequestTools implements AutoCloseable {

        private final List<McpSyncClient> clients;
        private final ToolCallback[] callbacks;
        private final List<String> serverContexts;
        private final int expectedServers;

        PerRequestTools(List<McpSyncClient> clients, ToolCallback[] callbacks,
                        List<String> serverContexts, int expectedServers) {
            this.clients = clients;
            this.callbacks = callbacks;
            this.serverContexts = serverContexts;
            this.expectedServers = expectedServers;
        }

        public ToolCallback[] getCallbacks() {
            return callbacks;
        }

        /** Returns true when no MCP server connected and no tools are available. */
        public boolean hasNoServers() {
            return expectedServers > 0 && clients.isEmpty();
        }

        public int connectedServers() { return clients.size(); }
        public int expectedServers()  { return expectedServers; }

        /**
         * Returns the combined system-context text contributed by all connected MCP
         * servers, or an empty string if no server exposed the "system-context" prompt.
         */
        public String getServerSystemContext() {
            return String.join("\n\n", serverContexts);
        }

        @Override
        public void close() {
            for (McpSyncClient client : clients) {
                try {
                    client.close();
                } catch (Exception e) {
                    log.warn("Error closing MCP client: {}", e.getMessage());
                }
            }
        }
    }
}
