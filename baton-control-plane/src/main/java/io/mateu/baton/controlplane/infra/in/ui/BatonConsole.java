package io.mateu.baton.controlplane.infra.in.ui;

import io.mateu.uidl.StyleConstants;
import io.mateu.uidl.annotations.AI;
import io.mateu.uidl.annotations.App;
import io.mateu.uidl.annotations.FavIcon;
import io.mateu.uidl.annotations.Label;
import io.mateu.uidl.annotations.Logo;
import io.mateu.uidl.annotations.Menu;
import io.mateu.uidl.annotations.PageTitle;
import io.mateu.uidl.annotations.Style;
import io.mateu.uidl.annotations.Title;
import io.mateu.uidl.annotations.UI;
import io.mateu.uidl.fluent.AppVariant;
import io.mateu.baton.controlplane.infra.in.ui.pages.agent.AgentCrudOrchestrator;
import io.mateu.baton.controlplane.infra.in.ui.pages.apimcp.ApiMcpCrudOrchestrator;
import io.mateu.baton.controlplane.infra.in.ui.pages.budget.BudgetCrudOrchestrator;
import io.mateu.baton.controlplane.infra.in.ui.pages.llm.LlmCrudOrchestrator;
import io.mateu.baton.controlplane.infra.in.ui.pages.mcp.McpCrudOrchestrator;
import io.mateu.baton.controlplane.infra.in.ui.pages.rag.RagCrudOrchestrator;
import io.mateu.baton.controlplane.infra.in.ui.pages.route.RouteCrudOrchestrator;

/**
 * The Baton console: the catalogues agents are composed from, and the chat panel to try them.
 *
 * <p>The chat panel posts to {@code /ai/api/agent/stream} on this same origin. In compose and
 * Kubernetes the edge proxy routes {@code /ai/**} to the agent runtime and everything else here,
 * so the console and the agents share one address and one sign-in.
 */
@UI("")
@Title("Baton")
@PageTitle("Baton")
@Logo("/images/baton.svg")
@FavIcon("/images/baton.svg")
@Style(StyleConstants.FULL_WIDTH)
@AI(sse = "/ai/api/agent/stream", conversations = "/ai/api/conversations")
@App(value = AppVariant.MENU_ON_LEFT, themeToggle = true, accentColor = "#5B4BDB")
public class BatonConsole {

    // The reading order: the agents anyone came here to change first, then what they are made of,
    // then what governs them. Alphabetical would put the parts before the whole.

    @Menu
    AgentCrudOrchestrator agents;

    /** Automations: triggers, agents and API operations, run durably by EventConductor. */
    @Menu
    io.mateu.baton.controlplane.infra.in.ui.pages.flow.FlowCrudOrchestrator flows;

    @Menu
    io.mateu.baton.controlplane.infra.in.ui.pages.flow.FlowEditorPage flowEditor;

    @Menu
    RouteCrudOrchestrator routes;

    @Menu
    LlmCrudOrchestrator models;

    @Menu
    @Label("MCP servers")
    McpCrudOrchestrator mcpServers;

    /** APIs offered as MCP servers, served by baton-api-mcp. */
    @Menu
    @Label("APIs as MCP")
    ApiMcpCrudOrchestrator apisAsMcp;

    /** People's own Claude subscriptions, run as Claude Code by baton-claude-code. */
    @Menu
    @Label("Claude Code accounts")
    io.mateu.baton.controlplane.infra.in.ui.pages.claudecode.ClaudeCodeAccountCrudOrchestrator claudeCodeAccounts;

    /** What your agents (Claude Code tasks) are doing: progress, pause, resume, answer. */
    @Menu
    @Label("Activity")
    io.mateu.baton.controlplane.infra.in.ui.pages.activity.ActivityPage activity;

    @Menu
    @Label("RAG sources")
    RagCrudOrchestrator ragSources;

    @Menu
    BudgetCrudOrchestrator budgets;

    @Menu
    io.mateu.baton.controlplane.infra.in.ui.pages.workflow.WorkflowExecutionsPage workflowExecutions;
}
