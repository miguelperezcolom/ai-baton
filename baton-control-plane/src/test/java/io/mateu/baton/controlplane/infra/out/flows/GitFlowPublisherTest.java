package io.mateu.baton.controlplane.infra.out.flows;

import com.sun.net.httpserver.HttpServer;
import io.mateu.baton.controlplane.application.out.flows.FlowPublisher.FlowFile;
import org.eclipse.jgit.api.Git;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class GitFlowPublisherTest {

    @TempDir
    Path repo;

    private GitFlowPublisher publisher(String engineUrl, String token) {
        return new GitFlowPublisher(repo.toString(), "main", engineUrl, token);
    }

    @Test
    void commits_each_flow_as_a_definition_file_and_only_commits_changes() throws Exception {
        var publisher = publisher("", "");

        var first = publisher.publish(List.of(new FlowFile("a", "id: a\n"), new FlowFile("b", "id: b\n")));
        var again = publisher.publish(List.of(new FlowFile("a", "id: a\n"), new FlowFile("b", "id: b\n")));

        assertThat(first.changed()).isTrue();
        assertThat(first.revision()).isNotBlank();
        assertThat(Files.readString(repo.resolve("a.ec.yaml"))).isEqualTo("id: a\n");
        assertThat(again.changed()).isFalse();
        assertThat(again.revision()).isEqualTo(first.revision());
        try (var git = Git.open(repo.toFile())) {
            assertThat(git.getRepository().getBranch()).isEqualTo("main");
            assertThat(git.log().call()).hasSize(1);
        }
    }

    @Test
    void withdraws_a_flow_that_is_no_longer_published_and_leaves_other_files_alone() throws Exception {
        var publisher = publisher("", "");
        publisher.publish(List.of(new FlowFile("a", "id: a\n"), new FlowFile("b", "id: b\n")));
        Files.writeString(repo.resolve("README.md"), "not a flow");

        var result = publisher.publish(List.of(new FlowFile("a", "id: a\nname: A\n")));

        assertThat(result.changed()).isTrue();
        assertThat(repo.resolve("b.ec.yaml")).doesNotExist();
        assertThat(repo.resolve("README.md")).exists();
        try (var git = Git.open(repo.toFile())) {
            var message = git.log().call().iterator().next().getFullMessage();
            assertThat(message).contains("update a").contains("withdraw b");
        }
    }

    @Test
    void asks_the_engine_to_reimport_after_a_change_with_the_webhook_token() throws Exception {
        var token = new AtomicReference<String>();
        var calls = new java.util.concurrent.atomic.AtomicInteger();
        var engine = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        engine.createContext("/workflow/webhooks/generic", exchange -> {
            calls.incrementAndGet();
            token.set(exchange.getRequestHeaders().getFirst("X-Webhook-Token"));
            exchange.sendResponseHeaders(202, -1);
            exchange.close();
        });
        engine.start();
        try {
            var publisher = publisher("http://127.0.0.1:" + engine.getAddress().getPort() + "/", "s3cret");

            var result = publisher.publish(List.of(new FlowFile("a", "id: a\n")));
            publisher.publish(List.of(new FlowFile("a", "id: a\n")));

            assertThat(result.warning()).isNull();
            assertThat(token.get()).isEqualTo("s3cret");
            assertThat(calls.get()).isEqualTo(1);
        } finally {
            engine.stop(0);
        }
    }

    @Test
    void an_engine_that_cannot_be_reached_is_a_warning_and_the_commit_stands() throws Exception {
        var result = publisher("http://127.0.0.1:1", "").publish(List.of(new FlowFile("a", "id: a\n")));

        assertThat(result.revision()).isNotBlank();
        assertThat(result.warning()).contains("could not be reached");
    }
}
