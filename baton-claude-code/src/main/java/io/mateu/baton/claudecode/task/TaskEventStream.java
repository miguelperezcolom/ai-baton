package io.mateu.baton.claudecode.task;

import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;

/**
 * The live Activity: task events as server-sent events, to whoever is subscribed and may see that
 * task ({@code GET /activity/events}). Who may see which is decided when they subscribe, by the
 * same rule as {@code GET /activity}; this only applies it to each event.
 *
 * <p>It also keeps, per owner, the number of the last event of theirs ({@link #version}), so a page
 * that polls can ask "anything new?" for the price of a number.
 */
@Component
@Slf4j
public class TaskEventStream implements TaskEventSink {

    static final Duration TIMEOUT = Duration.ofMinutes(30);

    private record Subscriber(SseEmitter emitter, Predicate<TaskEvent> sees) {
    }

    private final Set<Subscriber> subscribers = ConcurrentHashMap.newKeySet();
    private final Map<String, Long> lastByOwner = new ConcurrentHashMap<>();
    private volatile long last;

    public TaskEventStream() {
        var timer = java.util.concurrent.Executors.newSingleThreadScheduledExecutor(r -> {
            var t = new Thread(r, "task-events-keep-alive");
            t.setDaemon(true);
            return t;
        });
        timer.scheduleWithFixedDelay(this::keepAlive, 20, 20, java.util.concurrent.TimeUnit.SECONDS);
    }

    /** A stream of the events {@code sees} lets through, until it is closed or times out. */
    public SseEmitter subscribe(Predicate<TaskEvent> sees) {
        var emitter = new SseEmitter(TIMEOUT.toMillis());
        var subscriber = new Subscriber(emitter, sees);
        subscribers.add(subscriber);
        emitter.onCompletion(() -> subscribers.remove(subscriber));
        emitter.onTimeout(() -> subscribers.remove(subscriber));
        emitter.onError(e -> subscribers.remove(subscriber));
        try {
            // At once, so a proxy passes the headers on and the browser knows it is connected.
            emitter.send(SseEmitter.event().comment("connected"));
        } catch (IOException | IllegalStateException e) {
            subscribers.remove(subscriber);
        }
        return emitter;
    }

    @Override
    public void accept(TaskEvent event) {
        last = event.seq();
        if (event.owner() != null) {
            lastByOwner.put(event.owner(), event.seq());
        }
        for (var subscriber : subscribers) {
            if (!subscriber.sees().test(event)) {
                continue;
            }
            try {
                subscriber.emitter().send(SseEmitter.event().id(String.valueOf(event.seq()))
                        .name(event.type().name()).data(event, MediaType.APPLICATION_JSON));
            } catch (IOException | IllegalStateException e) {
                subscribers.remove(subscriber);
            }
        }
    }

    /**
     * The number of the last event the caller would have seen: theirs (owner by username or subject),
     * or everyone's with {@code all}. It changes when, and only when, something they see changed.
     */
    public long version(boolean all, String username, String subject) {
        if (all) {
            return last;
        }
        return Math.max(username == null ? 0 : lastByOwner.getOrDefault(username, 0L),
                subject == null ? 0 : lastByOwner.getOrDefault(subject, 0L));
    }

    /** A comment now and then, so a proxy or a browser does not close a quiet stream. */
    void keepAlive() {
        for (var subscriber : subscribers) {
            try {
                subscriber.emitter().send(SseEmitter.event().comment("keep-alive"));
            } catch (IOException | IllegalStateException e) {
                subscribers.remove(subscriber);
            }
        }
    }

    int subscribers() {
        return subscribers.size();
    }
}
