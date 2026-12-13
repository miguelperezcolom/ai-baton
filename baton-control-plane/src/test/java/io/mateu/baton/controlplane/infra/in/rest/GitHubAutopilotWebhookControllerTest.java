package io.mateu.baton.controlplane.infra.in.rest;

import io.mateu.baton.commons.security.ServiceToken;
import org.junit.jupiter.api.Test;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Only a signed event gets through, and it reaches baton-claude-code with the service token. */
class GitHubAutopilotWebhookControllerTest {

    static final byte[] BODY = "{\"action\":\"labeled\"}".getBytes(StandardCharsets.UTF_8);

    final AtomicReference<HttpRequest> sent = new AtomicReference<>();

    GitHubAutopilotWebhookController controller(String secret) {
        return new GitHubAutopilotWebhookController(secret, "http://cc:8120/", new ServiceToken("svc"), request -> {
            sent.set(request);
            @SuppressWarnings("unchecked")
            HttpResponse<String> response = mock(HttpResponse.class);
            when(response.statusCode()).thenReturn(202);
            when(response.body()).thenReturn("triage of a/b#1: task t1");
            return response;
        });
    }

    static String sign(String secret, byte[] body) throws Exception {
        var mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return "sha256=" + HexFormat.of().formatHex(mac.doFinal(body));
    }

    @Test
    void an_unsigned_or_wrongly_signed_event_is_refused_and_goes_nowhere() throws Exception {
        var c = controller("s3cret");
        assertThat(c.event("ana", "issues", "d", null, BODY).getStatusCode().value()).isEqualTo(401);
        assertThat(c.event("ana", "issues", "d", sign("other", BODY), BODY).getStatusCode().value()).isEqualTo(401);
        assertThat(sent.get()).isNull();
    }

    @Test
    void without_a_secret_nothing_verifies() throws Exception {
        var c = controller("");
        assertThat(c.event("ana", "issues", "d", sign("anything", BODY), BODY).getStatusCode().value()).isEqualTo(401);
        assertThat(sent.get()).isNull();
    }

    @Test
    void a_ping_is_answered_here() throws Exception {
        var c = controller("s3cret");
        var answer = c.event("ana", "ping", "d", sign("s3cret", BODY), BODY);
        assertThat(answer.getBody()).isEqualTo("pong");
        assertThat(sent.get()).isNull();
    }

    @Test
    void a_signed_event_is_passed_on_with_the_service_token_and_its_verdict_comes_back() throws Exception {
        var c = controller("s3cret");
        var answer = c.event("ana-claude", "issues", "d-1", sign("s3cret", BODY), BODY);
        assertThat(answer.getStatusCode().value()).isEqualTo(202);
        assertThat(answer.getBody()).isEqualTo("triage of a/b#1: task t1");
        var request = sent.get();
        assertThat(request.uri().toString()).isEqualTo("http://cc:8120/internal/github/ana-claude");
        assertThat(request.headers().firstValue(ServiceToken.HEADER)).contains("svc");
        assertThat(request.headers().firstValue("X-GitHub-Event")).contains("issues");
        assertThat(request.headers().firstValue("X-GitHub-Delivery")).contains("d-1");
    }

    @Test
    void an_odd_account_or_event_is_refused() throws Exception {
        var c = controller("s3cret");
        assertThat(c.event("../x", "issues", "d", sign("s3cret", BODY), BODY).getStatusCode().value()).isEqualTo(400);
        assertThat(c.event("ana", null, "d", sign("s3cret", BODY), BODY).getStatusCode().value()).isEqualTo(400);
    }
}
