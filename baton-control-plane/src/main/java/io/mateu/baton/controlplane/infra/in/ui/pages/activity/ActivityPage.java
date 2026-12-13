package io.mateu.baton.controlplane.infra.in.ui.pages.activity;

import io.mateu.baton.controlplane.application.out.query.ClaudeCodeAccountQueryService;
import io.mateu.baton.controlplane.infra.out.claudecode.ClaudeCodeActivityClient;
import io.mateu.baton.controlplane.infra.out.claudecode.ClaudeCodeActivityClient.TaskView;
import io.mateu.uidl.annotations.Action;
import io.mateu.uidl.annotations.Colspan;
import io.mateu.uidl.annotations.Help;
import io.mateu.uidl.annotations.Hidden;
import io.mateu.uidl.annotations.Label;
import io.mateu.uidl.annotations.ReadOnly;
import io.mateu.uidl.annotations.Section;
import io.mateu.uidl.annotations.Stereotype;
import io.mateu.uidl.annotations.Title;
import io.mateu.uidl.annotations.Toolbar;
import io.mateu.uidl.annotations.Trigger;
import io.mateu.uidl.annotations.TriggerType;
import io.mateu.uidl.data.FieldStereotype;
import io.mateu.uidl.data.Message;
import io.mateu.uidl.data.NotificationVariant;
import io.mateu.uidl.data.State;
import io.mateu.uidl.interfaces.HttpRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Scope;
import org.springframework.stereotype.Service;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.function.Supplier;

/**
 * Agent activity: the background tasks of the person's own Claude Code accounts, how far along
 * each is and what it is doing, and Pause / Resume / Answer / Cancel. Modelled on a dashboard: one
 * summary row per task with its progress bar, the ones that need you first and highlighted, and
 * the chosen task's details below.
 *
 * <p><b>Whose.</b> Everything is read and done in baton-claude-code with the signed-in person's own
 * token ({@link ClaudeCodeActivityClient}), which is where the rule is enforced: their own
 * accounts' tasks; everyone's ("All agents") only for activity administrators, and then the
 * toggle shows.
 *
 * <p><b>Refresh.</b> Every {@value #REFRESH_MILLIS} ms a silent background action (Mateu's
 * self-rescheduling {@code OnSuccess} trigger) asks baton-claude-code "anything new?"
 * ({@code /activity/version}: the number of the last task event the person would see, one small
 * read). Only when it moved, or every {@value #QUIET_REFRESHES} quiet rounds (for the clocks), does
 * it read the tasks again. A refresh never fails, so the chain is never broken: a problem is shown
 * in the summary instead. Mateu has no clean way for the server to push field values into an open
 * page, so the page polls; the push itself is there for other clients, as server-sent events at
 * {@code /api/activity/events} (see {@code ActivityEventsController}).
 *
 * <p><b>Why HTML for the bars.</b> Mateu's {@code ProgressBar} is a component with a fixed place in
 * the page; this list grows and shrinks with every refresh, which only a field's value can do. So
 * the summary is a read-only HTML field (sanitised by Mateu) with the browser's own
 * {@code <progress>}, which also draws the indeterminate bar of a task running without a plan.
 */
@Service
@Scope("prototype")
@RequiredArgsConstructor
@Title("Agent activity")
@Trigger(type = TriggerType.OnLoad, actionId = "refresh")
@Trigger(type = TriggerType.OnSuccess, actionId = "refresh", calledActionId = "refresh",
        timeoutMillis = ActivityPage.REFRESH_MILLIS, background = true)
@Trigger(type = TriggerType.OnValueChange, actionId = "refresh", propertyName = "allAgents")
@Trigger(type = TriggerType.OnValueChange, actionId = "load", propertyName = "task")
@Trigger(type = TriggerType.OnValueChange, actionId = "accountChosen", propertyName = "newAccount")
public class ActivityPage {

    static final int REFRESH_MILLIS = 5_000;
    static final int QUIET_REFRESHES = 6;
    static final int RESULT_SHOWN = 4_000;
    /** Transcript entries read for the Conversation, the newest. */
    static final int CONVERSATION_ENTRIES = 300;
    /** Characters of a tool result shown; the transcript keeps up to 2000. */
    static final int TOOL_RESULT_SHOWN = 600;

    final ClaudeCodeActivityClient client;
    final ClaudeCodeAccountQueryService accounts;

    /** The effort a new task may ask for; empty for the account's. */
    public enum Effort { low, medium, high, xhigh, max }

    /** Whether the person may see everyone's: says baton-claude-code. */
    @Hidden
    boolean admin;

    /** The last task event this page has shown (baton-claude-code's {@code seq}); -1 for none yet. */
    @Hidden
    long seen = -1;

    /** Rounds since the tasks were last read. */
    @Hidden
    int quiet;

    /** What the page last read: the toggle and the task, so a change of either reads again. */
    @Hidden
    String shown;

    @Hidden("!state.admin")
    @Stereotype(FieldStereotype.toggle)
    @Label("All agents")
    @Help("Everyone's tasks, grouped by owner and account (activity administrators only). You may "
            + "pause, resume and cancel them; each is recorded in the task as yours. Answering stays the owner's.")
    boolean allAgents;

    @ReadOnly
    @Stereotype(FieldStereotype.html)
    @Colspan(2)
    @Label("")
    String summary;

    @Section("Details")
    @io.mateu.uidl.annotations.Lookup(search = ActivityTaskOptions.class, label = ActivityTaskOptions.class)
    @Help("The task to look at and act on. The ones that need you come first.")
    String task;

    @ReadOnly
    @Stereotype(FieldStereotype.html)
    @Colspan(2)
    @Label("")
    String details;

    @Stereotype(FieldStereotype.textarea)
    @Colspan(2)
    @Help("Answer: what to tell a task that needs you. Resume: an instruction (optional; empty means "
            + "\"Carry on where you left off.\").")
    String message;

    @Section("Conversation")
    @ReadOnly
    @Stereotype(FieldStereotype.html)
    @Colspan(2)
    @Label("")
    String conversation;

    @Section("New task")
    @io.mateu.uidl.annotations.Lookup(search = ActivityNewTaskOptions.class, label = ActivityNewTaskOptions.class)
    @Label("Account")
    @Help("One of your Claude Code accounts.")
    String newAccount;

    @io.mateu.uidl.annotations.Lookup(search = ActivityNewTaskOptions.class, label = ActivityNewTaskOptions.class)
    @Label("Repository")
    @Help("The one repository it works on, in a worktree of its own on branch baton/task-<id>. Empty: all of "
            + "the account's.")
    String newRepository;

    @Label("Model")
    @Help("opus, sonnet, haiku, fable or a full model id. Starts as the account's.")
    String newModel;

    @Label("Effort")
    @Help("Starts as the account's; empty for Claude Code's default.")
    Effort newEffort;

    @Stereotype(FieldStereotype.textarea)
    @Colspan(2)
    @Label("What to do")
    String newMessage;

    @Toolbar
    @Action(idempotent = true, background = true)
    public Object refresh(HttpRequest request) {
        try {
            var now = (allAgents ? "all:" : "own:") + task;
            var version = client.version(allAgents, bearer(request));
            if (version == seen && now.equals(shown) && ++quiet < QUIET_REFRESHES) {
                return new State(this);
            }
            seen = version;
            quiet = 0;
            var activity = client.activity(allAgents, bearer(request));
            admin = activity.admin();
            if (!admin) {
                allAgents = false;
            }
            var tasks = ordered(activity.tasks());
            summary = summaryHtml(tasks, allAgents);
            if (task == null || tasks.stream().noneMatch(t -> key(t).equals(task))) {
                task = tasks.isEmpty() ? null : key(tasks.getFirst());
            }
            details = task == null ? "" : detailsHtml(client.task(account(task), id(task), bearer(request)));
            conversation = conversationOf(request);
            shown = (allAgents ? "all:" : "own:") + task;
        } catch (ClaudeCodeActivityClient.RefusedException e) {
            seen = -1;
            if (allAgents) {
                allAgents = false;
            }
            summary = "<p style=\"color: var(--lumo-error-text-color)\">" + esc(e.getMessage()) + "</p>";
            details = "";
            conversation = "";
        }
        return new State(this);
    }

    /** Another task was chosen: its details. */
    @Action(idempotent = true)
    public Object load(HttpRequest request) {
        try {
            details = task == null ? "" : detailsHtml(client.task(account(task), id(task), bearer(request)));
            conversation = conversationOf(request);
        } catch (ClaudeCodeActivityClient.RefusedException e) {
            details = "<p>" + esc(e.getMessage()) + "</p>";
            conversation = "";
        }
        return new State(this);
    }

    /** The chosen task's conversation; a transcript that cannot be read does not hide its details. */
    private String conversationOf(HttpRequest request) {
        if (task == null) {
            return "";
        }
        try {
            return conversationHtml(client.transcript(account(task), id(task), CONVERSATION_ENTRIES, bearer(request)));
        } catch (ClaudeCodeActivityClient.RefusedException e) {
            return "<p><small>The conversation cannot be shown: " + esc(e.getMessage()) + "</small></p>";
        }
    }

    /** An account was chosen: its model and effort, and its repository when it has only one. */
    @Action(idempotent = true)
    public Object accountChosen(HttpRequest request) {
        var account = newAccount == null ? null
                : accounts.all().stream().filter(a -> a.id().equals(newAccount)).findFirst().orElse(null);
        if (account != null) {
            var s = account.settings();
            newModel = s.model();
            newEffort = s.effort() == null ? null : Effort.valueOf(s.effort());
            newRepository = s.repositories().size() == 1 ? s.repositories().getFirst() : null;
        }
        return new State(this);
    }

    /** Queues the task as {@code /task} does, then shows it. */
    @Toolbar
    @Action
    public Object newTask(HttpRequest request) {
        if (newAccount == null || newAccount.isBlank()) {
            return List.of(error("Choose the account first."));
        }
        if (newMessage == null || newMessage.isBlank()) {
            return List.of(error("Say what to do."));
        }
        try {
            var queued = client.submit(newAccount, newMessage.strip(), newRepository, newModel,
                    newEffort == null ? null : newEffort.name(), bearer(request));
            newMessage = null;
            allAgents = false;
            task = key(queued);
            seen = -1;
            refresh(request);
            task = key(queued);
            load(request);
            return List.of(new Message("Queued task " + queued.id() + ahead(queued)
                    + (queued.branch() == null ? "." : ", on branch " + queued.branch() + ".")), new State(this));
        } catch (ClaudeCodeActivityClient.RefusedException e) {
            return List.of(error(e.getMessage()));
        }
    }

    @Toolbar
    @Action
    public Object pause(HttpRequest request) {
        return act(request, () -> client.pause(account(task), id(task), bearer(request)), t ->
                "PAUSED".equals(t.state()) ? "Paused before it started." : "Pausing at its next safe point…");
    }

    @Toolbar
    @Action
    public Object resume(HttpRequest request) {
        var instruction = message;
        return act(request, () -> client.resume(account(task), id(task), instruction, bearer(request)),
                t -> "Resumed: queued again" + ahead(t) + ".");
    }

    @Toolbar
    @Action
    public Object answer(HttpRequest request) {
        if (message == null || message.isBlank()) {
            return List.of(error("Write the answer in the message box first."));
        }
        var text = message;
        return act(request, () -> client.answer(account(task), id(task), text, bearer(request)),
                t -> "Answer sent: it carries on" + ahead(t) + ".");
    }

    @Toolbar
    @Action(confirmationRequired = true, confirmationTitle = "Cancel this task?",
            confirmationMessage = "A running task is stopped; a waiting or paused one never runs again.")
    public Object cancel(HttpRequest request) {
        return act(request, () -> client.cancel(account(task), id(task), bearer(request)),
                t -> "CANCELLED".equals(t.state()) ? "Cancelled." : "Stopping it…");
    }

    @Toolbar
    @Action(confirmationRequired = true, confirmationTitle = "Remove this task?",
            confirmationMessage = "Only a task that has ended. Its record and work tree go; what it left uncommitted "
                    + "is committed to its branch, and the branch is kept while it holds work found on no other branch.")
    public Object remove(HttpRequest request) {
        if (task == null) {
            return List.of(error("Choose a task first."));
        }
        try {
            var removed = client.remove(account(task), id(task), bearer(request));
            task = null;
            message = null;
            seen = -1;
            refresh(request);
            var said = removed.kept() == null || removed.kept().isEmpty() ? "Removed, with its work tree."
                    : "Removed. Kept: " + String.join("; ", removed.kept());
            return List.of(new Message(said), new State(this));
        } catch (ClaudeCodeActivityClient.RefusedException e) {
            return List.of(error(e.getMessage()));
        }
    }

    private Object act(HttpRequest request, Supplier<TaskView> action,
                       java.util.function.Function<TaskView, String> said) {
        if (task == null) {
            return List.of(error("Choose a task first."));
        }
        try {
            var t = action.get();
            message = null;
            seen = -1;
            refresh(request);
            return List.of(new Message(said.apply(t)), new State(this));
        } catch (ClaudeCodeActivityClient.RefusedException e) {
            return List.of(error(e.getMessage()));
        }
    }

    // ---- what is shown -------------------------------------------------------------------------

    /** Needs you, then running, waiting, paused, then the ended ones; newest first within each. */
    static List<TaskView> ordered(List<TaskView> tasks) {
        return tasks.stream().sorted(Comparator.comparingInt(ActivityPage::rank)
                .thenComparing(TaskView::created, Comparator.nullsLast(Comparator.reverseOrder()))).toList();
    }

    private static int rank(TaskView t) {
        if (t.needsInput()) {
            return 0;
        }
        return switch (t.state()) {
            case "RUNNING" -> 1;
            case "QUEUED" -> 2;
            case "PAUSED", "INTERRUPTED" -> 3;
            default -> 4;
        };
    }

    static String summaryHtml(List<TaskView> tasks, boolean grouped) {
        if (tasks.isEmpty()) {
            return "<p>No tasks. Ask a Claude Code agent for one in the chat: <code>/task what to do</code>.</p>";
        }
        var out = new StringBuilder();
        var needYou = tasks.stream().filter(TaskView::needsInput).count();
        var running = tasks.stream().filter(t -> "RUNNING".equals(t.state())).count();
        out.append("<p style=\"margin:0 0 8px 0\"><b>").append(running).append(" running</b>")
                .append(needYou > 0 ? " · <b style=\"color: var(--lumo-warning-text-color, #b26b00)\">" + needYou
                        + " need" + (needYou == 1 ? "s" : "") + " you</b>" : "")
                .append(" · ").append(tasks.size()).append(" in all</p>");
        if (!grouped) {
            rows(out, tasks, false);
            return out.toString();
        }
        var groups = new LinkedHashMap<String, List<TaskView>>();
        tasks.stream().sorted(Comparator.comparing((TaskView t) -> String.valueOf(t.owner()))
                        .thenComparing(TaskView::account))
                .forEach(t -> groups.computeIfAbsent((t.owner() == null ? "(owner unknown)" : t.owner())
                        + " — " + t.account(), k -> new java.util.ArrayList<>()).add(t));
        groups.forEach((group, items) -> {
            out.append("<h4 style=\"margin:12px 0 4px 0\">").append(esc(group)).append("</h4>");
            rows(out, ordered(items), true);
        });
        return out.toString();
    }

    private static void rows(StringBuilder out, List<TaskView> tasks, boolean grouped) {
        out.append("<div style=\"display:grid; gap:4px\">");
        for (var t : tasks) {
            var highlight = t.needsInput()
                    ? "background: var(--lumo-warning-color-10pct, #fff4e0); border-left: 4px solid var(--lumo-warning-color, #e8a100);"
                    : "border-left: 4px solid transparent;";
            out.append("<div style=\"display:grid; grid-template-columns: minmax(12rem,3fr) 8rem minmax(9rem,2fr) "
                            + "minmax(10rem,3fr) 5rem; gap:12px; align-items:center; padding:6px 8px; "
                            + "border-radius:6px; ").append(highlight).append("\">")
                    .append("<span><b>").append(esc(t.title())).append("</b><br><small style=\"opacity:.7\">")
                    .append(esc(t.id())).append(grouped ? "" : " · " + esc(t.account())).append("</small></span>")
                    .append("<span>").append(badge(t)).append("</span>")
                    .append("<span>").append(bar(t)).append("</span>")
                    .append("<span style=\"overflow:hidden; text-overflow:ellipsis\">").append(esc(now(t))).append("</span>")
                    .append("<span style=\"text-align:right\">").append(elapsed(t.seconds())).append("</span>")
                    .append("</div>");
        }
        out.append("</div>");
    }

    /** The browser's own bar: indeterminate while running without a plan. */
    static String bar(TaskView t) {
        if (t.total() != null && t.total() > 0) {
            int done = Math.max(0, Math.min(t.total(), t.done() == null ? 0 : t.done()));
            return "<progress style=\"width:75%\" value=\"" + done + "\" max=\"" + t.total() + "\"></progress> <small>"
                    + done + "/" + t.total() + "</small>";
        }
        return switch (t.state()) {
            case "RUNNING" -> "<progress style=\"width:75%\"></progress>";
            case "DONE" -> "<progress style=\"width:75%\" value=\"1\" max=\"1\"></progress>";
            default -> "<progress style=\"width:75%\" value=\"0\" max=\"1\"></progress>";
        };
    }

    static String badge(TaskView t) {
        var tone = t.needsInput() ? "warning" : switch (t.state()) {
            case "RUNNING" -> "primary";
            case "DONE" -> "success";
            case "FAILED", "INTERRUPTED" -> "error";
            default -> "contrast";
        };
        return "<span style=\"padding:2px 8px; border-radius:999px; font-size:var(--lumo-font-size-s, 13px); "
                + "background: var(--lumo-" + tone + "-color-10pct); color: var(--lumo-" + tone
                + "-text-color, inherit)\">" + stateLabel(t) + "</span>";
    }

    static String stateLabel(TaskView t) {
        if (t.needsInput()) {
            return "needs you";
        }
        return t.state().toLowerCase(Locale.ROOT);
    }

    /** What it is on: its step, or its last tool, or why it waits. */
    static String now(TaskView t) {
        if (t.needsInput()) {
            return t.question() == null ? "" : firstLine(t.question());
        }
        if ("RUNNING".equals(t.state()) || "PAUSED".equals(t.state())) {
            if (t.progress() != null && t.progress().startsWith("Paus")) {
                return t.progress();
            }
            return t.step() != null ? t.step() : t.progress() == null ? "" : t.progress();
        }
        if ("QUEUED".equals(t.state())) {
            return "Waiting for its turn";
        }
        return t.step() == null ? "" : t.step();
    }

    static String detailsHtml(TaskView t) {
        var out = new StringBuilder();
        out.append("<h3 style=\"margin:0 0 4px 0\">").append(esc(t.title())).append("</h3>")
                .append("<p style=\"margin:0 0 8px 0\">").append(badge(t)).append(" &nbsp;")
                .append(bar(t)).append("</p>")
                .append("<p style=\"margin:0 0 8px 0\"><small>Task <code>").append(esc(t.id()))
                .append("</code> · account <code>").append(esc(t.account())).append("</code> · owner ")
                .append(esc(String.valueOf(t.owner()))).append(" · ").append(elapsed(t.seconds()))
                .append(" since it started · ").append(t.runs()).append(t.runs() == 1 ? " run" : " runs")
                .append(" · ").append(t.toolsUsed()).append(" tool uses")
                .append(t.costUsd() == null ? "" : String.format(Locale.ROOT, " · $%.2f", t.costUsd()))
                .append("</small></p>")
                .append("<p style=\"margin:0 0 8px 0\"><small>Model <code>")
                .append(t.model() == null ? "account's" : esc(t.model())).append("</code> · effort <code>")
                .append(t.effort() == null ? "account's" : esc(t.effort())).append("</code>")
                .append(t.branch() == null ? " · in the account's work tree"
                        : " · branch <code>" + esc(t.branch()) + "</code>")
                .append(t.repository() == null ? "" : " · repository <code>" + esc(t.repository()) + "</code>")
                .append("</small></p>");
        if (t.link() != null && t.link().startsWith("https://")) {
            out.append("<p style=\"margin:0 0 8px 0\"><small>From <a href=\"").append(esc(t.link()))
                    .append("\" target=\"_blank\" rel=\"noopener noreferrer\">")
                    .append(esc(t.source() == null || t.source().isBlank() ? t.link() : t.source()))
                    .append("</a></small></p>");
        }
        out.append(checklist(t));
        if (t.step() != null) {
            out.append("<p style=\"margin:0 0 4px 0\"><b>Step:</b> ").append(esc(t.step())).append("</p>");
        }
        if (t.progress() != null && !t.state().equals("DONE")) {
            out.append("<p style=\"margin:0 0 4px 0\"><b>Now:</b> ").append(esc(t.progress())).append("</p>");
        }
        if (t.needsInput() && t.question() != null) {
            out.append("<div style=\"padding:8px; border-radius:6px; background: var(--lumo-warning-color-10pct, #fff4e0); "
                            + "border-left: 4px solid var(--lumo-warning-color, #e8a100); white-space: pre-wrap\"><b>It asks:</b> ")
                    .append(esc(t.question())).append("</div><p><small>Write the answer below and press Answer: it carries on in "
                            + "the same conversation.</small></p>");
        }
        if (t.lastTools() != null && !t.lastTools().isEmpty()) {
            out.append("<p style=\"margin:8px 0 2px 0\"><b>Last tools</b></p><ul style=\"margin:0\">");
            for (var tool : t.lastTools().reversed()) {
                out.append("<li><code>").append(esc(tool)).append("</code></li>");
            }
            out.append("</ul>");
        }
        if (t.result() != null && !t.result().isBlank() && !t.needsInput()) {
            var result = t.result().length() > RESULT_SHOWN ? t.result().substring(0, RESULT_SHOWN) + "…" : t.result();
            out.append("<p style=\"margin:8px 0 2px 0\"><b>").append("DONE".equals(t.state()) ? "Result" : "Last word")
                    .append("</b></p><div style=\"white-space: pre-wrap\">").append(esc(result)).append("</div>");
        }
        if (t.history() != null && !t.history().isEmpty()) {
            out.append("<p style=\"margin:8px 0 2px 0\"><b>History</b></p><ul style=\"margin:0\">");
            for (var a : t.history()) {
                out.append("<li>").append(esc(a.at())).append(" — ").append(esc(a.what())).append(" by ")
                        .append(esc(a.who())).append(a.admin() ? " (activity administrator)" : "")
                        .append(a.note() == null ? "" : ": " + esc(a.note())).append("</li>");
            }
            out.append("</ul>");
        }
        return out.toString();
    }

    /**
     * What the task was told, wrote and did, newest first: each run starts with what it was told, and
     * ends with its answer (or why it failed). Tool results are cut short.
     */
    static String conversationHtml(List<ClaudeCodeActivityClient.Entry> entries) {
        if (entries == null || entries.isEmpty()) {
            return "<p><small>Nothing recorded yet. Tasks keep what they say and do from their next run on.</small></p>";
        }
        var out = new StringBuilder("<p style=\"margin:0 0 6px 0\"><small>Newest first · the last ")
                .append(entries.size()).append(entries.size() == 1 ? " entry" : " entries")
                .append(" · secrets are taken out before anything is kept</small></p>")
                .append("<div style=\"display:grid; gap:6px\">");
        for (var e : entries.reversed()) {
            var tone = e.error() ? "error" : switch (String.valueOf(e.kind())) {
                case "PROMPT" -> "primary";
                case "RESULT" -> "success";
                case "FAILURE" -> "error";
                default -> "contrast";
            };
            var text = e.text() == null ? "" : e.text();
            if ("TOOL_RESULT".equals(e.kind()) && text.length() > TOOL_RESULT_SHOWN) {
                text = text.substring(0, TOOL_RESULT_SHOWN) + "…";
            }
            out.append("<div style=\"padding:4px 8px; border-left: 3px solid var(--lumo-").append(tone)
                    .append("-color-50pct, #ccc)\"><small style=\"opacity:.7\">").append(esc(time(e.at())))
                    .append(" · run ").append(e.run()).append(" · ").append(kindLabel(e)).append("</small>");
            if ("TOOL".equals(e.kind())) {
                out.append("<div><code>").append(esc(text)).append("</code></div>");
            } else if ("TOOL_RESULT".equals(e.kind())) {
                out.append("<div style=\"white-space: pre-wrap; font-family: monospace; font-size: var(--lumo-font-size-xs, 12px); "
                        + "opacity:.85\">").append(esc(text)).append("</div>");
            } else {
                out.append("<div style=\"white-space: pre-wrap\">").append(esc(text)).append("</div>");
            }
            out.append("</div>");
        }
        return out.append("</div>").toString();
    }

    private static String kindLabel(ClaudeCodeActivityClient.Entry e) {
        return switch (String.valueOf(e.kind())) {
            case "PROMPT" -> "<b>told</b>";
            case "TEXT" -> "<b>said</b>";
            case "TOOL" -> "<b>used</b> " + esc(e.tool());
            case "TOOL_RESULT" -> e.error() ? "<b>tool failed</b>" : "tool result";
            case "RESULT" -> e.error() ? "<b>ended with an error</b>" : "<b>answered</b>";
            case "FAILURE" -> "<b>failed</b>";
            default -> esc(e.kind());
        };
    }

    /** {@code 2026-12-13T10:15:30.123Z} as {@code 2026-12-13 10:15:30}. */
    static String time(String iso) {
        if (iso == null) {
            return "";
        }
        var s = iso.replace('T', ' ');
        var dot = s.indexOf('.');
        return dot > 0 ? s.substring(0, dot) : s.endsWith("Z") ? s.substring(0, s.length() - 1) : s;
    }

    /** The plan's steps, when the task named them: done, the current one, still to do. */
    static String checklist(TaskView t) {
        if (t.steps() == null || t.steps().isEmpty()) {
            return "";
        }
        int done = t.done() == null ? 0 : t.done();
        var going = "RUNNING".equals(t.state()) || "PAUSED".equals(t.state());
        var out = new StringBuilder("<ul style=\"list-style:none; padding-left:0; margin:0 0 8px 0\">");
        for (int i = 0; i < t.steps().size(); i++) {
            var name = esc(t.steps().get(i));
            if (i < done) {
                out.append("<li>✅ <span style=\"opacity:.7\">").append(name).append("</span></li>");
            } else if (i == done && going) {
                out.append("<li>▶ <b>").append(name).append("</b></li>");
            } else {
                out.append("<li>◻ ").append(name).append("</li>");
            }
        }
        return out.append("</ul>").toString();
    }

    static String elapsed(long seconds) {
        if (seconds < 60) {
            return seconds + " s";
        }
        if (seconds < 3600) {
            return seconds / 60 + " min";
        }
        return seconds / 3600 + " h " + (seconds % 3600) / 60 + " min";
    }

    private static String ahead(TaskView t) {
        return t.ahead() == null || t.ahead() == 0 ? ", it starts now" : ", " + t.ahead() + " ahead of it";
    }

    private static String firstLine(String s) {
        var line = s.strip().lines().findFirst().orElse("");
        return line.length() > 140 ? line.substring(0, 139) + "…" : line;
    }

    static String esc(String s) {
        if (s == null) {
            return "";
        }
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
                .replace("'", "&#39;");
    }

    static String key(TaskView t) {
        return t.account() + "/" + t.id();
    }

    private static String account(String key) {
        return key == null || !key.contains("/") ? null : key.substring(0, key.indexOf('/'));
    }

    private static String id(String key) {
        return key == null || !key.contains("/") ? null : key.substring(key.indexOf('/') + 1);
    }

    private static Message error(String text) {
        return Message.builder().variant(NotificationVariant.error).title("Not done").text(text).duration(10000).build();
    }

    static String bearer(HttpRequest request) {
        return request == null ? null : request.getHeaderValue("Authorization");
    }
}
