package io.mateu.baton.controlplane.infra.out.claudecode;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * Agent activity, read from and acted on in baton-claude-code, <b>with the signed-in person's own
 * token</b>: the console forwards the {@code Authorization} header its page call came with and
 * never substitutes a service identity. So baton-claude-code decides what this person sees and may
 * do (their own accounts' tasks; everyone's for activity administrators), and the console cannot
 * show more than that even by mistake.
 */
@Component
public class ClaudeCodeActivityClient {

    /** One task as baton-claude-code shows it. Times are ISO-8601 text; only shown, never computed on. */
    public record TaskView(String id, String account, String owner, String state, String title, String created,
                           String started, String ended, long seconds, String progress, int toolsUsed,
                           List<String> lastTools, String result, Integer ahead, Integer done, Integer total,
                           String step, boolean needsInput, String question, int runs, Double costUsd,
                           List<Action> history, String model, String effort, String branch, String repository,
                           List<String> steps, String link, String source) {

        /** Before tasks said where they came from. */
        public TaskView(String id, String account, String owner, String state, String title, String created,
                        String started, String ended, long seconds, String progress, int toolsUsed,
                        List<String> lastTools, String result, Integer ahead, Integer done, Integer total,
                        String step, boolean needsInput, String question, int runs, Double costUsd,
                        List<Action> history, String model, String effort, String branch, String repository,
                        List<String> steps) {
            this(id, account, owner, state, title, created, started, ended, seconds, progress, toolsUsed, lastTools,
                    result, ahead, done, total, step, needsInput, question, runs, costUsd, history, model, effort,
                    branch, repository, steps, null, null);
        }

        /** With the account's model and effort, in its work tree. */
        public TaskView(String id, String account, String owner, String state, String title, String created,
                        String started, String ended, long seconds, String progress, int toolsUsed,
                        List<String> lastTools, String result, Integer ahead, Integer done, Integer total,
                        String step, boolean needsInput, String question, int runs, Double costUsd,
                        List<Action> history) {
            this(id, account, owner, state, title, created, started, ended, seconds, progress, toolsUsed, lastTools,
                    result, ahead, done, total, step, needsInput, question, runs, costUsd, history, null, null, null,
                    null, null, null, null);
        }
    }

    /**
     * One entry of a task's transcript: what it was told ({@code PROMPT}), wrote ({@code TEXT}), did
     * ({@code TOOL}, {@code TOOL_RESULT}) and how a run ended ({@code RESULT}, {@code FAILURE}).
     * baton-claude-code has already taken secrets out.
     */
    public record Entry(String at, int run, String kind, String tool, String text, boolean error) {
    }

    /** A removed task, and what of its work was kept. */
    public record Removed(String id, String branch, List<String> kept) {
    }

    public record Action(String at, String who, String what, boolean admin, String note) {
    }

    /** What the person sees: {@code admin} says whether they may ask for everyone's. */
    public record Activity(String user, boolean admin, boolean all, List<TaskView> tasks) {
    }

    /** baton-claude-code refused (409 a move that does not fit the task's state, 403 not theirs…). */
    public static class RefusedException extends RuntimeException {
        private final int status;

        public RefusedException(String message) {
            this(message, 0);
        }

        public RefusedException(String message, int status) {
            super(message);
            this.status = status;
        }

        /** baton-claude-code's HTTP status; 0 when it could not be asked (unreachable, no token). */
        public int status() {
            return status;
        }
    }

    @FunctionalInterface
    public interface Exchange {
        HttpResponse<String> send(HttpRequest request) throws Exception;
    }

    private static final ObjectMapper JSON = new ObjectMapper()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

    private final String baseUrl;
    private final Exchange exchange;

    @Autowired
    public ClaudeCodeActivityClient(@Value("${baton.claude-code-base-url:http://baton-claude-code:8120}") String baseUrl) {
        this(baseUrl, defaultExchange());
    }

    public ClaudeCodeActivityClient(String baseUrl, Exchange exchange) {
        this.baseUrl = baseUrl.replaceAll("/+$", "");
        this.exchange = exchange;
    }

    private static Exchange defaultExchange() {
        var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
                .followRedirects(HttpClient.Redirect.NEVER).build();
        return request -> client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    public Activity activity(boolean all, String bearer) {
        return read(call("GET", "/activity" + (all ? "?all=true" : ""), null, bearer), Activity.class);
    }

    /** "Anything new?": changes when, and only when, something the person sees changed. */
    public long version(boolean all, String bearer) {
        return read(call("GET", "/activity/version" + (all ? "?all=true" : ""), null, bearer), Version.class).version();
    }

    public record Version(long version) {
    }

    /**
     * The live Activity, as baton-claude-code streams it ({@code text/event-stream}), with the
     * person's own token: the caller copies it through as it comes.
     */
    public java.io.InputStream events(boolean all, String bearer) {
        if (bearer == null || bearer.isBlank()) {
            throw new RefusedException("Sign in again: the console has no token to show your activity with.", 401);
        }
        try {
            var response = streams.send(HttpRequest.newBuilder(URI.create(baseUrl + "/activity/events"
                            + (all ? "?all=true" : ""))).header("Accept", "text/event-stream")
                    .header("Authorization", bearer).GET().build());
            if (response.statusCode() / 100 != 2) {
                try (var body = response.body()) {
                    throw new RefusedException(problem(response.statusCode(),
                            new String(body.readAllBytes(), StandardCharsets.UTF_8)), response.statusCode());
                }
            }
            return response.body();
        } catch (RefusedException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RefusedException("Interrupted.");
        } catch (Exception e) {
            throw new RefusedException("baton-claude-code cannot be reached (" + baseUrl + "): "
                    + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
        }
    }

    /** How a stream is opened: an exchange that answers the body as it comes. */
    @FunctionalInterface
    public interface StreamExchange {
        HttpResponse<java.io.InputStream> send(HttpRequest request) throws Exception;
    }

    private StreamExchange streams = request -> HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NEVER).build()
            .send(request, HttpResponse.BodyHandlers.ofInputStream());

    public void streams(StreamExchange streams) {
        this.streams = streams;
    }

    public TaskView task(String account, String id, String bearer) {
        return read(call("GET", path(account, id), null, bearer), TaskView.class);
    }

    /** The task's last {@code limit} transcript entries, oldest first. */
    public List<Entry> transcript(String account, String id, int limit, String bearer) {
        try {
            return List.of(JSON.readValue(call("GET", path(account, id) + "/transcript?limit=" + limit, null, bearer),
                    Entry[].class));
        } catch (RefusedException e) {
            throw e;
        } catch (Exception e) {
            throw new RefusedException("baton-claude-code answered something that is not a transcript.");
        }
    }

    public TaskView pause(String account, String id, String bearer) {
        return read(call("POST", path(account, id) + "/pause", Map.of(), bearer), TaskView.class);
    }

    public TaskView resume(String account, String id, String instruction, String bearer) {
        return read(call("POST", path(account, id) + "/resume",
                instruction == null || instruction.isBlank() ? Map.of() : Map.of("message", instruction), bearer),
                TaskView.class);
    }

    public TaskView answer(String account, String id, String answer, String bearer) {
        return read(call("POST", path(account, id) + "/answer", Map.of("message", answer == null ? "" : answer),
                bearer), TaskView.class);
    }

    /**
     * Asks for a task, as {@code /task} in the chat does: {@code POST /accounts/{account}/tasks}, with
     * the person's own token, so baton-claude-code checks they own the account.
     */
    public TaskView submit(String account, String message, String repository, String model, String effort,
                           String bearer) {
        if (account == null || !account.matches("[A-Za-z0-9._-]+")) {
            throw new RefusedException("Choose an account first.");
        }
        var body = new java.util.LinkedHashMap<String, Object>();
        body.put("message", message);
        if (repository != null && !repository.isBlank()) {
            body.put("repository", repository);
        }
        if (model != null && !model.isBlank()) {
            body.put("model", model.strip());
        }
        if (effort != null && !effort.isBlank()) {
            body.put("effort", effort);
        }
        return read(call("POST", "/accounts/" + URLEncoder.encode(account, StandardCharsets.UTF_8) + "/tasks", body,
                bearer), TaskView.class);
    }

    public TaskView cancel(String account, String id, String bearer) {
        return read(call("POST", path(account, id) + "/cancel", Map.of(), bearer), TaskView.class);
    }

    public Removed remove(String account, String id, String bearer) {
        return read(call("DELETE", path(account, id), null, bearer), Removed.class);
    }

    static String path(String account, String id) {
        if (account == null || id == null || !account.matches("[A-Za-z0-9._-]+") || !id.matches("[A-Za-z0-9-]+")) {
            throw new RefusedException("Choose a task first.", 400);
        }
        return "/accounts/" + URLEncoder.encode(account, StandardCharsets.UTF_8) + "/tasks/" + id;
    }

    private String call(String method, String path, Object body, String bearer) {
        if (bearer == null || bearer.isBlank()) {
            throw new RefusedException("Sign in again: the console has no token to show your activity with.", 401);
        }
        try {
            var builder = HttpRequest.newBuilder(URI.create(baseUrl + path)).timeout(Duration.ofSeconds(20))
                    .header("Accept", "application/json").header("Authorization", bearer);
            if (body != null) {
                builder.header("Content-Type", "application/json")
                        .method(method, HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)));
            } else {
                builder.method(method, HttpRequest.BodyPublishers.noBody());
            }
            var response = exchange.send(builder.build());
            if (response.statusCode() / 100 != 2) {
                throw new RefusedException(problem(response.statusCode(), response.body()), response.statusCode());
            }
            return response.body();
        } catch (RefusedException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RefusedException("Interrupted.");
        } catch (Exception e) {
            throw new RefusedException("baton-claude-code cannot be reached (" + baseUrl + "): "
                    + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
        }
    }

    static String problem(int status, String body) {
        try {
            var node = JSON.readTree(body);
            if (node != null && node.path("error").isTextual()) {
                return node.path("error").asText();
            }
        } catch (Exception ignored) {
            // not JSON: say the status
        }
        return "baton-claude-code answered HTTP " + status + ".";
    }

    private static <T> T read(String body, Class<T> type) {
        try {
            return JSON.readValue(body, type);
        } catch (Exception e) {
            throw new RefusedException("baton-claude-code answered something that is not activity.");
        }
    }
}
