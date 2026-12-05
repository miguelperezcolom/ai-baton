package io.mateu.baton.claudecode.account;

import com.sun.net.httpserver.HttpServer;
import io.mateu.baton.commons.security.ServiceToken;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AccountClientTest {

    HttpServer server;

    @AfterEach
    void stop() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void reads_with_the_service_token_caches_and_drops_the_copy_when_the_account_cannot_run() throws Exception {
        var status = new AtomicInteger(200);
        var calls = new AtomicInteger();
        var header = new AtomicReference<String>();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/internal/claude-code-accounts/anas", exchange -> {
            calls.incrementAndGet();
            header.set(exchange.getRequestHeaders().getFirst(ServiceToken.HEADER));
            var body = status.get() == 200
                    ? "{\"id\":\"anas\",\"name\":\"Ana\",\"owner\":\"ana\",\"timeoutMinutes\":10,\"token\":\"t\",\"newField\":1}"
                    : "{\"id\":\"anas\",\"reason\":\"Claude Code account 'anas' is disabled\"}";
            var bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status.get(), bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        var now = new AtomicReference<>(Instant.parse("2026-12-05T10:00:00Z"));
        var clock = new Clock() {
            public java.time.ZoneId getZone() { return ZoneOffset.UTC; }
            public Clock withZone(java.time.ZoneId zone) { return this; }
            public Instant instant() { return now.get(); }
        };
        var client = new AccountClient("http://127.0.0.1:" + server.getAddress().getPort(),
                new ServiceToken("s3cret"), Duration.ofSeconds(30), clock);

        var account = client.get("anas");
        assertThat(account.owner()).isEqualTo("ana");
        assertThat(account.toString()).doesNotContain("\"t\"");
        assertThat(header.get()).isEqualTo("s3cret");
        client.get("anas");
        assertThat(calls.get()).isEqualTo(1);

        status.set(409);
        now.set(now.get().plusSeconds(31));
        assertThatThrownBy(() -> client.get("anas")).isInstanceOf(AccountClient.AccountUnavailableException.class)
                .hasMessage("Claude Code account 'anas' is disabled");

        // Unreachable, and nothing cached any more: refused rather than run on a stale copy.
        server.stop(0);
        server = null;
        assertThatThrownBy(() -> client.get("anas")).isInstanceOf(AccountClient.AccountUnavailableException.class);
    }
}
