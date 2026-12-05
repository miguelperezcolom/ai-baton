package io.mateu.baton.controlplane.infra.out.persistence;

import org.springframework.data.jpa.repository.JpaRepository;

public interface FlowRunEntityRepository extends JpaRepository<FlowRunEntity, String> {
}
