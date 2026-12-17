package io.mateu.baton.agent.workflow.infra;

import io.mateu.baton.agent.config.AgentConfig;
import io.mateu.baton.agent.workflow.application.WorkflowPorts.InitiatorTokens;
import io.mateu.baton.agent.workflow.application.WorkflowPorts.TokenUnavailable;
import io.mateu.baton.agent.workflow.domain.WorkflowExecution.Request;

import java.util.function.Supplier;

/**
 * Who a durable workflow calls an MCP server as, from the server's {@code callerToken} in the catalogue.
 * There is no caller's token to forward in a workflow, so:
 * <ul>
 *   <li>{@code EXCHANGE}: on behalf of the process's initiator, a token for {@code tokenAudience}
 *       ({@link InitiatorTokens}). The server sees the person and their roles. No fallback: without
 *       such a token the step fails.</li>
 *   <li>{@code NONE}: no token.</li>
 *   <li>unset or {@code FORWARD}: the worker's own service identity, as before.</li>
 * </ul>
 */
public final class WorkflowMcpAuthorization {

    private final Supplier<String> worker;
    private final InitiatorTokens initiator;

    public WorkflowMcpAuthorization(Supplier<String> worker, InitiatorTokens initiator) {
        this.worker = worker;
        this.initiator = initiator;
    }

    /** The {@code Authorization} header value for one request to {@code mcp}, or null for none. */
    public String forServer(AgentConfig.Mcp mcp, Request request) {
        var mode = mcp.callerToken() == null ? "FORWARD" : mcp.callerToken().toUpperCase(java.util.Locale.ROOT);
        return switch (mode) {
            case "NONE" -> null;
            case "EXCHANGE" -> {
                if (initiator == null) {
                    throw new TokenUnavailable("MCP server " + mcp.id() + " is called on behalf of the process's "
                            + "initiator and this worker has no token exchange configured (baton.workflow.token-exchange.*)");
                }
                yield initiator.authorizationFor(request, mcp.tokenAudience());
            }
            default -> worker.get();
        };
    }
}
