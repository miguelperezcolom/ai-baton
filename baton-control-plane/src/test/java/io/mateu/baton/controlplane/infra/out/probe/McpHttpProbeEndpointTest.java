package io.mateu.baton.controlplane.infra.out.probe;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class McpHttpProbeEndpointTest {

    @Test
    void an_origin_gets_the_transports_usual_endpoint() {
        assertEquals("http://crm:8108/sse", McpHttpProbe.endpoint("http://crm:8108", true));
        assertEquals("http://crm:8108/mcp", McpHttpProbe.endpoint("http://crm:8108/", false));
    }

    @Test
    void a_url_with_a_path_is_the_endpoint() {
        assertEquals("http://api-mcp:8113/orders/sse", McpHttpProbe.endpoint("http://api-mcp:8113/orders/sse", true));
        assertEquals("http://api-mcp:8113/orders/mcp", McpHttpProbe.endpoint("http://api-mcp:8113/orders/mcp", false));
    }
}
