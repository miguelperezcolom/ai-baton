package io.mateu.baton.controlplane.application.usecases.flow;

import io.mateu.baton.controlplane.application.out.apispec.ApiOperation;
import io.mateu.baton.controlplane.application.out.apispec.ApiSpecReader;
import io.mateu.baton.controlplane.application.out.query.ApiMcpQueryService;
import io.mateu.baton.controlplane.application.out.query.dto.ApiMcpDto;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * The catalogued API operations a flow can call, and each one as a step.
 *
 * <p>Only exposed tools of enabled APIs: the operations gateway serves exactly those, so a step
 * offered here is one that can run.
 */
@Service
@RequiredArgsConstructor
public class ApiOperationNodes {

    final ApiMcpQueryService apis;
    final List<ApiSpecReader> readers;

    /** One offered operation; {@code key} is {@code apiId/toolName}. */
    public record Node(String key, String apiId, String apiName, String toolName, String description,
                       String operation) {
    }

    public List<Node> available() {
        return apis.all().stream()
                .filter(ApiMcpDto::enabled)
                .sorted(Comparator.comparing(ApiMcpDto::name, String.CASE_INSENSITIVE_ORDER))
                .flatMap(api -> api.tools().stream()
                        .filter(ApiMcpDto.ExposedToolDto::exposed)
                        .map(tool -> new Node(api.id() + "/" + tool.toolName(), api.id(), api.name(),
                                tool.toolName(), tool.description(), tool.operation())))
                .toList();
    }

    /**
     * The step for {@code key} ({@code apiId/toolName}), its answer in {@code outputVariable}.
     * The arguments are read from the API's document; when it cannot be read the step is still
     * made, with an empty body for its author to fill in.
     */
    public Map<String, Object> step(String key, String outputVariable) {
        var node = available().stream().filter(n -> n.key().equals(key)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("No exposed API operation '" + key + "'"));
        var api = apis.getById(node.apiId()).orElseThrow();
        List<String> arguments;
        try {
            arguments = readers.stream().filter(r -> r.supports(api.kind())).findFirst()
                    .map(r -> r.read(api.specUrl(), api.specContent()))
                    .orElse(List.of()).stream()
                    .filter(op -> op.reference().equals(node.operation()))
                    .findFirst().map(ApiOperation::arguments).orElse(List.of());
        } catch (RuntimeException unreadable) {
            arguments = List.of();
        }
        var name = node.description() == null || node.description().isBlank()
                ? node.apiName() + ": " + node.toolName()
                : shorten(node.description());
        return FlowSteps.apiOperationStep(FlowSteps.stepIdOf(node.toolName()), name, node.apiId(),
                node.toolName(), arguments, outputVariable);
    }

    private static String shorten(String description) {
        var firstSentence = description.split("(?<=\\.)\\s", 2)[0].trim();
        if (firstSentence.endsWith(".")) {
            firstSentence = firstSentence.substring(0, firstSentence.length() - 1);
        }
        return firstSentence.length() <= 60 ? firstSentence : firstSentence.substring(0, 57) + "...";
    }
}
