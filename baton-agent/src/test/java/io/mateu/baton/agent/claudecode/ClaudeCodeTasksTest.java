package io.mateu.baton.agent.claudecode;

import com.sun.net.httpserver.HttpServer;
import io.mateu.baton.agent.config.AgentConfig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ClaudeCodeTasksTest {

    HttpServer server;
    final List<String> seen = new CopyOnWriteArrayList<>();
    AgentConfig config;

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/accounts/anas/tasks", exchange -> {
            var body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            seen.add(exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath() + " "
                    + exchange.getRequestHeaders().getFirst("Authorization") + " " + body);
            var path = exchange.getRequestURI().getPath();
            String answer;
            int status = 200;
            if (path.endsWith("/tasks") && "POST".equals(exchange.getRequestMethod())) {
                status = 202;
                answer = body.contains("\"model\"")
                        ? "{\"id\":\"ab12cd34\",\"state\":\"QUEUED\",\"title\":\"Fix the build\",\"ahead\":0,"
                        + "\"model\":\"sonnet\",\"effort\":\"high\",\"branch\":\"baton/task-ab12cd34\"}"
                        : "{\"id\":\"ab12cd34\",\"state\":\"QUEUED\",\"title\":\"Fix the build\",\"ahead\":1}";
            } else if ("DELETE".equals(exchange.getRequestMethod())) {
                answer = "{\"id\":\"ab12cd34\",\"branch\":\"baton/task-ab12cd34\",\"kept\":"
                        + "[\"app: branch baton/task-ab12cd34 kept, 2 commit(s) on no other branch\"]}";
            } else if (path.endsWith("/tasks")) {
                answer = "[{\"id\":\"ab12cd34\",\"state\":\"RUNNING\",\"title\":\"Fix the build\",\"seconds\":125,"
                        + "\"progress\":\"Running mvn test\"},{\"id\":\"cc00cc00\",\"state\":\"RUNNING\",\"title\":\"Plan\","
                        + "\"seconds\":5,\"done\":2,\"total\":4,\"step\":\"Fixing the test\",\"progress\":\"Running mvn test\"},"
                        + "{\"id\":\"q1\",\"state\":\"DONE\",\"title\":\"Bump\",\"seconds\":5,\"needsInput\":true},{\"id\":\"00ff00ff\",\"state\":\"DONE\",\"title\":\"Old\",\"seconds\":4000}]";
            } else if (path.endsWith("/ab12cd34/pause")) {
                status = 202;
                answer = "{\"id\":\"ab12cd34\",\"state\":\"RUNNING\"}";
            } else if (path.endsWith("/ab12cd34/resume") || path.endsWith("/ab12cd34/answer")) {
                status = 202;
                answer = "{\"id\":\"ab12cd34\",\"state\":\"QUEUED\",\"ahead\":0}";
            } else if (path.endsWith("/00ff00ff/pause")) {
                status = 409;
                answer = "{\"error\":\"Task 00ff00ff has ended (done): there is nothing to pause.\"}";
            } else if (path.endsWith("/q1")) {
                answer = "{\"id\":\"q1\",\"state\":\"DONE\",\"title\":\"Bump\",\"seconds\":5,\"toolsUsed\":1,"
                        + "\"done\":3,\"total\":3,\"step\":\"Done\",\"needsInput\":true,\"steps\":[\"Read\",\"Fix\",\"Test\"],"
                        + "\"question\":\"Which version?\",\"result\":\"Which version?\"}";
            } else if (path.endsWith("/cancel")) {
                status = 202;
                answer = "{\"id\":\"ab12cd34\",\"state\":\"RUNNING\"}";
            } else if (path.endsWith("/nope")) {
                status = 404;
                answer = "{\"error\":\"No task nope.\"}";
            } else {
                answer = "{\"id\":\"00ff00ff\",\"state\":\"DONE\",\"title\":\"Old\",\"seconds\":61,\"toolsUsed\":7,"
                        + "\"result\":\"All green.\"}";
            }
            var bytes = answer.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.createContext("/accounts/anas/", exchange -> {
            var body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            var path = exchange.getRequestURI().getPath();
            seen.add(exchange.getRequestMethod() + " " + path + " " + body);
            String answer;
            if (path.endsWith("/login")) {
                answer = body.contains("code") ? "{\"signedIn\":true}"
                        : "{\"url\":\"https://claude.ai/oauth/authorize?x=1\",\"signedIn\":false}";
            } else if (path.endsWith("/remote/start")) {
                answer = "{\"allowed\":true,\"signedIn\":true,\"state\":\"RUNNING\",\"url\":\"https://claude.ai/code/s1\"}";
            } else if (path.endsWith("/remote")) {
                answer = "{\"allowed\":true,\"signedIn\":false,\"state\":\"OFF\"}";
            } else if (path.endsWith("/extensions")) {
                answer = "{\"problems\":[\"Could not install the plugin bad@m: not found\"]}";
            } else {
                answer = "{\"allowed\":true,\"signedIn\":true,\"state\":\"OFF\"}";
            }
            var bytes = answer.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        config = new AgentConfig("my-code", "My Claude Code", null, "Answer in Spanish.",
                new AgentConfig.Llm("claude-code:anas", "Ana", "CLAUDE_CODE", "opus", null, null, null, null),
                List.of(), List.of(), List.of(), null, List.of(),
                new AgentConfig.ClaudeCode("anas", "Ana", "ana", false,
                        "http://127.0.0.1:" + server.getAddress().getPort() + "/accounts/anas"));
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Test
    void task_queues_it_for_the_agent_with_the_callers_token() {
        var answer = new ClaudeCodeTasks().handle(config, "Bearer ana", "/task Fix the build\nthen push").orElseThrow();
        assertTrue(answer.startsWith("Queued task `ab12cd34`: Fix the build"), answer);
        assertTrue(answer.contains("1 task is ahead"), answer);
        assertEquals("POST /accounts/anas/tasks Bearer ana {\"message\":\"Fix the build\\nthen push\","
                + "\"systemPrompt\":\"Answer in Spanish.\",\"agentId\":\"my-code\",\"llmId\":\"claude-code:anas\","
                + "\"llmModel\":\"opus\"}", seen.getFirst());
    }

    @Test
    void task_takes_a_model_and_an_effort_before_its_text_and_remove_says_what_it_kept() {
        var tasks = new ClaudeCodeTasks();
        var answer = tasks.handle(config, "Bearer ana", "/task --model sonnet --effort=high Fix the build").orElseThrow();
        assertTrue(answer.contains("Runs with model sonnet, effort high, on branch `baton/task-ab12cd34`. It starts now"),
                answer);
        assertEquals("POST /accounts/anas/tasks Bearer ana {\"message\":\"Fix the build\",\"model\":\"sonnet\","
                + "\"effort\":\"high\",\"systemPrompt\":\"Answer in Spanish.\",\"agentId\":\"my-code\","
                + "\"llmId\":\"claude-code:anas\",\"llmModel\":\"opus\"}", seen.getFirst());
        assertTrue(tasks.handle(config, "Bearer ana", "/task --effort max").orElseThrow().startsWith("Say what to do"));
        assertEquals(1, seen.size());

        var removed = tasks.handle(config, "Bearer ana", "/remove ab12cd34").orElseThrow();
        assertTrue(removed.startsWith("Task `ab12cd34` removed, and its work tree."), removed);
        assertTrue(removed.contains("- app: branch baton/task-ab12cd34 kept, 2 commit(s)"), removed);
        assertTrue(seen.contains("DELETE /accounts/anas/tasks/ab12cd34 Bearer ana "), seen.toString());
        assertTrue(tasks.handle(config, "Bearer ana", "/remove").orElseThrow().startsWith("Say which task"));
    }

    @Test
    void tasks_lists_them_and_shows_one() {
        var tasks = new ClaudeCodeTasks();
        var list = tasks.handle(config, "Bearer ana", "/tasks").orElseThrow();
        assertTrue(list.contains("| `ab12cd34` | ▶ running … | 2 min | Fix the build — _Running mvn test_ |"), list);
        assertTrue(list.contains("| `cc00cc00` | ▶ running ▰▰▰▰▱▱▱▱ 2/4 | 5 s | Plan — _Fixing the test_ |"), list);
        assertTrue(list.contains("| `q1` | ❓ needs you | 5 s | Bump |"), list);
        assertTrue(list.contains("| `00ff00ff` | ✅ done | 1 h 6 min | Old |"), list);

        var one = tasks.handle(config, "Bearer ana", "/tasks 00ff00ff").orElseThrow();
        assertTrue(one.contains("✅ done · 1 min · 7 tool uses"), one);
        assertTrue(one.endsWith("All green."), one);

        assertEquals("No task nope.", tasks.handle(config, "Bearer ana", "/tasks nope").orElseThrow());
        assertEquals("Stopping task `ab12cd34`…", tasks.handle(config, "Bearer ana", "/cancel ab12cd34").orElseThrow());
    }

    @Test
    void pause_resume_and_answer_a_task() throws Exception {
        var tasks = new ClaudeCodeTasks();
        assertTrue(tasks.handle(config, "Bearer ana", "/pause ab12cd34").orElseThrow()
                .startsWith("Pausing task `ab12cd34` at its next safe point"));
        assertEquals("Task 00ff00ff has ended (done): there is nothing to pause.",
                tasks.handle(config, "Bearer ana", "/pause 00ff00ff").orElseThrow());
        assertEquals("Task `ab12cd34` resumed: it starts now, in the same conversation, where it left off.",
                tasks.handle(config, "Bearer ana", "/resume ab12cd34").orElseThrow());
        assertEquals("Task `ab12cd34` resumed: it starts now, in the same conversation, with your instruction.",
                tasks.handle(config, "Bearer ana", "/resume ab12cd34 only the api module").orElseThrow());
        assertEquals("Answer sent. Task `ab12cd34` carries on: it starts now.",
                tasks.handle(config, "Bearer ana", "/answer ab12cd34 1.2.0, please").orElseThrow());
        assertEquals("Say the answer: `/answer ab12cd34 yes, go ahead`.",
                tasks.handle(config, "Bearer ana", "/answer ab12cd34").orElseThrow());
        assertTrue(seen.contains("POST /accounts/anas/tasks/ab12cd34/resume Bearer ana {}"), seen.toString());
        assertTrue(seen.contains("POST /accounts/anas/tasks/ab12cd34/resume Bearer ana {\"message\":\"only the api module\"}"),
                seen.toString());
        assertTrue(seen.contains("POST /accounts/anas/tasks/ab12cd34/answer Bearer ana {\"message\":\"1.2.0, please\"}"),
                seen.toString());

        var asked = tasks.handle(config, "Bearer ana", "/tasks q1").orElseThrow();
        assertTrue(asked.contains("❓ needs you"), asked);
        assertTrue(asked.contains("Progress: ▰▰▰▰▰▰▰▰ 3/3 — Done"), asked);
        assertTrue(asked.contains("\n\n✅ Read\n✅ Fix\n✅ Test"), asked);
        var running = ClaudeCodeTasks.checklist(new com.fasterxml.jackson.databind.ObjectMapper().readTree(
                "{\"state\":\"RUNNING\",\"done\":1,\"steps\":[\"Read\",\"Fix\",\"Test\"]}"));
        assertEquals("\n\n✅ Read\n▶ Fix\n◻ Test", running);
        assertTrue(asked.endsWith("`/answer q1 <your answer>` and it carries on."), asked);
        assertEquals("Say which task: `/pause <id>`. `/tasks` lists them.",
                tasks.handle(config, "Bearer ana", "/pause").orElseThrow());
    }

    @Test
    void sign_in_remote_control_and_extensions() {
        var tasks = new ClaudeCodeTasks();
        var login = tasks.handle(config, "Bearer ana", "/login").orElseThrow();
        assertTrue(login.contains("https://claude.ai/oauth/authorize?x=1") && login.contains("/login <code>"), login);
        assertEquals("Signed in to claude.ai. `/remote on` opens Remote Control.",
                tasks.handle(config, "Bearer ana", "/login abc#123").orElseThrow());
        assertEquals("POST /accounts/anas/login {\"code\":\"abc#123\"}", seen.get(1));
        assertEquals("Remote Control needs a claude.ai sign-in: send `/login`.",
                tasks.handle(config, "Bearer ana", "/remote").orElseThrow());
        assertTrue(tasks.handle(config, "Bearer ana", "/remote on").orElseThrow()
                .startsWith("▶ Remote Control is running: open https://claude.ai/code/s1"));
        assertEquals("Remote Control is off. `/remote on` starts it.",
                tasks.handle(config, "Bearer ana", "/remote off").orElseThrow());
        assertTrue(tasks.handle(config, "Bearer ana", "/extensions").orElseThrow().contains("- Could not install the plugin bad@m"));
    }

    @Test
    void a_sign_in_code_is_never_kept() {
        assertEquals("/login [code]", ClaudeCodeTasks.redact(" /login abc#123 "));
        assertEquals("/login", ClaudeCodeTasks.redact("/login"));
        assertEquals("please /login abc", ClaudeCodeTasks.redact("please /login abc"));
    }

    @Test
    void anything_else_is_a_prompt() {
        var tasks = new ClaudeCodeTasks();
        assertTrue(tasks.handle(config, "Bearer ana", "what is in /tasks folder?").isEmpty());
        assertTrue(tasks.handle(config, "Bearer ana", "/taskforce").isEmpty());
        assertTrue(tasks.handle(config, "Bearer ana", "/paused").isEmpty());
        assertTrue(tasks.handle(config, "Bearer ana", "please /answer x y").isEmpty());
        assertTrue(tasks.handle(config, "Bearer ana", "/remote maybe").isEmpty());
        assertTrue(tasks.handle(config, "Bearer ana", "/login a b").isEmpty());
        assertTrue(seen.isEmpty());
    }
}
