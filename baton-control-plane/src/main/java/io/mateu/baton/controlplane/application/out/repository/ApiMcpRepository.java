package io.mateu.baton.controlplane.application.out.repository;

import io.mateu.baton.controlplane.domain.aggregates.apimcp.ApiMcp;
import io.mateu.baton.controlplane.domain.aggregates.apimcp.vo.ApiMcpId;

public interface ApiMcpRepository extends Repository<ApiMcp, ApiMcpId> {
}
