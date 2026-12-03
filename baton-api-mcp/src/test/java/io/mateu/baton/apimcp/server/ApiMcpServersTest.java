package io.mateu.baton.apimcp.server;

import io.mateu.baton.apimcp.call.ApiCaller;
import io.mateu.baton.apimcp.call.Authenticator;
import io.mateu.baton.apimcp.call.SoapCaller;
import io.mateu.baton.apimcp.catalogue.CataloguedApi;
import io.mateu.baton.apimcp.catalogue.CatalogueClient;
import io.mateu.baton.apimcp.spec.SpecResolver;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Which catalogue entries become endpoints, and which deliberately do not.
 *
 * <p>The catalogue is stubbed by subclassing the client rather than mocking it: what is being
 * asserted is what this class does with an answer, and a subclass that returns one is the whole
 * of the setup.
 */
class ApiMcpServersTest {

    private static final String SPEC =
            Path.of("src/test/resources/bookings-openapi.yaml").toAbsolutePath().toString();

    /** A catalogue that answers with whatever the test set, without a control plane. */
    private static class StubCatalogue extends CatalogueClient {
        private List<CataloguedApi> apis = List.of();

        StubCatalogue() {
            super("http://localhost:0", new io.mateu.baton.commons.security.ServiceToken("t"));
        }

        @Override
        public List<CataloguedApi> fetch() {
            return apis;
        }
    }

    private final StubCatalogue catalogue = new StubCatalogue();
    private static final io.mateu.baton.commons.security.TokenVerifier UNCONFIGURED =
            new io.mateu.baton.commons.security.TokenVerifier(
                    new io.mateu.baton.commons.security.TokenVerifier.Settings(null, null, null, null, null));

    private final ApiMcpServers servers =
            new ApiMcpServers(catalogue, new SpecResolver(), new ApiCaller(), new SoapCaller(), new Authenticator(), UNCONFIGURED);

    private static CataloguedApi api(String id, CataloguedApi.Tool... tools) {
        return new CataloguedApi(id, "Bookings", "REST", "http://booking:8108", SPEC,
                "s3cret", List.of(tools), "The bookings API");
    }

    private static CataloguedApi.Tool tool(String operation, String name, List<String> roles) {
        return new CataloguedApi.Tool(operation, name, "Reads one booking by its id", roles);
    }

    @Test
    void serves_an_entry_whose_tools_resolve_against_its_spec() {
        catalogue.apis = List.of(api("bookings",
                tool("GET /bookings/{id}", "get_booking", List.of())));

        servers.refresh();

        assertThat(servers.endpointCount()).isEqualTo(1);
    }

    @Test
    void refuses_to_serve_a_role_restricted_tool_when_tokens_cannot_be_verified() {
        // Fails CLOSED. Without a way to verify the caller's token, serving it anyway would turn a
        // stated restriction into none at all, silently.
        catalogue.apis = List.of(api("bookings",
                tool("GET /bookings/{id}", "get_booking", List.of("booking-admin"))));

        servers.refresh();

        assertThat(servers.endpointCount()).isZero();
    }

    @Test
    void a_role_restricted_tool_refuses_a_caller_without_a_verified_token() {
        var verifying = new ApiMcpServers(catalogue, new SpecResolver(), new ApiCaller(), new SoapCaller(), new Authenticator(),
                new io.mateu.baton.commons.security.TokenVerifier(
                        new io.mateu.baton.commons.security.TokenVerifier.Settings(null, "http://127.0.0.1:1/jwks", null, null, null)));
        catalogue.apis = List.of(api("bookings",
                tool("GET /bookings/{id}", "get_booking", List.of("booking-admin"))));

        verifying.refresh();

        assertThat(verifying.endpointCount()).isEqualTo(1);
        assertThat(verifying.refusalFor(io.modelcontextprotocol.common.McpTransportContext.EMPTY,
                List.of("booking-admin"))).startsWith("Not allowed");
        assertThat(verifying.refusalFor(io.modelcontextprotocol.common.McpTransportContext.create(
                java.util.Map.of("authorization", "Bearer forged.token.here")),
                List.of("booking-admin"))).startsWith("Not allowed");
    }

    @Test
    void drops_a_tool_naming_an_operation_the_spec_no_longer_declares() {
        catalogue.apis = List.of(api("bookings",
                tool("GET /bookings/{id}", "get_booking", List.of()),
                tool("DELETE /bookings/{id}", "delete_booking", List.of())));

        servers.refresh();

        // The entry is still served — losing one tool degrades it, and refusing the whole API
        // because one operation was removed would take the working tools down with it.
        assertThat(servers.endpointCount()).isEqualTo(1);
    }

    @Test
    void does_not_serve_a_kind_it_cannot_call() {
        // An endpoint that answered with no tools would look like a working server offering nothing.
        catalogue.apis = List.of(new CataloguedApi("legacy", "Legacy", "GRAPHQL",
                "http://legacy", SPEC, null,
                List.of(tool("GET /bookings/{id}", "get_booking", List.of())), null));

        servers.refresh();

        assertThat(servers.endpointCount()).isZero();
    }

    @Test
    void serves_a_soap_api_from_a_pasted_wsdl() throws Exception {
        var wsdl = java.nio.file.Files.readString(Path.of("src/test/resources/orders.wsdl"));
        catalogue.apis = List.of(new CataloguedApi("orders", "Orders", "SOAP", null, null, wsdl,
                new CataloguedApi.Auth("WS_SECURITY", "svc", null, null, null, null, null), "pw",
                List.of(new CataloguedApi.Tool("OrdersSoap/GetOrder", "get_order", "Reads one order", List.of()),
                        new CataloguedApi.Tool("OrdersSoap/Gone", "gone", "Not in the WSDL", List.of())),
                null));

        servers.refresh();

        assertThat(servers.endpointCount()).isEqualTo(1);
    }

    @Test
    void a_pasted_openapi_document_with_no_base_url_and_no_server_is_not_served() throws Exception {
        var spec = java.nio.file.Files.readString(Path.of(SPEC)).replaceAll("(?ms)^servers:.*?(?=^\\S)", "");
        catalogue.apis = List.of(new CataloguedApi("bookings", "Bookings", "REST", null, null, spec,
                null, null, List.of(tool("GET /bookings/{id}", "get_booking", List.of())), null));

        servers.refresh();

        assertThat(servers.endpointCount()).isZero();
    }

    @Test
    void a_pasted_openapi_document_with_a_base_url_is_served() throws Exception {
        var spec = java.nio.file.Files.readString(Path.of(SPEC));
        catalogue.apis = List.of(new CataloguedApi("bookings", "Bookings", "REST", "http://booking:8108",
                null, spec, null, null, List.of(tool("GET /bookings/{id}", "get_booking", List.of())), null));

        servers.refresh();

        assertThat(servers.endpointCount()).isEqualTo(1);
    }

    @Test
    void leaves_an_unchanged_entry_alone_across_polls() {
        // A remount drops every connected agent's session. A poll that finds nothing changed has
        // to do nothing at all, and the signature is what decides that.
        catalogue.apis = List.of(api("bookings",
                tool("GET /bookings/{id}", "get_booking", List.of())));

        servers.refresh();
        servers.refresh();
        servers.refresh();

        assertThat(servers.mountsPerformed()).isEqualTo(1);
        assertThat(servers.endpointCount()).isEqualTo(1);
    }

    @Test
    void rebuilds_an_entry_whose_offer_changed() {
        catalogue.apis = List.of(api("bookings",
                tool("GET /bookings/{id}", "get_booking", List.of())));
        servers.refresh();

        catalogue.apis = List.of(api("bookings",
                tool("GET /bookings/{id}", "get_booking", List.of()),
                tool("POST /bookings", "create_booking", List.of())));
        servers.refresh();

        assertThat(servers.mountsPerformed()).isEqualTo(2);
        assertThat(servers.endpointCount()).isEqualTo(1);
    }

    @Test
    void unmounts_an_entry_that_left_the_catalogue() {
        catalogue.apis = List.of(api("bookings",
                tool("GET /bookings/{id}", "get_booking", List.of())));
        servers.refresh();

        catalogue.apis = List.of();
        servers.refresh();

        assertThat(servers.endpointCount()).isZero();
    }
}
