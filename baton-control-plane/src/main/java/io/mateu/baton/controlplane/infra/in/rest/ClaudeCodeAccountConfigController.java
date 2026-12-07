package io.mateu.baton.controlplane.infra.in.rest;

import io.mateu.baton.controlplane.application.usecases.claudecode.ResolveClaudeCodeAccountsUseCase;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * The Claude Code accounts, resolved for {@code baton-claude-code}: with each owner's OAuth token in
 * the clear. Under {@code /internal/**}, so only a caller with the service token gets an answer,
 * and never routed through the ingress (the compose proxy answers 404).
 */
@RestController
@RequestMapping("/internal/claude-code-accounts")
@RequiredArgsConstructor
@Slf4j
public class ClaudeCodeAccountConfigController {

    final ResolveClaudeCodeAccountsUseCase resolveAccounts;

    @GetMapping
    public List<ResolveClaudeCodeAccountsUseCase.ResolvedClaudeCodeAccount> all() {
        return resolveAccounts.handle();
    }

    @GetMapping("/{id}")
    public ResponseEntity<?> one(@PathVariable("id") String id) {
        try {
            return ResponseEntity.ok(resolveAccounts.handle(id));
        } catch (ResolveClaudeCodeAccountsUseCase.ClaudeCodeAccountNotUsableException e) {
            log.warn("Claude Code account config refused for {}: {}", id, e.getMessage());
            return ResponseEntity.status(HttpStatus.CONFLICT).body(new Problem(id, e.getMessage()));
        }
    }

    public record Problem(String id, String reason) {
    }
}
