package io.mateu.baton.controlplane.infra.out.persistence;

import io.mateu.baton.controlplane.domain.aggregates.claudecode.vo.ClaudeCodePermissionMode;
import io.mateu.baton.controlplane.domain.aggregates.claudecode.vo.ClaudeCodeSettings;
import io.mateu.baton.controlplane.domain.aggregates.claudecode.vo.GitHubAutopilot;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GitHubAutopilotSettingsTest {

    static GitHubAutopilot of(List<String> repos, List<String> authors) {
        return new GitHubAutopilot(repos, authors, null, null, null, null, null, null, null);
    }

    @Test
    void defaults_a_cheap_triage_and_a_strong_fix() {
        var g = of(List.of("ana/hello"), List.of("@Ana"));
        assertThat(g.on()).isTrue();
        assertThat(g.authors()).containsExactly("ana");
        assertThat(g.triageLabel()).isEqualTo("baton");
        assertThat(g.fixLabel()).isEqualTo("baton:implement");
        assertThat(g.specsPath()).isEqualTo("specs/");
        assertThat(g.triageModel()).isEqualTo("haiku");
        assertThat(g.triageEffort()).isEqualTo("low");
        assertThat(g.fixModel()).isEqualTo("sonnet");
        assertThat(g.fixEffort()).isEqualTo("medium");
        assertThat(g.planModel()).isEqualTo("opus");
        assertThat(g.planEffort()).isEqualTo("high");
        assertThat(g.plans()).isTrue();
        assertThat(g.approvePlan()).isFalse();
        assertThat(new GitHubAutopilot(List.of(), List.of(), null, null, null, null, null, null, null, "none", null,
                true).plans()).isFalse();
        assertThat(GitHubAutopilot.off().on()).isFalse();
    }

    @Test
    void repositories_need_authors_and_everything_is_validated() {
        assertThatThrownBy(() -> of(List.of("ana/hello"), List.of())).hasMessageContaining("at least one author");
        assertThatThrownBy(() -> of(List.of("https://github.com/ana/hello"), List.of("ana")))
                .hasMessageContaining("owner/repo");
        assertThatThrownBy(() -> of(List.of("ana/hello"), List.of("not a login")))
                .hasMessageContaining("not a GitHub login");
        assertThatThrownBy(() -> new GitHubAutopilot(List.of(), List.of(), "x", "X", null, null, null, null, null))
                .hasMessageContaining("must differ");
        assertThatThrownBy(() -> new GitHubAutopilot(List.of(), List.of(), null, null, "../etc", null, null, null,
                null)).hasMessageContaining("inside the repository");
        assertThatThrownBy(() -> new GitHubAutopilot(List.of(), List.of(), null, null, null, null, "huge", null,
                null)).hasMessageContaining("Effort");
        assertThat(new GitHubAutopilot(List.of(), List.of(), null, null, "/docs/specs", null, null, null, null)
                .specsPath()).isEqualTo("docs/specs/");
    }

    @Test
    void it_is_stored_with_the_settings_and_off_when_stored_before_it() throws Exception {
        var s = new ClaudeCodeSettings(List.of("https://github.com/ana/hello.git"), null,
                ClaudeCodePermissionMode.ACCEPT_EDITS, List.of(), List.of(), null, 30, null, false, 60, null, null,
                false, List.of(), List.of(), List.of(), null, 0, List.of(),
                new GitHubAutopilot(List.of("ana/hello"), List.of("ana"), null, null, null, "sonnet", null, "fable",
                        "max", "opus", "xhigh", true));
        var json = new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(s);
        assertThat(ClaudeCodeAccountDBRepository.readSettings(json, "x")).isEqualTo(s);
        assertThat(ClaudeCodeAccountDBRepository.readSettings("{\"timeoutMinutes\":30}", "x").github().on())
                .isFalse();
    }
}
