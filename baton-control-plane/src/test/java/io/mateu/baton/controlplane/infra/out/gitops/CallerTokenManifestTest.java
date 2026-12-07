package io.mateu.baton.controlplane.infra.out.gitops;

import org.junit.jupiter.api.Test;

import java.util.TreeMap;

import static org.assertj.core.api.Assertions.assertThat;

/** The GitOps fields of token exchange read as written, and files without them as before. */
class CallerTokenManifestTest {

    @Test
    void reads_the_caller_token_of_an_mcp_server_and_the_audience_of_an_api() {
        var files = new TreeMap<String, String>();
        files.put("crm.yaml", """
                kind: mcp
                id: crm
                url: http://crm:8108
                transport: SSE
                callerToken: EXCHANGE
                tokenAudience: crm-mcp
                """);
        files.put("plain.yaml", """
                kind: mcp
                id: plain
                url: http://plain:8108
                transport: SSE
                """);
        files.put("orders.yaml", """
                kind: apimcp
                id: orders
                apiKind: REST
                specUrl: http://orders/openapi.json
                auth: {type: TOKEN_EXCHANGE, tokenUrl: http://idp/token, clientId: baton-api-mcp, audience: orders-api}
                """);

        var catalogue = YamlCatalogueParser.parse(files, "test");

        var crm = catalogue.mcps().stream().filter(m -> m.id().equals("crm")).findFirst().orElseThrow();
        assertThat(crm.callerToken()).isEqualTo("EXCHANGE");
        assertThat(crm.tokenAudience()).isEqualTo("crm-mcp");
        var plain = catalogue.mcps().stream().filter(m -> m.id().equals("plain")).findFirst().orElseThrow();
        assertThat(plain.callerToken()).isNull();
        assertThat(catalogue.apiMcps().getFirst().auth().audience()).isEqualTo("orders-api");
    }
}
