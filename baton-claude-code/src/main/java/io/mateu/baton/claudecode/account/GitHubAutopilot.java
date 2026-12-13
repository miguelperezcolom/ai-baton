package io.mateu.baton.claudecode.account;

import java.util.List;
import java.util.Locale;

/**
 * The GitHub autopilot of an account, as the control plane resolves it (validated there, with its
 * defaults filled in). Restated here as a wire contract: unknown fields are ignored.
 *
 * @param repositories {@code owner/repo} it looks after; empty: off
 * @param authors      GitHub logins (lower case) whose acts it follows; anyone else is ignored
 */
public record GitHubAutopilot(List<String> repositories, List<String> authors, String triageLabel,
                              String fixLabel, String specsPath, String triageModel, String triageEffort,
                              String fixModel, String fixEffort, String planModel, String planEffort,
                              boolean approvePlan) {

    public static final GitHubAutopilot OFF = new GitHubAutopilot(List.of(), List.of(), null, null, null, null,
            null, null, null);

    /** Before planning: planned with the defaults, without waiting for approval. */
    public GitHubAutopilot(List<String> repositories, List<String> authors, String triageLabel, String fixLabel,
                           String specsPath, String triageModel, String triageEffort, String fixModel,
                           String fixEffort) {
        this(repositories, authors, triageLabel, fixLabel, specsPath, triageModel, triageEffort, fixModel, fixEffort,
                null, null, false);
    }

    public GitHubAutopilot {
        repositories = repositories == null ? List.of() : List.copyOf(repositories);
        authors = authors == null ? List.of()
                : authors.stream().map(a -> a.toLowerCase(Locale.ROOT)).toList();
        triageLabel = or(triageLabel, "baton");
        fixLabel = or(fixLabel, "baton:implement");
        specsPath = or(specsPath, "specs/");
        triageModel = or(triageModel, "haiku");
        triageEffort = or(triageEffort, "low");
        fixModel = or(fixModel, "sonnet");
        fixEffort = or(fixEffort, "medium");
        planModel = or(planModel, "opus");
        planEffort = or(planEffort, "high");
    }

    /** Whether an implementation is planned first ({@code planModel} is not {@code none}). */
    public boolean plans() {
        return !"none".equalsIgnoreCase(planModel);
    }

    /** Whether it looks after any repository. */
    public boolean on() {
        return !repositories.isEmpty() && !authors.isEmpty();
    }

    /** Whether it looks after this repository ({@code owner/repo}, any case, as GitHub names it). */
    public boolean watches(String repository) {
        return repository != null && repositories.stream().anyMatch(r -> r.equalsIgnoreCase(repository));
    }

    /** Whether it follows this GitHub login. Never for a login it does not list, whoever it is. */
    public boolean follows(String login) {
        return login != null && authors.contains(login.toLowerCase(Locale.ROOT));
    }

    private static String or(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }
}
