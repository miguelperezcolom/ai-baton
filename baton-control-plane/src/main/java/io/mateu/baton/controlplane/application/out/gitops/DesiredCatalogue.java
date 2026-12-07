package io.mateu.baton.controlplane.application.out.gitops;

import io.mateu.baton.controlplane.application.out.gitops.manifest.AgentManifest;
import io.mateu.baton.controlplane.application.out.gitops.manifest.ApiMcpManifest;
import io.mateu.baton.controlplane.application.out.gitops.manifest.BudgetManifest;
import io.mateu.baton.controlplane.application.out.gitops.manifest.ClaudeCodeAccountManifest;
import io.mateu.baton.controlplane.application.out.gitops.manifest.FlowManifest;
import io.mateu.baton.controlplane.application.out.gitops.manifest.LlmManifest;
import io.mateu.baton.controlplane.application.out.gitops.manifest.McpManifest;
import io.mateu.baton.controlplane.application.out.gitops.manifest.RagManifest;
import io.mateu.baton.controlplane.application.out.gitops.manifest.RouteManifest;

import java.util.List;

/**
 * The whole of what the repo declares, parsed: every catalogue entry across every file, sorted into
 * its kinds. This is the desired state the reconciler compares the live catalogues against.
 */
public record DesiredCatalogue(List<LlmManifest> llms, List<McpManifest> mcps,
                               List<ApiMcpManifest> apiMcps, List<RagManifest> rags,
                               List<AgentManifest> agents, List<BudgetManifest> budgets,
                               List<RouteManifest> routes, List<FlowManifest> flows,
                               List<ClaudeCodeAccountManifest> claudeCodeAccounts) {

    public DesiredCatalogue {
        flows = flows == null ? List.of() : flows;
        claudeCodeAccounts = claudeCodeAccounts == null ? List.of() : claudeCodeAccounts;
    }

    /** Without Claude Code accounts: the shape before they were a catalogue. */
    public DesiredCatalogue(List<LlmManifest> llms, List<McpManifest> mcps,
                            List<ApiMcpManifest> apiMcps, List<RagManifest> rags,
                            List<AgentManifest> agents, List<BudgetManifest> budgets,
                            List<RouteManifest> routes, List<FlowManifest> flows) {
        this(llms, mcps, apiMcps, rags, agents, budgets, routes, flows, List.of());
    }

    /** Without flows: the shape before flows were a catalogue. */
    public DesiredCatalogue(List<LlmManifest> llms, List<McpManifest> mcps,
                            List<ApiMcpManifest> apiMcps, List<RagManifest> rags,
                            List<AgentManifest> agents, List<BudgetManifest> budgets,
                            List<RouteManifest> routes) {
        this(llms, mcps, apiMcps, rags, agents, budgets, routes, List.of(), List.of());
    }
}
