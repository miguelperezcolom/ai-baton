package io.mateu.baton.controlplane.infra.out.apispec;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import io.mateu.baton.controlplane.application.out.apispec.ApiOperation;
import io.mateu.baton.controlplane.application.out.apispec.ApiSpecReader;
import io.mateu.baton.controlplane.domain.aggregates.apimcp.vo.ApiKind;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Reads an OpenAPI document and says what operations it declares.
 *
 * <p><b>No OpenAPI library, and that is a decision rather than a shortcut.</b> Listing operations
 * is reading {@code paths.<path>.<method>} out of a JSON or YAML document, which Jackson already
 * does here — this module carries jackson-dataformat-yaml for the GitOps catalogues. A real parser
 * resolves refs, components and schemas, and all of that is needed to CALL an operation, not to
 * offer one in a list. The side that calls is a different pod and can bring the parser it needs;
 * making this module carry it to populate a listing would be paying for the hard half here.
 *
 * <p>The other half of the reason is this module's own history: spring-ai-openai is deliberately
 * absent from this deployment because it is built against Spring Framework 6 and dies on Boot 4 at
 * the first request. A dependency added to a Boot 4 module here is not free.
 */
@Component
@Slf4j
public class OpenApiSpecReader implements ApiSpecReader {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final ObjectMapper YAML = new ObjectMapper(new YAMLFactory());

    /** The methods an OpenAPI path item may declare. Anything else under a path is not one. */
    private static final List<String> METHODS =
            List.of("get", "put", "post", "delete", "options", "head", "patch", "trace");

    private final SpecFetcher fetcher = new SpecFetcher();

    @Override
    public boolean supports(ApiKind kind) {
        return kind == ApiKind.REST;
    }

    @Override
    public List<ApiOperation> read(String specUrl, String specContent) {
        var pasted = specContent != null && !specContent.isBlank();
        var source = pasted ? "the pasted document" : specUrl;
        var root = parse(pasted ? specContent : fetcher.fetch(specUrl), source);
        var paths = root.get("paths");
        if (paths == null || !paths.isObject()) {
            throw new IllegalArgumentException(
                    "That document has no 'paths' — it does not look like an OpenAPI description: "
                    + source);
        }
        var operations = new ArrayList<ApiOperation>();
        paths.properties().forEach(path -> METHODS.forEach(method -> {
            var operation = path.getValue().get(method);
            if (operation == null || !operation.isObject()) {
                return;
            }
            operations.add(new ApiOperation(
                    method.toUpperCase(Locale.ROOT) + " " + path.getKey(),
                    text(operation, "operationId"),
                    text(operation, "summary")));
        }));
        if (operations.isEmpty()) {
            // Said rather than returned empty: a screen with nothing to choose from is
            // indistinguishable from one that failed, and the operator retries instead of looking
            // at the document.
            throw new IllegalArgumentException(
                    "That OpenAPI document declares no operations: " + source);
        }
        return List.copyOf(operations);
    }

    /** JSON or YAML, decided by trying rather than by the file extension, which often lies. */
    private JsonNode parse(String body, String source) {
        try {
            return JSON.readTree(body);
        } catch (Exception notJson) {
            try {
                return YAML.readTree(body);
            } catch (Exception notYaml) {
                throw new IllegalArgumentException(
                        source + " is neither JSON nor YAML", notYaml);
            }
        }
    }

    private static String text(JsonNode node, String field) {
        var value = node.get(field);
        return value == null || value.isNull() ? null : value.asText();
    }
}
