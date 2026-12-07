package io.mateu.baton.controlplane.infra.out.apispec;

import io.mateu.baton.commons.wsdl.WsdlException;
import io.mateu.baton.commons.wsdl.WsdlParser;
import io.mateu.baton.controlplane.application.out.apispec.ApiOperation;
import io.mateu.baton.controlplane.application.out.apispec.ApiSpecReader;
import io.mateu.baton.controlplane.domain.aggregates.apimcp.vo.ApiKind;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.util.List;

/**
 * Reads a WSDL and lists its operations, as {@code PortName/operation}.
 *
 * <p>Uses the same parser the serving pod calls with, from baton-commons, so the list an operator
 * picks from is exactly what can be served — a WSDL that parses here and not there cannot happen.
 * Imported schemas and WSDLs are fetched when the document came from a URL; a pasted document must
 * be self-contained, or reference absolute URLs.
 */
@Component
public class WsdlSpecReader implements ApiSpecReader {

    private final SpecFetcher fetcher = new SpecFetcher();

    @Override
    public boolean supports(ApiKind kind) {
        return kind == ApiKind.SOAP;
    }

    /** The request element's children, as the tool takes them (see SoapCodec.inputSchema). */
    @SuppressWarnings("unchecked")
    static List<String> argumentsOf(io.mateu.baton.commons.wsdl.SoapOperation operation) {
        var properties = io.mateu.baton.commons.wsdl.SoapCodec.inputSchema(operation).get("properties");
        return properties instanceof java.util.Map<?, ?> map
                ? ((java.util.Map<String, Object>) map).keySet().stream().toList()
                : List.of();
    }

    @Override
    public List<ApiOperation> read(String specUrl, String specContent) {
        var content = specContent != null && !specContent.isBlank() ? specContent
                : fetcher.fetch(specUrl);
        var base = specUrl == null ? null : URI.create(specUrl);
        try {
            var wsdl = WsdlParser.parse(content, base, uri -> fetcher.fetch(uri.toString()));
            if (wsdl.operations().isEmpty()) {
                throw new IllegalArgumentException("That WSDL declares no operations.");
            }
            return wsdl.operations().stream()
                    .map(op -> new ApiOperation(op.handle(), op.name(), op.documentation(), argumentsOf(op)))
                    .toList();
        } catch (WsdlException e) {
            throw new IllegalArgumentException(e.getMessage(), e);
        }
    }
}
