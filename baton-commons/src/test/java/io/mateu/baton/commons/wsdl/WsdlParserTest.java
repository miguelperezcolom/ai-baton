package io.mateu.baton.commons.wsdl;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WsdlParserTest {

    static String resource(String name) {
        try (var in = WsdlParserTest.class.getResourceAsStream("/wsdl/" + name)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Test
    void reads_a_document_literal_wsdl_and_prefers_the_soap_11_port() {
        var wsdl = WsdlParser.parse(resource("orders.wsdl"), null, null);

        assertEquals("Orders", wsdl.serviceName());
        assertEquals("OrdersSoap", wsdl.portName());
        assertEquals(List.of("OrdersSoap/GetOrder", "OrdersSoap/CreateOrder"),
                wsdl.operations().stream().map(SoapOperation::handle).toList());
        var get = wsdl.operation("OrdersSoap/GetOrder").orElseThrow();
        assertEquals(SoapVersion.SOAP_11, get.version());
        assertEquals("http://example.com/orders/GetOrder", get.soapAction());
        assertEquals("http://legacy.example.com/orders.asmx", get.endpoint());
        assertEquals("Reads one order.", get.documentation());
        assertEquals("GetOrder", get.input().name());
        assertEquals("http://example.com/orders", get.input().namespace());
    }

    @Test
    void the_input_schema_is_the_wrapper_elements_children() {
        var create = WsdlParser.parse(resource("orders.wsdl"), null, null)
                .operation("OrdersSoap/CreateOrder").orElseThrow();

        var schema = SoapCodec.inputSchema(create);

        @SuppressWarnings("unchecked") var properties = (Map<String, Object>) schema.get("properties");
        assertEquals(List.of("customer", "line", "due"), List.copyOf(properties.keySet()));
        assertEquals(List.of("customer", "line"), schema.get("required"));
        assertEquals(Map.of("type", "string", "description", "The customer's code"), properties.get("customer"));
        assertEquals("array", ((Map<?, ?>) properties.get("line")).get("type"));
        assertEquals(Map.of("type", "string", "format", "date"), properties.get("due"));
    }

    @Test
    void extensions_and_enumerations_are_followed() {
        var get = WsdlParser.parse(resource("orders.wsdl"), null, null)
                .operation("OrdersSoap/GetOrder").orElseThrow();

        var order = get.output().children().getFirst();
        assertEquals("GetOrderResult", order.name());
        assertEquals(List.of("id", "status", "line"), order.children().stream().map(XsdElement::name).toList());
        assertEquals(List.of("OPEN", "SHIPPED"), order.children().get(1).enumeration());
        assertTrue(order.children().get(2).repeated());
    }

    @Test
    void rpc_literal_wraps_the_parts_and_follows_imports() {
        var base = URI.create("http://rates.example.com/rates.wsdl");
        var wsdl = WsdlParser.parse(resource("rpc.wsdl"), base, uri -> {
            assertEquals("http://rates.example.com/types.xsd", uri.toString());
            return resource("types.xsd");
        });

        var quote = wsdl.operation("RatesPort/Quote").orElseThrow();
        assertEquals("Quote", quote.input().name());
        assertEquals("urn:rates", quote.input().namespace());
        assertEquals(List.of("from", "to", "when"), quote.input().children().stream().map(XsdElement::name).toList());
        assertNull(quote.input().children().getFirst().namespace());
        assertEquals("date", quote.input().children().get(2).simpleType());
    }

    @Test
    void without_a_loader_an_imported_type_is_an_open_object() {
        var quote = WsdlParser.parse(resource("rpc.wsdl"), null, null)
                .operation("RatesPort/Quote").orElseThrow();

        var when = quote.input().children().get(2);
        assertFalse(when.isSimple());
        assertTrue(when.children().isEmpty());
    }

    @Test
    void refuses_doctypes_and_non_wsdl_documents() {
        assertThrows(WsdlException.class, () -> WsdlParser.parse(
                "<!DOCTYPE x [<!ENTITY e SYSTEM \"file:///etc/passwd\">]><x>&e;</x>", null, null));
        var e = assertThrows(WsdlException.class, () -> WsdlParser.parse("<openapi/>", null, null));
        assertTrue(e.getMessage().contains("not a WSDL"));
    }
}
