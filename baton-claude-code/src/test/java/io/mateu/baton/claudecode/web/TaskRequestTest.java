package io.mateu.baton.claudecode.web;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class TaskRequestTest {

    @Test
    void model_is_claude_codes_and_an_older_agents_model_is_still_read_as_the_usage_one() {
        var now = new TaskController.TaskRequest("m", null, null, "a", "claude-code:anas", "sonnet", "high", "opus");
        assertThat(now.claudeModel()).isEqualTo("sonnet");
        assertThat(now.usageModel()).isEqualTo("opus");

        // Before effort, an agent sent its stand-in LLM's model as "model", and no llmModel.
        var older = new TaskController.TaskRequest("m", null, null, "a", "claude-code:anas", "claude-code");
        assertThat(older.claudeModel()).isNull();
        assertThat(older.usageModel()).isEqualTo("claude-code");

        // Asked directly, with no agent: model is Claude Code's.
        var direct = new TaskController.TaskRequest("m", null, null, null, null, "haiku", null, null);
        assertThat(direct.claudeModel()).isEqualTo("haiku");
        assertThat(direct.usageModel()).isNull();
    }
}
