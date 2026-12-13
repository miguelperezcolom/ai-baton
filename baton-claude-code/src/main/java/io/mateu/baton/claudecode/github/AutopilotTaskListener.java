package io.mateu.baton.claudecode.github;

import io.mateu.baton.claudecode.account.AccountClient;
import io.mateu.baton.claudecode.task.TaskEvent;
import io.mateu.baton.claudecode.task.TaskEventSink;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * Tells the autopilot when a task ends, so that a finished plan is followed by its implementation.
 * The autopilot is looked up when the first event comes, not injected: it needs the task queue,
 * which needs the event sinks, this one included.
 */
@Component
@Slf4j
public class AutopilotTaskListener implements TaskEventSink {

    private final ObjectProvider<Autopilot> autopilot;
    private final AccountClient accounts;

    public AutopilotTaskListener(ObjectProvider<Autopilot> autopilot, AccountClient accounts) {
        this.autopilot = autopilot;
        this.accounts = accounts;
    }

    @Override
    public void accept(TaskEvent event) {
        if (event.type() != TaskEvent.Type.DONE) {
            return;
        }
        try {
            var account = accounts.get(event.account());
            if (account.github().on()) {
                autopilot.getObject().taskEnded(account, event.taskId());
            }
        } catch (Exception e) {
            log.warn("GitHub autopilot could not follow up task {} of {}: {}", event.taskId(), event.account(),
                    e.toString());
        }
    }
}
