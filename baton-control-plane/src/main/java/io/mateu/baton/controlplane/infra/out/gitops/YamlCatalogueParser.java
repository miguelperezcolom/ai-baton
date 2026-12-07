package io.mateu.baton.controlplane.infra.out.gitops;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.dataformat.yaml.YAMLMapper;
import io.mateu.baton.controlplane.application.out.gitops.DesiredCatalogue;
import io.mateu.baton.controlplane.application.out.gitops.manifest.AgentManifest;
import io.mateu.baton.controlplane.application.out.gitops.manifest.ApiMcpManifest;
import io.mateu.baton.controlplane.application.out.gitops.manifest.BudgetManifest;
import io.mateu.baton.controlplane.application.out.gitops.manifest.FlowManifest;
import io.mateu.baton.controlplane.application.out.gitops.manifest.LlmManifest;
import io.mateu.baton.controlplane.application.out.gitops.manifest.McpManifest;
import io.mateu.baton.controlplane.application.out.gitops.manifest.RagManifest;
import io.mateu.baton.controlplane.application.out.gitops.manifest.RouteManifest;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.SortedMap;

/**
 * Turns the catalogue's YAML files — one entry per file, its {@code kind} saying which catalogue —
 * into the desired state the reconciler compares against. Shared by every source (a GitHub
 * repository, a local directory): where the files come from is the source's business, what they
 * mean is this class's.
 */
@Slf4j
final class YamlCatalogueParser {

    private static final YAMLMapper YAML = (YAMLMapper) new YAMLMapper()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

    private YamlCatalogueParser() {
    }

    /**
     * @param files  file path → contents, every one of them a catalogue entry
     * @param origin where they came from, for the log
     * @throws IllegalStateException for a file that is not valid YAML, has no {@code kind}, an
     *                               unknown one, or does not match its kind's shape. One bad file
     *                               fails the whole fetch, so a typo never deletes an entry.
     */
    static DesiredCatalogue parse(SortedMap<String, String> files, String origin) {
        var llms = new ArrayList<LlmManifest>();
        var mcps = new ArrayList<McpManifest>();
        var apiMcps = new ArrayList<ApiMcpManifest>();
        var rags = new ArrayList<RagManifest>();
        var agents = new ArrayList<AgentManifest>();
        var budgets = new ArrayList<BudgetManifest>();
        var routes = new ArrayList<RouteManifest>();
        var flows = new ArrayList<FlowManifest>();
        var claudeCodeAccounts = new ArrayList<io.mateu.baton.controlplane.application.out.gitops.manifest.ClaudeCodeAccountManifest>();

        for (var entry : files.entrySet()) {
            var file = entry.getKey();
            var node = parse(file, entry.getValue());
            var kind = node != null && node.hasNonNull("kind") ? node.get("kind").asText() : null;
            if (kind == null) {
                throw new IllegalStateException("File '" + file + "' has no 'kind' — cannot tell "
                        + "which catalogue it belongs to.");
            }
            switch (kind) {
                case "llm" -> llms.add(convert(node, LlmManifest.class, file));
                case "mcp" -> mcps.add(convert(node, McpManifest.class, file));
                // apimcp and not api-mcp: a kind is a word somebody types, and one spelling is
                // one fewer thing to get wrong.
                case "apimcp" -> apiMcps.add(convert(node, ApiMcpManifest.class, file));
                case "rag" -> rags.add(convert(node, RagManifest.class, file));
                case "agent" -> agents.add(convert(node, AgentManifest.class, file));
                case "budget" -> budgets.add(convert(node, BudgetManifest.class, file));
                case "route" -> routes.add(convert(node, RouteManifest.class, file));
                case "flow" -> flows.add(convert(node, FlowManifest.class, file));
                case "claudecode" -> claudeCodeAccounts.add(convert(node,
                        io.mateu.baton.controlplane.application.out.gitops.manifest.ClaudeCodeAccountManifest.class, file));
                default -> throw new IllegalStateException("File '" + file + "' has kind '" + kind
                        + "', which is not one of llm, mcp, apimcp, rag, agent, budget, route, flow, claudecode.");
            }
        }
        log.info("GitOps read {} llm, {} mcp, {} apimcp, {} rag, {} agent, {} budget, {} route, {} flow, {} claudecode from {}",
                llms.size(), mcps.size(), apiMcps.size(), rags.size(), agents.size(), budgets.size(),
                routes.size(), flows.size(), claudeCodeAccounts.size(), origin);
        return new DesiredCatalogue(llms, mcps, apiMcps, rags, agents, budgets, routes, flows,
                claudeCodeAccounts);
    }

    private static JsonNode parse(String filePath, String body) {
        try {
            return YAML.readTree(body);
        } catch (Exception e) {
            throw new IllegalStateException("File '" + filePath + "' is not valid YAML", e);
        }
    }

    private static <T> T convert(JsonNode node, Class<T> type, String file) {
        try {
            return YAML.treeToValue(node, type);
        } catch (Exception e) {
            throw new IllegalStateException("File '" + file + "' does not match the "
                    + type.getSimpleName() + " shape: " + e.getMessage(), e);
        }
    }
}
