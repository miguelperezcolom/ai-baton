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
                answer = "{\"id\":\"ab12cd34\",\"state\":\"QUEUED\",\"title\":\"Fix the build\",\"ahead\":1}";
            } else if (path.endsWith("/tasks")) {
                answer = "[{\"id\":\"ab12cd34\",\"state\":\"RUNNING\",\"title\":\"Fix the build\",\"seconds\":125,"
                        + "\"progress\":\"Running mvn test\"},{\"id\":\"00ff00ff\",\"state\":\"DONE\",\"title\":\"Old\",\"seconds\":4000}]";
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
                + "\"model\":\"opus\"}", seen.getFirst());
    }

    @Test
    void tasks_lists_them_and_shows_one() {
        var tasks = new ClaudeCodeTasks();
        var list = tasks.handle(config, "Bearer ana", "/tasks").orElseThrow();
        assertTrue(list.contains("| `ab12cd34` | ▶ running | 2 min | Fix the build — _Running mvn test_ |"), list);
        assertTrue(list.contains("| `00ff00ff` | ✅ done | 1 h 6 min | Old |"), list);

        var one = tasks.handle(config, "Bearer ana", "/tasks 00ff00ff").orElseThrow();
        assertTrue(one.contains("✅ done · 1 min · 7 tool uses"), one);
        assertTrue(one.endsWith("All green."), one);

        assertEquals("No task nope.", tasks.handle(config, "Bearer ana", "/tasks nope").orElseThrow());
        assertEquals("Stopping task `ab12cd34`…", tasks.handle(config, "Bearer ana", "/cancel ab12cd34").orElseThrow());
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
        assertTrue(tasks.handle(config, "Bearer ana", "/remote maybe").isEmpty());
        assertTrue(tasks.handle(config, "Bearer ana", "/login a b").isEmpty());
        assertTrue(seen.isEmpty());
    }
}
