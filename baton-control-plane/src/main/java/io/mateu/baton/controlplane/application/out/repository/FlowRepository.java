package io.mateu.baton.controlplane.application.out.repository;

import io.mateu.baton.controlplane.domain.aggregates.flow.Flow;
import io.mateu.baton.controlplane.domain.aggregates.flow.vo.FlowId;

public interface FlowRepository extends Repository<Flow, FlowId> {
}
