package io.mateu.baton.apimcp.server;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.mateu.baton.apimcp.call.ApiCaller;
import io.mateu.baton.apimcp.call.Authenticator;
import io.mateu.baton.apimcp.call.Credentials;
import io.mateu.baton.apimcp.call.SoapCaller;
import io.mateu.baton.commons.wsdl.SoapCodec;
import io.mateu.baton.commons.wsdl.SoapOperation;
import io.mateu.baton.commons.wsdl.WsdlDocument;
import io.mateu.baton.apimcp.catalogue.CataloguedApi;
import io.mateu.baton.apimcp.catalogue.CatalogueClient;
import io.mateu.baton.apimcp.spec.ResolvedSpec;
import io.mateu.baton.apimcp.spec.SpecResolver;
import io.modelcontextprotocol.server.McpServer;
import io.modelcontextprotocol.server.McpServerFeatures;
import io.modelcontextprotocol.server.McpSyncServer;
import io.mateu.baton.commons.security.TokenVerifier;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.json.McpJsonMapper;
import org.springframework.ai.mcp.server.webmvc.transport.WebMvcSseServerTransportProvider;
import org.springframework.ai.mcp.server.webmvc.transport.WebMvcStreamableServerTransportProvider;
import io.modelcontextprotocol.spec.McpSchema;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.ServerResponse;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The live set of MCP endpoints, one per catalogued API.
 *
 * <p>Rebuilt from the catalogue on a schedule rather than pushed to, because the alternative is
 * the control plane knowing this pod exists — and the whole point of the split is that it does
 * not. A poll is late by at most one interval, which for "an operator changed a tool description"
 * is the right trade against a second service to notify and a second thing to get wrong.
 *
 * <p>Only entries that actually CHANGED are rebuilt; the signature covers everything a mounted
 * server is built from. Recreating an unchanged endpoint would drop every connected agent's
 * session on every poll.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class ApiMcpServers {

    private final CatalogueClient catalogue;
    private final SpecResolver specs;
    private final ApiCaller caller;
    private final SoapCaller soapCaller;
    private final Authenticator authenticator;
    private final TokenVerifier tokens;
    private final ObjectMapper json = new ObjectMapper();
    private final McpJsonMapper mcpJson = McpJsonDefaults.getMapper();

    /** Where a tool handler finds the caller's {@code Authorization} header. */
    static final String AUTHORIZATION = "authorization";

    private final Map<String, Mounted> mounted = new ConcurrentHashMap<>();

    /**
     * One catalogue entry, served twice over the same tools: Streamable HTTP at {@code /{id}/mcp},
     * the current transport, and SSE at {@code /{id}/sse} for older clients. The signature is what
     * it was built from.
     */
    private record Mounted(WebMvcSseServerTransportProvider sse, McpSyncServer sseServer,
                           WebMvcStreamableServerTransportProvider streamable, McpSyncServer streamableServer,
                           int signature, int toolCount, String specKey,
                           Map<String, CallableOperation> operations) {
    }

    /**
     * One exposed tool as something a program calls directly, without a model in between: what the
     * operations gateway ({@code POST /ops/{api}/{tool}}) runs. Same credential, same roles, same
     * call as the MCP tool of the same name; only the caller differs.
     */
    public record CallableOperation(String apiId, String apiName, String toolName, String description,
                                    List<String> requiredRoles, String inputSchema, Invoker invoker) {

        public ApiCaller.Outcome invoke(Map<String, Object> arguments, String callerAuthorization) {
            return invoke(arguments, callerAuthorization, Map.of());
        }

        /** With headers to pass on to the API as they are ({@code Idempotency-Key}). */
        public ApiCaller.Outcome invoke(Map<String, Object> arguments, String callerAuthorization,
                                        Map<String, String> passOn) {
            return invoker.invoke(arguments == null ? Map.of() : arguments, callerAuthorization,
                    passOn == null ? Map.of() : passOn);
        }
    }

    @FunctionalInterface
    public interface Invoker {
        ApiCaller.Outcome invoke(Map<String, Object> arguments, String callerAuthorization,
                                 Map<String, String> passOn);
    }

    /** The exposed tool {@code toolName} of the API {@code apiId}, when it is mounted. */
    public java.util.Optional<CallableOperation> operation(String apiId, String toolName) {
        var m = apiId == null ? null : mounted.get(apiId);
        return m == null ? java.util.Optional.empty()
                : java.util.Optional.ofNullable(m.operations().get(toolName));
    }

    /** Every mounted operation, API by API in id order, tools in the order the entry exposes them. */
    public List<CallableOperation> operations() {
        return mounted.entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .flatMap(e -> e.getValue().operations().values().stream())
                .toList();
    }

    /** The endpoints as request routes, read at REQUEST time so the set can change under them. */
    public List<RouterFunction<ServerResponse>> routerFunctions() {
        return mounted.values().stream()
                .flatMap(m -> java.util.stream.Stream.of(m.streamable().getRouterFunction(),
                        m.sse().getRouterFunction()))
                .toList();
    }

    public int endpointCount() {
        return mounted.size();
    }

    /**
     * How many times an endpoint has been built since this pod started.
     *
     * <p>Not the same as the endpoint count, and the difference is the thing worth watching: a
     * number that climbs on every poll means the signature is not recognising an unchanged entry,
     * and every connected agent is losing its session each time.
     */
    private int mountsPerformed;

    int mountsPerformed() {
        return mountsPerformed;
    }

    /**
     * Reads the catalogue and makes the mounted endpoints match it.
     *
     * <p>Runs on startup too — the first poll is what mounts anything at all. A control plane that
     * is not up yet leaves this pod running with no endpoints and saying so through its readiness
     * probe, which is the honest state and not a crash loop.
     */
    @Scheduled(initialDelayString = "${baton.api-mcp.refresh.initial-delay:2s}",
               fixedDelayString = "${baton.api-mcp.refresh.interval:30s}")
    public void refresh() {
        List<CataloguedApi> apis;
        try {
            apis = catalogue.fetch();
        } catch (RuntimeException e) {
            log.warn("The catalogue could not be read and nothing is mounted yet: {}",
                    e.getMessage());
            return;
        }
        var wanted = apis.stream().map(CataloguedApi::id).toList();
        for (var id : List.copyOf(mounted.keySet())) {
            if (!wanted.contains(id)) {
                unmount(id, "it is no longer in the catalogue");
            }
        }
        for (var api : apis) {
            var signature = signatureOf(api);
            var current = mounted.get(api.id());
            if (current != null && current.signature() == signature) {
                continue;
            }
            if (current != null) {
                // The spec may be why it changed, and a cached document would mount the old
                // shapes under the new offer.
                specs.forget(api.specKey());
                specs.forget(current.specKey());
                authenticator.forget(api);
                unmount(api.id(), "it changed");
            }
            mount(api, signature);
        }
    }

    private void mount(CataloguedApi api, int signature) {
        if (!"REST".equals(api.kind()) && !api.isSoap()) {
            log.warn("API {} is {} and is not served — only REST and SOAP are", api.id(),
                    api.kind());
            return;
        }
        ResolvedSpec spec = null;
        WsdlDocument wsdl = null;
        try {
            if (api.isSoap()) {
                wsdl = specs.resolveWsdl(api);
            } else {
                spec = specs.resolve(api);
            }
        } catch (RuntimeException e) {
            log.error("API {} is not served: its spec could not be read — {}", api.id(),
                    e.getMessage());
            return;
        }
        var baseUrl = api.baseUrl() != null && !api.baseUrl().isBlank() ? api.baseUrl()
                : spec != null ? spec.serverUrl() : null;
        if (spec != null && baseUrl == null) {
            log.error("API {} is not served: it has no base url and its OpenAPI document declares "
                    + "no absolute server", api.id());
            return;
        }

        var tools = new ArrayList<McpServerFeatures.SyncToolSpecification>();
        var operations = new java.util.LinkedHashMap<String, CallableOperation>();
        for (var tool : api.tools()) {
            var operation = spec == null ? null : spec.operation(tool.operation()).orElse(null);
            var soapOperation = wsdl == null ? null : wsdl.operation(tool.operation()).orElse(null);
            if (operation == null && soapOperation == null) {
                // The spec changed under an offer composed against an older one. Dropped rather
                // than mounted, because a tool naming an operation that no longer exists fails at
                // call time, in front of a person, instead of here in a log.
                log.error("API {} exposes {} as '{}', which its spec no longer declares — dropped",
                        api.id(), tool.operation(), tool.toolName());
                continue;
            }
            if (tool.requiredRoles() != null && !tool.requiredRoles().isEmpty() && !tokens.configured()) {
                // Fails CLOSED. A tool narrowed to some roles is checked here, against the
                // caller's verified token — and with no way to verify one, offering it would
                // turn a stated restriction into none at all.
                log.warn("API {} exposes '{}' to roles {} — not served: token verification is not "
                        + "configured (BATON_OIDC_JWKS_URI)", api.id(), tool.toolName(), tool.requiredRoles());
                continue;
            }
            if (soapOperation != null) {
                var endpoint = baseUrl != null ? baseUrl : soapOperation.endpoint();
                if (endpoint == null || endpoint.isBlank()) {
                    log.error("API {} exposes '{}', which has no service address in its WSDL and "
                            + "the entry gives no base url — dropped", api.id(), tool.toolName());
                    continue;
                }
                tools.add(soapSpecificationFor(api, endpoint, soapOperation, tool, operations));
            } else {
                tools.add(specificationFor(api, baseUrl, spec, operation, tool, operations));
            }
        }

        if (tools.isEmpty()) {
            log.warn("API {} mounts nothing: none of its {} exposed tool(s) survived",
                    api.id(), api.tools().size());
            return;
        }

        var sse = WebMvcSseServerTransportProvider.builder()
                .jsonMapper(mcpJson)
                .messageEndpoint("/" + api.id() + "/message")
                .sseEndpoint("/" + api.id() + "/sse")
                .contextExtractor(ApiMcpServers::callerContext)
                .build();
        var streamable = WebMvcStreamableServerTransportProvider.builder()
                .jsonMapper(mcpJson)
                .mcpEndpoint("/" + api.id() + "/mcp")
                .contextExtractor(ApiMcpServers::callerContext)
                .build();
        var capabilities = McpSchema.ServerCapabilities.builder().tools(true).build();
        var sseServer = McpServer.sync(sse)
                .serverInfo(api.id(), "1.0.0")
                .capabilities(capabilities)
                .instructions(instructionsFor(api))
                .tools(tools)
                .build();
        var streamableServer = McpServer.sync(streamable)
                .serverInfo(api.id(), "1.0.0")
                .capabilities(capabilities)
                .instructions(instructionsFor(api))
                .tools(tools)
                .build();
        mounted.put(api.id(), new Mounted(sse, sseServer, streamable, streamableServer, signature,
                tools.size(), api.specKey(), Map.copyOf(operations)));
        mountsPerformed++;
        log.info("API {} is served at /{}/mcp (and /{}/sse) with {} tool(s)", api.id(), api.id(), api.id(), tools.size());
    }

    private McpServerFeatures.SyncToolSpecification specificationFor(
            CataloguedApi api, String baseUrl, ResolvedSpec spec, ResolvedSpec.Operation operation,
            CataloguedApi.Tool tool, Map<String, CallableOperation> operations) {
        return toolSpecification(api, tool, schemaJson(operation), (credentials, arguments) ->
                caller.call(baseUrl, credentials, operation, arguments), spec, operations);
    }

    private McpServerFeatures.SyncToolSpecification soapSpecificationFor(
            CataloguedApi api, String endpoint, SoapOperation operation, CataloguedApi.Tool tool,
            Map<String, CallableOperation> operations) {
        String schema;
        try {
            schema = json.writeValueAsString(SoapCodec.inputSchema(operation));
        } catch (Exception e) {
            schema = "{\"type\":\"object\",\"properties\":{}}";
        }
        return toolSpecification(api, tool, schema, (credentials, arguments) ->
                soapCaller.call(endpoint, credentials, operation, arguments), null, operations);
    }

    private interface Call {
        ApiCaller.Outcome make(Credentials credentials, Map<String, Object> arguments);
    }

    private McpServerFeatures.SyncToolSpecification toolSpecification(
            CataloguedApi api, CataloguedApi.Tool tool, String schemaJson, Call call,
            ResolvedSpec spec, Map<String, CallableOperation> operations) {
        Invoker invoker = (arguments, callerAuthorization, passOn) -> invoke(api, tool, spec, call,
                arguments, callerAuthorization, passOn);
        operations.put(tool.toolName(), new CallableOperation(api.id(), api.name(), tool.toolName(),
                tool.description(), tool.requiredRoles() == null ? List.of() : List.copyOf(tool.requiredRoles()),
                schemaJson, invoker));
        var descriptor = McpSchema.Tool.builder()
                .name(tool.toolName())
                .description(tool.description())
                .inputSchema(mcpJson, schemaJson)
                .build();
        var required = tool.requiredRoles();
        return McpServerFeatures.SyncToolSpecification.builder()
                .tool(descriptor)
                .callHandler((exchange, request) -> {
                    if (required != null && !required.isEmpty()) {
                        var refusal = refusalFor(exchange.transportContext(), required);
                        if (refusal != null) {
                            log.info("API {} tool '{}' refused: {}", api.id(), tool.toolName(), refusal);
                            return McpSchema.CallToolResult.builder().addTextContent(refusal).isError(true).build();
                        }
                    }
                    var arguments = request.arguments() == null ? Map.<String, Object>of() : request.arguments();
                    var context = exchange.transportContext();
                    var callerAuthorization = context == null ? null : (String) context.get(AUTHORIZATION);
                    var outcome = invoker.invoke(arguments, callerAuthorization, Map.of());
                    return McpSchema.CallToolResult.builder().addTextContent(outcome.text())
                            .isError(!outcome.ok()).build();
                })
                .build();
    }

    /** The call itself, with the API's credential: shared by the MCP tool and the gateway. */
    private ApiCaller.Outcome invoke(CataloguedApi api, CataloguedApi.Tool tool, ResolvedSpec spec,
                                     Call call, Map<String, Object> arguments, String callerAuthorization,
                                     Map<String, String> passOn) {
        try {
            var outcome = call.make(withPassOn(authenticator.credentialsFor(api, spec, callerAuthorization), passOn),
                    arguments);
            if (outcome.status() == 401
                    && "OAUTH2_CLIENT_CREDENTIALS".equals(api.auth().type())) {
                // The token may have been revoked before it expired: one fresh try.
                authenticator.forget(api);
                outcome = call.make(withPassOn(authenticator.credentialsFor(api, spec,
                        callerAuthorization), passOn), arguments);
            }
            return outcome;
        } catch (Authenticator.AuthenticationException e) {
            log.warn("API {} tool '{}' could not authenticate: {}", api.id(),
                    tool.toolName(), e.getMessage());
            return new ApiCaller.Outcome(false, e.getMessage());
        }
    }

    private static Credentials withPassOn(Credentials credentials, Map<String, String> passOn) {
        var result = credentials;
        for (var header : passOn.entrySet()) {
            result = result.withHeader(header.getKey(), header.getValue());
        }
        return result;
    }

    /** The caller's bearer token, carried from the HTTP request to the tool handler. */
    static McpTransportContext callerContext(org.springframework.web.servlet.function.ServerRequest request) {
        var authorization = request.headers().firstHeader("Authorization");
        return authorization == null ? McpTransportContext.EMPTY
                : McpTransportContext.create(Map.of(AUTHORIZATION, authorization));
    }

    /** Null when the caller may call the tool; otherwise why not, for the model to relay. */
    String refusalFor(McpTransportContext context, List<String> requiredRoles) {
        var authorization = context == null ? null : (String) context.get(AUTHORIZATION);
        try {
            var caller = tokens.verify(authorization);
            return caller.hasAnyRole(requiredRoles) ? null
                    : "Not allowed: this tool requires one of the roles " + requiredRoles + ".";
        } catch (TokenVerifier.InvalidTokenException e) {
            return "Not allowed: this tool requires a signed-in caller with one of the roles " + requiredRoles + ".";
        }
    }

    private String schemaJson(ResolvedSpec.Operation operation) {
        try {
            return json.writeValueAsString(operation.inputSchema());
        } catch (Exception e) {
            // An object with no properties: the tool is still callable for an operation that
            // takes nothing, and unusable rather than wrong for one that does.
            log.error("The input schema for {} {} could not be written",
                    operation.method(), operation.pathTemplate(), e);
            return "{\"type\":\"object\",\"properties\":{}}";
        }
    }

    /**
     * What the model is told about the API as a whole, above the individual tools.
     *
     * <p>The catalogue's description, which is written for whoever reads the catalogue. It is the
     * only prose here that was not written for a model, and it is included anyway because an API's
     * purpose is context no per-tool description repeats.
     */
    private String instructionsFor(CataloguedApi api) {
        return api.description() == null || api.description().isBlank()
                ? api.name()
                : api.name() + " — " + api.description();
    }

    private void unmount(String id, String why) {
        var gone = mounted.remove(id);
        if (gone == null) {
            return;
        }
        try {
            gone.streamableServer().closeGracefully();
            gone.sseServer().closeGracefully();
        } catch (RuntimeException e) {
            log.warn("The MCP server for {} did not close cleanly: {}", id, e.getMessage());
        }
        log.info("API {} is no longer served — {}", id, why);
    }

    /**
     * Everything a mounted server is built from, and nothing else.
     *
     * <p>The secret is in it so a rotated key remounts, and it is a hash so nothing derived from
     * it can be logged. The description is in it because it becomes the server's instructions.
     */
    private static int signatureOf(CataloguedApi api) {
        return Objects.hash(api.kind(), api.baseUrl(), api.specUrl(), api.specKey(), api.auth(),
                api.secret(), api.description(), api.tools());
    }

    @PreDestroy
    void closeAll() {
        List.copyOf(mounted.keySet()).forEach(id -> unmount(id, "this pod is shutting down"));
    }
}
