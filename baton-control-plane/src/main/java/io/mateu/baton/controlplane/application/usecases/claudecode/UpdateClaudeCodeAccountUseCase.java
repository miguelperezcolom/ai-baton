package io.mateu.baton.controlplane.application.usecases.claudecode;

import io.mateu.baton.controlplane.application.out.repository.ClaudeCodeAccountRepository;
import io.mateu.baton.controlplane.domain.aggregates.claudecode.vo.ClaudeCodeAccountId;
import io.mateu.baton.controlplane.domain.aggregates.shared.vo.Enabled;
import io.mateu.baton.controlplane.domain.aggregates.shared.vo.Name;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class UpdateClaudeCodeAccountUseCase {

    final ClaudeCodeAccountRepository repository;

    @Transactional
    public void handle(UpdateClaudeCodeAccountCommand command) {
        var account = repository.findById(new ClaudeCodeAccountId(command.id()))
                .orElseThrow(() -> new IllegalArgumentException(
                        "No Claude Code account with id '" + command.id() + "'"));
        account.update(new Name(command.name()), command.owner(), command.description(),
                command.settings(), new Enabled(command.enabled()));
        repository.save(account);
    }
}
