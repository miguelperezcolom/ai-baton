package io.mateu.baton.apimcp.call;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.mateu.baton.commons.wsdl.SoapCodec;
import io.mateu.baton.commons.wsdl.SoapOperation;
import io.mateu.baton.commons.wsdl.WsdlException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Map;

/**
 * Calls a SOAP operation: the model's JSON becomes an envelope, the answer's body becomes JSON.
 *
 * <p>Like {@link ApiCaller}, a fault is a RESULT the model is told about, not an exception, and
 * nothing here logs the arguments or the credentials.
 */
@Component
@Slf4j
public class SoapCaller {

    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(45);
    private static final int MAX_RESPONSE_CHARS = 60_000;

    private final HttpClient http = HttpClient.newBuilder()
            // HTTP/1.1: an h2c upgrade on plain http makes some servers (old IIS among them) hang up.
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();
    private final ObjectMapper json = new ObjectMapper();

    /**
     * @param endpoint where to POST: the catalogue's base url, or else the WSDL's service address
     */
    public ApiCaller.Outcome call(String endpoint, Credentials credentials, SoapOperation operation,
                                  Map<String, Object> arguments) {
        try {
            var envelope = SoapCodec.envelope(operation, arguments, credentials.usernameToken());
            var url = endpoint;
            if (!credentials.query().isEmpty()) {
                var query = new ArrayList<String>();
                for (var q : credentials.query()) {
                    query.add(encode(q.getKey()) + "=" + encode(q.getValue()));
                }
                url += (url.contains("?") ? "&" : "?") + String.join("&", query);
            }
            var builder = HttpRequest.newBuilder(URI.create(url)).timeout(REQUEST_TIMEOUT)
                    .header("Content-Type", operation.version().contentType(operation.soapAction()))
                    .header("Accept", "text/xml, application/soap+xml");
            if (operation.version() == io.mateu.baton.commons.wsdl.SoapVersion.SOAP_11) {
                builder.header("SOAPAction", "\"" + (operation.soapAction() == null ? ""
                        : operation.soapAction()) + "\"");
            }
            for (var h : credentials.headers()) {
                builder.header(h.getKey(), h.getValue());
            }
            if (!credentials.cookies().isEmpty()) {
                builder.header("Cookie", String.join("; ", credentials.cookies().stream()
                        .map(c -> c.getKey() + "=" + c.getValue()).toList()));
            }
            var response = http.send(builder.POST(HttpRequest.BodyPublishers.ofString(envelope,
                    StandardCharsets.UTF_8)).build(), HttpResponse.BodyHandlers.ofString());
            log.info("SOAP {} answered {}", operation.handle(), response.statusCode());
            return outcome(response.statusCode(), response.body());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new ApiCaller.Outcome(false, "The call was interrupted.");
        } catch (Exception e) {
            log.error("SOAP {} could not be called: {}", operation.handle(), e.toString());
            return new ApiCaller.Outcome(false, "The call could not be made: " + e.getMessage());
        }
    }

    private ApiCaller.Outcome outcome(int status, String body) throws Exception {
        SoapCodec.Response answer;
        try {
            answer = SoapCodec.read(body == null ? "" : body);
        } catch (WsdlException | IllegalArgumentException e) {
            // Not an envelope: a proxy's error page, a 401 with HTML. Pass on what there is.
            return new ApiCaller.Outcome(false, "The service answered HTTP " + status
                    + (body == null || body.isBlank() ? "." : ": " + truncate(body)), status,
                    body == null ? "" : body);
        }
        if (answer.fault()) {
            return new ApiCaller.Outcome(false, "The service answered with a SOAP fault: "
                    + answer.faultMessage(), status,
                    json.writeValueAsString(java.util.Map.of("fault", String.valueOf(answer.faultMessage()))));
        }
        var raw = json.writeValueAsString(answer.body());
        if (status / 100 != 2) {
            return new ApiCaller.Outcome(false, "The service answered HTTP " + status + ": "
                    + truncate(raw), status, raw);
        }
        return new ApiCaller.Outcome(true, answer.body() == null
                ? "The call succeeded and returned no content."
                : truncate(raw), status, raw);
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private static String truncate(String body) {
        return body.length() <= MAX_RESPONSE_CHARS ? body
                : body.substring(0, MAX_RESPONSE_CHARS)
                        + "\n… truncated; the service returned more than this tool will pass on.";
    }
}
