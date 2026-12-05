package io.mateu.baton.claudecode.web;

import io.mateu.baton.claudecode.task.Task;
import io.mateu.baton.claudecode.task.TaskQueue;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;

/**
 * Background tasks of an account: {@code /accounts/{account}/tasks}. Same rule as a turn: the
 * caller's own token, and only the account's owner (or a service, when the account allows it).
 *
 * <ul>
 *   <li>{@code POST /tasks} {@code {"message", "conversation"?, "systemPrompt"?, "agentId"?, "llmId"?, "model"?}}
 *       queues one and answers at once (202) with it and how many are ahead;</li>
 *   <li>{@code GET /tasks} lists them, newest first, without their results;</li>
 *   <li>{@code GET /tasks/{id}} is one, with its result;</li>
 *   <li>{@code POST /tasks/{id}/cancel} cancels one waiting or stops one running.</li>
 * </ul>
 */
@RestController
@RequestMapping("/accounts/{accountId}/tasks")
public class TaskController {

    private final TurnController turns;
    private final TaskQueue queue;

    public TaskController(TurnController turns, TaskQueue queue) {
        this.turns = turns;
        this.queue = queue;
    }

    public record TaskRequest(String message, String conversation, String systemPrompt, String agentId,
                              String llmId, String model) {
    }

    /** A task as the API shows it: no system prompt, and the result only when asked for one task. */
    public record TaskView(String id, String state, String title, String conversation, Instant created,
                           Instant started, Instant ended, long seconds, String progress, int toolsUsed,
                           List<String> lastTools, String result, Integer ahead) {

        static TaskView of(Task t, boolean withResult, Integer ahead) {
            var tools = t.tools();
            return new TaskView(t.id(), t.state().name(), t.title(), t.conversation(), t.created(), t.started(),
                    t.ended(), t.took().toSeconds(), t.progress(), tools.size(),
                    tools.subList(Math.max(0, tools.size() - 10), tools.size()),
                    withResult ? t.result() : null, ahead);
        }
    }

    @PostMapping
    public ResponseEntity<?> submit(@PathVariable("accountId") String accountId,
                                    @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
                                    @RequestBody TaskRequest request) {
        var allowed = turns.authorize(accountId, authorization);
        if (allowed.problem() != null) {
            return allowed.problem();
        }
        if (request == null || request.message() == null || request.message().isBlank()) {
            return TurnController.refuse(HttpStatus.BAD_REQUEST, "A task needs a message.").problem();
        }
        var caller = allowed.caller();
        var origin = new Task.Origin(caller.subject(), caller.username(), caller.roles(), caller.tenant(),
                request.agentId(), request.llmId(), request.model());
        try {
            var task = queue.submit(allowed.account(), origin, request.message(), request.conversation(),
                    request.systemPrompt());
            return ResponseEntity.accepted().body(TaskView.of(task, false, queue.ahead(accountId, task)));
        } catch (TaskQueue.FullException e) {
            return TurnController.refuse(HttpStatus.TOO_MANY_REQUESTS, e.getMessage()).problem();
        }
    }

    @GetMapping
    public ResponseEntity<?> list(@PathVariable("accountId") String accountId,
                                  @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        var allowed = turns.authorize(accountId, authorization);
        if (allowed.problem() != null) {
            return allowed.problem();
        }
        return ResponseEntity.ok(queue.list(accountId).stream().map(t -> TaskView.of(t, false, null)).toList());
    }

    @GetMapping("/{taskId}")
    public ResponseEntity<?> get(@PathVariable("accountId") String accountId, @PathVariable("taskId") String taskId,
                                 @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        var allowed = turns.authorize(accountId, authorization);
        if (allowed.problem() != null) {
            return allowed.problem();
        }
        return queue.get(accountId, taskId)
                .<ResponseEntity<?>>map(t -> ResponseEntity.ok(TaskView.of(t, true, null)))
                .orElseGet(() -> TurnController.refuse(HttpStatus.NOT_FOUND, "No task " + taskId + ".").problem());
    }

    @PostMapping("/{taskId}/cancel")
    public ResponseEntity<?> cancel(@PathVariable("accountId") String accountId, @PathVariable("taskId") String taskId,
                                    @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        var allowed = turns.authorize(accountId, authorization);
        if (allowed.problem() != null) {
            return allowed.problem();
        }
        return queue.cancel(accountId, taskId)
                .<ResponseEntity<?>>map(t -> ResponseEntity.accepted().body(TaskView.of(t, false, null)))
                .orElseGet(() -> TurnController.refuse(HttpStatus.NOT_FOUND, "No task " + taskId + ".").problem());
    }
}
