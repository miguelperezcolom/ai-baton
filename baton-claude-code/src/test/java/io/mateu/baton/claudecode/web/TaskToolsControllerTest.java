package io.mateu.baton.claudecode.web;

import io.mateu.baton.claudecode.account.Account;
import io.mateu.baton.claudecode.run.ClaudeCodeCommand;
import io.mateu.baton.claudecode.run.FakeClaude;
import io.mateu.baton.claudecode.run.TaskTools;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class TaskToolsControllerTest {

    final TaskTools tools = new TaskTools("http://127.0.0.1:8120/");
    final MockMvc mvc = MockMvcBuilders.standaloneSetup(new TaskToolsController(tools)).build();

    String call(String key, String body) throws Exception {
        return mvc.perform(post("/task-tools/" + key + "/mcp").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    }

    @Test
    void serves_its_two_tools_to_a_run_that_holds_a_key_and_nobody_else() throws Exception {
        var key = tools.open();
        assertThat(call(key, "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{\"protocolVersion\":\"2025-03-26\"}}"))
                .contains("\"protocolVersion\":\"2025-03-26\"").contains("\"tools\"");
        mvc.perform(post("/task-tools/" + key + "/mcp").contentType(MediaType.APPLICATION_JSON)
                .content("{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}")).andExpect(status().isAccepted());
        assertThat(call(key, "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/list\"}"))
                .contains("\"report_progress\"").contains("\"needs_input\"");
        assertThat(call(key, "{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"tools/call\",\"params\":{\"name\":\"report_progress\","
                + "\"arguments\":{\"done\":1,\"total\":2,\"step\":\"x\"}}}")).contains("Progress noted: 1/2").contains("\"isError\":false");
        assertThat(call(key, "{\"jsonrpc\":\"2.0\",\"id\":4,\"method\":\"tools/call\",\"params\":{\"name\":\"report_progress\","
                + "\"arguments\":{\"done\":3,\"total\":2}}}")).contains("\"isError\":true");
        assertThat(call(key, "{\"jsonrpc\":\"2.0\",\"id\":5,\"method\":\"tools/call\",\"params\":{\"name\":\"needs_input\","
                + "\"arguments\":{\"question\":\"Which?\"}}}")).contains("End your turn");
        assertThat(call(key, "{\"jsonrpc\":\"2.0\",\"id\":6,\"method\":\"nope\"}")).contains("-32601");

        tools.close(key);
        mvc.perform(post("/task-tools/" + key + "/mcp").contentType(MediaType.APPLICATION_JSON)
                .content("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}")).andExpect(status().isNotFound());
        mvc.perform(post("/task-tools/guess/mcp").contentType(MediaType.APPLICATION_JSON)
                .content("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}")).andExpect(status().isNotFound());
    }

    @Test
    void only_a_tasks_run_gets_the_tools_and_the_paragraph_that_says_when_to_use_them() {
        Account account = FakeClaude.account("anas", "ana");
        var session = UUID.randomUUID();
        var chat = ClaudeCodeCommand.arguments("claude", account, session, false, "Be brief.");
        assertThat(chat).doesNotContain("--mcp-config");
        assertThat(String.join(" ", chat)).doesNotContain("report_progress");

        var task = ClaudeCodeCommand.arguments("claude", account, session, false, "Be brief.", tools.mcpConfig("k1"));
        var config = task.get(task.indexOf("--mcp-config") + 1);
        assertThat(config).contains("\"url\":\"http://127.0.0.1:8120/task-tools/k1/mcp\"").contains("\"baton\"");
        assertThat(task.get(task.indexOf("--append-system-prompt") + 1)).startsWith("Be brief.")
                .contains("report_progress").contains("needs_input");
        // Allowed without asking, after the account's own, last on the line.
        assertThat(task.subList(task.indexOf("--allowedTools") + 1, task.size()))
                .isEqualTo(List.of("Read", "Bash(git:*)", TaskTools.REPORT_PROGRESS, TaskTools.NEEDS_INPUT));
    }
}
