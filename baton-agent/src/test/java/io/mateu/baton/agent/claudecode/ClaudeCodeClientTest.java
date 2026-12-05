package io.mateu.baton.agent.claudecode;

import com.sun.net.httpserver.HttpServer;
import io.mateu.baton.agent.config.AgentConfig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ClaudeCodeClientTest {

    HttpServer server;
    final List<String> seen = new CopyOnWriteArrayList<>();

    @AfterEach
    void stop() {
        server.stop(0);
    }

    AgentConfig.ClaudeCode target(int status, String body, String contentType) throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/accounts/anas/turns", exchange -> {
            seen.add(exchange.getRequestHeaders().getFirst("Authorization") + " "
                    + exchange.getRequestHeaders().getFirst("Accept") + " "
                    + new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            var bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", contentType);
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        return new AgentConfig.ClaudeCode("anas", "Ana", "ana", false,
                "http://127.0.0.1:" + server.getAddress().getPort() + "/accounts/anas");
    }

    @Test
    void reads_the_server_sent_events_as_spring_writes_them() throws Exception {
        var target = target(200, """
                event:started
                data:{"sessionId":"s","model":"m"}

                event:text
                data:{"text":"Hi"}

                event:tool
                data:{"name":"Edit","summary":"Editing a.txt"}

                event:result
                data:{"text":"Done.","error":false,"usage":{"inputTokens":10,"outputTokens":4,"cacheReadInputTokens":100,"cacheCreationInputTokens":1}}

                """, "text/event-stream");
        var types = new ArrayList<String>();
        var answer = new ClaudeCodeClient().stream(target, "Bearer abc", "conv-1", "hello", "Be you.",
                run -> { }, e -> types.add(e.type()));

        assertEquals(List.of("started", "text", "tool", "result"), types);
        assertEquals("Done.", answer.text());
        assertFalse(answer.error());
        assertEquals(111, answer.inputTokens());
        assertEquals(4, answer.outputTokens());
        assertEquals(List.of("Editing a.txt"), answer.tools());
        assertTrue(seen.getFirst().startsWith("Bearer abc text/event-stream {\"conversation\":\"conv-1\",\"message\":\"hello\",\"systemPrompt\":\"Be you.\"}"));
    }

    @Test
    void a_refusal_is_an_answer_that_says_why() throws Exception {
        var target = target(403, "{\"error\":\"This is ana's own Claude Code: only they can use it.\"}",
                "application/json");
        var answer = new ClaudeCodeClient().call(target, "Bearer bob", "c", "hi", null);
        assertTrue(answer.error());
        assertEquals("This is ana's own Claude Code: only they can use it.", answer.text());
    }

    @Test
    void a_failed_turn_says_why() throws Exception {
        var target = target(502, "{\"text\":\"Claude Code ended without an answer (exit code 1).\",\"error\":true}",
                "application/json");
        var answer = new ClaudeCodeClient().call(target, "Bearer abc", "c", "hi", null);
        assertTrue(answer.error());
        assertEquals("Claude Code ended without an answer (exit code 1).", answer.text());
    }

    @Test
    void the_whole_answer_when_waiting() throws Exception {
        var target = target(200, "{\"text\":\"Done.\",\"error\":false,\"usage\":{\"inputTokens\":3,\"outputTokens\":2},\"tools\":[\"Running ls\"]}",
                "application/json");
        var answer = new ClaudeCodeClient().call(target, "Bearer abc", "c", "hi", null);
        assertEquals("Done.", answer.text());
        assertEquals(5, answer.totalTokens());
        assertEquals(List.of("Running ls"), answer.tools());
        assertTrue(seen.getFirst().startsWith("Bearer abc application/json"));
    }
}
