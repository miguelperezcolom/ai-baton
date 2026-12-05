package io.mateu.baton.controlplane.infra.out.flows;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Against a stand-in for the engine's processes API: what is sent, and what is made of the answer. */
class EventConductorFlowRunnerTest {

    private HttpServer engine;
    private EventConductorFlowRunner runner;
    private final AtomicReference<String> seen = new AtomicReference<>();
    private final AtomicReference<String> seenKey = new AtomicReference<>();
    private int status = 201;
    private String answer = """
            {"id":"p-1","definitionId":"triage","businessKey":"T-1","status":"PENDING","completionPercentage":0,
             "created":"2026-12-04T10:00:00.123","finished":null}""";

    @BeforeEach
    void start() throws Exception {
        engine = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        engine.createContext("/", exchange -> {
            seen.set(exchange.getRequestMethod() + " " + exchange.getRequestURI() + " "
                    + new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            seenKey.set(exchange.getRequestHeaders().getFirst("X-Api-Key"));
            var bytes = answer.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        engine.start();
        runner = new EventConductorFlowRunner("http://127.0.0.1:" + engine.getAddress().getPort() + "/", "k-1", null);
    }

    @AfterEach
    void stop() {
        engine.stop(0);
    }

    @Test
    void starts_a_run_of_the_flow_with_its_variables_and_business_key() {
        var run = runner.start("triage", "T-1", Map.of("ticketId", "T-1"));

        assertThat(seen.get()).startsWith("POST /workflow/api/processes ")
                .contains("\"definitionId\":\"triage\"", "\"businessKey\":\"T-1\"", "\"ticketId\":\"T-1\"");
        assertThat(seenKey.get()).isEqualTo("k-1");
        assertThat(run.id()).isEqualTo("p-1");
        assertThat(run.status()).isEqualTo("PENDING");
    }

    @Test
    void says_why_the_engine_refused() {
        status = 409;
        answer = "{\"title\":\"Conflict\",\"detail\":\"Definition triage is disabled\"}";

        assertThatThrownBy(() -> runner.start("triage", null, Map.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("409").hasMessageContaining("Definition triage is disabled");
    }

    @Test
    void lists_the_latest_runs_of_the_flow() {
        status = 200;
        answer = "{\"content\":[" + answer + "],\"page\":0,\"size\":10,\"totalElements\":1,\"totalPages\":1}";

        var runs = runner.recent("triage", 10);

        assertThat(seen.get()).startsWith("GET /workflow/api/processes?definitionId=triage&page=0&size=10");
        assertThat(runs).hasSize(1);
        assertThat(runs.getFirst().businessKey()).isEqualTo("T-1");
    }

    @Test
    void without_an_engine_says_so() {
        var none = new EventConductorFlowRunner("", "", null);

        assertThat(none.available()).isFalse();
        assertThatThrownBy(() -> none.recent("triage", 10)).hasMessageContaining("No EventConductor");
    }
}
