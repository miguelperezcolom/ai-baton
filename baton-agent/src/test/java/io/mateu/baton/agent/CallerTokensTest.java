package io.mateu.baton.agent;

import com.sun.net.httpserver.HttpServer;
import io.mateu.baton.agent.config.AgentConfig;
import io.mateu.baton.commons.security.TokenExchanger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CallerTokensTest {

    private HttpServer idp;

    @AfterEach
    void stop() {
        if (idp != null) {
            idp.stop(0);
        }
    }

    private static AgentConfig.Mcp server(String mode, String audience) {
        return new AgentConfig.Mcp("crm", "CRM", "http://crm", "SSE", 60, mode, audience);
    }

    @Test
    void forwards_the_token_as_it_came_by_default() {
        var tokens = CallerTokens.forwardOnly();

        assertEquals("Bearer u", tokens.forServer(new AgentConfig.Mcp("crm", "CRM", "http://crm", "SSE", 60), "Bearer u"));
        assertNull(tokens.forServer(server("NONE", null), "Bearer u"));
    }

    @Test
    void exchanges_the_token_for_one_meant_for_the_server_only() throws Exception {
        var sent = new AtomicReference<String>();
        idp = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        idp.createContext("/token", exchange -> {
            sent.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            var body = "{\"access_token\":\"for-crm\",\"expires_in\":300}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        idp.start();
        var tokens = new CallerTokens(new TokenExchanger(), new TokenExchanger.Client(
                "http://127.0.0.1:" + idp.getAddress().getPort() + "/token", "baton-agent", "s"));

        assertEquals("Bearer for-crm", tokens.forServer(server("EXCHANGE", "crm-mcp"), "Bearer u"));
        assertTrue(sent.get().contains("audience=crm-mcp") && sent.get().contains("subject_token=u"), sent.get());
    }

    @Test
    void gives_no_token_rather_than_the_wrong_one_when_it_cannot_exchange() {
        assertThrows(TokenExchanger.ExchangeException.class,
                () -> CallerTokens.forwardOnly().forServer(server("EXCHANGE", "crm-mcp"), "Bearer u"));
    }

    @Test
    void reads_a_catalogue_entry_with_and_without_the_caller_token_fields() throws Exception {
        var mapper = new com.fasterxml.jackson.databind.ObjectMapper()
                .configure(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
        var old = mapper.readValue("{\"id\":\"crm\",\"url\":\"http://crm\",\"timeoutSeconds\":60}", AgentConfig.Mcp.class);
        var exchanged = mapper.readValue("{\"id\":\"crm\",\"url\":\"http://crm\",\"timeoutSeconds\":60,"
                + "\"callerToken\":\"EXCHANGE\",\"tokenAudience\":\"crm-mcp\"}", AgentConfig.Mcp.class);

        assertNull(old.callerToken());
        assertEquals("crm-mcp", exchanged.tokenAudience());
    }
}
