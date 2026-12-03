package io.mateu.baton.controlplane.application.out.repository;

import io.mateu.baton.controlplane.domain.aggregates.llm.Llm;
import io.mateu.baton.controlplane.domain.aggregates.llm.vo.LlmId;

public interface LlmRepository extends Repository<Llm, LlmId> {
}
