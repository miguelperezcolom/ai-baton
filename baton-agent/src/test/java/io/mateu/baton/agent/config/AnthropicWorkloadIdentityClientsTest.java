package io.mateu.baton.agent.config;

import io.micrometer.observation.ObservationRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The agent's side: a model paid for with its own platform token, no key. */
class AnthropicWorkloadIdentityClientsTest {

    static final String ORG = "5f0c3a52-8a51-4a43-9d0e-6a1d2f6b9c11";

    final ChatClientRegistry registry = new ChatClientRegistry(ObservationRegistry.NOOP);

    static AgentConfig.Llm llm(AgentConfig.WorkloadIdentity wif) {
        return new AgentConfig.Llm("claude", "Claude", "ANTHROPIC", "claude-haiku-5-5", null, null, null, null, wif);
    }

    @Test
    void builds_a_client_without_a_key(@TempDir Path dir) throws Exception {
        var token = Files.writeString(dir.resolve("token"), "header.payload.signature");
        var llm = llm(new AgentConfig.WorkloadIdentity("org-1", "fdrl_1", null, "wrkspc_1", token.toString()));
        // Building exchanges nothing: the token is exchanged on the first call, and refreshed after.
        var clients = AnthropicWorkloadIdentityClients.build(llm, Duration.ofSeconds(5), ObservationRegistry.NOOP);
        assertNotNull(clients.sync());
        assertNotNull(clients.async());
        assertNotNull(registry.forLlm(llm));
    }

    /**
     * The whole path against a stand-in for Anthropic: the agent's JWT goes to the token endpoint
     * under the entry's rule, and the access token it gets back is what the model call carries.
     */
    @Test
    void exchanges_the_platform_token_and_calls_with_the_access_token(@TempDir Path dir) throws Exception {
        var token = Files.writeString(dir.resolve("token"), "platform.jwt.value");
        var exchanges = new java.util.concurrent.CopyOnWriteArrayList<String>();
        var authorizations = new java.util.concurrent.CopyOnWriteArrayList<String>();
        var server = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/oauth/token", ex -> {
            exchanges.add(new String(ex.getRequestBody().readAllBytes()));
            reply(ex, "{\"access_token\":\"sk-ant-oat-test\",\"token_type\":\"Bearer\",\"expires_in\":3600}");
        });
        server.createContext("/v1/messages", ex -> {
            authorizations.add(String.valueOf(ex.getRequestHeaders().getFirst("Authorization")));
            ex.getRequestBody().readAllBytes();
            reply(ex, "{\"id\":\"msg_1\",\"type\":\"message\",\"role\":\"assistant\","
                    + "\"model\":\"claude-haiku-5-5\",\"content\":[{\"type\":\"text\",\"text\":\"hola\"}],"
                    + "\"stop_reason\":\"end_turn\",\"usage\":{\"input_tokens\":3,\"output_tokens\":1}}");
        });
        server.start();
        try {
            var llm = new AgentConfig.Llm("claude", "Claude", "ANTHROPIC", "claude-haiku-5-5",
                    "http://127.0.0.1:" + server.getAddress().getPort(), null, 64, null,
                    new AgentConfig.WorkloadIdentity(ORG, "fdrl_1", "svac_1", "wrkspc_1", token.toString()));
            var answer = registry.forLlm(llm).prompt().user("hi").call().content();
            assertEquals("hola", answer);
            assertEquals(1, exchanges.size());
            var exchange = exchanges.getFirst();
            assertTrue(exchange.contains("platform.jwt.value"), exchange);
            assertTrue(exchange.contains("fdrl_1"), exchange);
            assertTrue(exchange.contains(ORG), exchange);
            assertTrue(exchange.contains("wrkspc_1"), exchange);
            assertEquals(java.util.List.of("Bearer sk-ant-oat-test"), authorizations);
        } finally {
            server.stop(0);
        }
    }

    private static void reply(com.sun.net.httpserver.HttpExchange ex, String json) throws java.io.IOException {
        var body = json.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", "application/json");
        ex.sendResponseHeaders(200, body.length);
        try (var out = ex.getResponseBody()) {
            out.write(body);
        }
    }

    @Test
    void says_which_file_it_cannot_read() {
        var llm = llm(new AgentConfig.WorkloadIdentity("org-1", "fdrl_1", null, null, "/nowhere/token"));
        var e = assertThrows(ChatClientRegistry.UnsupportedProviderException.class, () -> registry.forLlm(llm));
        assertTrue(e.getMessage().contains("/nowhere/token"), e.getMessage());
    }

    @Test
    void the_default_file_is_the_mounted_projected_token() {
        assertEquals("/var/run/secrets/anthropic/token", AnthropicWorkloadIdentityClients.tokenFile(
                new AgentConfig.WorkloadIdentity("org-1", "fdrl_1", null, null, " ")));
    }

    @Test
    void says_what_is_missing() {
        var e = assertThrows(ChatClientRegistry.UnsupportedProviderException.class,
                () -> registry.forLlm(llm(new AgentConfig.WorkloadIdentity("org-1", null, null, null, null))));
        assertTrue(e.getMessage().contains("names no federation rule"), e.getMessage());
    }

    @Test
    void is_anthropic_only() {
        var openAi = new AgentConfig.Llm("o", "O", "OPENAI", "gpt", null, null, null, null,
                new AgentConfig.WorkloadIdentity("org-1", "fdrl_1", null, null, null));
        var e = assertThrows(ChatClientRegistry.UnsupportedProviderException.class, () -> registry.forLlm(openAi));
        assertTrue(e.getMessage().contains("only Anthropic"), e.getMessage());
    }

    @Test
    void a_key_entry_still_needs_its_key() {
        var e = assertThrows(ChatClientRegistry.UnsupportedProviderException.class,
                () -> registry.forLlm(new AgentConfig.Llm("c", "C", "ANTHROPIC", "m", null, null, null, null)));
        assertTrue(e.getMessage().contains("no credential"), e.getMessage());
    }
}
