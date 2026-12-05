package io.mateu.baton.controlplane.domain.aggregates.claudecode;

import io.mateu.baton.controlplane.domain.aggregates.claudecode.vo.ClaudeCodeAccountId;
import io.mateu.baton.controlplane.domain.aggregates.claudecode.vo.ClaudeCodePermissionMode;
import io.mateu.baton.controlplane.domain.aggregates.claudecode.vo.ClaudeCodeSecret;
import io.mateu.baton.controlplane.domain.aggregates.claudecode.vo.ClaudeCodeSettings;
import io.mateu.baton.controlplane.domain.aggregates.shared.vo.Enabled;
import io.mateu.baton.controlplane.domain.aggregates.shared.vo.Name;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ClaudeCodeAccountTest {

    private static ClaudeCodeAccount account(String owner, boolean allowServiceCallers) {
        var settings = new ClaudeCodeSettings(List.of(), null, null, null, null, null, 0, null,
                allowServiceCallers);
        return ClaudeCodeAccount.of(new ClaudeCodeAccountId("mine"), new Name("Mine"), owner, null, settings);
    }

    @Test
    void needs_an_owner() {
        assertThatThrownBy(() -> account(" ", false)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("owner");
    }

    @Test
    void is_usable_only_enabled_and_with_a_token() {
        var account = account("ana", false);
        assertThat(account.isUsable()).isFalse();
        account.replaceToken(new ClaudeCodeSecret("enc:t"));
        assertThat(account.isUsable()).isTrue();
        account.update(new Name("Mine"), "ana", null, account.getSettings(), new Enabled(false));
        assertThat(account.isUsable()).isFalse();
    }

    @Test
    void only_the_owner_uses_it_by_username_or_subject() {
        var account = account("ana", false);
        assertThat(account.mayBeUsedBy("ana", "1234", false)).isTrue();
        assertThat(account.mayBeUsedBy(null, "ana", false)).isTrue();
        assertThat(account.mayBeUsedBy("bob", "5678", false)).isFalse();
        assertThat(account.mayBeUsedBy("flows", "svc", true)).isFalse();
    }

    @Test
    void a_service_uses_it_only_when_the_owner_allowed_it() {
        assertThat(account("ana", true).mayBeUsedBy("flows", "svc", true)).isTrue();
        // A person who is not the owner is still refused.
        assertThat(account("ana", true).mayBeUsedBy("bob", "5678", false)).isFalse();
    }

    @Test
    void the_update_never_touches_the_secrets() {
        var account = account("ana", false);
        account.replaceToken(new ClaudeCodeSecret("enc:t"));
        account.update(new Name("Renamed"), "ana", "d", ClaudeCodeSettings.defaults(), Enabled.yes());
        assertThat(account.getToken().isSet()).isTrue();
        assertThat(account.getToken().toString()).doesNotContain("enc:t");
    }

    @Test
    void settings_default_to_accepting_edits_with_a_timeout_and_refuse_what_is_not_a_git_url() {
        var settings = new ClaudeCodeSettings(List.of(" https://github.com/a/b.git ", "", "https://github.com/a/b.git"),
                " ", null, null, null, null, 0, " ", false);
        assertThat(settings.permissionMode()).isEqualTo(ClaudeCodePermissionMode.ACCEPT_EDITS);
        assertThat(settings.timeoutMinutes()).isEqualTo(ClaudeCodeSettings.DEFAULT_TIMEOUT_MINUTES);
        assertThat(settings.repositories()).containsExactly("https://github.com/a/b.git");
        assertThat(settings.model()).isNull();
        assertThat(settings.appendSystemPrompt()).isNull();
        assertThatThrownBy(() -> new ClaudeCodeSettings(List.of("/etc/passwd"), null, null, null, null,
                null, 0, null, false)).hasMessageContaining("not a git URL");
        assertThatThrownBy(() -> new ClaudeCodeSettings(List.of(), null, null, null, null, 0, 0, null,
                false)).hasMessageContaining("Max turns");
    }
}
