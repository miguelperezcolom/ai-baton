package io.mateu.baton.controlplane.application.usecases.claudecode;

import io.mateu.baton.controlplane.application.out.repository.ClaudeCodeAccountRepository;
import io.mateu.baton.controlplane.domain.aggregates.claudecode.vo.ClaudeCodeAccountId;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class DeleteClaudeCodeAccountUseCase {

    final ClaudeCodeAccountRepository repository;

    @Transactional
    public void handle(DeleteClaudeCodeAccountCommand command) {
        repository.deleteAllById(command.ids().stream().map(ClaudeCodeAccountId::new).toList());
    }
}
