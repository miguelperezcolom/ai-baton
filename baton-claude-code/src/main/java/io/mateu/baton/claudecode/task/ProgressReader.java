package io.mateu.baton.claudecode.task;

import io.mateu.baton.claudecode.run.TaskTools;
import io.mateu.baton.claudecode.run.TurnEvent;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.List;

/**
 * Reads a run's progress from the tool calls that say how the work goes ({@link TurnEvent.Signal}):
 *
 * <ul>
 *   <li>Baton's {@code report_progress}: {@code done}, {@code total}, {@code step} and, when given,
 *       {@code steps} (the plan's step names), as said;</li>
 *   <li>Claude Code's {@code TodoWrite}: the whole list each time; done = the completed items,
 *       step = the one in progress;</li>
 *   <li>Claude Code's {@code TaskCreate}/{@code TaskUpdate}: one item at a time, numbered from 1
 *       in the order they were created, as Claude Code numbers them;</li>
 *   <li>Baton's {@code needs_input}: the question.</li>
 * </ul>
 *
 * One per run. Anything it cannot read is ignored: a bar that does not move is better than a
 * task that fails because a tool's input changed shape.
 */
final class ProgressReader {

    /** {@code steps}: the names of the plan's steps when the call gave them; null when it did not. */
    record Reading(Integer done, Integer total, String step, List<String> steps) {

        Reading(Integer done, Integer total, String step) {
            this(done, total, step, null);
        }
    }

    private static final int STEPS_KEPT = 30;

    private record Item(String subject, String activeForm, String status) {
    }

    private final List<Item> items = new ArrayList<>();
    private String question;

    /** The progress after this signal, or null when it says nothing about progress. */
    Reading read(TurnEvent.Signal signal) {
        var in = signal.input();
        try {
            return switch (signal.tool()) {
                case TaskTools.REPORT_PROGRESS -> reported(in);
                case TaskTools.NEEDS_INPUT -> {
                    var q = in.path("question").asString("").strip();
                    if (!q.isEmpty()) {
                        question = q;
                    }
                    yield null;
                }
                case "TodoWrite" -> {
                    items.clear();
                    for (var todo : in.path("todos")) {
                        items.add(new Item(todo.path("content").asString(""), todo.path("activeForm").asString(""),
                                todo.path("status").asString("pending")));
                    }
                    yield fromItems();
                }
                case "TaskCreate" -> {
                    items.add(new Item(in.path("subject").asString(""), in.path("activeForm").asString(""), "pending"));
                    yield fromItems();
                }
                case "TaskUpdate" -> {
                    int i = Integer.parseInt(in.path("taskId").asString("0").strip()) - 1;
                    if (i < 0 || i >= items.size()) {
                        yield null;
                    }
                    var old = items.get(i);
                    items.set(i, new Item(in.path("subject").asString(old.subject()),
                            in.path("activeForm").asString(old.activeForm()), in.path("status").asString(old.status())));
                    yield fromItems();
                }
                default -> null;
            };
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** The question it asked with {@code needs_input}, if it did. */
    String question() {
        return question;
    }

    private static Reading reported(JsonNode in) {
        int total = in.path("total").asInt(-1);
        int done = in.path("done").asInt(-1);
        if (total < 1 || done < 0) {
            return null;
        }
        var step = in.path("step").asString("").strip();
        List<String> steps = null;
        if (in.path("steps").isArray()) {
            var named = new ArrayList<String>();
            for (var s : in.path("steps")) {
                var name = s.asString("").strip();
                if (!name.isEmpty() && named.size() < STEPS_KEPT) {
                    named.add(cut(name));
                }
            }
            steps = named.isEmpty() ? null : List.copyOf(named);
        }
        return new Reading(Math.min(done, total), total, step.isEmpty() ? null : cut(step), steps);
    }

    private Reading fromItems() {
        var live = items.stream().filter(i -> !"deleted".equals(i.status())).toList();
        if (live.isEmpty()) {
            return null;
        }
        int done = (int) live.stream().filter(i -> "completed".equals(i.status())).count();
        var now = live.stream().filter(i -> "in_progress".equals(i.status())).findFirst()
                .or(() -> live.stream().filter(i -> !"completed".equals(i.status())).findFirst())
                .map(i -> i.activeForm().isBlank() ? i.subject() : i.activeForm())
                .orElse(null);
        var steps = live.stream().limit(STEPS_KEPT).map(i -> cut(i.subject().isBlank() ? i.activeForm() : i.subject()))
                .toList();
        return new Reading(done, live.size(), now == null ? null : cut(now), steps);
    }

    private static String cut(String s) {
        s = s.replaceAll("\\s+", " ");
        return s.length() > 160 ? s.substring(0, 159) + "…" : s;
    }
}
