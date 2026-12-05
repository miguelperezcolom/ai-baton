package io.mateu.baton.controlplane.application.usecases.claudecode;

import io.mateu.baton.controlplane.application.out.crypto.SecretCipher;
import io.mateu.baton.controlplane.application.out.repository.ClaudeCodeAccountRepository;
import io.mateu.baton.controlplane.domain.aggregates.claudecode.vo.ClaudeCodeAccountId;
import io.mateu.baton.controlplane.domain.aggregates.claudecode.vo.ClaudeCodeSecret;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The only way an account's secrets change. Separate from the update for the reason the LLM's and
 * the API's are: saving the form must not be able to touch them.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class ReplaceClaudeCodeSecretUseCase {

    final ClaudeCodeAccountRepository repository;
    final SecretCipher cipher;

    @Transactional
    public void handle(ReplaceClaudeCodeSecretCommand command) {
        var account = repository.findById(new ClaudeCodeAccountId(command.id()))
                .orElseThrow(() -> new IllegalArgumentException(
                        "No Claude Code account with id '" + command.id() + "'"));
        var secret = command.secret();
        var value = secret == null || secret.isBlank()
                ? ClaudeCodeSecret.none()
                : new ClaudeCodeSecret(cipher.encrypt(secret.trim()));
        switch (command.which()) {
            case TOKEN -> account.replaceToken(value);
            case GITHUB_TOKEN -> account.replaceGithubToken(value);
        }
        repository.save(account);
        // That it happened, and nothing else about it.
        log.info("{} replaced for Claude Code account {}", command.which(), command.id());
    }
}
