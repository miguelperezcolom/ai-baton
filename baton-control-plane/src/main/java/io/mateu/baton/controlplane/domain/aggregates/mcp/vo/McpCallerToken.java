package io.mateu.baton.controlplane.domain.aggregates.mcp.vo;

/**
 * What an MCP server receives of the token of the person (or agent) the agent is acting for.
 *
 * @param mode     FORWARD: the token as it came, so the server can check who is calling — and could
 *                 use it anywhere else that accepts it; EXCHANGE: a token exchanged at the identity
 *                 provider (RFC 8693) for {@code audience} only, still the same person; NONE: no token
 * @param audience EXCHANGE: who the exchanged token is for (in Keycloak, the server's client id)
 */
public record McpCallerToken(Mode mode, String audience) {

    public enum Mode { FORWARD, EXCHANGE, NONE }

    public McpCallerToken {
        mode = mode == null ? Mode.FORWARD : mode;
        audience = audience == null || audience.isBlank() ? null : audience.trim();
        if (mode == Mode.EXCHANGE && audience == null) {
            throw new IllegalArgumentException("Exchanging the caller's token needs an audience: who the new token is for");
        }
        if (mode != Mode.EXCHANGE) {
            audience = null;
        }
    }

    public static McpCallerToken forward() {
        return new McpCallerToken(Mode.FORWARD, null);
    }

    public static McpCallerToken of(String mode, String audience) {
        return new McpCallerToken(mode == null || mode.isBlank() ? Mode.FORWARD : Mode.valueOf(mode.trim().toUpperCase()),
                audience);
    }
}
