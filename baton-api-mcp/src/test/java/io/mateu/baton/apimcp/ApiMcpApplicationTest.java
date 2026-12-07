package io.mateu.baton.apimcp;

import io.mateu.baton.apimcp.server.ApiMcpServers;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpStatus;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * That the whole thing starts, and starts with nothing mounted.
 *
 * <p>Worth a test of its own because of the one unusual thing in this service: the endpoints are a
 * bean that Spring collects ONCE, serving a set of routes that does not exist when it is created.
 * If {@code ApiMcpRouting} ever stops being a lambda over a live registry — if someone
 * "simplifies" it into a router built from what is mounted at startup — everything still compiles
 * and the context still loads, and this is where it shows: nothing would ever be reachable.
 *
 * <p>The control plane is deliberately not there. A pod that cannot read the catalogue has to come
 * up, say so through its readiness probe, and keep polling; a startup that depended on another
 * service being up would make a cold cluster start in an order nobody controls.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "baton.api-mcp.control-plane.url=http://127.0.0.1:1",
                // Off. This test is about the context, and a poll racing the assertions would
                // make it flaky about something it is not testing.
                "baton.api-mcp.refresh.initial-delay=1h",
        })
class ApiMcpApplicationTest {

    @LocalServerPort
    int port;

    private int status(String path) throws Exception {
        var client = java.net.http.HttpClient.newHttpClient();
        return client.send(java.net.http.HttpRequest.newBuilder(
                        java.net.URI.create("http://127.0.0.1:" + port + path)).GET().build(),
                java.net.http.HttpResponse.BodyHandlers.discarding()).statusCode();
    }

    @Autowired
    ApiMcpServers servers;

    @Test
    void starts_with_no_endpoints_when_the_catalogue_cannot_be_read() {
        assertThat(servers.endpointCount()).isZero();
    }

    @Test
    void reports_itself_not_ready_until_the_catalogue_has_been_read_once() throws Exception {
        // Not "the control plane is down": before the first read there is genuinely nothing to
        // serve, and a pod answering 404 for every endpoint an operator expects is worse than one
        // that says it is not ready.
        assertThat(status("/actuator/health/readiness")).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE.value());
    }

    @Test
    void the_operations_gateway_is_routed_and_fails_closed_without_token_verification() throws Exception {
        // Routed next to the live MCP endpoints, and off (503, not 404 or 200) until tokens can be
        // verified: a gateway that called APIs for anyone would be the one hole in the deployment.
        var client = java.net.http.HttpClient.newHttpClient();
        var response = client.send(java.net.http.HttpRequest.newBuilder(
                        java.net.URI.create("http://127.0.0.1:" + port + "/ops/bookings/get_booking"))
                        .header("Content-Type", "application/json")
                        .POST(java.net.http.HttpRequest.BodyPublishers.ofString("{\"id\":\"B-1\"}")).build(),
                java.net.http.HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE.value());
        assertThat(response.body()).contains("\"ok\":false");
    }

    @Test
    void answers_404_for_an_endpoint_no_catalogue_entry_mounted() throws Exception {
        assertThat(status("/not-a-catalogued-api/mcp")).isEqualTo(HttpStatus.NOT_FOUND.value());
    }
}
