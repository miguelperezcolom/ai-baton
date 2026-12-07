package io.mateu.baton.apimcp.call;

import com.sun.net.httpserver.HttpServer;
import io.mateu.baton.apimcp.catalogue.CataloguedApi;
import io.mateu.baton.apimcp.spec.ResolvedSpec;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AuthenticatorTest {

    private HttpServer server;

    @AfterEach
    void stop() {
        if (server != null) {
            server.stop(0);
        }
    }

    private static CataloguedApi api(CataloguedApi.Auth auth, String secret) {
        return new CataloguedApi("a", "A", "REST", "http://a", "http://a/spec", null, auth, secret,
                List.of(), null);
    }

    private static CataloguedApi.Auth auth(String type) {
        return new CataloguedApi.Auth(type, null, null, null, null, null, null);
    }

    private final Authenticator authenticator = new Authenticator();

    @Test
    void from_spec_places_the_secret_where_the_document_says() {
        var placement = new ResolvedSpec.CredentialPlacement(ResolvedSpec.CredentialPlacement.Kind.QUERY, "key");
        var credentials = authenticator.credentialsFor(api(null, "s3cret"),
                new ResolvedSpec(Map.of(), placement), null);

        assertThat(credentials.query()).containsExactly(Map.entry("key", "s3cret"));
        assertThat(credentials.headers()).isEmpty();
    }

    @Test
    void basic_combines_the_username_and_the_secret() {
        var credentials = authenticator.credentialsFor(api(new CataloguedApi.Auth("BASIC", "svc",
                null, null, null, null, null), "pw"), null, null);

        assertThat(credentials.headers()).containsExactly(Map.entry("Authorization", "Basic c3ZjOnB3"));
    }

    @Test
    void an_api_key_goes_in_the_named_header_query_or_cookie() {
        assertThat(authenticator.credentialsFor(api(new CataloguedApi.Auth("API_KEY", null,
                "X-API-Key", "HEADER", null, null, null), "k"), null, null).headers())
                .containsExactly(Map.entry("X-API-Key", "k"));
        assertThat(authenticator.credentialsFor(api(new CataloguedApi.Auth("API_KEY", null,
                "api_key", "QUERY", null, null, null), "k"), null, null).query())
                .containsExactly(Map.entry("api_key", "k"));
        assertThat(authenticator.credentialsFor(api(new CataloguedApi.Auth("API_KEY", null,
                "sid", "COOKIE", null, null, null), "k"), null, null).cookies())
                .containsExactly(Map.entry("sid", "k"));
    }

    @Test
    void bearer_without_a_stored_secret_is_refused_rather_than_sent_anonymous() {
        assertThatThrownBy(() -> authenticator.credentialsFor(api(auth("BEARER"), null), null, null))
                .isInstanceOf(Authenticator.AuthenticationException.class);
    }

    @Test
    void none_sends_nothing_even_with_a_secret_stored() {
        var credentials = authenticator.credentialsFor(api(auth("NONE"), "s3cret"), null, null);

        assertThat(credentials.headers()).isEmpty();
        assertThat(credentials.query()).isEmpty();
    }

    @Test
    void forward_caller_passes_on_the_callers_own_token() {
        var credentials = authenticator.credentialsFor(api(auth("FORWARD_CALLER"), null), null,
                "Bearer callers.jwt");

        assertThat(credentials.headers()).containsExactly(Map.entry("Authorization", "Bearer callers.jwt"));
        assertThatThrownBy(() -> authenticator.credentialsFor(api(auth("FORWARD_CALLER"), null), null, null))
                .hasMessageContaining("carried none");
    }

    @Test
    void ws_security_is_a_username_token_and_no_header() {
        var credentials = authenticator.credentialsFor(api(new CataloguedApi.Auth("WS_SECURITY",
                "svc", null, null, null, null, null), "pw"), null, null);

        assertThat(credentials.usernameToken().username()).isEqualTo("svc");
        assertThat(credentials.usernameToken().password()).isEqualTo("pw");
        assertThat(credentials.headers()).isEmpty();
    }

    @Test
    void client_credentials_fetches_a_token_once_and_renews_it_before_it_expires() throws Exception {
        var requests = new AtomicInteger();
        var form = new AtomicReference<String>();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/token", exchange -> {
            form.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            var body = ("{\"access_token\":\"t" + requests.incrementAndGet()
                    + "\",\"expires_in\":300}").getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        var now = new AtomicReference<>(Instant.parse("2026-12-03T10:00:00Z"));
        var clock = new Clock() {
            @Override public java.time.ZoneId getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(java.time.ZoneId zone) { return this; }
            @Override public Instant instant() { return now.get(); }
        };
        var oauth = new Authenticator(clock);
        var api = api(new CataloguedApi.Auth("OAUTH2_CLIENT_CREDENTIALS", null, null, null,
                "http://127.0.0.1:" + server.getAddress().getPort() + "/token", "baton", "orders.read"),
                "client-secret");

        var first = oauth.credentialsFor(api, null, null);
        var second = oauth.credentialsFor(api, null, null);
        now.set(now.get().plus(Duration.ofSeconds(280)));
        var renewed = oauth.credentialsFor(api, null, null);

        assertThat(first.headers()).containsExactly(Map.entry("Authorization", "Bearer t1"));
        assertThat(second.headers()).containsExactly(Map.entry("Authorization", "Bearer t1"));
        assertThat(renewed.headers()).containsExactly(Map.entry("Authorization", "Bearer t2"));
        assertThat(requests.get()).isEqualTo(2);
        assertThat(form.get()).contains("grant_type=client_credentials", "client_id=baton",
                "client_secret=client-secret", "scope=orders.read");
    }

    @Test
    void a_refused_client_credentials_request_is_said_plainly() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/token", exchange -> {
            exchange.sendResponseHeaders(401, -1);
            exchange.close();
        });
        server.start();
        var api = api(new CataloguedApi.Auth("OAUTH2_CLIENT_CREDENTIALS", null, null, null,
                "http://127.0.0.1:" + server.getAddress().getPort() + "/token", "baton", null), "bad");

        assertThatThrownBy(() -> authenticator.credentialsFor(api, null, null))
                .isInstanceOf(Authenticator.AuthenticationException.class)
                .hasMessageContaining("HTTP 401");
    }

    @Test
    void token_exchange_trades_the_callers_token_for_one_for_the_apis_audience() throws Exception {
        var sent = new AtomicReference<String>();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/token", exchange -> {
            sent.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            var body = "{\"access_token\":\"for-orders\",\"expires_in\":300}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        var auth = new CataloguedApi.Auth("TOKEN_EXCHANGE", null, null, null,
                "http://127.0.0.1:" + server.getAddress().getPort() + "/token", "baton-api-mcp", null, "orders-api");

        var credentials = authenticator.credentialsFor(api(auth, "client-secret"), null, "Bearer user-token");

        assertThat(credentials.headers()).containsExactly(Map.entry("Authorization", "Bearer for-orders"));
        assertThat(sent.get()).contains("subject_token=user-token").contains("audience=orders-api")
                .contains("client_id=baton-api-mcp").contains("client_secret=client-secret");
        assertThatThrownBy(() -> authenticator.credentialsFor(api(auth, "client-secret"), null, null))
                .isInstanceOf(Authenticator.AuthenticationException.class);
    }

    @Test
    void the_catalogue_entry_reads_with_and_without_an_audience() throws Exception {
        var json = new com.fasterxml.jackson.databind.ObjectMapper();
        var with = json.readValue("{\"type\":\"TOKEN_EXCHANGE\",\"tokenUrl\":\"http://idp/t\",\"clientId\":\"c\",\"audience\":\"orders-api\"}",
                CataloguedApi.Auth.class);
        var without = json.readValue("{\"type\":\"BEARER\"}", CataloguedApi.Auth.class);

        assertThat(with.audience()).isEqualTo("orders-api");
        assertThat(without.audience()).isNull();
    }
}
