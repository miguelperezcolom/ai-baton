package io.mateu.baton.controlplane.application.usecases.claudecode;

import io.mateu.baton.controlplane.InMemoryRepositories;
import io.mateu.baton.controlplane.domain.aggregates.claudecode.vo.ClaudeCodePermissionMode;
import io.mateu.baton.controlplane.domain.aggregates.claudecode.vo.ClaudeCodeSettings;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ResolveClaudeCodeAccountsUseCaseTest {

    final InMemoryRepositories.ClaudeCodeAccounts repository = new InMemoryRepositories.ClaudeCodeAccounts();
    final CreateClaudeCodeAccountUseCase create = new CreateClaudeCodeAccountUseCase(repository);
    final ReplaceClaudeCodeSecretUseCase replace = new ReplaceClaudeCodeSecretUseCase(repository, InMemoryRepositories.CIPHER);
    final ResolveClaudeCodeAccountsUseCase resolve = new ResolveClaudeCodeAccountsUseCase(repository, InMemoryRepositories.CIPHER);

    private void account(String id, String token) {
        create.handle(new CreateClaudeCodeAccountCommand(id, id, "ana", null,
                new ClaudeCodeSettings(List.of("https://github.com/ana/repo.git"), "opus",
                        ClaudeCodePermissionMode.PLAN, List.of("Read"), List.of("Bash(rm:*)"), 20, 15,
                        "Be brief.", false)));
        if (token != null) {
            replace.handle(new ReplaceClaudeCodeSecretCommand(id, ReplaceClaudeCodeSecretCommand.Which.TOKEN, token));
        }
    }

    @Test
    void resolves_the_settings_and_the_tokens_in_the_clear() {
        account("mine", "sk-ant-oat-1");
        replace.handle(new ReplaceClaudeCodeSecretCommand("mine",
                ReplaceClaudeCodeSecretCommand.Which.GITHUB_TOKEN, "ghp_x"));

        var resolved = resolve.handle("mine");

        assertThat(resolved.owner()).isEqualTo("ana");
        assertThat(resolved.token()).isEqualTo("sk-ant-oat-1");
        assertThat(resolved.githubToken()).isEqualTo("ghp_x");
        assertThat(resolved.permissionMode()).isEqualTo("plan");
        assertThat(resolved.model()).isEqualTo("opus");
        assertThat(resolved.maxTurns()).isEqualTo(20);
        assertThat(resolved.timeoutMinutes()).isEqualTo(15);
        assertThat(resolved.repositories()).containsExactly("https://github.com/ana/repo.git");
        assertThat(resolved.toString()).doesNotContain("sk-ant");
        // Stored encrypted.
        assertThat(repository.findAll().getFirst().getToken().cipherText()).isEqualTo("enc:sk-ant-oat-1");
    }

    @Test
    void an_account_without_a_token_is_not_listed_and_is_refused_with_how_to_get_one() {
        account("pending", null);
        assertThat(resolve.handle()).isEmpty();
        assertThatThrownBy(() -> resolve.handle("pending"))
                .isInstanceOf(ResolveClaudeCodeAccountsUseCase.ClaudeCodeAccountNotUsableException.class)
                .hasMessageContaining("claude setup-token");
    }

    @Test
    void an_empty_secret_clears_it() {
        account("mine", "t");
        replace.handle(new ReplaceClaudeCodeSecretCommand("mine", ReplaceClaudeCodeSecretCommand.Which.TOKEN, " "));
        assertThat(resolve.handle()).isEmpty();
    }
}
