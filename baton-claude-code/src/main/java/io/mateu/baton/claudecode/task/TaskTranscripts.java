package io.mateu.baton.claudecode.task;

import io.mateu.baton.claudecode.account.Account;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * What each background task said and did, run after run: one JSON line per entry, appended to
 * {@code {workspaces}/{account}/tasks/{id}.transcript.jsonl}, next to the task.
 *
 * <p>Only ever appended to: what was written stays as it was. Secrets are taken out before a line is
 * written: the account's tokens, and anything that looks like a credential ({@link #redact}). Tool
 * results are kept short. A transcript goes with its task, and on its own after
 * {@code baton.claude-code.transcript-retention-days} without a change.
 */
@Component
@Slf4j
public class TaskTranscripts {

    /** What a task told, said or did. */
    public enum Kind {
        /** What a run was told: the task's message, an answer, a resume instruction. */
        PROMPT,
        /** Part of what Claude Code wrote. */
        TEXT,
        /** A tool it used: {@code tool} is its name, {@code text} what it did. */
        TOOL,
        /** What the tool gave back, cut short. */
        TOOL_RESULT,
        /** How a run ended: its answer. */
        RESULT,
        /** A run that did not end with an answer: why. */
        FAILURE
    }

    /**
     * One entry.
     *
     * @param run   which run of the task it belongs to (1 for the first)
     * @param tool  the tool's name, for a {@link Kind#TOOL}
     * @param error the tool failed, or the run ended with an error
     */
    public record Entry(Instant at, int run, Kind kind, String tool, String text, boolean error) {
    }

    public static final String REDACTED = "[redacted]";
    private static final List<Pattern> CREDENTIALS = List.of(
            Pattern.compile("-----BEGIN [A-Z ]*PRIVATE KEY-----[\\s\\S]*?(-----END [A-Z ]*PRIVATE KEY-----|$)"),
            Pattern.compile("sk-ant-[A-Za-z0-9_-]+"),
            Pattern.compile("\\b(ghp|gho|ghu|ghs|ghr)_[A-Za-z0-9]{16,}"),
            Pattern.compile("\\bgithub_pat_[A-Za-z0-9_]{16,}"),
            Pattern.compile("\\b(AKIA|ASIA)[0-9A-Z]{16}\\b"),
            Pattern.compile("\\bxox[abposr]-[A-Za-z0-9-]{10,}"));
    private static final Pattern BEARER = Pattern.compile("(?i)\\b(bearer)\\s+[A-Za-z0-9._~+/=-]{8,}");
    /** A secret shorter than this is not looked for: it would take out ordinary words. */
    private static final int SECRET_MIN = 8;

    private final Path workspaces;
    private final Duration retention;
    private final Clock clock;
    private final JsonMapper json = JsonMapper.builder()
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build();
    private ScheduledExecutorService timer;

    @Autowired
    public TaskTranscripts(@Value("${baton.claude-code.workspaces:/workspaces}") String workspaces,
                           @Value("${baton.claude-code.transcript-retention-days:90}") int retentionDays) {
        this(workspaces == null ? null : Path.of(workspaces), Duration.ofDays(retentionDays), Clock.systemUTC());
        if (this.workspaces != null) {
            timer = Executors.newSingleThreadScheduledExecutor(r -> {
                var t = new Thread(r, "task-transcripts-retention");
                t.setDaemon(true);
                return t;
            });
            timer.scheduleAtFixedRate(this::purgeQuietly, 1, Duration.ofDays(1).toMinutes(), TimeUnit.MINUTES);
        }
    }

    TaskTranscripts(Path workspaces, Duration retention, Clock clock) {
        this.workspaces = workspaces;
        this.retention = retention;
        this.clock = clock;
    }

    /** Keeping nothing. */
    public static TaskTranscripts none() {
        return new TaskTranscripts(null, Duration.ZERO, Clock.systemUTC());
    }

    @PreDestroy
    void stop() {
        if (timer != null) {
            timer.shutdownNow();
        }
    }

    /** Adds an entry to the task's transcript; a transcript that cannot be written never stops the task. */
    public void append(Account account, Task task, Kind kind, String tool, String text, boolean error) {
        if (workspaces == null || task == null) {
            return;
        }
        var entry = new Entry(clock.instant(), Math.max(task.runs(), 1), kind, tool,
                redact(text, account == null ? List.of() : secretsOf(account)), error);
        try {
            var file = file(task.account(), task.id());
            synchronized (this) {
                Files.createDirectories(file.getParent());
                Files.writeString(file, json.writeValueAsString(entry) + "\n", StandardCharsets.UTF_8,
                        StandardOpenOption.CREATE, StandardOpenOption.APPEND, StandardOpenOption.WRITE);
            }
        } catch (IOException | RuntimeException e) {
            log.warn("The transcript of task {} could not be written: {}", task.id(), e.getMessage());
        }
    }

    /** The last {@code limit} entries of the task's transcript, oldest first; empty when there is none. */
    public List<Entry> read(String account, String id, int limit) {
        if (workspaces == null) {
            return List.of();
        }
        var file = file(account, id);
        if (!Files.isRegularFile(file)) {
            return List.of();
        }
        var last = new ArrayDeque<Entry>();
        try (var lines = Files.lines(file, StandardCharsets.UTF_8)) {
            lines.forEach(line -> {
                if (line.isBlank()) {
                    return;
                }
                try {
                    last.addLast(json.readValue(line, Entry.class));
                } catch (RuntimeException e) {
                    return;
                }
                if (last.size() > limit) {
                    last.removeFirst();
                }
            });
        } catch (IOException | java.io.UncheckedIOException e) {
            log.warn("The transcript of task {} cannot be read: {}", id, e.getMessage());
        }
        return new ArrayList<>(last);
    }

    /** Forgets the task's transcript, with the task. */
    public void delete(String account, String id) {
        if (workspaces == null) {
            return;
        }
        try {
            Files.deleteIfExists(file(account, id));
        } catch (IOException e) {
            log.warn("The transcript of task {} could not be removed: {}", id, e.getMessage());
        }
    }

    /**
     * Removes the transcripts nothing was added to for longer than the retention.
     *
     * @return how many it removed
     */
    public int purge() {
        if (workspaces == null || !Files.isDirectory(workspaces)) {
            return 0;
        }
        var before = clock.instant().minus(retention);
        int removed = 0;
        try (var accounts = Files.list(workspaces)) {
            for (var tasks : accounts.map(a -> a.resolve("tasks")).filter(Files::isDirectory).toList()) {
                try (var files = Files.list(tasks)) {
                    for (var f : files.filter(f -> f.getFileName().toString().endsWith(".transcript.jsonl")).toList()) {
                        if (Files.getLastModifiedTime(f).toInstant().isBefore(before) && Files.deleteIfExists(f)) {
                            removed++;
                        }
                    }
                }
            }
        } catch (IOException e) {
            log.warn("Old transcripts could not all be removed: {}", e.getMessage());
        }
        if (removed > 0) {
            log.info("Removed {} task transcripts older than {} days", removed, retention.toDays());
        }
        return removed;
    }

    private void purgeQuietly() {
        try {
            purge();
        } catch (RuntimeException e) {
            log.warn("Old transcripts could not be removed: {}", e.getMessage());
        }
    }

    /**
     * The text with secrets taken out: each of {@code secrets} (when it is long enough to be one),
     * private keys, Anthropic keys, GitHub tokens, AWS access key ids, Slack tokens and bearer tokens.
     */
    public static String redact(String text, List<String> secrets) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        var out = text;
        for (var secret : secrets) {
            if (secret != null && secret.strip().length() >= SECRET_MIN) {
                out = out.replace(secret.strip(), REDACTED);
            }
        }
        for (var pattern : CREDENTIALS) {
            out = pattern.matcher(out).replaceAll(REDACTED);
        }
        return BEARER.matcher(out).replaceAll("$1 " + REDACTED);
    }

    private static List<String> secretsOf(Account account) {
        var all = new ArrayList<String>();
        all.add(account.token());
        all.add(account.githubToken());
        return all;
    }

    private Path file(String account, String id) {
        if (!account.matches("[A-Za-z0-9._-]+") || account.startsWith(".") || !id.matches("[A-Za-z0-9-]+")) {
            throw new IllegalArgumentException("Not a task: " + account + "/" + id);
        }
        return workspaces.resolve(account).resolve("tasks").resolve(id + ".transcript.jsonl");
    }
}
