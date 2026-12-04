package io.mateu.baton.apimcp.server;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import io.mateu.baton.apimcp.call.ApiCaller;
import io.mateu.baton.apimcp.call.Authenticator;
import io.mateu.baton.apimcp.call.SoapCaller;
import io.mateu.baton.apimcp.catalogue.CatalogueClient;
import io.mateu.baton.apimcp.catalogue.FlowGrantsClient;
import io.mateu.baton.apimcp.catalogue.CataloguedApi;
import io.mateu.baton.apimcp.spec.SpecResolver;
import io.mateu.baton.commons.security.ServiceToken;
import io.mateu.baton.commons.security.TokenVerifier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The gateway as a workflow sees it: who may call, what reaches the API, what comes back.
 *
 * <p>Against a real HTTP server standing in for the API, so what is asserted is what went on the
 * wire — in particular that the catalogue's credential is put there by Baton and not by the caller.
 */
class OperationsGatewayTest {

    private static final String SPEC =
            Path.of("src/test/resources/bookings-openapi.yaml").toAbsolutePath().toString();
    private static final RSAKey KEY = key();
    private static final ObjectMapper JSON = new ObjectMapper();

    private HttpServer api;
    private final AtomicReference<String> seenUri = new AtomicReference<>();
    private final AtomicReference<String> seenKey = new AtomicReference<>();
    private final AtomicReference<String> seenBody = new AtomicReference<>();
    private int status = 200;
    private String answer = "{\"id\":\"B-1\",\"leadName\":\"Ada\"}";

    private OperationsGateway gateway;
    private OperationsGateway unverifiedGateway;
    private ApiMcpServers servers;
    private TokenVerifier verifier;

    @BeforeEach
    void start() throws Exception {
        api = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        api.createContext("/", exchange -> {
            seenUri.set(exchange.getRequestMethod() + " " + exchange.getRequestURI());
            seenKey.set(exchange.getRequestHeaders().getFirst("X-Api-Key"));
            seenBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            var bytes = answer.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        api.start();
        var baseUrl = "http://127.0.0.1:" + api.getAddress().getPort();
        var catalogue = new CatalogueClient("http://localhost:0", new ServiceToken("t")) {
            @Override
            public List<CataloguedApi> fetch() {
                return List.of(new CataloguedApi("bookings", "Bookings", "REST", baseUrl, SPEC, "s3cret",
                        List.of(new CataloguedApi.Tool("GET /bookings/{id}", "get_booking", "Reads a booking", List.of()),
                                new CataloguedApi.Tool("POST /bookings", "create_booking", "Creates a booking",
                                        List.of("booking-admin"))),
                        "The bookings API"));
            }
        };
        verifier = new TokenVerifier(new TokenVerifier.Settings("iss", "unused", null, null, null),
                new ImmutableJWKSet<>(new JWKSet(KEY.toPublicJWK())));
        servers = new ApiMcpServers(catalogue, new SpecResolver(), new ApiCaller(), new SoapCaller(),
                new Authenticator(), verifier);
        servers.refresh();
        gateway = new OperationsGateway(servers, verifier, "flow-runner");
        unverifiedGateway = new OperationsGateway(servers,
                new TokenVerifier(new TokenVerifier.Settings(null, null, null, null, null)), "flow-runner");
    }

    @AfterEach
    void stop() {
        api.stop(0);
    }

    @Test
    void calls_the_operation_with_the_catalogue_credential_and_returns_the_api_answer() throws Exception {
        var response = gateway.call("bookings", "get_booking", token("flow-runner"), null, null,
                Map.of("id", "B-1", "verbose", true));

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(seenUri.get()).isEqualTo("GET /bookings/B-1?verbose=true");
        assertThat(seenKey.get()).isEqualTo("s3cret");
        var body = JSON.readTree(response.getBody());
        assertThat(body.path("ok").asBoolean()).isTrue();
        assertThat(body.path("status").asInt()).isEqualTo(200);
        // The API's JSON as JSON, so a flow can map body.leadName without parsing a string.
        assertThat(body.path("body").path("leadName").asText()).isEqualTo("Ada");
    }

    @Test
    void passes_the_idempotency_key_on_to_the_api() throws Exception {
        var seenIdempotency = new AtomicReference<String>();
        api.createContext("/bookings/B-9", exchange -> {
            seenIdempotency.set(exchange.getRequestHeaders().getFirst("Idempotency-Key"));
            exchange.sendResponseHeaders(200, 2);
            exchange.getResponseBody().write("{}".getBytes());
            exchange.close();
        });

        gateway.call("bookings", "get_booking", token("flow-runner"), "step-exec-42", null, Map.of("id", "B-9"));

        assertThat(seenIdempotency.get()).isEqualTo("step-exec-42");
    }

    @Test
    void passes_on_the_api_status_so_the_callers_retry_policy_applies() throws Exception {
        status = 503;
        answer = "{\"message\":\"down for maintenance\"}";

        var response = gateway.call("bookings", "get_booking", token("flow-runner"), null, null, Map.of("id", "B-1"));

        assertThat(response.getStatusCode().value()).isEqualTo(503);
        var body = JSON.readTree(response.getBody());
        assertThat(body.path("ok").asBoolean()).isFalse();
        assertThat(body.path("body").path("message").asText()).isEqualTo("down for maintenance");
    }

    @Test
    void refuses_a_caller_without_a_token() throws Exception {
        assertThat(gateway.call("bookings", "get_booking", null, null, null, Map.of("id", "B-1"))
                .getStatusCode().value()).isEqualTo(401);
        assertThat(seenUri.get()).isNull();
    }

    @Test
    void refuses_a_caller_without_the_gateway_role() throws Exception {
        assertThat(gateway.call("bookings", "get_booking", token("user"), null, null, Map.of("id", "B-1"))
                .getStatusCode().value()).isEqualTo(403);
        assertThat(seenUri.get()).isNull();
    }

    @Test
    void keeps_a_tools_own_role_restriction() throws Exception {
        var refused = gateway.call("bookings", "create_booking", token("flow-runner"), null, null,
                Map.of("body", Map.of("leadName", "Ada")));
        assertThat(refused.getStatusCode().value()).isEqualTo(403);
        assertThat(seenUri.get()).isNull();

        status = 201;
        var allowed = gateway.call("bookings", "create_booking", token("flow-runner", "booking-admin"), null, null,
                Map.of("body", Map.of("leadName", "Ada")));
        assertThat(allowed.getStatusCode().value()).isEqualTo(201);
        assertThat(seenUri.get()).isEqualTo("POST /bookings");
        assertThat(JSON.readTree(seenBody.get()).path("leadName").asText()).isEqualTo("Ada");
    }

    @Test
    void lets_a_flow_call_only_the_operations_its_definition_calls() throws Exception {
        var grants = new FlowGrantsClient("http://localhost:0", new ServiceToken("t"), java.time.Duration.ofSeconds(10)) {
            @Override
            protected Map<String, List<String>> fetch() {
                return Map.of("hello-flow", List.of("bookings/get_booking"));
            }
        };
        var perFlow = new OperationsGateway(servers, verifier, "flow-runner", grants, true);

        assertThat(perFlow.call("bookings", "get_booking", token("flow-runner"), null, "hello-flow", Map.of("id", "B-1"))
                .getStatusCode().value()).isEqualTo(200);
        seenUri.set(null);
        assertThat(perFlow.call("bookings", "create_booking", token("flow-runner", "booking-admin"), null, "hello-flow",
                Map.of("body", Map.of())).getStatusCode().value()).isEqualTo(403);
        assertThat(perFlow.call("bookings", "get_booking", token("flow-runner"), null, "other-flow", Map.of("id", "B-1"))
                .getStatusCode().value()).isEqualTo(403);
        assertThat(perFlow.call("bookings", "get_booking", token("flow-runner"), null, null, Map.of("id", "B-1"))
                .getStatusCode().value()).isEqualTo(403);
        assertThat(seenUri.get()).isNull();
    }

    @Test
    void refuses_every_flow_when_their_operations_were_never_read() throws Exception {
        var grants = new FlowGrantsClient("http://localhost:0", new ServiceToken("t"), java.time.Duration.ofSeconds(10)) {
            @Override
            protected Map<String, List<String>> fetch() {
                throw new IllegalStateException("control plane down");
            }
        };
        var perFlow = new OperationsGateway(servers, verifier, "flow-runner", grants, true);

        assertThat(perFlow.call("bookings", "get_booking", token("flow-runner"), null, "hello-flow", Map.of("id", "B-1"))
                .getStatusCode().value()).isEqualTo(403);
        assertThat(seenUri.get()).isNull();
    }

    @Test
    void answers_404_for_an_operation_that_is_not_exposed() throws Exception {
        assertThat(gateway.call("bookings", "delete_booking", token("flow-runner"), null, null, Map.of())
                .getStatusCode().value()).isEqualTo(404);
        assertThat(gateway.call("nope", "get_booking", token("flow-runner"), null, null, Map.of())
                .getStatusCode().value()).isEqualTo(404);
    }

    @Test
    void answers_502_when_no_answer_came() throws Exception {
        api.stop(0);

        var response = gateway.call("bookings", "get_booking", token("flow-runner"), null, null, Map.of("id", "B-1"));

        assertThat(response.getStatusCode().value()).isEqualTo(502);
        assertThat(JSON.readTree(response.getBody()).path("status").asInt()).isZero();
    }

    @Test
    void is_off_when_tokens_cannot_be_verified() throws Exception {
        assertThat(unverifiedGateway.call("bookings", "get_booking", "Bearer x", null, null, Map.of("id", "B-1"))
                .getStatusCode().value()).isEqualTo(503);
        assertThat(seenUri.get()).isNull();
    }

    @Test
    void lists_only_the_operations_the_caller_may_call() throws Exception {
        var plain = JSON.readTree(gateway.list(token("flow-runner")).getBody());
        assertThat(plain).hasSize(1);
        assertThat(plain.get(0).path("tool").asText()).isEqualTo("get_booking");
        assertThat(plain.get(0).path("path").asText()).isEqualTo("/ops/bookings/get_booking");
        assertThat(plain.get(0).path("inputSchema").path("properties").has("id")).isTrue();

        var admin = JSON.readTree(gateway.list(token("flow-runner", "booking-admin")).getBody());
        assertThat(admin).hasSize(2);
    }

    private static String token(String... roles) throws Exception {
        var claims = new JWTClaimsSet.Builder().subject("svc-1").issuer("iss")
                .expirationTime(new Date(System.currentTimeMillis() + 3_600_000))
                .claim("preferred_username", "flows")
                .claim("realm_access", Map.of("roles", List.of(roles)))
                .build();
        var jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(KEY.getKeyID())
                .type(JOSEObjectType.JWT).build(), claims);
        jwt.sign(new RSASSASigner(KEY));
        return "Bearer " + jwt.serialize();
    }

    private static RSAKey key() {
        try {
            return new RSAKeyGenerator(2048).keyID("k1").generate();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
