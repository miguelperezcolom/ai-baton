package io.mateu.baton.agent.a2a;

import io.mateu.baton.agent.AgentTurn;
import io.mateu.baton.agent.ConversationStore;
import io.mateu.baton.agent.PerRequestMcpClientFactory;
import io.mateu.baton.agent.config.AgentConfig;
import io.mateu.baton.agent.config.RagToolFactory;
import io.mateu.baton.agent.identity.JwtIdentityReader;
import io.mateu.baton.agent.observability.PromptObservations;
import io.mateu.baton.agent.usage.UsageReporter;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.content.Media;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.stereotype.Component;
import org.springframework.util.MimeTypeUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Answers an A2A message as the agent it is addressed to: the same tools, the same model and the
 * same {@link AgentTurn} as the chat panel, with three differences.
 *
 * <ul>
 *   <li>The conversation is the A2A {@code contextId}'s, not a browser session's — a caller that
 *       sends the same context back continues where it left off.</li>
 *   <li>Its peer tools are offered one hop deeper, and not at all past the depth limit or when the
 *       call must not delegate (see {@link PeerToolFactory}).</li>
 *   <li>No MCP server and no RAG source is not a refusal: an agent reached over A2A may well be one
 *       that only reasons — a classifier, a guardrail — and has no tools by design.</li>
 * </ul>
 *
 * <p>Usage is reported for the agent that answered, with the caller's identity from the forwarded
 * token, so a delegated prompt counts against the same person's budgets and shows up under the
 * agent that spent it. Those budgets have already been consulted when this runs: see
 * {@link A2aController}.
 *
 * <p><strong>Guardrails run where the call comes in from outside the agents</strong>, as they do
 * around the chat panel: on a call with nothing on its chain. An agent's call to a peer is inside
 * that perimeter, and a guardrail is what guards it, so running them there as well would not add a
 * check — and past the first hop would fail, the guardrail's own call being over the depth limit. A
 * refusal is {@link A2aServer.Blocked}: an error to the caller, never text it could take for the
 * agent's work. A blocked answer has been paid for, so its usage is reported all the same.
 */
@Component
public class A2aAgentExecutor implements A2aServer.Executor {

    private static final Logger log = LoggerFactory.getLogger(A2aAgentExecutor.class);

    /** The chat panel's navigation markers mean nothing to another agent. */
    private static final Pattern NAVIGATE = Pattern.compile("\\[NAVIGATE:\\{[^]]*}]", Pattern.DOTALL);

    private static final String A2A_NOTE = "You are being called by another agent over A2A, not by a person. "
            + "Answer in text, completely and without navigation markers: your answer is "
            + "all the other agent will see.";

    private final PerRequestMcpClientFactory mcpFactory;
    private final RagToolFactory ragTools;
    private final PeerToolFactory peerTools;
    private final AgentTurn agentTurn;
    private final ConversationStore conversationStore;
    private final UsageReporter usageReporter;
    private final JwtIdentityReader jwtIdentityReader;
    private final PromptObservations prompts;
    private final ObservationRegistry observationRegistry;
    private final GuardrailRunner guardrails;

    public A2aAgentExecutor(PerRequestMcpClientFactory mcpFactory, RagToolFactory ragTools,
                            PeerToolFactory peerTools, AgentTurn agentTurn,
                            ConversationStore conversationStore, UsageReporter usageReporter,
                            JwtIdentityReader jwtIdentityReader, PromptObservations prompts,
                            ObservationRegistry observationRegistry, GuardrailRunner guardrails) {
        this.guardrails = guardrails;
        this.mcpFactory = mcpFactory;
        this.ragTools = ragTools;
        this.peerTools = peerTools;
        this.agentTurn = agentTurn;
        this.conversationStore = conversationStore;
        this.usageReporter = usageReporter;
        this.jwtIdentityReader = jwtIdentityReader;
        this.prompts = prompts;
        this.observationRegistry = observationRegistry;
    }

    private io.mateu.baton.agent.claudecode.ClaudeCodeClient claudeCode;

    /** Set by Spring; null in a test that has no Claude Code agents. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setClaudeCode(io.mateu.baton.agent.claudecode.ClaudeCodeClient claudeCode) {
        this.claudeCode = claudeCode;
    }

    private io.mateu.baton.agent.claudecode.ClaudeCodeTasks claudeCodeTasks;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    /** Saved conversations and state for A2A contexts; without them, the session store of old. */
    private io.mateu.baton.agent.conversation.Conversations conversations;
    private io.mateu.baton.agent.conversation.AgentStates states;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setConversations(io.mateu.baton.agent.conversation.Conversations conversations,
                                 io.mateu.baton.agent.conversation.AgentStates states) {
        this.conversations = conversations;
        this.states = states;
    }

    public void setClaudeCodeTasks(io.mateu.baton.agent.claudecode.ClaudeCodeTasks claudeCodeTasks) {
        this.claudeCodeTasks = claudeCodeTasks;
    }

    @Override
    public String run(AgentConfig config, String text, String contextId, String authorization, A2aHop hop) {
        return run(config, text, List.of(), contextId, authorization, hop);
    }

    /** The images go to the model with this turn's message only: the conversation keeps the text. */
    @Override
    public String run(AgentConfig config, String text, List<A2aServer.Image> images, String contextId,
                      String authorization, A2aHop hop) {
        var media = images.stream().map(i -> Media.builder()
                .mimeType(MimeTypeUtils.parseMimeType(i.mimeType())).data(i.bytes()).build()).toList();
        var sessionId = "a2a:" + config.agentId() + ":" + contextId;
        log.info("A2A message for {} (depth {}, chain {}): {} chars, {} images", config.agentId(), hop.depth(),
                hop.chain(), text.length(), images.size());
        var observation = prompts.start(observationRegistry.getCurrentObservation(), sessionId, text,
                hop.depth());
        try (var scope = observation.openScope()) {
            PromptObservations.tagAgent(observation, config);
            var guarded = hop.chain().isEmpty() && !hop.noDelegation();
            var message = guarded ? checked(GuardrailRunner.Side.INPUT, observation, config, text, authorization, hop)
                    : text;
            if (config.claudeCode() != null) {
                return claudeCode(observation, config, message, sessionId, authorization, guarded, hop);
            }
            try (var mcp = mcpFactory.createTools(config.mcps(), authorization)) {
                var peers = peerTools.toolsFor(config, authorization, hop);
                var tools = new ArrayList<ToolCallback>(List.of(mcp.getCallbacks()));
                tools.addAll(ragTools.toolsFor(config.rags()));
                tools.addAll(peers);
                // A call in a context is a conversation of its caller, with history and state that last.
                // A guardrail's call (no delegation) and a call without a context are not kept.
                io.mateu.baton.agent.conversation.Conversation conversation = null;
                if (conversations != null && contextId != null && !contextId.isBlank() && !hop.noDelegation()) {
                    conversation = conversations.openContext(contextId, jwtIdentityReader.read(authorization),
                            config.agentId(), config.agentName(), message).conversation();
                }
                var stateDefinition = conversation == null || states == null
                        ? io.mateu.baton.commons.state.StateDefinition.empty() : config.stateDefinition();
                if (!stateDefinition.isEmpty()) {
                    tools.add(new io.mateu.baton.agent.conversation.StateTool(states, conversation, stateDefinition,
                            io.mateu.baton.agent.ToolProgressListener.NONE, null));
                }
                PromptObservations.tagTools(observation, tools.size(), mcp.expectedServers(),
                        mcp.connectedServers());

                var system = new StringBuilder(config.systemPrompt() == null ? "" : config.systemPrompt());
                var serverContext = mcp.getServerSystemContext();
                if (serverContext != null && !serverContext.isBlank()) {
                    system.append("\n\nContext of the available tools:\n\n").append(serverContext);
                }
                var peerContext = PeerToolFactory.systemContext(peers);
                if (!peerContext.isBlank()) {
                    system.append("\n\n").append(peerContext);
                }
                system.append("\n\n").append(A2A_NOTE);
                system.append("\n\n").append(io.mateu.baton.agent.Today.line());
                if (!stateDefinition.isEmpty()) {
                    system.append("\n\n").append(io.mateu.baton.agent.conversation.StateTool.prompt(stateDefinition,
                            states.snapshot(conversation, stateDefinition)));
                }

                var history = conversation != null
                        ? conversations.history(conversation, config.historyMessages())
                        : conversationStore.getHistory(sessionId);
                if (conversation != null) {
                    conversations.ask(conversation, message);
                }
                var toolArray = tools.toArray(new ToolCallback[0]);
                var turn = media.isEmpty()
                        ? agentTurn.call(config, system.toString(), history, message, toolArray)
                        : agentTurn.call(config, system.toString(), history, message, media, toolArray);
                var answer = turn.content() == null || turn.content().isBlank()
                        ? "(no answer)" : NAVIGATE.matcher(turn.content()).replaceAll("").trim();
                usageReporter.report(config.agentId(), config.llm().id(), config.llm().model(),
                        turn.inputTokens(), turn.outputTokens(), turn.totalTokens(),
                        jwtIdentityReader.read(authorization), sessionId);
                var content = guarded
                        ? checked(GuardrailRunner.Side.OUTPUT, observation, config, answer, authorization, hop)
                        : answer;
                if (conversation != null) {
                    conversations.answer(conversation, content, turn.inputTokens(), turn.outputTokens(),
                            turn.totalTokens());
                } else {
                    conversationStore.addExchange(sessionId, message, content);
                }
                log.info("A2A answer from {}: {} chars, tokens={}/{}/{}", config.agentId(), content.length(),
                        turn.inputTokens(), turn.outputTokens(), turn.totalTokens());
                prompts.tagResponse(observation, content);
                PromptObservations.outcome(observation, "success");
                return content;
            }
        } catch (A2aServer.Blocked e) {
            throw e; // a decision, already recorded on the observation: not a failure
        } catch (RuntimeException e) {
            observation.error(e);
            throw e;
        } finally {
            observation.stop();
        }
    }

    /**
     * A Claude Code agent, asked over A2A: the turn goes to baton-claude-code with the caller's
     * token (the original person's, which that service checks against the account's owner). Images
     * are not passed on.
     */
    private String claudeCode(Observation observation, AgentConfig config, String message, String sessionId,
                              String authorization, boolean guarded, A2aHop hop) {
        if (claudeCode == null) {
            throw new IllegalStateException("Agent " + config.agentId() + " runs on Claude Code, which this "
                    + "runtime cannot reach");
        }
        var command = claudeCodeTasks == null ? java.util.Optional.<String>empty()
                : claudeCodeTasks.handle(config, authorization, message);
        if (command.isPresent()) {
            conversationStore.addExchange(sessionId, io.mateu.baton.agent.claudecode.ClaudeCodeTasks.redact(message), command.get());
            prompts.tagResponse(observation, command.get());
            PromptObservations.outcome(observation, "task_command");
            return command.get();
        }
        var answer = claudeCode.call(config.claudeCode(), authorization, sessionId, message, config.systemPrompt());
        usageReporter.report(config.agentId(), config.llm().id(), config.llm().model(),
                (int) answer.inputTokens(), (int) answer.outputTokens(), (int) answer.totalTokens(),
                jwtIdentityReader.read(authorization), sessionId);
        var text = answer.text().isBlank() ? "(no answer)" : answer.text();
        var content = guarded
                ? checked(GuardrailRunner.Side.OUTPUT, observation, config, text, authorization, hop)
                : text;
        conversationStore.addExchange(sessionId, message, content);
        log.info("A2A answer from Claude Code agent {}: {} chars, error={}", config.agentId(), content.length(),
                answer.error());
        prompts.tagResponse(observation, content);
        PromptObservations.outcome(observation, answer.error() ? "claude_code_error" : "success");
        return content;
    }

    /** The text the route's guardrails leave on this side, or the refusal if they stop it. */
    private String checked(GuardrailRunner.Side side, Observation observation, AgentConfig config, String text,
                           String authorization, A2aHop hop) {
        var outcome = guardrails.check(side, config, text, authorization, hop);
        if (!outcome.blocked()) {
            return outcome.text();
        }
        var refusal = GuardrailRunner.refusal(side, outcome);
        prompts.tagResponse(observation, refusal);
        PromptObservations.outcome(observation,
                side == GuardrailRunner.Side.INPUT ? "blocked_input" : "blocked_output");
        throw new A2aServer.Blocked(refusal);
    }
}
