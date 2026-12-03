package io.mateu.baton.controlplane.infra.out.gitops;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface GitopsManagedEntityRepository extends JpaRepository<GitopsManagedEntity, String> {

    List<GitopsManagedEntity> findByKind(String kind);
}
