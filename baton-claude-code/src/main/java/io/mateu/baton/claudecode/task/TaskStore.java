package io.mateu.baton.claudecode.task;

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
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * The tasks, one JSON file each under {@code {workspaces}/{account}/tasks/}: on the account's
 * volume, next to its home and work tree, so they outlive a restart. Never a token in them.
 */
@Component
@Slf4j
public class TaskStore {

    private final Path workspaces;
    private final JsonMapper json = JsonMapper.builder()
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .disable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
            .build();

    public TaskStore(@Value("${baton.claude-code.workspaces:/workspaces}") String workspaces) {
        this.workspaces = Path.of(workspaces);
    }

    public synchronized void save(Task task) {
        var dir = dir(task.account());
        try {
            Files.createDirectories(dir);
            var tmp = dir.resolve(task.id() + ".json.tmp");
            Files.writeString(tmp, json.writeValueAsString(task));
            Files.move(tmp, dir.resolve(task.id() + ".json"), StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            throw new UncheckedIOException("Task " + task.id() + " could not be saved", e);
        }
    }

    public synchronized Optional<Task> get(String account, String id) {
        if (!id.matches("[A-Za-z0-9-]+")) {
            return Optional.empty();
        }
        return read(dir(account).resolve(id + ".json"));
    }

    /** Forgets a task. */
    public synchronized void delete(String account, String id) {
        if (!id.matches("[A-Za-z0-9-]+")) {
            return;
        }
        try {
            Files.deleteIfExists(dir(account).resolve(id + ".json"));
        } catch (IOException e) {
            throw new UncheckedIOException("Task " + id + " could not be removed", e);
        }
    }

    /** The account's tasks, newest first. */
    public synchronized List<Task> list(String account) {
        var dir = dir(account);
        if (!Files.isDirectory(dir)) {
            return List.of();
        }
        var out = new ArrayList<Task>();
        try (var files = Files.list(dir)) {
            files.filter(f -> f.getFileName().toString().endsWith(".json"))
                    .forEach(f -> read(f).ifPresent(out::add));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        out.sort(Comparator.comparing(Task::created).reversed());
        return out;
    }

    /** The accounts that have a tasks directory: where to look after a restart. */
    public List<String> accounts() {
        if (!Files.isDirectory(workspaces)) {
            return List.of();
        }
        try (var dirs = Files.list(workspaces)) {
            return dirs.filter(d -> Files.isDirectory(d.resolve("tasks")))
                    .map(d -> d.getFileName().toString()).toList();
        } catch (IOException e) {
            return List.of();
        }
    }

    private Optional<Task> read(Path file) {
        if (!Files.isRegularFile(file)) {
            return Optional.empty();
        }
        try {
            return Optional.of(json.readValue(Files.readString(file), Task.class));
        } catch (Exception e) {
            log.warn("Task file {} cannot be read: {}", file, e.getMessage());
            return Optional.empty();
        }
    }

    private Path dir(String account) {
        if (!account.matches("[A-Za-z0-9._-]+") || account.startsWith(".")) {
            throw new IllegalArgumentException("Not an account id: " + account);
        }
        return workspaces.resolve(account).resolve("tasks");
    }
}
