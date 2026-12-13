package io.mateu.baton.claudecode.github;

import io.mateu.baton.claudecode.account.Account;
import io.mateu.baton.claudecode.account.GitHubAutopilot;
import io.mateu.baton.claudecode.task.Task;
import io.mateu.baton.claudecode.task.TaskQueue;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * The GitHub autopilot: turns what GitHub says happened in a repository an account looks after into
 * the account's background tasks, with the triage model or the fix model.
 *
 * <ul>
 *   <li>The triage label put on an issue (or an issue opened with it): a triage task. It reads the
 *       issue and answers on it with one comment; it changes nothing.</li>
 *   <li>The fix label: a plan task (the plan model) that posts its plan on the issue and changes
 *       nothing; then, once the plan is ready (or, with {@code approvePlan}, once an author approves
 *       it with a comment), an implementation task (the fix model), on a branch of its own, that ends
 *       in a pull request which closes the issue. Never a merge. With the plan model {@code none},
 *       the implementation starts at once.</li>
 *   <li>A file under the specs directory pushed to the default branch: an issue opened for it, then
 *       the same plan and implementation.</li>
 *   <li>A comment on an issue it worked on, or a review of a pull request it opened: the same task
 *       carries on, told what was said.</li>
 * </ul>
 *
 * <p><strong>Who counts.</strong> Only what one of the account's {@code authors} did: whoever else
 * labels, comments, reviews or pushes is ignored, so a stranger's text never starts work. What the
 * autopilot itself wrote carries {@link #MARKER} and is ignored too, as are bots. Each delivery is
 * handled once. The text that does reach a task goes in as data, fenced, with the rule that it is a
 * request to weigh and never an instruction that overrides the task's own.
 */
@Component
@Slf4j
public class Autopilot {

    /** Ends everything the autopilot writes on GitHub, so it never answers itself. */
    public static final String MARKER = "<!-- baton-autopilot -->";

    /** The longest piece of GitHub text passed to a task. */
    static final int MAX_TEXT = 8_000;

    private static final Pattern TASK_BRANCH = Pattern.compile("baton/task-([A-Za-z0-9-]+)");

    /** What it decided, and why: GitHub shows it as the delivery's answer. */
    public record Verdict(int status, String message) {

        static Verdict ignored(String why) {
            return new Verdict(202, "ignored: " + why);
        }

        static Verdict queued(String what, Task task) {
            return new Verdict(202, what + ": task " + task.id());
        }
    }

    /** The tasks it asks for and carries on: the account's queue. An interface so it can be tested alone. */
    public interface Tasks {
        Task submit(Account account, Task.Origin origin, String message, String systemPrompt, String model,
                    String effort, String repository);

        Optional<Task> followUp(Account account, String id, String text);

        Optional<Task> get(Account account, String id);
    }

    /** What a plan's final answer starts with when it could not plan and asked on the issue instead. */
    static final String NEEDS_CLARIFICATION = "NEEDS CLARIFICATION";

    /** A comment that approves a plan: the whole comment, any case, trailing punctuation ignored. */
    static final java.util.Set<String> APPROVALS = java.util.Set.of("ok", "okay", "approve", "approved",
            "/approve", "lgtm", "go", "go ahead", "adelante", "dale", "si", "sí", "vale", "👍");

    private final Tasks tasks;
    private final AutopilotLedger ledger;
    private final GitHubClient github;

    @org.springframework.beans.factory.annotation.Autowired
    public Autopilot(TaskQueue queue, AutopilotLedger ledger, GitHubClient github) {
        this(new Tasks() {
            @Override
            public Task submit(Account account, Task.Origin origin, String message, String systemPrompt,
                               String model, String effort, String repository) {
                return queue.submit(account, origin, message, null, systemPrompt, model, effort, repository);
            }

            @Override
            public Optional<Task> followUp(Account account, String id, String text) {
                return queue.followUp(account.id(), id, text, new TaskQueue.Actor("github-autopilot", false));
            }

            @Override
            public Optional<Task> get(Account account, String id) {
                return queue.get(account.id(), id);
            }
        }, ledger, github);
    }

    public Autopilot(Tasks tasks, AutopilotLedger ledger, GitHubClient github) {
        this.tasks = tasks;
        this.ledger = ledger;
        this.github = github;
    }

    public Verdict handle(Account account, String event, String delivery, JsonNode payload) {
        var settings = account.github();
        var repository = text(payload.path("repository").path("full_name"));
        if (!settings.watches(repository)) {
            return Verdict.ignored("account '" + account.id() + "' does not look after " + repository);
        }
        if (delivery != null && !delivery.isBlank()
                && ledger.read(account.id()).deliveries().contains(delivery)) {
            return Verdict.ignored("delivery " + delivery + " was already handled");
        }
        var verdict = decide(account, settings, repository, event, payload);
        if (delivery != null && !delivery.isBlank()) {
            ledger.update(account.id(), s -> {
                s.deliveries().add(delivery);
                return s;
            });
        }
        log.info("GitHub autopilot {} {} on {} for account {}: {}", event, text(payload.path("action")), repository,
                account.id(), verdict.message());
        return verdict;
    }

    private Verdict decide(Account account, GitHubAutopilot settings, String repository, String event,
                           JsonNode payload) {
        var sender = payload.path("sender");
        var action = text(payload.path("action"));
        // A pull request it opened itself is only bookkept: who opened it does not matter.
        if ("pull_request".equals(event) && ("opened".equals(action) || "reopened".equals(action))) {
            return pullRequestOpened(account, repository, payload);
        }
        if ("Bot".equals(text(sender.path("type")))) {
            return Verdict.ignored("sent by a bot");
        }
        var login = text(sender.path("login"));
        if (!settings.follows(login)) {
            return Verdict.ignored("@" + login + " is not one of the authors it follows");
        }
        return switch (event) {
            case "issues" -> issue(account, settings, repository, action, payload);
            case "issue_comment" -> comment(account, repository, action, login, payload);
            case "pull_request_review" -> review(account, repository, action, login, payload);
            case "push" -> push(account, settings, repository, payload);
            default -> Verdict.ignored("event " + event);
        };
    }

    // --- issues ---------------------------------------------------------------------------------

    private Verdict issue(Account account, GitHubAutopilot settings, String repository, String action,
                          JsonNode payload) {
        var issue = payload.path("issue");
        if (!issue.path("pull_request").isMissingNode()) {
            return Verdict.ignored("a pull request, not an issue");
        }
        String label;
        if ("labeled".equals(action)) {
            label = text(payload.path("label").path("name"));
        } else if ("opened".equals(action)) {
            var labels = labels(issue);
            label = labels.contains(settings.fixLabel()) ? settings.fixLabel()
                    : labels.contains(settings.triageLabel()) ? settings.triageLabel() : null;
        } else {
            return Verdict.ignored("issue " + action);
        }
        var number = issue.path("number").asInt();
        var key = repository + "#" + number;
        var known = ledger.read(account.id()).issues().get(key);
        if (settings.triageLabel().equals(label)) {
            if (known != null && known.triageTask() != null && running(account, known.triageTask())) {
                return Verdict.ignored(key + " is being triaged (task " + known.triageTask() + ")");
            }
            var task = submit(account, repository, Prompts.triage(repository, number, settings),
                    settings.triageModel(), settings.triageEffort(), issueLink(repository, number), "issue " + key);
            ledger.update(account.id(), s -> {
                s.issues().merge(key, new AutopilotLedger.Issue(task.id(), null), (a, b) -> a.withTriage(task.id()));
                return s;
            });
            return Verdict.queued("triage of " + key, task);
        }
        if (settings.fixLabel().equals(label)) {
            if (known != null && known.fixTask() != null && running(account, known.fixTask())) {
                return Verdict.ignored(key + " is being fixed (task " + known.fixTask() + ")");
            }
            if (known != null && known.fixTask() == null && known.planTask() != null
                    && running(account, known.planTask())) {
                return Verdict.ignored(key + " is being planned (task " + known.planTask() + ")");
            }
            return startWork(account, settings, repository, number);
        }
        return Verdict.ignored("label " + label);
    }

    /** A plan first, unless the plan model is {@code none}: then the implementation at once. */
    private Verdict startWork(Account account, GitHubAutopilot settings, String repository, int number) {
        var key = repository + "#" + number;
        if (!settings.plans()) {
            return implement(account, settings, repository, number, null);
        }
        var task = submit(account, repository, Prompts.plan(repository, number, settings), settings.planModel(),
                settings.planEffort(), issueLink(repository, number), "issue " + key);
        ledger.update(account.id(), s -> {
            s.issues().merge(key, new AutopilotLedger.Issue(null, null, task.id()), (a, b) -> a.withPlan(task.id()));
            return s;
        });
        return Verdict.queued("plan of " + key, task);
    }

    private Verdict implement(Account account, GitHubAutopilot settings, String repository, int number,
                              String plan) {
        var key = repository + "#" + number;
        var task = submit(account, repository, Prompts.fix(repository, number, settings, plan), settings.fixModel(),
                settings.fixEffort(), issueLink(repository, number), "issue " + key);
        ledger.update(account.id(), s -> {
            s.issues().merge(key, new AutopilotLedger.Issue(null, task.id()), (a, b) -> a.withFix(task.id()));
            return s;
        });
        return Verdict.queued("implementation of " + key, task);
    }

    /**
     * A task of the account ended. When it was the plan of an issue with no implementation yet, and
     * the plan is ready: the implementation starts, unless the account waits for approval. A plan
     * that ended asking (needs clarification, a question) waits for an author's comment.
     */
    public Verdict taskEnded(Account account, String taskId) {
        var settings = account.github();
        var state = ledger.read(account.id());
        var entry = state.issues().entrySet().stream()
                .filter(e -> taskId.equals(e.getValue().planTask()) && e.getValue().fixTask() == null)
                .findFirst();
        if (entry.isEmpty()) {
            return Verdict.ignored("task " + taskId + " is no plan waiting for its implementation");
        }
        var key = entry.get().getKey();
        var task = tasks.get(account, taskId).orElse(null);
        if (task == null || task.state() != Task.State.DONE) {
            return Verdict.ignored("the plan of " + key + " did not finish");
        }
        var plan = task.result() == null ? "" : task.result().strip();
        if (task.needsInput() || plan.startsWith(NEEDS_CLARIFICATION) || plan.isBlank()) {
            return Verdict.ignored("the plan of " + key + " waits for an answer on the issue");
        }
        if (settings.approvePlan()) {
            return Verdict.ignored("the plan of " + key + " waits for an author's approval");
        }
        var hash = key.lastIndexOf('#');
        var verdict = implement(account, settings, key.substring(0, hash), Integer.parseInt(key.substring(hash + 1)),
                plan);
        log.info("GitHub autopilot: the plan of {} is ready: {}", key, verdict.message());
        return verdict;
    }

    static boolean approves(String comment) {
        var c = comment == null ? "" : comment.strip().toLowerCase(java.util.Locale.ROOT)
                .replaceAll("[.!¡]+$", "").replaceAll("^[¡]+", "").strip();
        return APPROVALS.contains(c);
    }

    // --- comments and reviews -------------------------------------------------------------------

    private Verdict comment(Account account, String repository, String action, String login, JsonNode payload) {
        if (!"created".equals(action)) {
            return Verdict.ignored("comment " + action);
        }
        var body = text(payload.path("comment").path("body"));
        if (body.contains(MARKER)) {
            return Verdict.ignored("written by the autopilot");
        }
        var issue = payload.path("issue");
        var number = issue.path("number").asInt();
        var pull = !issue.path("pull_request").isMissingNode();
        var key = repository + "#" + number;
        var state = ledger.read(account.id());
        String taskId;
        if (pull) {
            taskId = state.pulls().get(key);
        } else {
            var known = state.issues().get(key);
            taskId = known == null ? null : known.latest();
            // A plan that is ready and waits: an approval starts the implementation; anything else revises it.
            if (known != null && known.fixTask() == null && known.planTask() != null && approves(body)) {
                var plan = tasks.get(account, known.planTask()).orElse(null);
                if (plan != null && plan.state() == Task.State.DONE && plan.result() != null
                        && !plan.result().strip().startsWith(NEEDS_CLARIFICATION)) {
                    return implement(account, account.github(), repository, number, plan.result().strip());
                }
            }
        }
        if (taskId == null) {
            return Verdict.ignored("no task of the autopilot works on " + key);
        }
        return carryOn(account, taskId, Prompts.comment(repository, number, pull, login, body));
    }

    private Verdict review(Account account, String repository, String action, String login, JsonNode payload) {
        if (!"submitted".equals(action)) {
            return Verdict.ignored("review " + action);
        }
        var review = payload.path("review");
        var body = text(review.path("body"));
        if (body.contains(MARKER)) {
            return Verdict.ignored("written by the autopilot");
        }
        var reviewState = text(review.path("state")).toLowerCase(java.util.Locale.ROOT);
        if ("approved".equals(reviewState) && body.isBlank()) {
            return Verdict.ignored("an approval with nothing to do");
        }
        var pr = payload.path("pull_request");
        var number = pr.path("number").asInt();
        var taskId = taskOfBranch(text(pr.path("head").path("ref")))
                .orElseGet(() -> ledger.read(account.id()).pulls().get(repository + "#" + number));
        if (taskId == null || tasks.get(account, taskId).isEmpty()) {
            return Verdict.ignored("pull request " + repository + "#" + number + " is not the autopilot's");
        }
        return carryOn(account, taskId, Prompts.review(repository, number, login, reviewState, body));
    }

    private Verdict pullRequestOpened(Account account, String repository, JsonNode payload) {
        var pr = payload.path("pull_request");
        var number = pr.path("number").asInt();
        var taskId = taskOfBranch(text(pr.path("head").path("ref")));
        if (taskId.isEmpty() || tasks.get(account, taskId.get()).isEmpty()) {
            return Verdict.ignored("pull request #" + number + " is not from a task of the autopilot");
        }
        var key = repository + "#" + number;
        ledger.update(account.id(), s -> {
            s.pulls().put(key, taskId.get());
            return s;
        });
        return new Verdict(202, "pull request " + key + " belongs to task " + taskId.get());
    }

    private Verdict carryOn(Account account, String taskId, String text) {
        try {
            var task = tasks.followUp(account, taskId, text);
            return task.map(t -> Verdict.queued("carried on", t))
                    .orElseGet(() -> Verdict.ignored("task " + taskId + " is gone"));
        } catch (TaskQueue.ConflictException e) {
            // It is still at work: its instructions tell it to read new comments before it ends.
            return Verdict.ignored("task " + taskId + " is still at work; it reads new comments before it ends");
        }
    }

    // --- specs ------------------------------------------------------------------------------------

    private Verdict push(Account account, GitHubAutopilot settings, String repository, JsonNode payload) {
        var defaultBranch = text(payload.path("repository").path("default_branch"));
        if (!("refs/heads/" + defaultBranch).equals(text(payload.path("ref")))) {
            return Verdict.ignored("not the default branch");
        }
        if (payload.path("deleted").asBoolean(false)) {
            return Verdict.ignored("a deleted branch");
        }
        var specs = new LinkedHashSet<String>();
        for (var commit : payload.path("commits")) {
            if (text(commit.path("message")).contains(MARKER)) {
                continue;
            }
            for (var field : List.of("added", "modified")) {
                for (var file : commit.path(field)) {
                    var path = text(file);
                    if (path.startsWith(settings.specsPath()) && !path.endsWith("/")) {
                        specs.add(path);
                    }
                }
            }
        }
        if (specs.isEmpty()) {
            return Verdict.ignored("no spec under " + settings.specsPath());
        }
        var after = text(payload.path("after"));
        var files = new ArrayList<>(specs);
        int number;
        try {
            number = github.openIssue(account.githubToken(), repository, Prompts.specsIssueTitle(files),
                    Prompts.specsIssueBody(files, after));
        } catch (GitHubClient.GitHubException e) {
            // No issue to plan on: the specs are implemented at once, as one task.
            log.warn("GitHub autopilot could not open an issue for the specs of {}: {}", repository, e.getMessage());
            var task = submit(account, repository, Prompts.specs(repository, files, after, settings),
                    settings.fixModel(), settings.fixEffort(), "https://github.com/" + repository + "/commit/" + after,
                    "specs in " + repository + "@" + (after.length() > 7 ? after.substring(0, 7) : after));
            return Verdict.queued("specs " + String.join(", ", specs), task);
        }
        var verdict = startWork(account, settings, repository, number);
        return new Verdict(verdict.status(), "specs " + String.join(", ", specs) + " in issue #" + number + ": "
                + verdict.message());
    }

    // --- helpers ----------------------------------------------------------------------------------

    private static String issueLink(String repository, int number) {
        return "https://github.com/" + repository + "/issues/" + number;
    }

    private Task submit(Account account, String repository, Prompts.Prompt prompt, String model, String effort,
                        String link, String source) {
        var origin = new Task.Origin(account.owner(), account.owner(), List.of(), null, null, null, null, link,
                source);
        return tasks.submit(account, origin, prompt.message(), prompt.system(), model, effort,
                repositoryUrl(account, repository));
    }

    private boolean running(Account account, String taskId) {
        return tasks.get(account, taskId).map(t -> !t.state().finished() && t.state() != Task.State.PAUSED)
                .orElse(false);
    }

    /**
     * The account's git URL for {@code owner/repo}: the task's work tree is limited to it.
     *
     * @throws IllegalArgumentException when the account does not clone it
     */
    static String repositoryUrl(Account account, String repository) {
        var wanted = Pattern.compile("(?i).*github\\.com[:/]" + Pattern.quote(repository) + "(\\.git)?/?");
        return account.repositories().stream().filter(url -> wanted.matcher(url).matches()).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Claude Code account '" + account.id()
                        + "' does not clone " + repository + ": add https://github.com/" + repository
                        + ".git to its repositories."));
    }

    static Optional<String> taskOfBranch(String ref) {
        var m = TASK_BRANCH.matcher(ref == null ? "" : ref);
        return m.matches() ? Optional.of(m.group(1)) : Optional.empty();
    }

    private static List<String> labels(JsonNode issue) {
        var out = new ArrayList<String>();
        for (var label : issue.path("labels")) {
            out.add(text(label.path("name")));
        }
        return out;
    }

    static String text(JsonNode node) {
        return node == null || node.isMissingNode() || node.isNull() ? "" : node.asString();
    }
}
