package io.mateu.baton.agent;

import io.mateu.baton.agent.claudecode.ClaudeCodeClient;
import io.mateu.baton.agent.config.AgentConfig;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A Claude Code agent in the chat: its turns go to baton-claude-code (a stand-in here) with the
 * caller's token, never to a model, and its tools and text reach the panel as a model's do.
 */
class ClaudeCodeChatTest {

    /** The chat harness: a controller with stand-ins for everything but Claude Code. */
    final ChatStreamTest chat = new ChatStreamTest();

    final List<String> calls = new ArrayList<>();

    @BeforeEach
    void claudeCodeAgent() {
        chat.config = new AgentConfig("my-code", "My Claude Code", null, "You work on my repos.",
                new AgentConfig.Llm("claude-code:anas", "Ana", "CLAUDE_CODE", "opus", null, null, null, null),
                List.of(), List.of(), List.of(), new AgentConfig.Guardrails(List.of(), List.of(), "CLOSED"), List.of(),
                new AgentConfig.ClaudeCode("anas", "Ana's Claude Code", "ana", false,
                        "http://baton-claude-code:8120/accounts/anas"));
        chat.model = tools -> {
            throw new AssertionError("A Claude Code agent must not call a model");
        };
        chat.controller.setClaudeCode(new ClaudeCodeClient() {
            @Override
            public Answer stream(AgentConfig.ClaudeCode target, String authorization, String conversation,
                                 String message, String systemPrompt, Consumer<Run> started, Consumer<Event> events) {
                calls.add(target.url() + " " + authorization + " " + message + " " + systemPrompt);
                started.accept(() -> { });
                events.accept(event("started", "{}"));
                events.accept(event("text", "{\"text\":\"Looking at the build.\"}"));
                events.accept(event("tool", "{\"name\":\"Bash\",\"summary\":\"Running mvn test\"}"));
                events.accept(event("text", "{\"text\":\"All green.\"}"));
                events.accept(event("result", "{\"text\":\"All green.\"}"));
                return new Answer("All green.", false, 120, 30, List.of("Running mvn test"));
            }

            @Override
            public Answer call(AgentConfig.ClaudeCode target, String authorization, String conversation,
                               String message, String systemPrompt) {
                calls.add(target.url() + " " + authorization + " " + message);
                return new Answer("Done: " + message, false, 10, 5, List.of());
            }
        });
    }

    static ClaudeCodeClient.Event event(String type, String json) {
        try {
            return new ClaudeCodeClient.Event(type, ChatStreamTest.JSON.readTree(json));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void streams_claude_codes_text_and_tools_and_ends_with_its_answer() {
        var events = chat.stream("run the tests");

        assertEquals(List.of("http://baton-claude-code:8120/accounts/anas Bearer t run the tests You work on my repos."), calls);
        var deltas = events.stream().map(ChatStreamTest::json).filter(java.util.Objects::nonNull)
                .filter(n -> "agent-delta".equals(n.path("event").asText()))
                .map(n -> n.path("detail").path("text").asText()).toList();
        assertEquals(List.of("Looking at the build.", "\n\nAll green."), deltas);
        var tools = events.stream().map(ChatStreamTest::json).filter(java.util.Objects::nonNull)
                .filter(n -> "agent-tool".equals(n.path("event").asText()))
                .map(n -> n.path("detail").path("name").asText() + ":" + n.path("detail").path("phase").asText()
                        + ":" + n.path("detail").path("kind").asText())
                .toList();
        assertEquals(List.of("Running mvn test:start:claude-code", "Running mvn test:end:claude-code"), tools);
        assertEquals("All green.", events.getLast());
        assertTrue(events.stream().anyMatch(e -> e.contains("\"inputTokens\":120")));
    }

    @Test
    void chat_waits_for_the_whole_answer() {
        var answer = chat.controller.chat(new ChatRequest("hello", "s-1", null, null, null), "Bearer t");
        assertEquals("Done: hello", answer);
    }
}
