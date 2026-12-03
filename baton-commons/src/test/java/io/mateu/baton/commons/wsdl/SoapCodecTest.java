package io.mateu.baton.commons.wsdl;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SoapCodecTest {

    private final WsdlDocument orders = WsdlParser.parse(WsdlParserTest.resource("orders.wsdl"), null, null);

    @Test
    void writes_qualified_elements_in_schema_order_with_repeated_items() {
        var create = orders.operation("OrdersSoap/CreateOrder").orElseThrow();

        var xml = SoapCodec.envelope(create, Map.of(
                "line", List.of(Map.of("sku", "A&B", "qty", 2), Map.of("qty", 1, "sku", "C")),
                "customer", "ACME"), null);

        assertTrue(xml.contains("xmlns:soap=\"http://schemas.xmlsoap.org/soap/envelope/\""), xml);
        assertTrue(xml.contains("xmlns:ns0=\"http://example.com/orders\""), xml);
        assertTrue(xml.contains("<soap:Body><ns0:CreateOrder><ns0:customer>ACME</ns0:customer>"
                + "<ns0:line><ns0:sku>A&amp;B</ns0:sku><ns0:qty>2</ns0:qty></ns0:line>"
                + "<ns0:line><ns0:sku>C</ns0:sku><ns0:qty>1</ns0:qty></ns0:line>"
                + "</ns0:CreateOrder></soap:Body>"), xml);
    }

    @Test
    void rpc_parts_are_unqualified_inside_the_operation_wrapper() {
        var quote = WsdlParser.parse(WsdlParserTest.resource("rpc.wsdl"), null, null)
                .operation("RatesPort/Quote").orElseThrow();

        var xml = SoapCodec.envelope(quote, Map.of("from", "EUR", "to", "USD"), null);

        assertTrue(xml.contains("<ns0:Quote><from>EUR</from><to>USD</to></ns0:Quote>"), xml);
    }

    @Test
    void a_username_token_goes_in_the_header() {
        var get = orders.operation("OrdersSoap/GetOrder").orElseThrow();

        var xml = SoapCodec.envelope(get, Map.of("orderId", 7), new SoapCodec.UsernameToken("svc", "p<w"));

        assertTrue(xml.contains("<wsse:Username>svc</wsse:Username>"), xml);
        assertTrue(xml.contains(">p&lt;w</wsse:Password>"), xml);
    }

    @Test
    void reads_a_response_into_plain_values() {
        var response = SoapCodec.read("""
                <soap:Envelope xmlns:soap="http://schemas.xmlsoap.org/soap/envelope/">
                  <soap:Body><GetOrderResponse xmlns="http://example.com/orders"><GetOrderResult>
                    <id>7</id><status>OPEN</status>
                    <line><sku>A</sku><qty>2</qty></line><line><sku>C</sku><qty>1</qty></line>
                  </GetOrderResult></GetOrderResponse></soap:Body></soap:Envelope>""");

        assertFalse(response.fault());
        @SuppressWarnings("unchecked")
        var result = (Map<String, Object>) ((Map<String, Object>) ((Map<String, Object>) response.body())
                .get("GetOrderResponse")).get("GetOrderResult");
        assertEquals("7", result.get("id"));
        assertEquals(2, ((List<?>) result.get("line")).size());
    }

    @Test
    void reads_soap_11_and_12_faults() {
        var f11 = SoapCodec.read("""
                <s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/"><s:Body><s:Fault>
                <faultcode>s:Client</faultcode><faultstring>Order 9 does not exist</faultstring>
                </s:Fault></s:Body></s:Envelope>""");
        var f12 = SoapCodec.read("""
                <s:Envelope xmlns:s="http://www.w3.org/2003/05/soap-envelope"><s:Body><s:Fault>
                <s:Code><s:Value>s:Sender</s:Value></s:Code><s:Reason><s:Text xml:lang="en">Bad input</s:Text></s:Reason>
                </s:Fault></s:Body></s:Envelope>""");

        assertTrue(f11.fault());
        assertEquals("Order 9 does not exist", f11.faultMessage());
        assertEquals("Bad input", f12.faultMessage());
    }
}
