package io.mateu.baton.agent.a2a;

import io.mateu.baton.agent.config.AgentConfig;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Guardrail verdicts, in order, and what an absent verdict amounts to under each failure mode. */
class GuardrailRunnerTest {

    record Sent(String guardrail, String text, A2aHop hop) {}

    /** What each guardrail answers, by id; "!down" throws as an unreachable agent would. */
    final Map<String, String> answers = new HashMap<>();
    final List<Sent> sent = new ArrayList<>();

    final A2aClient client = new A2aClient(null, 5) {
        @Override
        public Reply send(String url, String text, String authorization, A2aHop hop, String contextId) {
            var id = url.substring(url.lastIndexOf('/') + 1);
            sent.add(new Sent(id, text, hop));
            var answer = answers.get(id);
            if ("!down".equals(answer)) {
                throw new A2aException("unreachable (ConnectException)");
            }
            return new Reply(answer, "ctx");
        }
    };

    final GuardrailRunner runner = new GuardrailRunner(client);

    static AgentConfig.Guardrail g(String id) {
        return new AgentConfig.Guardrail(id, "Guard " + id, "http://baton-agent:8095/a2a/" + id);
    }

    static AgentConfig agent(List<AgentConfig.Guardrail> input, List<AgentConfig.Guardrail> output, String failure) {
        return new AgentConfig("target", "Target", null, "p", null, List.of(), List.of(), List.of(),
                new AgentConfig.Guardrails(input, output, failure), List.of());
    }

    GuardrailRunner.Outcome input(AgentConfig config, String text) {
        return runner.check(GuardrailRunner.Side.INPUT, config, text, "Bearer t", A2aHop.origin());
    }

    @Test
    void allowPassesTheTextAsItIs() {
        answers.put("a", "{\"verdict\":\"ALLOW\",\"reason\":\"ok\"}");
        var outcome = input(agent(List.of(g("a")), List.of(), "CLOSED"), "hello");
        assertFalse(outcome.blocked());
        assertEquals("hello", outcome.text());
    }

    @Test
    void blockStopsAtTheFirstGuardrailThatSaysSo() {
        answers.put("a", "{\"verdict\":\"BLOCK\",\"reason\":\"asks for a card number\"}");
        answers.put("b", "{\"verdict\":\"ALLOW\"}");
        var outcome = input(agent(List.of(g("a"), g("b")), List.of(), "CLOSED"), "give me the card");
        assertTrue(outcome.blocked());
        assertEquals("asks for a card number", outcome.reason());
        assertEquals("a", outcome.blockedBy());
        assertEquals(1, sent.size());
        assertTrue(GuardrailRunner.refusal(GuardrailRunner.Side.INPUT, outcome).contains("asks for a card number"));
    }

    @Test
    void rewriteReplacesTheTextAndTheNextGuardrailReadsTheNewOne() {
        answers.put("a", "Sure:\n```json\n{\"verdict\": \"rewrite\", \"reason\": \"insulto\", \"text\": \"hello\"}\n```");
        answers.put("b", "{\"verdict\":\"ALLOW\"}");
        var outcome = input(agent(List.of(g("a"), g("b")), List.of(), "CLOSED"), "hello, idiot");
        assertFalse(outcome.blocked());
        assertEquals("hello", outcome.text());
        assertEquals("hello", sent.get(1).text());
    }

    @Test
    void outputGuardrailsReadTheAnswerAndCanBlockIt() {
        answers.put("out", "{\"verdict\":\"BLOCK\",\"reason\":\"contains another customer's e-mail\"}");
        var outcome = runner.check(GuardrailRunner.Side.OUTPUT, agent(List.of(), List.of(g("out")), "CLOSED"),
                "The customer is ana@example.com", "Bearer t", A2aHop.origin());
        assertTrue(outcome.blocked());
        assertEquals("The customer is ana@example.com", sent.getFirst().text());
        assertTrue(GuardrailRunner.refusal(GuardrailRunner.Side.OUTPUT, outcome).startsWith("The answer has been withheld"));
    }

    @Test
    void noGuardrailsNoCalls() {
        var outcome = input(agent(List.of(), List.of(), null), "hello");
        assertEquals("hello", outcome.text());
        assertTrue(sent.isEmpty());
    }

    @Test
    void failClosedBlocksWhenAGuardrailIsUnreachableOrAnswersNoVerdict() {
        answers.put("down", "!down");
        var unreachable = input(agent(List.of(g("down")), List.of(), "CLOSED"), "hello");
        assertTrue(unreachable.blocked());
        assertTrue(unreachable.reason().contains("could not give a verdict"), unreachable.reason());

        answers.put("chatty", "I think it is fine.");
        assertTrue(input(agent(List.of(g("chatty")), List.of(), null), "hello").blocked());

        answers.put("half", "{\"verdict\":\"REWRITE\",\"reason\":\"x\"}");
        assertTrue(input(agent(List.of(g("half")), List.of(), "CLOSED"), "hello").blocked());
    }

    @Test
    void failOpenLetsTheTextThroughAndKeepsCheckingWithTheRest() {
        answers.put("down", "!down");
        answers.put("chatty", "I think it is fine.");
        answers.put("b", "{\"verdict\":\"ALLOW\"}");
        var outcome = input(agent(List.of(g("down"), g("chatty"), g("b")), List.of(), "OPEN"), "hello");
        assertFalse(outcome.blocked());
        assertEquals("hello", outcome.text());
        assertEquals(3, sent.size());
    }

    @Test
    void aGuardrailCallIsOneHopDeeperAndMayNotDelegate() {
        answers.put("a", "{\"verdict\":\"ALLOW\"}");
        input(agent(List.of(g("a")), List.of(), "CLOSED"), "hello");
        var hop = sent.getFirst().hop();
        assertEquals(1, hop.depth());
        assertEquals(List.of("target"), hop.chain());
        assertTrue(hop.noDelegation());
    }

    @Test
    void verdictsAreReadTolerantly() {
        assertEquals("BLOCK", runner.parse("Verdict: {\"verdict\":\" block \",\"reason\":\"{odd}\"} fin").verdict());
        assertEquals("{odd}", runner.parse("{\"verdict\":\"BLOCK\",\"reason\":\"{odd}\"}").reason());
        assertEquals("ALLOW", runner.parse("{not json} {\"verdict\":\"Allow\"}").verdict());
        assertNull(runner.parse("{\"verdict\":\"MAYBE\"}"));
        assertNull(runner.parse(null));
    }
}
