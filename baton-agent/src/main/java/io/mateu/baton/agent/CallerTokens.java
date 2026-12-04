package io.mateu.baton.agent;

import io.mateu.baton.agent.config.AgentConfig;
import io.mateu.baton.commons.security.TokenExchanger;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * What an MCP server receives of the caller's token, as the catalogue sets it per server:
 * the token as it came (FORWARD, the default), one exchanged for that server only (EXCHANGE, RFC
 * 8693), or nothing (NONE).
 *
 * <p>Exchanging is done as the confidential client {@code baton.token-exchange.*}. Without it, a
 * server set to EXCHANGE is not given a token at all: better no tools than the wrong token.
 */
@Component
public class CallerTokens {

    private final TokenExchanger exchanger;
    private final TokenExchanger.Client client;

    @org.springframework.beans.factory.annotation.Autowired
    public CallerTokens(@Value("${baton.token-exchange.token-url:}") String tokenUrl,
                        @Value("${baton.token-exchange.client-id:}") String clientId,
                        @Value("${baton.token-exchange.client-secret:}") String clientSecret) {
        this(new TokenExchanger(), tokenUrl == null || tokenUrl.isBlank() || clientId == null || clientId.isBlank()
                ? null : new TokenExchanger.Client(tokenUrl, clientId, clientSecret));
    }

    public CallerTokens(TokenExchanger exchanger, TokenExchanger.Client client) {
        this.exchanger = exchanger;
        this.client = client;
    }

    /** Forwarding only, as before token exchange existed. */
    public static CallerTokens forwardOnly() {
        return new CallerTokens(new TokenExchanger(), null);
    }

    /**
     * The {@code Authorization} header value to send {@code server}, or null for none.
     *
     * @throws TokenExchanger.ExchangeException when the server needs an exchanged token and none can
     *         be had; the server is then left out of the prompt
     */
    public String forServer(AgentConfig.Mcp server, String authorization) {
        var mode = server.callerToken() == null ? "FORWARD" : server.callerToken();
        return switch (mode) {
            case "NONE" -> null;
            case "EXCHANGE" -> {
                if (client == null) {
                    throw new TokenExchanger.ExchangeException("MCP server " + server.id() + " takes an exchanged "
                            + "token and no exchange client is configured (BATON_TOKEN_EXCHANGE_*)");
                }
                if (authorization == null || authorization.isBlank()) {
                    yield null;
                }
                yield exchanger.exchange(client, authorization, server.tokenAudience(), null);
            }
            default -> authorization == null || authorization.isBlank() ? null : authorization;
        };
    }
}
