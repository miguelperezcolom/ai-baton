package io.mateu.baton.apimcp.spec;

import io.mateu.baton.apimcp.catalogue.CataloguedApi;
import io.mateu.baton.commons.wsdl.WsdlDocument;
import io.mateu.baton.commons.wsdl.WsdlException;
import io.mateu.baton.commons.wsdl.WsdlParser;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.PathItem;
import io.swagger.v3.oas.models.parameters.Parameter;
import io.swagger.v3.oas.models.security.SecurityScheme;
import io.swagger.v3.parser.OpenAPIV3Parser;
import io.swagger.v3.parser.core.models.ParseOptions;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Reads an API's OpenAPI document properly, so its operations can be called.
 *
 * <p>This is the half the control plane deliberately does not carry. Listing operations for a
 * catalogue screen is reading {@code paths.<path>.<method>} out of a document, which needs no
 * library; knowing what an operation TAKES means resolving {@code $ref}s, components and composed
 * schemas, and that is what {@code resolveFully} is for. The two halves live on the two sides of
 * the split for that reason — see {@code ApiMcp} in the control plane.
 *
 * <p>Parsed documents are cached by url. A spec is fetched over the network and parsed into a
 * fairly large object graph; doing that on every catalogue poll would make the poll interval a
 * load decision about somebody else's server. {@link #forget(String)} drops one when its entry
 * changes.
 */
@Component
@Slf4j
public class SpecResolver {

    /** What an OpenAPI path item may declare. Anything else under a path is not an operation. */
    private static final List<String> METHODS =
            List.of("get", "put", "post", "delete", "options", "head", "patch", "trace");

    private final Map<String, ResolvedSpec> cache = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * @param specUrl where the document lives
     * @return its operations keyed by {@code METHOD /path}, and where a credential belongs
     * @throws SpecUnreadableException when the document cannot be fetched or understood, said
     *         plainly because an operator composed the entry that names it
     */
    public ResolvedSpec resolve(String specUrl) {
        return cache.computeIfAbsent(specUrl, url -> parse(url, null));
    }

    /** An API's OpenAPI document, pasted into the catalogue or fetched from its URL. */
    public ResolvedSpec resolve(CataloguedApi api) {
        return cache.computeIfAbsent(api.specKey(), key -> parse(api.specUrl(), api.specContent()));
    }

    /** An API's WSDL, pasted into the catalogue or fetched from its URL with what it imports. */
    public WsdlDocument resolveWsdl(CataloguedApi api) {
        return wsdlCache.computeIfAbsent(api.specKey(), key -> {
            var pasted = api.specContent() != null && !api.specContent().isBlank();
            var content = pasted ? api.specContent() : fetch(api.specUrl());
            var base = api.specUrl() == null || api.specUrl().isBlank() ? null : URI.create(api.specUrl());
            try {
                var wsdl = WsdlParser.parse(content, base, uri -> fetch(uri.toString()));
                log.info("Read {} SOAP operation(s) from {}", wsdl.operations().size(),
                        pasted ? "the pasted WSDL" : api.specUrl());
                return wsdl;
            } catch (WsdlException e) {
                throw new SpecUnreadableException(e.getMessage());
            }
        });
    }

    /** Drops a cached document, so the next resolve re-reads it. */
    public void forget(String specKey) {
        if (specKey != null) {
            cache.remove(specKey);
            wsdlCache.remove(specKey);
        }
    }

    private final Map<String, WsdlDocument> wsdlCache = new java.util.concurrent.ConcurrentHashMap<>();

    private static final HttpClient HTTP = HttpClient.newBuilder()
            // HTTP/1.1: an h2c upgrade on plain http makes some servers (old IIS among them) hang up.
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    private static String fetch(String url) {
        if (url == null || url.isBlank()) {
            throw new SpecUnreadableException("The entry has neither a document nor its URL");
        }
        try {
            var uri = URI.create(url);
            if ("file".equals(uri.getScheme())) {
                return java.nio.file.Files.readString(java.nio.file.Path.of(uri));
            }
            var response = HTTP.send(HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(20))
                    .GET().build(), HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() / 100 != 2) {
                throw new SpecUnreadableException(url + " answered HTTP " + response.statusCode());
            }
            return response.body();
        } catch (SpecUnreadableException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new SpecUnreadableException("Interrupted while fetching " + url);
        } catch (Exception e) {
            throw new SpecUnreadableException("Could not fetch " + url + ": " + e.getMessage());
        }
    }

    private static ResolvedSpec parse(String specUrl, String specContent) {
        var options = new ParseOptions();
        // Both, and the second is the point: an operation's parameters are usually $refs into
        // components, and a tool schema built from an unresolved ref describes nothing.
        options.setResolve(true);
        options.setResolveFully(true);
        var pasted = specContent != null && !specContent.isBlank();
        var source = pasted ? "the pasted document" : "the document at " + specUrl;
        var result = pasted
                ? new OpenAPIV3Parser().readContents(specContent, null, options)
                : new OpenAPIV3Parser().readLocation(specUrl, null, options);
        var openApi = result.getOpenAPI();
        if (openApi == null) {
            throw new SpecUnreadableException(source
                    + " could not be read as OpenAPI: "
                    + String.join("; ", result.getMessages() == null ? List.of() : result.getMessages()));
        }
        if (openApi.getPaths() == null || openApi.getPaths().isEmpty()) {
            throw new SpecUnreadableException(source + " declares no paths");
        }
        var operations = new LinkedHashMap<String, ResolvedSpec.Operation>();
        openApi.getPaths().forEach((path, item) -> {
            for (var method : METHODS) {
                var operation = operationOf(item, method);
                if (operation == null) {
                    continue;
                }
                var reference = method.toUpperCase(Locale.ROOT) + " " + path;
                operations.put(reference, resolveOperation(method, path, item, operation));
            }
        });
        log.info("Read {} operation(s) from {}", operations.size(), source);
        return new ResolvedSpec(Map.copyOf(operations), credentialPlacement(openApi),
                serverUrl(openApi, specUrl));
    }

    /**
     * The first server the document declares, made absolute against where the document came
     * from. Null when there is none, or when it is relative and the document was pasted.
     */
    static String serverUrl(OpenAPI openApi, String specUrl) {
        if (openApi.getServers() == null || openApi.getServers().isEmpty()) {
            return null;
        }
        var url = openApi.getServers().getFirst().getUrl();
        if (url == null || url.isBlank()) {
            return null;
        }
        try {
            var uri = URI.create(url);
            if (uri.isAbsolute()) {
                return url;
            }
            if (specUrl == null || specUrl.isBlank() || specUrl.startsWith("file:")) {
                return null;
            }
            return URI.create(specUrl).resolve(uri).toString();
        } catch (IllegalArgumentException e) {
            // A templated server ("https://{region}.example.com") is not a URL to call.
            return null;
        }
    }

    private static Operation operationOf(PathItem item, String method) {
        return switch (method) {
            case "get" -> item.getGet();
            case "put" -> item.getPut();
            case "post" -> item.getPost();
            case "delete" -> item.getDelete();
            case "options" -> item.getOptions();
            case "head" -> item.getHead();
            case "patch" -> item.getPatch();
            case "trace" -> item.getTrace();
            default -> null;
        };
    }

    /**
     * One operation's inputs as a single flat object schema, plus {@code body} when it takes one.
     *
     * <p>Flat on purpose. A model fills in one object, and nesting path parameters under a
     * {@code path} key and query parameters under a {@code query} key would be a shape invented
     * here that the API's own documentation never mentions — every example the model has read
     * writes {@code id}, not {@code path.id}. The body is the one exception, because its fields
     * are the API's and would otherwise collide with a parameter of the same name.
     */
    private static ResolvedSpec.Operation resolveOperation(String method, String path,
                                                           PathItem item, Operation operation) {
        var parameters = new ArrayList<ResolvedSpec.Parameter>();
        var properties = new LinkedHashMap<String, Object>();
        var required = new ArrayList<String>();

        // Path-level parameters apply to every operation under it, and a spec that declares the
        // id there rather than on each method is common enough that missing them would break
        // exactly the operations most worth exposing.
        var declared = new ArrayList<Parameter>();
        if (item.getParameters() != null) {
            declared.addAll(item.getParameters());
        }
        if (operation.getParameters() != null) {
            declared.addAll(operation.getParameters());
        }

        for (var parameter : declared) {
            if (parameter.getName() == null || parameter.getIn() == null) {
                continue;
            }
            parameters.add(new ResolvedSpec.Parameter(parameter.getName(), parameter.getIn(),
                    Boolean.TRUE.equals(parameter.getRequired())));
            var schema = SchemaMapper.toJsonSchema(parameter.getSchema());
            if (parameter.getDescription() != null) {
                schema.put("description", parameter.getDescription());
            }
            properties.put(parameter.getName(), schema);
            if (Boolean.TRUE.equals(parameter.getRequired())) {
                required.add(parameter.getName());
            }
        }

        var hasBody = operation.getRequestBody() != null;
        if (hasBody) {
            var body = operation.getRequestBody();
            var schema = body.getContent() == null ? null
                    : body.getContent().values().stream()
                            .map(io.swagger.v3.oas.models.media.MediaType::getSchema)
                            .filter(java.util.Objects::nonNull)
                            .findFirst().orElse(null);
            var bodySchema = SchemaMapper.toJsonSchema(schema);
            bodySchema.put("description", body.getDescription() != null
                    ? body.getDescription()
                    : "The request body this operation takes");
            properties.put("body", bodySchema);
            if (Boolean.TRUE.equals(body.getRequired())) {
                required.add("body");
            }
        }

        var inputSchema = new LinkedHashMap<String, Object>();
        inputSchema.put("type", "object");
        inputSchema.put("properties", properties);
        inputSchema.put("required", List.copyOf(required));
        return new ResolvedSpec.Operation(method.toUpperCase(Locale.ROOT), path,
                List.copyOf(parameters), hasBody, inputSchema);
    }

    /**
     * Where this API wants its credential, according to its own document.
     *
     * <p>The first declared security scheme wins. A document declaring several means the API
     * accepts several, and the catalogue stores one secret — so picking one is unavoidable, and
     * the first is the one the document leads with. A document declaring none gets bearer, which
     * is what the internal APIs here actually use, and is stated in the log so an operator whose
     * API wants something else has a line to find.
     */
    private static ResolvedSpec.CredentialPlacement credentialPlacement(OpenAPI openApi) {
        var schemes = openApi.getComponents() == null ? null
                : openApi.getComponents().getSecuritySchemes();
        if (schemes == null || schemes.isEmpty()) {
            return ResolvedSpec.CredentialPlacement.bearer();
        }
        var scheme = schemes.values().iterator().next();
        if (scheme.getType() == SecurityScheme.Type.APIKEY && scheme.getName() != null) {
            var in = scheme.getIn();
            var kind = in == SecurityScheme.In.QUERY ? ResolvedSpec.CredentialPlacement.Kind.QUERY
                    : in == SecurityScheme.In.COOKIE ? ResolvedSpec.CredentialPlacement.Kind.COOKIE
                    : ResolvedSpec.CredentialPlacement.Kind.HEADER;
            return new ResolvedSpec.CredentialPlacement(kind, scheme.getName());
        }
        // http (bearer or basic) and everything else: the Authorization header. For basic, the
        // stored secret is sent as-is — this service does not compose a user:password pair it was
        // never given, and the catalogue field is one string.
        return ResolvedSpec.CredentialPlacement.bearer();
    }

    public static class SpecUnreadableException extends RuntimeException {
        public SpecUnreadableException(String message) { super(message); }
    }
}
