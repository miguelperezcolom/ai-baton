package io.mateu.baton.controlplane.application.out.repository;

import io.mateu.baton.controlplane.domain.aggregates.mcp.Mcp;
import io.mateu.baton.controlplane.domain.aggregates.mcp.vo.McpId;

public interface McpRepository extends Repository<Mcp, McpId> {
}
