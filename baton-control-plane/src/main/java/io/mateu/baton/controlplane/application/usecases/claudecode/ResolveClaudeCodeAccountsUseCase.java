package io.mateu.baton.controlplane.application.usecases.claudecode;

import io.mateu.baton.controlplane.application.out.crypto.SecretCipher;
import io.mateu.baton.controlplane.application.out.repository.ClaudeCodeAccountRepository;
import io.mateu.baton.controlplane.domain.aggregates.claudecode.ClaudeCodeAccount;
import io.mateu.baton.controlplane.domain.aggregates.claudecode.vo.ClaudeCodeAccountId;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;

/**
 * Turns catalogued Claude Code accounts into what {@code baton-claude-code} needs to run one: the
 * settings, and the secrets in the clear. Served only under {@code /internal/**}, to a caller with
 * the service token, like the APIs' credentials.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class ResolveClaudeCodeAccountsUseCase {

    final ClaudeCodeAccountRepository repository;
    final SecretCipher cipher;

    /**
     * @param token       the OAuth token, passed to the CLI as {@code CLAUDE_CODE_OAUTH_TOKEN}
     * @param githubToken null when none is set
     */
    public record ResolvedClaudeCodeAccount(String id, String name, String owner,
                                            List<String> repositories, String model,
                                            String permissionMode, List<String> allowedTools,
                                            List<String> disallowedTools, Integer maxTurns,
                                            int timeoutMinutes, String appendSystemPrompt,
                                            boolean allowServiceCallers, String token,
                                            String githubToken, int taskTimeoutMinutes,
                                            String notifyEmail, String notifyUrl, boolean remoteControl,
                                            List<String> pluginMarketplaces, List<String> plugins,
                                            List<String> skills, String effort, int maxConcurrentTasks,
                                            List<String> notifyEvents,
                                            io.mateu.baton.controlplane.domain.aggregates.claudecode.vo.GitHubAutopilot github) {
        @Override
        public String toString() {
            return "ResolvedClaudeCodeAccount[" + id + ", owner=" + owner + "]";
        }
    }

    public static class ClaudeCodeAccountNotUsableException extends RuntimeException {
        public ClaudeCodeAccountNotUsableException(String message) { super(message); }
    }

    /** Every usable account. One whose secret cannot be decrypted is dropped and logged. */
    @Transactional(readOnly = true)
    public List<ResolvedClaudeCodeAccount> handle() {
        var resolved = new ArrayList<ResolvedClaudeCodeAccount>();
        for (var account : repository.findAll()) {
            if (!account.isUsable()) {
                continue;
            }
            try {
                resolved.add(resolve(account));
            } catch (RuntimeException e) {
                log.error("Claude Code account {} could not be resolved and will not run: {}",
                        account.getId(), e.getMessage());
            }
        }
        return List.copyOf(resolved);
    }

    /** One account, refused with a sentence when it cannot run. */
    @Transactional(readOnly = true)
    public ResolvedClaudeCodeAccount handle(String id) {
        var account = repository.findById(new ClaudeCodeAccountId(id))
                .orElseThrow(() -> new ClaudeCodeAccountNotUsableException(
                        "No Claude Code account with id '" + id + "'"));
        if (!account.getEnabled().value()) {
            throw new ClaudeCodeAccountNotUsableException("Claude Code account '" + id + "' is disabled");
        }
        if (!account.getToken().isSet()) {
            throw new ClaudeCodeAccountNotUsableException("Claude Code account '" + id
                    + "' has no token yet: its owner runs `claude setup-token` and pastes the result");
        }
        return resolve(account);
    }

    private ResolvedClaudeCodeAccount resolve(ClaudeCodeAccount account) {
        var s = account.getSettings();
        return new ResolvedClaudeCodeAccount(
                account.getId().value(),
                account.getName().value(),
                account.getOwner(),
                s.repositories(),
                s.model(),
                s.permissionMode().cli(),
                s.allowedTools(),
                s.disallowedTools(),
                s.maxTurns(),
                s.timeoutMinutes(),
                s.appendSystemPrompt(),
                s.allowServiceCallers(),
                cipher.decrypt(account.getToken().cipherText()),
                account.getGithubToken().isSet()
                        ? cipher.decrypt(account.getGithubToken().cipherText()) : null,
                s.taskTimeoutMinutes(),
                s.notifyEmail(),
                s.notifyUrl(),
                s.remoteControl(),
                s.pluginMarketplaces(),
                s.plugins(),
                s.skills(),
                s.effort(),
                s.maxConcurrentTasks(),
                s.notifyEvents(),
                s.github());
    }
}
