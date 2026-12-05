package io.mateu.baton.controlplane.application.out.gitops.manifest;

import io.mateu.baton.controlplane.domain.aggregates.mcp.vo.McpTransport;

/** One MCP server entry as the repo declares it. */
public record McpManifest(String id, String name, String url, McpTransport transport,
                          Long timeoutSeconds, String description, Boolean enabled,
                          String callerToken, String tokenAudience) {

    public McpManifest(String id, String name, String url, McpTransport transport,
                       Long timeoutSeconds, String description, Boolean enabled) {
        this(id, name, url, transport, timeoutSeconds, description, enabled, null, null);
    }
}
