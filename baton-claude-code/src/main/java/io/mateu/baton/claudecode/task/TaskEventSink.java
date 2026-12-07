package io.mateu.baton.claudecode.task;

/**
 * Where task events go: any bean that implements it gets every event, in the order they happened,
 * on a thread of its own, so a slow sink (a webhook) never holds up another (the live stream) nor
 * the task. A sink that throws is logged and goes on getting the next ones.
 */
public interface TaskEventSink {

    void accept(TaskEvent event);
}
