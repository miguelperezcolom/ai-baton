package io.mateu.baton.controlplane.infra.out.flows;

import io.mateu.baton.controlplane.application.out.flows.FlowPublisher;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.lib.PersonIdent;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Publishes flows as commits to a local Git repository, the source EventConductor imports workflow
 * definitions from, then asks the engine to re-import it.
 *
 * <p>Git rather than an API because the engine already imports from Git (it has no endpoint to
 * create a definition), and because every publication then becomes a commit: who changed which flow
 * when, with a diff, for free. The repository is created on first use; the files are the flows,
 * {@code <id>.ec.yaml} at its root, and nothing else is written there.
 *
 * <p>The webhook only says "something changed": the engine answers 202 and re-imports in the
 * background, archiving definitions whose file is gone. Not reaching it is reported as a warning,
 * not a failure: the commit is made and the engine picks it up at its next import or restart.
 */
@Component
@Slf4j
public class GitFlowPublisher implements FlowPublisher {

    private static final String SUFFIX = ".ec.yaml";
    private static final PersonIdent AUTHOR = new PersonIdent("Baton", "baton@localhost");

    private final Path repository;
    private final String branch;
    private final String engineUrl;
    private final String webhookToken;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    public GitFlowPublisher(@Value("${baton.flows.repository:${java.io.tmpdir}/baton-flows}") String repository,
                            @Value("${baton.flows.branch:main}") String branch,
                            @Value("${baton.flows.eventconductor.url:}") String engineUrl,
                            @Value("${baton.flows.eventconductor.webhook-token:}") String webhookToken) {
        this.repository = Path.of(repository);
        this.branch = branch;
        this.engineUrl = engineUrl == null ? "" : engineUrl.replaceAll("/+$", "");
        this.webhookToken = webhookToken;
    }

    @Override
    public Result publish(List<FlowFile> files) {
        String revision;
        boolean changed;
        try (var git = open()) {
            var wanted = files.stream().map(f -> f.flowId() + SUFFIX).collect(Collectors.toSet());
            removeOthers(wanted);
            for (var file : files) {
                Files.writeString(repository.resolve(file.flowId() + SUFFIX), file.yaml(), StandardCharsets.UTF_8);
            }
            git.add().addFilepattern(".").call();
            git.add().addFilepattern(".").setUpdate(true).call();
            var status = git.status().call();
            changed = !status.isClean();
            if (changed) {
                var message = describe(status.getAdded(), status.getChanged(), status.getRemoved());
                revision = git.commit().setAuthor(AUTHOR).setCommitter(AUTHOR).setMessage(message)
                        .setSign(false).call().getName();
                log.info("Flows committed to {} at {}: {}", repository, revision, message);
            } else {
                var head = git.getRepository().resolve("HEAD");
                // An empty first commit, so the branch exists: the engine fails to import from a
                // repository whose branch does not, and it may start before the first flow.
                revision = head != null ? head.getName()
                        : git.commit().setAuthor(AUTHOR).setCommitter(AUTHOR).setAllowEmpty(true)
                                .setMessage("Flows: none yet").setSign(false).call().getName();
            }
        } catch (Exception e) {
            throw new IllegalStateException("The flows repository at " + repository + " could not be written: "
                    + e.getMessage(), e);
        }
        return new Result(revision, changed, changed ? notifyEngine() : null);
    }

    private Git open() throws Exception {
        Files.createDirectories(repository);
        if (Files.isDirectory(repository.resolve(".git"))) {
            return Git.open(repository.toFile());
        }
        var git = Git.init().setDirectory(repository.toFile()).setInitialBranch(branch).call();
        log.info("Flows repository created at {} (branch {})", repository, branch);
        return git;
    }

    private void removeOthers(Set<String> wanted) throws IOException {
        try (var listing = Files.list(repository)) {
            for (var path : listing.toList()) {
                var name = path.getFileName().toString();
                if (Files.isRegularFile(path) && name.endsWith(SUFFIX) && !wanted.contains(name)) {
                    Files.delete(path);
                }
            }
        }
    }

    private static String describe(Set<String> added, Set<String> changed, Set<String> removed) {
        var parts = new java.util.ArrayList<String>();
        if (!added.isEmpty()) parts.add("add " + names(added));
        if (!changed.isEmpty()) parts.add("update " + names(changed));
        if (!removed.isEmpty()) parts.add("withdraw " + names(removed));
        return "Flows: " + String.join("; ", parts);
    }

    private static String names(Set<String> files) {
        return files.stream().sorted().map(f -> f.endsWith(SUFFIX) ? f.substring(0, f.length() - SUFFIX.length()) : f)
                .collect(Collectors.joining(", "));
    }

    /** Null when the engine was told, or there is no engine to tell; otherwise why it was not. */
    private String notifyEngine() {
        if (engineUrl.isBlank()) {
            return null;
        }
        try {
            var request = HttpRequest.newBuilder(URI.create(engineUrl + "/workflow/webhooks/generic"))
                    .timeout(Duration.ofSeconds(10))
                    .header("Content-Type", "application/json");
            if (webhookToken != null && !webhookToken.isBlank()) {
                request.header("X-Webhook-Token", webhookToken);
            }
            var response = http.send(request.POST(HttpRequest.BodyPublishers.ofString("{}")).build(),
                    HttpResponse.BodyHandlers.discarding());
            if (response.statusCode() / 100 == 2) {
                return null;
            }
            return "Committed, but EventConductor refused the re-import request (HTTP " + response.statusCode()
                    + (response.statusCode() == 401 ? ": check BATON_FLOWS_EVENTCONDUCTOR_WEBHOOK_TOKEN" : "")
                    + "). It will pick the change up at its next import.";
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return "Committed, but EventConductor was not told (interrupted).";
        } catch (Exception e) {
            return "Committed, but EventConductor could not be reached at " + engineUrl + ": " + e.getMessage()
                    + ". It will pick the change up at its next import.";
        }
    }
}
