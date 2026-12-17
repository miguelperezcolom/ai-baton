package io.mateu.baton.agent.workflow.infra;

import io.mateu.baton.agent.workflow.application.WorkflowPorts.InitiatorTokens;
import io.mateu.baton.agent.workflow.application.WorkflowPorts.TokenUnavailable;
import io.mateu.baton.agent.workflow.domain.WorkflowExecution.Request;
import io.mateu.baton.commons.security.TokenExchanger;

/**
 * A token for the process's initiator by OAuth 2.0 Token Exchange (RFC 8693) at the identity provider:
 * the task's engine-signed assertion is the subject token (type {@code jwt}), the worker authenticates
 * as its own client, and the new token is for one audience only. The identity provider must trust the
 * engine as an issuer of subject tokens (in Keycloak: a JWKS identity provider on the engine's
 * {@code /workflow/.well-known/jwks.json}, and token-exchange permission for the worker's client).
 *
 * <p>The engine-mediated variant ({@code POST /workflow/api/worker/token-exchange}, for setups where only
 * the engine is a client of the IdP) is another {@link InitiatorTokens}, to come with that endpoint.
 */
public final class AssertionTokenExchange implements InitiatorTokens {

    private final TaskAssertions assertions;
    private final TokenExchanger exchanger;
    private final TokenExchanger.Client client;

    public AssertionTokenExchange(TaskAssertions assertions, TokenExchanger exchanger, TokenExchanger.Client client) {
        this.assertions = assertions;
        this.exchanger = exchanger;
        this.client = client;
    }

    @Override
    public String authorizationFor(Request request, String audience) {
        if (audience == null || audience.isBlank()) {
            throw new TokenUnavailable("A tool on behalf of the process's initiator needs an audience (tokenAudience)");
        }
        var assertion = assertions.find(request.rootInvocationId())
                .or(() -> assertions.find(request.invocationId()))
                .orElseThrow(() -> new TokenUnavailable("The task carries no engine assertion (task assertions off in "
                        + "EventConductor, or this worker restarted since it arrived): no token for the initiator of process "
                        + request.processId()));
        try {
            return exchanger.exchange(client, assertion, TokenExchanger.JWT, audience, null);
        } catch (TokenExchanger.ExchangeException e) {
            throw new TokenUnavailable("No token for the initiator of process " + request.processId() + " for '"
                    + audience + "': " + e.getMessage());
        }
    }
}
