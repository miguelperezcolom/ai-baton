package io.mateu.baton.agent.workflow.infra;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import io.mateu.baton.agent.config.AgentConfig;
import io.mateu.baton.agent.workflow.application.WorkflowPorts.TokenUnavailable;
import io.mateu.baton.agent.workflow.domain.WorkflowExecution.Request;
import io.mateu.baton.commons.security.TokenExchanger;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A workflow's tool call on behalf of the person who started the process (EventConductor's initiator). */
class OnBehalfOfInitiatorTest {

    static Request request(String invocation) {
        return new Request(invocation, invocation, null, "te-1", "p-1", "clasificar", "agent", "", Map.of(),
                null, null, null, "out", System.currentTimeMillis() + 60_000, null, List.of(), 60_000);
    }

    static String assertion(Instant exp) throws Exception {
        var jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), new JWTClaimsSet.Builder()
                .issuer("http://engine").subject("te-1").expirationTime(Date.from(exp)).build());
        jwt.sign(new MACSigner("0123456789abcdef0123456789abcdef"));
        return jwt.serialize();
    }

    /** Records what it would send the IdP instead of sending it. */
    static final class RecordingExchanger extends TokenExchanger {
        final List<String> calls = new ArrayList<>();

        @Override
        public String exchange(Client client, String authorization, String subjectTokenType, String audience, String scope) {
            calls.add(subjectTokenType + " " + audience + " " + authorization);
            return "Bearer user-token-for-" + audience;
        }
    }

    final TaskAssertions assertions = new TaskAssertions();
    final RecordingExchanger exchanger = new RecordingExchanger();
    final AssertionTokenExchange tokens = new AssertionTokenExchange(assertions, exchanger,
            new TokenExchanger.Client("http://idp/token", "baton-workflow", "secret"));
    final WorkflowMcpAuthorization authorization = new WorkflowMcpAuthorization(() -> "Bearer worker", tokens);

    static AgentConfig.Mcp mcp(String callerToken, String audience) {
        return new AgentConfig.Mcp("mcp-reservas", "reservas", "http://api-mcp:8113/api-reservas/mcp",
                "STREAMABLE_HTTP", 60, callerToken, audience);
    }

    @Test
    void exchangeCallsTheToolAsTheInitiatorWithTheTasksAssertion() throws Exception {
        var signed = assertion(Instant.now().plusSeconds(300));
        assertions.remember("inv-1", signed);

        var header = authorization.forServer(mcp("EXCHANGE", "api-mcp"), request("inv-1"));

        assertEquals("Bearer user-token-for-api-mcp", header);
        assertEquals(List.of(TokenExchanger.JWT + " api-mcp " + signed), exchanger.calls);
    }

    @Test
    void withoutAnAssertionTheStepFailsRatherThanCallAsTheWorker() {
        var e = assertThrows(TokenUnavailable.class, () -> authorization.forServer(mcp("EXCHANGE", "api-mcp"), request("inv-2")));
        assertTrue(e.getMessage().contains("no engine assertion"));
        assertTrue(exchanger.calls.isEmpty());
    }

    @Test
    void anExpiredAssertionIsNoAssertion() throws Exception {
        assertions.remember("inv-3", assertion(Instant.now().minusSeconds(5)));

        assertThrows(TokenUnavailable.class, () -> authorization.forServer(mcp("EXCHANGE", "api-mcp"), request("inv-3")));
    }

    @Test
    void exchangeNeedsAnAudienceAndAConfiguredExchange() throws Exception {
        assertions.remember("inv-4", assertion(Instant.now().plusSeconds(300)));
        var noAudience = assertThrows(TokenUnavailable.class, () -> authorization.forServer(mcp("EXCHANGE", null), request("inv-4")));
        assertTrue(noAudience.getMessage().contains("audience"));
        var noExchange = assertThrows(TokenUnavailable.class, () -> new WorkflowMcpAuthorization(() -> "Bearer worker", null)
                .forServer(mcp("EXCHANGE", "api-mcp"), request("inv-4")));
        assertTrue(noExchange.getMessage().contains("token exchange"));
    }

    @Test
    void unsetOrForwardIsTheWorkerAndNoneIsNoToken() {
        assertEquals("Bearer worker", authorization.forServer(mcp(null, null), request("inv-5")));
        assertEquals("Bearer worker", authorization.forServer(mcp("FORWARD", null), request("inv-5")));
        assertNull(authorization.forServer(mcp("NONE", null), request("inv-5")));
    }
}
