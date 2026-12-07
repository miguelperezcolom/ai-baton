package io.mateu.baton.claudecode.task;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Publishes {@link TaskEvent}s. {@link TaskQueue} tells it every change of a task ({@link #changed}),
 * from the one place a task is saved or updated, and this works out what happened by comparing it
 * with the task as it last saw it: a new state is {@code STARTED}, {@code PAUSED}, {@code DONE}…; a
 * new plan or step while it runs is {@code PROGRESS}; anything else (a tool, the history) is no
 * event.
 *
 * <p>Ordered: {@link #changed} is synchronized and numbers the events ({@link TaskEvent#seq}), and
 * each sink gets them, in that order, on its own single thread.
 */
@Component
@Slf4j
public class TaskEvents {

    private final List<Lane> sinks = new ArrayList<>();
    private final Map<String, Task> seen = new HashMap<>();
    private final Clock clock = Clock.systemUTC();
    private long seq;

    private record Lane(TaskEventSink sink, ExecutorService thread) {
    }

    @Autowired
    public TaskEvents(List<TaskEventSink> sinks) {
        for (var sink : sinks) {
            this.sinks.add(new Lane(sink, Executors.newSingleThreadExecutor(
                    Thread.ofVirtual().name("task-events-" + sink.getClass().getSimpleName()).factory())));
        }
    }

    /** Publishing nowhere: for a queue built by hand. */
    public static TaskEvents none() {
        return new TaskEvents(List.of());
    }

    /**
     * The task changed.
     *
     * @param before the task as it was, when this has not seen it yet (after a restart); null for a new one
     * @return the event published, or null when the change is none worth one
     */
    public synchronized TaskEvent changed(Task before, Task after) {
        if (after == null) {
            return null;
        }
        var previous = seen.getOrDefault(after.id(), before);
        var type = typeOf(previous, after);
        if (after.state().finished() && !(after.state() == Task.State.DONE && after.needsInput())) {
            seen.remove(after.id());
        } else {
            seen.put(after.id(), after);
        }
        if (type == null) {
            return null;
        }
        var event = TaskEvent.of(UUID.randomUUID().toString(), ++seq, type, after, clock.instant());
        for (var lane : sinks) {
            lane.thread().submit(() -> {
                try {
                    lane.sink().accept(event);
                } catch (RuntimeException e) {
                    log.warn("Task event {} {} could not be given to {}: {}", event.type(), event.taskId(),
                            lane.sink().getClass().getSimpleName(), e.toString());
                }
            });
        }
        return event;
    }

    /** The last event's number: 0 before any. */
    public synchronized long seq() {
        return seq;
    }

    static TaskEvent.Type typeOf(Task before, Task after) {
        if (before == null || before.state() != after.state()) {
            if (after.state() == Task.State.QUEUED && before != null && before.state() != Task.State.QUEUED) {
                return TaskEvent.Type.RESUMED;
            }
            return switch (after.state()) {
                case QUEUED -> TaskEvent.Type.QUEUED;
                case RUNNING -> TaskEvent.Type.STARTED;
                case PAUSED -> TaskEvent.Type.PAUSED;
                case DONE -> after.needsInput() ? TaskEvent.Type.NEEDS_INPUT : TaskEvent.Type.DONE;
                case FAILED -> TaskEvent.Type.FAILED;
                case CANCELLED -> TaskEvent.Type.CANCELLED;
                case INTERRUPTED -> TaskEvent.Type.INTERRUPTED;
            };
        }
        if (after.state() == Task.State.RUNNING && (!Objects.equals(before.done(), after.done())
                || !Objects.equals(before.total(), after.total()) || !Objects.equals(before.step(), after.step())
                || !before.steps().equals(after.steps()))) {
            return TaskEvent.Type.PROGRESS;
        }
        return null;
    }
}
