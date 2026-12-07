package io.mateu.baton.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.mateu.baton.agent.a2a.A2aClient;
import io.mateu.baton.agent.a2a.A2aHop;
import io.mateu.baton.agent.a2a.GuardrailRunner;
import io.mateu.baton.agent.a2a.PeerToolFactory;
import io.mateu.baton.agent.config.AgentConfig;
import io.mateu.baton.agent.config.AgentConfigClient;
import io.mateu.baton.agent.config.AgentResolver;
import io.mateu.baton.agent.config.ChatClientRegistry;
import io.mateu.baton.agent.config.RagToolFactory;
import io.mateu.baton.agent.identity.CallerIdentity;
import io.mateu.baton.agent.identity.JwtIdentityReader;
import io.mateu.baton.agent.observability.ContentCapture;
import io.mateu.baton.agent.observability.PromptObservations;
import io.mateu.baton.agent.observability.TraceHeaders;
import io.mateu.baton.agent.usage.UsageReporter;
import io.micrometer.observation.ObservationRegistry;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.metadata.ChatResponseMetadata;
import org.springframework.ai.chat.metadata.DefaultUsage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import reactor.core.publisher.Flux;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * What /stream sends while the agent works: its phases, each tool call as it starts and ends, the
 * answer in pieces — never a piece of a navigation marker — and, last, the same three things it
 * always ended with. No model, no network: the model is a stand-in that streams and calls a tool,
 * and the tool is a peer agent behind a stand-in A2A client.
 */
class ChatStreamTest {

    static final ObservationRegistry OBS = ObservationRegistry.NOOP;
    static final DefaultListableBeanFactory BEANS = new DefaultListableBeanFactory();
    static final TraceHeaders TRACE = new TraceHeaders(BEANS.getBeanProvider(Tracer.class),
            BEANS.getBeanProvider(Propagator.class));
    static final ObjectMapper JSON = new ObjectMapper();

    /** What each peer answers, by id; a missing one is unreachable. */
    final Map<String, String> peers = new HashMap<>();
    /** The model: given the tools, the chunks it streams (calling tools as it goes). */
    Function<ToolCallback[], Flux<ChatResponse>> model;
    AgentConfig config = config(List.of());

    final A2aClient a2a = new A2aClient(TRACE, 5) {
        @Override
        public Reply send(String url, String text, String authorization, A2aHop hop, String contextId) {
            var answer = peers.get(url.substring(url.lastIndexOf('/') + 1));
            if (answer == null) {
                throw new A2aException("unreachable (ConnectException)");
            }
            return new Reply(answer, "ctx");
        }
    };

    /** What the model was last shown of the conversation. */
    volatile List<Message> lastHistory;

    final AgentTurn turn = new AgentTurn(new ChatClientRegistry(OBS)) {
        @Override
        public Flux<ChatResponse> stream(AgentConfig config, String systemPrompt, List<Message> history,
                                         String userMessage, ToolCallback[] tools) {
            lastHistory = history;
            return Flux.defer(() -> model.apply(tools));
        }
    };

    final AgentConfigClient configClient = new AgentConfigClient("http://cp.invalid", new io.mateu.baton.commons.security.ServiceToken("t"));

    final AgentChatController controller = new AgentChatController(
            configClient,
            new ChatClientRegistry(OBS),
            new PerRequestMcpClientFactory(OBS, TRACE),
            new RagToolFactory("http://cp.invalid", TRACE, OBS, new io.mateu.baton.commons.security.ServiceToken("t")),
            new ConversationStore(),
            new MenuContextStore(),
            JSON,
            new JwtIdentityReader(new io.mateu.baton.commons.security.TokenVerifier(new io.mateu.baton.commons.security.TokenVerifier.Settings(null, null, null, null, null))),
            new UsageReporter("http://cp.invalid", TRACE, new io.mateu.baton.commons.security.ServiceToken("t")) {
                @Override
                public void report(String agentId, String llmId, String model, int inputTokens, int outputTokens,
                                   int totalTokens, CallerIdentity caller, String sessionId) {
                }
            },
            new AgentResolver(configClient, "http://cp.invalid", TRACE, new io.mateu.baton.commons.security.ServiceToken("t")) {
                @Override
                public Resolution resolve(CallerIdentity caller, String locale, String route, String channel,
                                          String defaultAgentId) {
                    return new Resolution(config, null);
                }
            },
            OBS,
            new PromptObservations(OBS, new ContentCapture(ContentCapture.Mode.NONE, 100)),
            turn,
            new PeerToolFactory(a2a, OBS, 2),
            new GuardrailRunner(a2a));

    static AgentConfig config(List<AgentConfig.Peer> peers) {
        return new AgentConfig("front-agent", "Front", null, "prompt",
                new AgentConfig.Llm("llm", "LLM", "OPENAI_COMPATIBLE", "m", "http://x", null, null, "k"),
                List.of(), List.of(), peers, new AgentConfig.Guardrails(List.of(), List.of(), "CLOSED"), List.of());
    }

    static ChatResponse text(String text) {
        return new ChatResponse(List.of(new Generation(new AssistantMessage(text))));
    }

    static ChatResponse usage(int in, int out) {
        return ChatResponse.builder().generations(List.of())
                .metadata(ChatResponseMetadata.builder().usage(new DefaultUsage(in, out, in + out)).build())
                .build();
    }

    /** The data of every event, in order; keep-alive comments have none and are left out. */
    List<String> stream(String message) {
        return controller.stream(new ChatRequest(message, "s-" + System.nanoTime(), null, null, null), "Bearer t")
                .filter(e -> e.data() != null)
                .map(e -> String.valueOf(e.data()))
                .collectList()
                .block(Duration.ofSeconds(10));
    }

    static JsonNode json(String data) {
        try {
            return JSON.readTree(data);
        } catch (Exception e) {
            return null;
        }
    }

    static List<JsonNode> events(List<String> data, String event) {
        return data.stream().map(ChatStreamTest::json)
                .filter(n -> n != null && event.equals(n.path("event").asText()))
                .toList();
    }

    static String deltas(List<String> data) {
        var sb = new StringBuilder();
        events(data, "agent-delta").forEach(n -> sb.append(n.path("detail").path("text").asText()));
        return sb.toString();
    }

    @Test
    void theConversationIsSaidFirstAndTheNextMessageContinuesIt() {
        model = tools -> Flux.just(text("Which dates?"), usage(10, 5));
        var session = "tab-" + System.nanoTime();
        var first = controller.stream(new ChatRequest("A hotel in Palma", session, null, null, null), "Bearer t")
                .filter(e -> e.data() != null).map(e -> String.valueOf(e.data())).collectList()
                .block(Duration.ofSeconds(10));
        var said = events(first, "conversation");
        assertEquals(1, said.size(), first.toString());
        var id = said.getFirst().path("detail").path("id").asText();
        assertTrue(said.getFirst().path("detail").path("started").asBoolean());
        assertEquals("A hotel in Palma", said.getFirst().path("detail").path("title").asText());
        assertEquals("front-agent", said.getFirst().path("detail").path("agentId").asText());
        assertTrue(lastHistory.isEmpty());

        model = tools -> Flux.just(text("Noted."), usage(1, 1));
        var second = controller.stream(new ChatRequest("From the 3rd", session, null, null, null, null, id), "Bearer t")
                .filter(e -> e.data() != null).map(e -> String.valueOf(e.data())).collectList()
                .block(Duration.ofSeconds(10));
        var again = events(second, "conversation").getFirst().path("detail");
        assertEquals(id, again.path("id").asText());
        assertFalse(again.path("started").asBoolean());
        assertEquals(List.of(new org.springframework.ai.chat.messages.UserMessage("A hotel in Palma"),
                new AssistantMessage("Which dates?")), lastHistory);
        // The usage at the end is the conversation's: both turns.
        assertEquals(17, json(second.get(second.size() - 2)).path("totalTokens").asInt(), second.toString());
    }

    @Test
    void theAnswerArrivesInPiecesAndTheCleanWholeComesLast() {
        model = tools -> Flux.just(text("Taking you "), text("there. [NAVI"), text("GATE:{\"route\":"),
                text("\"/x\"}] Done."), usage(10, 5));

        var data = stream("take me there");

        // The pieces, with the marker taken out wherever it was split...
        assertEquals("Taking you there.  Done.", deltas(data));
        assertTrue(events(data, "agent-delta").stream()
                .noneMatch(n -> n.toString().contains("NAVI") || n.toString().contains("route")), data.toString());
        // ...and the end as it always was: usage, navigation, the clean answer.
        var usage = json(data.get(data.size() - 3));
        assertNotNull(usage);
        assertEquals(15, usage.path("totalTokens").asInt());
        assertEquals("navigation-requested", json(data.get(data.size() - 2)).path("event").asText());
        assertEquals("Taking you there.  Done.", data.getLast());
    }

    /**
     * The answer that showed «Nora Duarte: » with nothing after it: one NAVIGATE marker per invoice,
     * written inline as if they were links. They are links now, and none of them moves the screen.
     */
    @Test
    void markersWrittenAsLinksStayInTheAnswerAsLinksAndNavigateNowhere() {
        var answer = NavigationMarkersTest.INLINE_LINKS_ANSWER;
        model = tools -> Flux.just(text(answer.substring(0, 140)), text(answer.substring(140, 300)),
                text(answer.substring(300)), usage(10, 5));

        var data = stream("can it not filter by ids?");

        assertTrue(events(data, "navigation-requested").isEmpty(), data.toString());
        assertTrue(data.getLast().contains("- Nora Duarte: [INV-42](/invoices/INV-42)"), data.getLast());
        assertTrue(data.getLast().contains("- Giulia Okafor: [INV-57](/invoices/INV-57)"), data.getLast());
        assertFalse(deltas(data).contains("NAVIGATE"), deltas(data));
    }

    /** "which invoices are overdue?", answered as the prompt asks: short, and shown in the listing. */
    @Test
    void aFilteredListingIsWhereTheAnswerIsShown() {
        model = tools -> Flux.just(text("There are 2 overdue invoices; I'm showing them in the listing.\n"),
                text(NavigationMarkersTest.marker("/invoices?status=Overdue")), usage(10, 5));

        var data = stream("which invoices are overdue?");

        var navigation = events(data, "navigation-requested");
        assertEquals(1, navigation.size());
        assertEquals("/invoices?status=Overdue", navigation.get(0).path("detail").path("route").asText());
        assertEquals("There are 2 overdue invoices; I'm showing them in the listing.", data.getLast());
    }

    @Test
    void thePhasesAreSaidBeforeTheAnswer() {
        model = tools -> Flux.just(text("Hello."), usage(1, 1));

        var data = stream("hello");

        var phases = events(data, "agent-status").stream()
                .map(n -> n.path("detail").path("phase").asText()).toList();
        assertEquals(List.of("resolving", "connecting", "thinking"), phases);
        var connected = events(data, "agent-status").get(1).path("detail");
        assertEquals(0, connected.path("tools").asInt());
        int firstDelta = data.indexOf(data.stream().filter(d -> d.contains("agent-delta")).findFirst().orElseThrow());
        int thinking = data.indexOf(data.stream().filter(d -> d.contains("\"thinking\"")).findFirst().orElseThrow());
        assertTrue(thinking < firstDelta, data.toString());
    }

    @Test
    void aToolCallIsReportedAsItStartsAndEndsAndTheAnswerIsWhatCameAfterIt() {
        config = config(List.of(new AgentConfig.Peer("sales", "Sales", "sells", "http://baton-agent:8095/a2a/sales")));
        peers.put("sales", "3 orders");
        model = tools -> Flux.concat(
                Flux.just(text("Let me ask.")),
                Flux.defer(() -> Flux.just(text(tools[0].call("{\"message\":\"how many?\"}")))).filter(r -> false),
                Flux.just(text("You have "), text("3 orders."), usage(20, 8)));

        var data = stream("how many orders?");

        var toolEvents = events(data, "agent-tool");
        assertEquals(2, toolEvents.size(), data.toString());
        var start = toolEvents.get(0).path("detail");
        var end = toolEvents.get(1).path("detail");
        assertEquals("ask_sales", start.path("name").asText());
        assertEquals("sales", start.path("server").asText());
        assertEquals("a2a", start.path("kind").asText());
        assertEquals("start", start.path("phase").asText());
        assertEquals("end", end.path("phase").asText());
        assertTrue(end.has("ms"));
        assertFalse(end.has("error"));
        // Two rounds, two paragraphs on screen; the answer is the last round, as /chat's is.
        assertEquals("Let me ask.\n\nYou have 3 orders.", deltas(data));
        assertEquals("You have 3 orders.", data.getLast());
    }

    @Test
    void aFailedToolSaysWhy() {
        config = config(List.of(new AgentConfig.Peer("down", "Down", null, "http://baton-agent:8095/a2a/down")));
        model = tools -> Flux.defer(() -> {
            tools[0].call("{\"message\":\"hello\"}");
            return Flux.just(text("I could not."), usage(1, 1));
        });

        var data = stream("ask it");

        var end = events(data, "agent-tool").getLast().path("detail");
        assertEquals("end", end.path("phase").asText());
        assertTrue(end.path("error").asText().contains("unreachable"), end.toString());
    }

    @Test
    void aModelFailureEndsTheStreamWithAnErrorEvent() {
        model = tools -> Flux.concat(Flux.just(text("Empie")), Flux.error(new IllegalStateException("it fell over")));

        var data = stream("hello");

        var last = json(data.getLast());
        assertEquals("agent-error", last.path("event").asText());
        assertTrue(last.path("detail").path("message").asText().contains("it fell over"));
    }

    @Test
    void theJsonEventsAreOneLineEach() {
        model = tools -> Flux.just(text("line one\nline two"), usage(1, 1));

        var data = stream("hello");

        // A multi-line delta is still one data line: its newline travels escaped inside the JSON,
        // so a client that splits by line never cuts one in half.
        events(data, "agent-delta").forEach(n -> assertFalse(n.toString().contains("\n")));
        assertEquals("line one\nline two", deltas(data));
        data.stream().filter(d -> d.startsWith("{")).forEach(d -> assertFalse(d.contains("\n"), d));
    }
}
