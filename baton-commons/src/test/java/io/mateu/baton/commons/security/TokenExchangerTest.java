package io.mateu.baton.commons.security;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TokenExchangerTest {

    private HttpServer idp;
    private final AtomicReference<Map<String, String>> form = new AtomicReference<>();
    private final AtomicInteger calls = new AtomicInteger();
    private int status = 200;
    private TokenExchanger.Client client;
    private final TokenExchanger exchanger = new TokenExchanger();

    @BeforeEach
    void start() throws Exception {
        idp = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        idp.createContext("/token", exchange -> {
            calls.incrementAndGet();
            var params = new HashMap<String, String>();
            for (var pair : new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8).split("&")) {
                var kv = pair.split("=", 2);
                params.put(kv[0], URLDecoder.decode(kv[1], StandardCharsets.UTF_8));
            }
            form.set(params);
            var body = status == 200
                    ? "{\"access_token\":\"exchanged-for-" + params.get("audience") + "\",\"expires_in\":300}"
                    : "{\"error\":\"access_denied\",\"error_description\":\"Client not allowed to exchange\"}";
            var bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        idp.start();
        client = new TokenExchanger.Client("http://127.0.0.1:" + idp.getAddress().getPort() + "/token", "baton", "s3cret");
    }

    @AfterEach
    void stop() {
        idp.stop(0);
    }

    @Test
    void trades_the_callers_token_for_one_meant_for_the_audience() {
        var header = exchanger.exchange(client, "Bearer user-token", "orders-api", "orders.read");

        assertEquals("Bearer exchanged-for-orders-api", header);
        var sent = form.get();
        assertEquals(TokenExchanger.GRANT, sent.get("grant_type"));
        assertEquals("user-token", sent.get("subject_token"));
        assertEquals(TokenExchanger.ACCESS_TOKEN, sent.get("subject_token_type"));
        assertEquals("orders-api", sent.get("audience"));
        assertEquals("orders.read", sent.get("scope"));
        assertEquals("baton", sent.get("client_id"));
        assertEquals("s3cret", sent.get("client_secret"));
    }

    @Test
    void reuses_an_exchanged_token_until_it_is_about_to_expire() {
        exchanger.exchange(client, "Bearer user-token", "orders-api", null);
        exchanger.exchange(client, "Bearer user-token", "orders-api", null);
        exchanger.exchange(client, "Bearer other-user", "orders-api", null);

        assertEquals(2, calls.get());
    }

    @Test
    void says_why_when_the_provider_refuses() {
        status = 403;

        var e = assertThrows(TokenExchanger.ExchangeException.class,
                () -> exchanger.exchange(client, "Bearer user-token", "orders-api", null));
        assertTrue(e.getMessage().contains("Client not allowed to exchange"), e.getMessage());
    }

    @Test
    void refuses_without_a_caller_token() {
        assertThrows(TokenExchanger.ExchangeException.class, () -> exchanger.exchange(client, null, "orders-api", null));
        assertEquals(0, calls.get());
    }

    @Test
    void an_engine_task_assertion_is_exchanged_as_a_jwt_subject_token() {
        var header = exchanger.exchange(client, "engine.signed.assertion", TokenExchanger.JWT, "api-mcp", null);

        assertEquals("Bearer exchanged-for-api-mcp", header);
        assertEquals("engine.signed.assertion", form.get().get("subject_token"));
        assertEquals(TokenExchanger.JWT, form.get().get("subject_token_type"));
        assertEquals(TokenExchanger.ACCESS_TOKEN, form.get().get("requested_token_type"));
    }

    @Test
    void the_same_token_as_another_subject_type_is_not_served_from_the_cache() {
        exchanger.exchange(client, "same", "api-mcp", null);
        exchanger.exchange(client, "same", TokenExchanger.JWT, "api-mcp", null);

        assertEquals(2, calls.get());
    }
}
