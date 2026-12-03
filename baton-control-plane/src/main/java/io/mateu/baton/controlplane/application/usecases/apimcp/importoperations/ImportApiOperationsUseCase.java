package io.mateu.baton.controlplane.application.usecases.apimcp.importoperations;

import io.mateu.baton.controlplane.domain.aggregates.apimcp.vo.ApiKind;
import io.mateu.baton.controlplane.application.out.apispec.ApiOperation;
import io.mateu.baton.controlplane.application.out.apispec.ApiSpecReader;
import io.mateu.baton.controlplane.application.out.repository.ApiMcpRepository;
import io.mateu.baton.controlplane.domain.aggregates.apimcp.vo.ApiMcpId;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * Asks an API what it can do, so an operator can choose from it.
 *
 * <p>Reads and returns; it changes nothing. What gets exposed is a separate decision, taken on the
 * screen with this list in front of it — see ExposeApiToolsUseCase. Importing and exposing in one
 * step would mean re-importing a spec silently re-writes an offer somebody composed by hand.
 */
@Service
@RequiredArgsConstructor
public class ImportApiOperationsUseCase {

    final ApiMcpRepository repository;
    final List<ApiSpecReader> readers;

    @Transactional(readOnly = true)
    public List<ApiOperation> handle(String apiMcpId) {
        var api = repository.findById(new ApiMcpId(apiMcpId))
                .orElseThrow(() -> new IllegalArgumentException(
                        "No API MCP server with id '" + apiMcpId + "'"));
        return handle(api.getKind(), api.getSpecUrl() == null ? null : api.getSpecUrl().value(),
                api.getSpecContent());
    }

    /**
     * The same for a document that is not saved yet: what is in the form right now, so an operator
     * who pasted or uploaded a new version sees its operations before saving it.
     */
    public List<ApiOperation> handle(ApiKind kind, String specUrl, String specContent) {
        var reader = readers.stream()
                .filter(r -> r.supports(kind))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException(
                        "No reader for " + kind + " descriptions."));
        return reader.read(specUrl, specContent);
    }
}
