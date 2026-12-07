package io.mateu.baton.controlplane.application.usecases.claudecode;

import io.mateu.baton.controlplane.application.out.repository.ClaudeCodeAccountRepository;
import io.mateu.baton.controlplane.domain.aggregates.claudecode.ClaudeCodeAccount;
import io.mateu.baton.controlplane.domain.aggregates.claudecode.vo.ClaudeCodeAccountId;
import io.mateu.baton.controlplane.domain.aggregates.shared.vo.Name;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class CreateClaudeCodeAccountUseCase {

    final ClaudeCodeAccountRepository repository;

    @Transactional
    public String handle(CreateClaudeCodeAccountCommand command) {
        var id = new ClaudeCodeAccountId(command.id());
        if (repository.existsById(id)) {
            throw new IllegalArgumentException(
                    "A Claude Code account with id '" + command.id() + "' already exists");
        }
        repository.save(ClaudeCodeAccount.of(id, new Name(command.name()), command.owner(),
                command.description(), command.settings()));
        return id.value();
    }
}
