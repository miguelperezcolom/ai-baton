package io.mateu.baton.claudecode.github;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;

/**
 * What the GitHub autopilot remembers of an account, in {@code {workspaces}/{account}/github/ledger.json}:
 * which task triaged and which one fixes each issue, which task each pull request came from, and the
 * deliveries it already handled (GitHub redelivers). On the account's volume, so it outlives a restart.
 */
@Component
@Slf4j
public class AutopilotLedger {

    /** How many delivery ids are kept to recognise a redelivery. */
    static final int DELIVERIES = 500;

    /** The tasks of one issue ({@code owner/repo#n}); null for none yet. */
    public record Issue(String triageTask, String fixTask, String planTask) {

        public Issue(String triageTask, String fixTask) {
            this(triageTask, fixTask, null);
        }

        Issue withTriage(String id) {
            return new Issue(id, fixTask, planTask);
        }

        Issue withFix(String id) {
            return new Issue(triageTask, id, planTask);
        }

        /** A new plan: the implementation that follows it is a new one too. */
        Issue withPlan(String id) {
            return new Issue(triageTask, null, id);
        }

        /** The task a new comment goes on: the implementation once there is one, else the plan, else the triage. */
        String latest() {
            return fixTask != null ? fixTask : planTask != null ? planTask : triageTask;
        }
    }

    public record State(Map<String, Issue> issues, Map<String, String> pulls, List<String> deliveries) {

        public State {
            issues = issues == null ? new LinkedHashMap<>() : new LinkedHashMap<>(issues);
            pulls = pulls == null ? new LinkedHashMap<>() : new LinkedHashMap<>(pulls);
            deliveries = deliveries == null ? new ArrayList<>() : new ArrayList<>(deliveries);
        }
    }

    private final Path workspaces;
    private final JsonMapper json = JsonMapper.builder()
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build();

    public AutopilotLedger(@Value("${baton.claude-code.workspaces:/workspaces}") String workspaces) {
        this.workspaces = Path.of(workspaces);
    }

    public synchronized State read(String account) {
        var file = file(account);
        if (!Files.exists(file)) {
            return new State(null, null, null);
        }
        try {
            return json.readValue(Files.readString(file), State.class);
        } catch (Exception e) {
            log.warn("GitHub autopilot ledger of {} could not be read, starting afresh: {}", account, e.toString());
            return new State(null, null, null);
        }
    }

    /** Reads, changes and saves it, as one step. */
    public synchronized State update(String account, UnaryOperator<State> change) {
        var next = change.apply(read(account));
        while (next.deliveries().size() > DELIVERIES) {
            next.deliveries().removeFirst();
        }
        var file = file(account);
        try {
            Files.createDirectories(file.getParent());
            var tmp = file.resolveSibling("ledger.json.tmp");
            Files.writeString(tmp, json.writeValueAsString(next));
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            throw new UncheckedIOException("The GitHub autopilot ledger of " + account + " could not be saved", e);
        }
        return next;
    }

    private Path file(String account) {
        if (!account.matches("[A-Za-z0-9._-]+")) {
            throw new IllegalArgumentException("Not an account: " + account);
        }
        return workspaces.resolve(account).resolve("github").resolve("ledger.json");
    }
}
