package io.mateu.baton.claudecode.web;

import io.mateu.baton.claudecode.task.Task;
import io.mateu.baton.claudecode.task.TaskQueue;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Background tasks of an account: {@code /accounts/{account}/tasks}. Same rule as a turn: the
 * caller's own token, and only the account's owner (or a service, when the account allows it).
 * An activity administrator ({@code baton.claude-code.activity-admin-role}) may also look at any
 * account's tasks and pause, resume or cancel them, and each of those is recorded in the task as
 * theirs; asking for a task and answering one stay the owner's.
 *
 * <ul>
 *   <li>{@code POST /tasks} {@code {"message", "model"?, "effort"?, "repository"?, "conversation"?, "systemPrompt"?,
 *       "agentId"?, "llmId"?, "llmModel"?}} queues one and answers at once (202) with it and how many are ahead.
 *       {@code repository} (one of the account's, by URL or directory) limits its work tree to that one.
 *       The owner's alone (or a service's, when the account allows it): never an activity administrator's.
 *       {@code model} and {@code effort} are Claude Code's ({@code --model}, {@code --effort}) for this
 *       task, the account's when absent; an unknown effort or a model that is not an alias or a model
 *       id is refused with 400. {@code llmId}/{@code llmModel} only say what usage is counted against;</li>
 *   <li>{@code GET /tasks} lists them, newest first, without their results;</li>
 *   <li>{@code GET /tasks/{id}} is one, with its result;</li>
 *   <li>{@code POST /tasks/{id}/cancel} cancels one waiting or paused, or stops one running;</li>
 *   <li>{@code POST /tasks/{id}/pause} sets one waiting aside, or stops one running at its next
 *       safe point, keeping its conversation;</li>
 *   <li>{@code POST /tasks/{id}/resume} {@code {"message"?}} queues a paused or interrupted one
 *       again, to continue its conversation (told "Carry on where you left off." by default);</li>
 *   <li>{@code POST /tasks/{id}/answer} {@code {"message"}} answers the question one ended with:
 *       queued again, to continue its conversation with the answer;</li>
 *   <li>{@code DELETE /tasks/{id}} removes one that has ended, and its work tree: what it did is
 *       committed to its branch, which is kept while it holds commits found on no other branch
 *       ({@code kept} says so). The owner's alone.</li>
 * </ul>
 *
 * A pause, resume or answer that does not fit the task's state is refused with 409.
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

    /**
     * @param model    Claude Code's model for this task; null for the account's
     * @param llmModel the model usage is counted against (the agent's). An agent from before
     *                 {@code effort} sent that one as {@code model}: with an {@code llmId} and no
     *                 {@code llmModel}, {@code model} is read so, as it was meant.
     */
    public record TaskRequest(String message, String conversation, String systemPrompt, String agentId,
                              String llmId, String model, String effort, String llmModel, String repository) {

        public TaskRequest(String message, String conversation, String systemPrompt, String agentId, String llmId,
                           String model) {
            this(message, conversation, systemPrompt, agentId, llmId, model, null, null, null);
        }

        public TaskRequest(String message, String conversation, String systemPrompt, String agentId, String llmId,
                           String model, String effort, String llmModel) {
            this(message, conversation, systemPrompt, agentId, llmId, model, effort, llmModel, null);
        }

        boolean legacy() {
            return llmId != null && llmModel == null;
        }

        String claudeModel() {
            return legacy() ? null : model;
        }

        String usageModel() {
            return legacy() ? model : llmModel;
        }
    }

    /** A removed task, and what of its work was kept: a worktree or a branch, one line each. */
    public record Removed(String id, String branch, List<String> kept) {
    }

    /** A resume's instruction or an answer. */
    public record FollowUp(String message) {
    }

    /**
     * A task as the API shows it: no system prompt, and the result and history only when asked for
     * one task. {@code done}/{@code total} are null while it has no plan.
     */
    public record TaskView(String id, String account, String owner, String state, String title, String conversation,
                           Instant created, Instant started, Instant ended, long seconds, String progress,
                           int toolsUsed, List<String> lastTools, String result, Integer ahead, Integer done,
                           Integer total, String step, boolean needsInput, String question, int runs,
                           Double costUsd, List<Task.Action> history, String model, String effort, String branch,
                           String repository, List<String> steps, String link, String source) {

        public static TaskView of(Task t, boolean withResult, Integer ahead) {
            var tools = t.tools();
            return new TaskView(t.id(), t.account(), t.owner(), t.state().name(), t.title(), t.conversation(),
                    t.created(), t.started(), t.ended(), t.took().toSeconds(), t.progress(), tools.size(),
                    tools.subList(Math.max(0, tools.size() - 10), tools.size()),
                    withResult ? t.result() : null, ahead, t.done(), t.total(), t.step(), t.needsInput(),
                    t.question(), t.runs(), t.totalCostUsd(), withResult ? t.history() : null, t.model(),
                    t.effort(), t.branch(), t.repository(), t.steps(),
                    t.origin() == null ? null : t.origin().link(), t.origin() == null ? null : t.origin().source());
        }
    }

    /** The most entries of a transcript one call returns. */
    static final int TRANSCRIPT_MAX = 2000;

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
                request.agentId(), request.llmId(), request.usageModel());
        try {
            var task = queue.submit(allowed.account(), origin, request.message(), request.conversation(),
                    request.systemPrompt(), request.claudeModel(), request.effort(), request.repository());
            return ResponseEntity.accepted().body(TaskView.of(task, false, queue.ahead(accountId, task)));
        } catch (TaskQueue.FullException e) {
            return TurnController.refuse(HttpStatus.TOO_MANY_REQUESTS, e.getMessage()).problem();
        } catch (IllegalArgumentException e) {
            return TurnController.refuse(HttpStatus.BAD_REQUEST, e.getMessage()).problem();
        }
    }

    @GetMapping
    public ResponseEntity<?> list(@PathVariable("accountId") String accountId,
                                  @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        var allowed = turns.authorize(accountId, authorization, true);
        if (allowed.problem() != null) {
            return allowed.problem();
        }
        return ResponseEntity.ok(queue.list(accountId).stream().map(t -> TaskView.of(t, false, null)).toList());
    }

    @GetMapping("/{taskId}")
    public ResponseEntity<?> get(@PathVariable("accountId") String accountId, @PathVariable("taskId") String taskId,
                                 @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        var allowed = turns.authorize(accountId, authorization, true);
        if (allowed.problem() != null) {
            return allowed.problem();
        }
        return queue.get(accountId, taskId)
                .<ResponseEntity<?>>map(t -> ResponseEntity.ok(TaskView.of(t, true, null)))
                .orElseGet(() -> notFound(taskId));
    }

    /**
     * What the task said and did, its last {@code limit} entries (300 unless asked, at most
     * {@value #TRANSCRIPT_MAX}), oldest first: seen by whoever may see the task.
     */
    @GetMapping("/{taskId}/transcript")
    public ResponseEntity<?> transcript(@PathVariable("accountId") String accountId,
                                        @PathVariable("taskId") String taskId,
                                        @RequestParam(value = "limit", defaultValue = "300") int limit,
                                        @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        var allowed = turns.authorize(accountId, authorization, true);
        if (allowed.problem() != null) {
            return allowed.problem();
        }
        if (queue.get(accountId, taskId).isEmpty()) {
            return notFound(taskId);
        }
        return ResponseEntity.ok(queue.transcript(accountId, taskId, Math.max(1, Math.min(limit, TRANSCRIPT_MAX))));
    }

    @PostMapping("/{taskId}/cancel")
    public ResponseEntity<?> cancel(@PathVariable("accountId") String accountId, @PathVariable("taskId") String taskId,
                                    @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        return act(accountId, taskId, authorization, true, actor -> queue.cancel(accountId, taskId, actor));
    }

    @PostMapping("/{taskId}/pause")
    public ResponseEntity<?> pause(@PathVariable("accountId") String accountId, @PathVariable("taskId") String taskId,
                                   @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        return act(accountId, taskId, authorization, true, actor -> queue.pause(accountId, taskId, actor));
    }

    @PostMapping("/{taskId}/resume")
    public ResponseEntity<?> resume(@PathVariable("accountId") String accountId, @PathVariable("taskId") String taskId,
                                    @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
                                    @RequestBody(required = false) FollowUp request) {
        return act(accountId, taskId, authorization, true,
                actor -> queue.resume(accountId, taskId, request == null ? null : request.message(), actor));
    }

    /** The owner's alone: an answer speaks for them, in their own Claude Code conversation. */
    @PostMapping("/{taskId}/answer")
    public ResponseEntity<?> answer(@PathVariable("accountId") String accountId, @PathVariable("taskId") String taskId,
                                    @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
                                    @RequestBody(required = false) FollowUp request) {
        if (request == null || request.message() == null || request.message().isBlank()) {
            var allowed = turns.authorize(accountId, authorization);
            return allowed.problem() != null ? allowed.problem()
                    : TurnController.refuse(HttpStatus.BAD_REQUEST, "An answer needs a message.").problem();
        }
        return act(accountId, taskId, authorization, false,
                actor -> queue.answer(accountId, taskId, request.message(), actor));
    }

    /** The owner's alone: it deletes the record of their task. */
    @DeleteMapping("/{taskId}")
    public ResponseEntity<?> remove(@PathVariable("accountId") String accountId, @PathVariable("taskId") String taskId,
                                    @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        var allowed = turns.authorize(accountId, authorization);
        if (allowed.problem() != null) {
            return allowed.problem();
        }
        try {
            return queue.remove(accountId, taskId, new TaskQueue.Actor(allowed.who(), allowed.admin()))
                    .<ResponseEntity<?>>map(r -> ResponseEntity.ok(new Removed(r.task().id(), r.task().branch(),
                            r.kept())))
                    .orElseGet(() -> notFound(taskId));
        } catch (TaskQueue.ConflictException e) {
            return TurnController.refuse(HttpStatus.CONFLICT, e.getMessage()).problem();
        }
    }

    private ResponseEntity<?> act(String accountId, String taskId, String authorization, boolean adminMay,
                                  java.util.function.Function<TaskQueue.Actor, Optional<Task>> action) {
        var allowed = turns.authorize(accountId, authorization, adminMay);
        if (allowed.problem() != null) {
            return allowed.problem();
        }
        try {
            return action.apply(new TaskQueue.Actor(allowed.who(), allowed.admin()))
                    .<ResponseEntity<?>>map(t -> ResponseEntity.accepted().body(TaskView.of(t, false,
                            t.state() == Task.State.QUEUED ? queue.ahead(accountId, t) : null)))
                    .orElseGet(() -> notFound(taskId));
        } catch (TaskQueue.ConflictException e) {
            return TurnController.refuse(HttpStatus.CONFLICT, e.getMessage()).problem();
        } catch (IllegalArgumentException e) {
            return TurnController.refuse(HttpStatus.BAD_REQUEST, e.getMessage()).problem();
        }
    }

    private static ResponseEntity<?> notFound(String taskId) {
        return TurnController.refuse(HttpStatus.NOT_FOUND, "No task " + taskId + ".").problem();
    }
}
