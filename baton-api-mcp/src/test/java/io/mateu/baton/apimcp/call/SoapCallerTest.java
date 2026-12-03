package io.mateu.baton.apimcp.call;

import com.sun.net.httpserver.HttpServer;
import io.mateu.baton.commons.wsdl.WsdlDocument;
import io.mateu.baton.commons.wsdl.WsdlParser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class SoapCallerTest {

    private HttpServer server;
    private String endpoint;
    private final AtomicReference<String> received = new AtomicReference<>();
    private final AtomicReference<String> soapAction = new AtomicReference<>();
    private final AtomicReference<String> authorization = new AtomicReference<>();
    private volatile int status = 200;
    private volatile String answer;
    private WsdlDocument orders;
    private final SoapCaller caller = new SoapCaller();

    @BeforeEach
    void start() throws Exception {
        orders = WsdlParser.parse(Files.readString(Path.of("src/test/resources/orders.wsdl")), null, null);
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/orders.asmx", exchange -> {
            received.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            soapAction.set(exchange.getRequestHeaders().getFirst("SOAPAction"));
            authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            var body = answer.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "text/xml; charset=utf-8");
            exchange.sendResponseHeaders(status, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        endpoint = "http://127.0.0.1:" + server.getAddress().getPort() + "/orders.asmx";
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Test
    void posts_an_envelope_with_the_soap_action_and_hands_back_json() {
        answer = """
                <soap:Envelope xmlns:soap="http://schemas.xmlsoap.org/soap/envelope/"><soap:Body>
                <GetOrderResponse xmlns="http://example.com/orders"><GetOrderResult><id>7</id>
                <status>OPEN</status></GetOrderResult></GetOrderResponse></soap:Body></soap:Envelope>""";

        var outcome = caller.call(endpoint, Credentials.header("Authorization", "Basic x"),
                orders.operation("OrdersSoap/GetOrder").orElseThrow(), Map.of("orderId", 7));

        assertThat(outcome.ok()).isTrue();
        assertThat(outcome.text()).contains("\"GetOrderResult\"", "\"id\":\"7\"", "\"status\":\"OPEN\"");
        assertThat(soapAction.get()).isEqualTo("\"http://example.com/orders/GetOrder\"");
        assertThat(authorization.get()).isEqualTo("Basic x");
        assertThat(received.get()).contains("<ns0:GetOrder><ns0:orderId>7</ns0:orderId></ns0:GetOrder>");
    }

    @Test
    void a_fault_is_an_answer_the_model_is_told_about() {
        status = 500;
        answer = """
                <soap:Envelope xmlns:soap="http://schemas.xmlsoap.org/soap/envelope/"><soap:Body>
                <soap:Fault><faultcode>soap:Client</faultcode><faultstring>No order 7</faultstring>
                </soap:Fault></soap:Body></soap:Envelope>""";

        var outcome = caller.call(endpoint, Credentials.none(),
                orders.operation("OrdersSoap/GetOrder").orElseThrow(), Map.of("orderId", 7));

        assertThat(outcome.ok()).isFalse();
        assertThat(outcome.text()).contains("SOAP fault", "No order 7");
        assertThat(outcome.status()).isEqualTo(500);
    }

    @Test
    void a_username_token_travels_in_the_envelope() {
        answer = "<soap:Envelope xmlns:soap=\"http://schemas.xmlsoap.org/soap/envelope/\"><soap:Body/></soap:Envelope>";

        var outcome = caller.call(endpoint, Credentials.usernameToken("svc", "pw"),
                orders.operation("OrdersSoap/GetOrder").orElseThrow(), Map.of("orderId", 7));

        assertThat(outcome.ok()).isTrue();
        assertThat(received.get()).contains("<wsse:Username>svc</wsse:Username>");
        assertThat(authorization.get()).isNull();
    }

    @Test
    void something_that_is_not_an_envelope_is_passed_on_as_it_came() {
        status = 401;
        answer = "<html>Unauthorized</html>";

        var outcome = caller.call(endpoint, Credentials.none(),
                orders.operation("OrdersSoap/GetOrder").orElseThrow(), Map.of("orderId", 7));

        assertThat(outcome.ok()).isFalse();
        assertThat(outcome.text()).contains("HTTP 401", "Unauthorized");
    }
}
