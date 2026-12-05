package io.mateu.baton.controlplane.infra.out.persistence;

import io.mateu.baton.controlplane.domain.aggregates.claudecode.vo.ClaudeCodePermissionMode;
import io.mateu.baton.controlplane.domain.aggregates.claudecode.vo.ClaudeCodeSettings;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Settings stored before background tasks read with their defaults; the new ones round-trip. */
class ClaudeCodeSettingsJsonTest {

    @Test
    void settings_stored_before_tasks_get_the_task_defaults() {
        var s = ClaudeCodeAccountDBRepository.readSettings("""
                {"repositories":["https://github.com/a/b.git"],"model":"opus","permissionMode":"ACCEPT_EDITS",
                 "allowedTools":["Read"],"disallowedTools":[],"maxTurns":null,"timeoutMinutes":45,
                 "appendSystemPrompt":null,"allowServiceCallers":false}""", "x");
        assertThat(s.model()).isEqualTo("opus");
        assertThat(s.timeoutMinutes()).isEqualTo(45);
        assertThat(s.taskTimeoutMinutes()).isEqualTo(ClaudeCodeSettings.DEFAULT_TASK_TIMEOUT_MINUTES);
        assertThat(s.notifyEmail()).isNull();
    }

    @Test
    void the_task_settings_are_validated() throws Exception {
        assertThatThrownBy(() -> new ClaudeCodeSettings(List.of(), null, ClaudeCodePermissionMode.PLAN, List.of(),
                List.of(), null, 30, null, false, 2000, null, null)).hasMessageContaining("24 hours");
        assertThatThrownBy(() -> new ClaudeCodeSettings(List.of(), null, ClaudeCodePermissionMode.PLAN, List.of(),
                List.of(), null, 30, null, false, 60, "not-an-email", null)).hasMessageContaining("email");
        assertThatThrownBy(() -> new ClaudeCodeSettings(List.of(), null, ClaudeCodePermissionMode.PLAN, List.of(),
                List.of(), null, 30, null, false, 60, null, "ftp://x")).hasMessageContaining("webhook");
        var ok = new ClaudeCodeSettings(List.of(), null, ClaudeCodePermissionMode.PLAN, List.of(),
                List.of(), null, 30, null, false, 600, "ana@example.com", "https://ntfy.sh/ana-tasks");
        assertThat(ClaudeCodeAccountDBRepository.readSettings(
                new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(ok), "x")).isEqualTo(ok);
    }
}
