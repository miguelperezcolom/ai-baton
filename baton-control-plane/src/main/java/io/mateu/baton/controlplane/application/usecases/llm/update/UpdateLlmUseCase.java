package io.mateu.baton.controlplane.application.usecases.llm.update;

import io.mateu.baton.controlplane.application.out.repository.LlmRepository;
import io.mateu.baton.controlplane.domain.aggregates.llm.vo.LlmId;
import io.mateu.baton.controlplane.domain.aggregates.llm.vo.ModelName;
import io.mateu.baton.controlplane.domain.aggregates.llm.vo.SamplingOptions;
import io.mateu.baton.controlplane.domain.aggregates.shared.vo.Enabled;
import io.mateu.baton.controlplane.domain.aggregates.shared.vo.Name;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class UpdateLlmUseCase {

    final LlmRepository repository;

    @Transactional
    public void handle(UpdateLlmCommand command) {
        var llm = repository.findById(new LlmId(command.id()))
                .orElseThrow(() -> new IllegalArgumentException("No LLM with id '" + command.id() + "'"));
        llm.update(new Name(command.name()), command.provider(), new ModelName(command.model()),
                command.baseUrl() == null || command.baseUrl().isBlank() ? null : command.baseUrl(),
                new SamplingOptions(command.temperature(), command.maxTokens()),
                new Enabled(command.enabled()), command.workloadIdentity());
        repository.save(llm);
    }
}
