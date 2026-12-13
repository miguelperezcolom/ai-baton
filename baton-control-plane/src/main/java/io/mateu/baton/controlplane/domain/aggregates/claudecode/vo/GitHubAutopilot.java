package io.mateu.baton.controlplane.domain.aggregates.claudecode.vo;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;

/**
 * The GitHub autopilot of a Claude Code account: which of the owner's repositories it looks after
 * when GitHub tells Baton about their issues, comments, reviews and pushes, and with which model and
 * effort it triages and resolves. None of it secret: the webhook's secret is the service's
 * ({@code BATON_GITHUB_AUTOPILOT_SECRET}), and it acts with the account's own GitHub token.
 *
 * @param repositories   {@code owner/repo} on GitHub. Empty: the autopilot is off.
 * @param authors        GitHub logins whose acts it follows (labelling, commenting, reviewing,
 *                       pushing a spec). Required when there are repositories: anyone else is ignored,
 *                       so a stranger's issue text never becomes work.
 * @param triageLabel    the label that asks for a triage; default {@code baton}
 * @param fixLabel       the label that asks for a fix (a branch and a pull request); default
 *                       {@code baton:implement}
 * @param specsPath      the directory whose files, pushed to the default branch, are specs to
 *                       implement; default {@code specs/}
 * @param triageModel    {@code --model} for a triage; default {@code haiku}
 * @param triageEffort   {@code --effort} for a triage; default {@code low}
 * @param fixModel       {@code --model} for the implementation (a fix, a spec); default {@code sonnet}
 * @param fixEffort      {@code --effort} for the implementation; default {@code medium}
 * @param planModel      {@code --model} for the plan made before an implementation; default
 *                       {@code opus}; {@code none} skips planning: the implementation starts at once
 * @param planEffort     {@code --effort} for the plan; default {@code high}
 * @param approvePlan    whether an implementation waits for an author to approve its plan with a
 *                       comment ({@code ok}, {@code approve}, {@code lgtm}…); any other comment on the
 *                       plan has it revised. Off: it starts as soon as the plan is ready.
 */
public record GitHubAutopilot(List<String> repositories, List<String> authors, String triageLabel,
                              String fixLabel, String specsPath, String triageModel, String triageEffort,
                              String fixModel, String fixEffort, String planModel, String planEffort,
                              boolean approvePlan) {

    public static final String DEFAULT_TRIAGE_LABEL = "baton";
    public static final String DEFAULT_FIX_LABEL = "baton:implement";
    public static final String DEFAULT_SPECS_PATH = "specs/";
    public static final String DEFAULT_TRIAGE_MODEL = "haiku";
    public static final String DEFAULT_TRIAGE_EFFORT = "low";
    public static final String DEFAULT_FIX_MODEL = "sonnet";
    public static final String DEFAULT_FIX_EFFORT = "medium";
    public static final String DEFAULT_PLAN_MODEL = "opus";
    public static final String DEFAULT_PLAN_EFFORT = "high";
    /** The plan model that skips planning. */
    public static final String NO_PLAN = "none";

    /** Before planning: a plan with the defaults, not waiting for approval. */
    public GitHubAutopilot(List<String> repositories, List<String> authors, String triageLabel, String fixLabel,
                           String specsPath, String triageModel, String triageEffort, String fixModel,
                           String fixEffort) {
        this(repositories, authors, triageLabel, fixLabel, specsPath, triageModel, triageEffort, fixModel, fixEffort,
                null, null, false);
    }

    public GitHubAutopilot {
        repositories = clean(repositories, false);
        for (var repository : repositories) {
            if (!repository.matches("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+")) {
                throw new IllegalArgumentException("'" + repository + "' is not a GitHub repository (owner/repo)");
            }
        }
        authors = clean(authors, true);
        for (var author : authors) {
            if (!author.matches("[a-z0-9](?:[a-z0-9-]{0,38})")) {
                throw new IllegalArgumentException("'" + author + "' is not a GitHub login");
            }
        }
        if (!repositories.isEmpty() && authors.isEmpty()) {
            throw new IllegalArgumentException("The GitHub autopilot needs at least one author to follow: "
                    + "anyone else's issues and comments are ignored");
        }
        triageLabel = or(triageLabel, DEFAULT_TRIAGE_LABEL);
        fixLabel = or(fixLabel, DEFAULT_FIX_LABEL);
        if (triageLabel.equalsIgnoreCase(fixLabel)) {
            throw new IllegalArgumentException("The triage and fix labels must differ");
        }
        specsPath = or(specsPath, DEFAULT_SPECS_PATH).replaceAll("^/+", "");
        if (!specsPath.endsWith("/")) {
            specsPath = specsPath + "/";
        }
        if (specsPath.contains("..")) {
            throw new IllegalArgumentException("The specs directory must be inside the repository");
        }
        triageModel = or(triageModel, DEFAULT_TRIAGE_MODEL);
        fixModel = or(fixModel, DEFAULT_FIX_MODEL);
        triageEffort = effort(or(triageEffort, DEFAULT_TRIAGE_EFFORT));
        fixEffort = effort(or(fixEffort, DEFAULT_FIX_EFFORT));
        planModel = or(planModel, DEFAULT_PLAN_MODEL);
        planEffort = effort(or(planEffort, DEFAULT_PLAN_EFFORT));
    }

    public static GitHubAutopilot off() {
        return new GitHubAutopilot(List.of(), List.of(), null, null, null, null, null, null, null, null, null, false);
    }

    /** Whether an implementation is planned first. */
    public boolean plans() {
        return !NO_PLAN.equalsIgnoreCase(planModel);
    }

    public boolean on() {
        return !repositories.isEmpty();
    }

    private static String effort(String effort) {
        var e = effort.toLowerCase(Locale.ROOT);
        if (!ClaudeCodeSettings.EFFORTS.contains(e)) {
            throw new IllegalArgumentException("Effort must be one of " + String.join(", ", ClaudeCodeSettings.EFFORTS));
        }
        return e;
    }

    private static String or(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.trim();
    }

    private static List<String> clean(List<String> values, boolean lower) {
        if (values == null) {
            return List.of();
        }
        var out = new LinkedHashSet<String>();
        for (var v : values) {
            if (v != null && !v.isBlank()) {
                var t = v.trim().replaceFirst("^@", "");
                out.add(lower ? t.toLowerCase(Locale.ROOT) : t);
            }
        }
        return List.copyOf(out);
    }
}
