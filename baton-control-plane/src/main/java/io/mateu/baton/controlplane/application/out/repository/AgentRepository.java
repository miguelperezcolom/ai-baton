package io.mateu.baton.controlplane.application.out.repository;

import io.mateu.baton.controlplane.domain.aggregates.agent.Agent;
import io.mateu.baton.controlplane.domain.aggregates.agent.vo.AgentId;

public interface AgentRepository extends Repository<Agent, AgentId> {
}
