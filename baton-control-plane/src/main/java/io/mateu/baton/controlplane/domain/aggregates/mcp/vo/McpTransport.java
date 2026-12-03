package io.mateu.baton.controlplane.domain.aggregates.mcp.vo;

/**
 * How a client reaches this server.
 *
 * <p>STREAMABLE_HTTP is the current MCP transport, usually at {@code /mcp}; SSE is the older one,
 * usually at {@code /sse}. A URL with no path gets that default endpoint; a URL with a path is used
 * as it is.
 */
public enum McpTransport {
    SSE,
    STREAMABLE_HTTP
}
