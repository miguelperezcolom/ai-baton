package io.mateu.baton.controlplane.infra.out.apispec;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class SpecReadersTest {

    @Test
    void lists_the_operations_of_a_pasted_wsdl_by_port() throws Exception {
        var wsdl = Files.readString(Path.of("src/test/resources/orders.wsdl"));

        var operations = new WsdlSpecReader().read(null, wsdl);

        assertEquals("OrdersSoap/GetOrder", operations.getFirst().reference());
        assertEquals("Reads one order.", operations.getFirst().summary());
        assertEquals(2, operations.size());
    }

    @Test
    void says_which_arguments_each_operation_takes() throws Exception {
        var yaml = """
                openapi: 3.0.3
                info: {title: Orders, version: "1"}
                components:
                  parameters:
                    Tenant: {name: X-Tenant, in: header, schema: {type: string}}
                paths:
                  /orders/{id}:
                    parameters:
                      - {name: id, in: path, required: true, schema: {type: string}}
                    put:
                      parameters:
                        - {$ref: "#/components/parameters/Tenant"}
                        - {name: dryRun, in: query, schema: {type: boolean}}
                        - {name: session, in: cookie, schema: {type: string}}
                      requestBody: {content: {application/json: {schema: {type: object}}}}
                      responses: {"200": {description: ok}}
                """;

        var operation = new OpenApiSpecReader().read(null, yaml).getFirst();

        // The names the api-mcp tool takes: cookies are not forwarded, so not offered.
        assertEquals(java.util.List.of("id", "X-Tenant", "dryRun", "body"), operation.arguments());
        var wsdl = Files.readString(Path.of("src/test/resources/orders.wsdl"));
        assertFalse(new WsdlSpecReader().read(null, wsdl).getFirst().arguments().isEmpty());
    }

    @Test
    void lists_the_operations_of_a_pasted_openapi_document() {
        var yaml = """
                openapi: 3.0.3
                info: {title: Orders, version: "1"}
                paths:
                  /orders/{id}:
                    get: {operationId: getOrder, summary: Reads one order, responses: {"200": {description: ok}}}
                    delete: {responses: {"204": {description: gone}}}
                """;

        var operations = new OpenApiSpecReader().read(null, yaml);

        assertEquals(2, operations.size());
        assertEquals("GET /orders/{id}", operations.getFirst().reference());
        assertEquals("getOrder", operations.getFirst().operationId());
    }

    @Test
    void says_so_when_there_is_no_document_at_all() {
        var e = assertThrows(IllegalArgumentException.class, () -> new WsdlSpecReader().read(null, null));
        assertTrue(e.getMessage().contains("paste it or upload it"));
    }

    @Test
    void a_wsdl_that_is_not_xml_is_refused_in_words() {
        assertThrows(IllegalArgumentException.class, () -> new WsdlSpecReader().read(null, "openapi: 3.0.0"));
    }
}
