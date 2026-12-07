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
        assertThat(s.remoteControl()).isFalse();
        assertThat(s.plugins()).isEmpty();
        assertThat(s.skills()).isEmpty();
        assertThat(s.effort()).isNull();
        assertThat(s.maxConcurrentTasks()).isEqualTo(ClaudeCodeSettings.DEFAULT_MAX_CONCURRENT_TASKS);
    }

    @Test
    void effort_and_concurrent_tasks_are_validated_and_round_trip() throws Exception {
        assertThatThrownBy(() -> concurrency(" extreme ", 2)).hasMessageContaining("low, medium, high, xhigh, max");
        assertThatThrownBy(() -> concurrency(null, 11)).hasMessageContaining("At most 10");
        assertThat(concurrency(null, 0).maxConcurrentTasks()).isEqualTo(2);
        var ok = concurrency(" XHigh ", 4);
        assertThat(ok.effort()).isEqualTo("xhigh");
        assertThat(ClaudeCodeAccountDBRepository.readSettings(
                new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(ok), "x")).isEqualTo(ok);
    }

    private static ClaudeCodeSettings concurrency(String effort, int maxConcurrentTasks) {
        return new ClaudeCodeSettings(List.of(), "sonnet", ClaudeCodePermissionMode.PLAN, List.of(), List.of(), null,
                30, null, false, 60, null, null, false, List.of(), List.of(), List.of(), effort, maxConcurrentTasks);
    }

    @Test
    void remote_control_plugins_and_skills_are_validated_and_round_trip() throws Exception {
        assertThatThrownBy(() -> settings(List.of("not a marketplace"), List.of(), List.of()))
                .hasMessageContaining("marketplace");
        assertThatThrownBy(() -> settings(List.of(), List.of("bad plugin; rm -rf"), List.of()))
                .hasMessageContaining("plugin");
        assertThatThrownBy(() -> settings(List.of(), List.of(), List.of("/etc/passwd")))
                .hasMessageContaining("git URL");
        var ok = settings(List.of("anthropics/claude-plugins-official", "https://example.com/marketplace.json"),
                List.of("commit-commands@claude-plugins-official", "formatter"),
                List.of("https://github.com/ana/skills.git"));
        assertThat(ClaudeCodeAccountDBRepository.readSettings(
                new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(ok), "x")).isEqualTo(ok);
    }

    private static ClaudeCodeSettings settings(List<String> marketplaces, List<String> plugins, List<String> skills) {
        return new ClaudeCodeSettings(List.of(), null, ClaudeCodePermissionMode.PLAN, List.of(), List.of(), null, 30,
                null, false, 60, null, null, true, marketplaces, plugins, skills);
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

    @Test
    void the_webhook_events_are_validated_and_kept() throws Exception {
        assertThatThrownBy(() -> new ClaudeCodeSettings(List.of(), null, ClaudeCodePermissionMode.PLAN, List.of(),
                List.of(), null, 30, null, false, 60, null, "https://hook.example.com", false, List.of(), List.of(),
                List.of(), null, 0, List.of("DONE", "EXPLODED"))).hasMessageContaining("not a task event");
        var chatty = new ClaudeCodeSettings(List.of(), null, ClaudeCodePermissionMode.PLAN, List.of(),
                List.of(), null, 30, null, false, 60, null, "https://hook.example.com", false, List.of(), List.of(),
                List.of(), null, 0, List.of(" progress ", "DONE", ""));
        assertThat(chatty.notifyEvents()).containsExactly("PROGRESS", "DONE");
        assertThat(ClaudeCodeAccountDBRepository.readSettings(
                new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(chatty), "x")).isEqualTo(chatty);
        // Saved before notifyEvents: what the webhook was always told.
        assertThat(ClaudeCodeAccountDBRepository.readSettings("{\"timeoutMinutes\":30}", "x").notifyEvents()).isEmpty();
    }
}
