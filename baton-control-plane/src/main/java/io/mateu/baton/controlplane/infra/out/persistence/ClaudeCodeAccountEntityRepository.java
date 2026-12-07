package io.mateu.baton.controlplane.infra.out.persistence;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ClaudeCodeAccountEntityRepository extends JpaRepository<ClaudeCodeAccountEntity, String> {

    Page<ClaudeCodeAccountEntity> findByNameContainingIgnoreCase(String name, Pageable pageable);

    long countByEnabledTrue();
}
