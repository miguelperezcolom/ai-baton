package io.mateu.baton.controlplane.domain.aggregates.apimcp;

import io.mateu.baton.controlplane.domain.aggregates.apimcp.vo.ApiAuth;
import io.mateu.baton.controlplane.domain.aggregates.apimcp.vo.ApiAuthType;
import io.mateu.baton.controlplane.domain.aggregates.apimcp.vo.ApiKeyLocation;
import io.mateu.baton.controlplane.domain.aggregates.apimcp.vo.ApiKind;
import io.mateu.baton.controlplane.domain.aggregates.apimcp.vo.ApiMcpId;
import io.mateu.baton.controlplane.domain.aggregates.apimcp.vo.ExposedTool;
import io.mateu.baton.controlplane.domain.aggregates.shared.vo.Endpoint;
import io.mateu.baton.controlplane.domain.aggregates.shared.vo.Name;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ApiMcpTest {

    private static ApiMcp api(ApiKind kind, String specUrl, String specContent, ApiAuth auth) {
        return ApiMcp.of(new ApiMcpId("orders"), new Name("Orders"), kind, null,
                Endpoint.ofNullable(specUrl), specContent, auth, null);
    }

    @Test
    void needs_its_document_by_url_or_inline() {
        assertThrows(IllegalArgumentException.class, () -> api(ApiKind.REST, null, " ", null));
        assertNotNull(api(ApiKind.REST, "https://x/openapi.json", null, null));
        assertTrue(api(ApiKind.SOAP, null, "<definitions/>", null).hasSpecContent());
    }

    @Test
    void auth_defaults_to_the_spec_for_rest_and_to_none_for_soap() {
        assertEquals(ApiAuthType.FROM_SPEC, api(ApiKind.REST, "https://x/o.json", null, null).getAuth().type());
        assertEquals(ApiAuthType.NONE, api(ApiKind.SOAP, "https://x/s?wsdl", null, null).getAuth().type());
    }

    @Test
    void ws_security_is_only_for_soap() {
        var wsSecurity = new ApiAuth(ApiAuthType.WS_SECURITY, "svc", null, null, null, null, null);
        assertThrows(IllegalArgumentException.class, () -> api(ApiKind.REST, "https://x/o.json", null, wsSecurity));
        assertEquals(ApiAuthType.WS_SECURITY, api(ApiKind.SOAP, "https://x/s?wsdl", null, wsSecurity).getAuth().type());
    }

    @Test
    void each_auth_type_asks_for_what_it_needs() {
        assertThrows(IllegalArgumentException.class, () -> new ApiAuth(ApiAuthType.BASIC, null, null, null, null, null, null));
        assertThrows(IllegalArgumentException.class, () -> new ApiAuth(ApiAuthType.API_KEY, null, " ", null, null, null, null));
        assertThrows(IllegalArgumentException.class, () -> new ApiAuth(ApiAuthType.OAUTH2_CLIENT_CREDENTIALS, null, null, null, "not a url", "c", null));
        assertThrows(IllegalArgumentException.class, () -> new ApiAuth(ApiAuthType.OAUTH2_CLIENT_CREDENTIALS, null, null, null, "https://idp/token", null, null));
        assertEquals(ApiKeyLocation.HEADER, new ApiAuth(ApiAuthType.API_KEY, null, "X-Key", null, null, null, null).keyIn());
    }

    @Test
    void only_ticked_operations_are_offered_and_only_they_need_a_description() {
        var api = api(ApiKind.REST, "https://x/o.json", null, null);
        api.exposeExactly(List.of(
                new ExposedTool("GET /orders/{id}", "get_order", "Reads one order", List.of(), true),
                new ExposedTool("DELETE /orders/{id}", "delete_order", null, List.of(), false)));

        assertEquals(List.of("get_order"), api.exposedTools().stream().map(ExposedTool::toolName).toList());
        assertTrue(api.isUsable());
        assertThrows(IllegalArgumentException.class, () ->
                new ExposedTool("DELETE /orders/{id}", "delete_order", null, List.of(), true));
    }

    @Test
    void a_catalogue_with_nothing_ticked_is_not_usable() {
        var api = api(ApiKind.REST, "https://x/o.json", null, null);
        api.exposeExactly(List.of(new ExposedTool("GET /orders", "list_orders", null, List.of(), false)));

        assertFalse(api.isUsable());
    }

    @Test
    void rows_written_before_the_flag_existed_are_offered() {
        assertTrue(new ExposedTool("GET /orders", "list_orders", "Lists orders", List.of(), null).exposed());
    }
}
