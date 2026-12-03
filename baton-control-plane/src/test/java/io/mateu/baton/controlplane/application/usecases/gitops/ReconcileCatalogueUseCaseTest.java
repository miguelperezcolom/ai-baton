package io.mateu.baton.controlplane.application.usecases.gitops;

import io.mateu.baton.controlplane.application.out.gitops.CatalogueSource;
import io.mateu.baton.controlplane.application.out.gitops.DesiredCatalogue;
import io.mateu.baton.controlplane.application.out.gitops.manifest.LlmManifest;
import io.mateu.baton.controlplane.application.out.workflow.WorkflowCataloguePublisher;
import io.mateu.baton.controlplane.application.usecases.llm.create.CreateLlmUseCase;
import io.mateu.baton.controlplane.application.usecases.llm.update.UpdateLlmUseCase;
import io.mateu.baton.controlplane.domain.aggregates.llm.vo.LlmProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ReconcileCatalogueUseCaseTest {

    @Mock CatalogueSource source;
    @Mock WorkflowCataloguePublisher publisher;
    @Mock CreateLlmUseCase createLlm;
    @Mock UpdateLlmUseCase updateLlm;
    @Mock io.mateu.baton.controlplane.application.out.gitops.GitopsManagedRegistry registry;
    @Mock io.mateu.baton.controlplane.application.out.query.LlmQueryService llmQuery;

    @InjectMocks ReconcileCatalogueUseCase reconcile;

    private static DesiredCatalogue catalogue(String model) {
        return new DesiredCatalogue(
                List.of(new LlmManifest("chat", "Chat", LlmProvider.OPENAI_COMPATIBLE, model,
                        "http://ollama:11434", 0.0, 512, null, true)),
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of());
    }

    @Test
    void an_unchanged_repository_is_not_written_again() {
        when(source.fetch()).thenReturn(catalogue("qwen2.5:3b"), catalogue("qwen2.5:3b"));

        reconcile.reconcile("startup");
        reconcile.reconcile("poll");

        verify(createLlm, times(1)).handle(any());
        verify(updateLlm, never()).handle(any());
        verify(publisher, times(1)).publish(any());
    }

    @Test
    void a_changed_repository_is_applied() {
        when(source.fetch()).thenReturn(catalogue("qwen2.5:3b"), catalogue("qwen2.5:7b"));
        when(llmQuery.getById("chat")).thenReturn(java.util.Optional.empty(),
                java.util.Optional.of(org.mockito.Mockito.mock(
                        io.mateu.baton.controlplane.application.out.query.dto.LlmDto.class)));
        when(registry.isManaged("llm", "chat")).thenReturn(true);

        reconcile.reconcile("startup");
        reconcile.reconcile("poll");

        verify(createLlm, times(1)).handle(any());
        verify(updateLlm, times(1)).handle(any());
        verify(publisher, times(2)).publish(any());
    }
}
