package io.mateu.baton.controlplane.infra.in.rest;

import io.mateu.baton.controlplane.infra.out.claudecode.ClaudeCodeActivityClient;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import javax.net.ssl.SSLSession;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The live Activity through the control plane: copied through with the person's own token, so
 * baton-claude-code decides what they see; its refusals passed on as they are.
 */
class ActivityEventsControllerTest {

    static final String STREAM = ": connected\n\nid:3\nevent:STARTED\ndata:{\"type\":\"STARTED\",\"taskId\":\"t1\"}\n\n";

    @Test
    void the_stream_is_copied_through_with_the_persons_token() throws Exception {
        var sent = new ArrayList<HttpRequest>();
        var client = new ClaudeCodeActivityClient("http://cc:8120", request -> null);
        client.streams(request -> {
            sent.add(request);
            return response(200, new ByteArrayInputStream(STREAM.getBytes(StandardCharsets.UTF_8)));
        });
        var answer = new ActivityEventsController(client).events(true, token("ana-token"));

        assertThat(answer.getStatusCode().value()).isEqualTo(200);
        assertThat(answer.getHeaders().getContentType()).isEqualTo(MediaType.TEXT_EVENT_STREAM);
        var out = new ByteArrayOutputStream();
        ((StreamingResponseBody) answer.getBody()).writeTo(out);
        assertThat(out.toString(StandardCharsets.UTF_8)).isEqualTo(STREAM);
        assertThat(sent.getFirst().uri()).isEqualTo(URI.create("http://cc:8120/activity/events?all=true"));
        assertThat(sent.getFirst().headers().firstValue("Authorization")).contains("Bearer ana-token");
    }

    @Test
    void a_refusal_is_passed_on_and_no_token_is_no_stream() {
        var client = new ClaudeCodeActivityClient("http://cc:8120", request -> null);
        client.streams(request -> response(403, new ByteArrayInputStream(
                "{\"error\":\"Everyone's tasks are for activity administrators only.\"}".getBytes(StandardCharsets.UTF_8))));
        var refused = new ActivityEventsController(client).events(true, token("bob-token"));
        assertThat(refused.getStatusCode().value()).isEqualTo(403);
        assertThat(refused.getBody()).isEqualTo(Map.of("error", "Everyone's tasks are for activity administrators only."));

        assertThat(new ActivityEventsController(client).events(false, null).getStatusCode().value()).isEqualTo(401);

        client.streams(request -> {
            throw new java.net.ConnectException("refused");
        });
        assertThat(new ActivityEventsController(client).events(false, token("a")).getStatusCode().value())
                .isEqualTo(502);
    }

    @Test
    void a_transcript_is_read_with_the_persons_token_and_refusals_are_passed_on() {
        var sent = new ArrayList<HttpRequest>();
        var client = new ClaudeCodeActivityClient("http://cc:8120", request -> {
            sent.add(request);
            return request.uri().getPath().contains("/bobs/")
                    ? text(403, "{\"error\":\"Not yours.\"}")
                    : text(200, "[{\"at\":\"2026-12-13T10:00:00Z\",\"run\":1,\"kind\":\"PROMPT\","
                            + "\"text\":\"Fix it\",\"error\":false}]");
        });
        var controller = new ActivityEventsController(client);
        var answer = controller.transcript("anas", "t1", 5000, token("ana-token"));
        assertThat(answer.getStatusCode().value()).isEqualTo(200);
        assertThat((java.util.List<?>) answer.getBody()).hasSize(1);
        assertThat(sent.getFirst().uri().getQuery()).isEqualTo("limit=2000");
        assertThat(sent.getFirst().headers().firstValue("Authorization")).contains("Bearer ana-token");

        assertThat(controller.transcript("bobs", "t1", 10, token("ana-token")).getStatusCode().value()).isEqualTo(403);
        assertThat(controller.transcript("../x", "t1", 10, token("ana-token")).getStatusCode().value()).isEqualTo(400);
        assertThat(controller.transcript("anas", "t1", 10, null).getStatusCode().value()).isEqualTo(401);
    }

    static HttpResponse<String> text(int status, String body) {
        return new HttpResponse<>() {
            public int statusCode() { return status; }
            public HttpRequest request() { return null; }
            public Optional<HttpResponse<String>> previousResponse() { return Optional.empty(); }
            public java.net.http.HttpHeaders headers() { return java.net.http.HttpHeaders.of(Map.of(), (a, b) -> true); }
            public String body() { return body; }
            public Optional<javax.net.ssl.SSLSession> sslSession() { return Optional.empty(); }
            public URI uri() { return null; }
            public java.net.http.HttpClient.Version version() { return java.net.http.HttpClient.Version.HTTP_1_1; }
        };
    }

    static JwtAuthenticationToken token(String value) {
        return new JwtAuthenticationToken(new Jwt(value, Instant.now(), Instant.now().plusSeconds(60),
                Map.of("alg", "none"), Map.of("sub", "x")));
    }

    static HttpResponse<InputStream> response(int status, InputStream body) {
        return new HttpResponse<>() {
            public int statusCode() { return status; }
            public HttpRequest request() { return null; }
            public Optional<HttpResponse<InputStream>> previousResponse() { return Optional.empty(); }
            public HttpHeaders headers() { return HttpHeaders.of(Map.of(), (a, b) -> true); }
            public InputStream body() { return body; }
            public Optional<SSLSession> sslSession() { return Optional.empty(); }
            public URI uri() { return null; }
            public HttpClient.Version version() { return HttpClient.Version.HTTP_1_1; }
        };
    }
}
