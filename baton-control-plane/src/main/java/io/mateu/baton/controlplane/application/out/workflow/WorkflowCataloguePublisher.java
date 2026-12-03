package io.mateu.baton.controlplane.application.out.workflow;

import io.mateu.baton.controlplane.application.out.gitops.DesiredCatalogue;

/** Called only after a complete successful GitOps reconciliation. */
public interface WorkflowCataloguePublisher {
    void publish(DesiredCatalogue desired);
}
