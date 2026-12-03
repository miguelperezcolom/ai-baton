package io.mateu.baton.controlplane.application.out.repository;

import io.mateu.baton.controlplane.domain.aggregates.rag.Rag;
import io.mateu.baton.controlplane.domain.aggregates.rag.vo.RagId;

public interface RagRepository extends Repository<Rag, RagId> {
}
