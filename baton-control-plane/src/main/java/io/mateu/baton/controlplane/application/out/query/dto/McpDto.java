package io.mateu.baton.controlplane.application.out.query.dto;

import io.mateu.baton.controlplane.domain.aggregates.mcp.vo.McpTransport;

import java.time.LocalDateTime;

public record McpDto(
        String id,
        String name,
        String url,
        McpTransport transport,
        long timeoutSeconds,
        String description,
        boolean enabled,
        LocalDateTime created,
        String callerToken,
        String tokenAudience) {
}
