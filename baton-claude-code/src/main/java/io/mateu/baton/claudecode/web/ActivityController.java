package io.mateu.baton.claudecode.web;

import io.mateu.baton.claudecode.task.Task;
import io.mateu.baton.claudecode.task.TaskQueue;
import io.mateu.baton.commons.security.Caller;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Agent activity: {@code GET /activity}, the caller's background tasks across all the Claude Code
 * accounts they own, newest first, with their progress and questions. What the console's
 * Activity page and nobody else needs, so it is one call however many accounts there are.
 *
 * <p><b>Privacy.</b> A task is the caller's when its account's owner is the caller (by username or
 * subject), whoever asked for it. {@code ?all=true} is every account's tasks, and only for the
 * activity administrators ({@code baton.claude-code.activity-admin-role}): anyone else gets 403,
 * not their own tasks, so a page never shows "everyone" when it is not. A service token sees
 * nothing here: it owns no account.
 *
 * <p>The tasks are acted on where they live: {@code /accounts/{account}/tasks/{id}/…}.
 */
@RestController
@Slf4j
public class ActivityController {

    private final TurnController turns;
    private final TaskQueue queue;

    public ActivityController(TurnController turns, TaskQueue queue) {
        this.turns = turns;
        this.queue = queue;
    }

    /**
     * @param admin whether the caller may see everyone's (and so ask for {@code all})
     * @param all   whether these are everyone's tasks
     */
    public record Activity(String user, boolean admin, boolean all, List<TaskController.TaskView> tasks) {
    }

    @GetMapping("/activity")
    public ResponseEntity<?> activity(@RequestParam(value = "all", defaultValue = "false") boolean all,
                                      @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        var who = turns.identify(authorization);
        if (who.problem() != null) {
            return who.problem();
        }
        var caller = who.caller();
        var admin = caller.hasRole(turns.activityAdminRole());
        if (all && !admin) {
            log.warn("Agent activity: {} asked for everyone's tasks without the {} role", who.who(),
                    turns.activityAdminRole());
            return TurnController.refuse(HttpStatus.FORBIDDEN, "Everyone's tasks are for activity administrators "
                    + "(role " + turns.activityAdminRole() + ") only.").problem();
        }
        var tasks = queue.all().stream()
                .filter(t -> all || owns(caller, t))
                .map(t -> TaskController.TaskView.of(t, false, null))
                .toList();
        return ResponseEntity.ok(new Activity(who.who(), admin, all, tasks));
    }

    static boolean owns(Caller caller, Task task) {
        var owner = task.owner();
        return owner != null && (owner.equals(caller.username()) || owner.equals(caller.subject()));
    }
}
