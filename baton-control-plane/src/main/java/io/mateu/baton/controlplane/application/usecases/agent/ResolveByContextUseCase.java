package io.mateu.baton.controlplane.application.usecases.agent;

import io.mateu.baton.controlplane.application.out.repository.AgentRepository;
import io.mateu.baton.controlplane.application.out.repository.RouteRepository;
import io.mateu.baton.controlplane.application.usecases.budget.CheckBudgetUseCase;
import io.mateu.baton.controlplane.domain.aggregates.agent.vo.AgentId;
import io.mateu.baton.controlplane.domain.aggregates.route.Route;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;

/**
 * Turns a request's context into the configuration to answer it with: which agent, resolved, and
 * only if it is within budget.
 *
 * <p>Three steps, in order. <strong>Route</strong>: the enabled rules are tried in priority order
 * and the first that matches the caller's roles, tenant, locale, screen and console (channel) picks
 * the agent; if none matches, the request's default agent stands in — the caller sends one per
 * console — and, if it names none, the catalogue's own (baton.default-agent-id), so routing is additive — a deployment with no rules
 * behaves exactly as before. <strong>Resolve</strong>: the chosen agent is turned into a
 * configuration by {@link ResolveAgentConfigUseCase}, which already drops what is unusable and
 * refuses an agent with no model. <strong>Check</strong>: the budgets are consulted for that agent,
 * its model, and the caller; if any is spent, the request is refused here rather than after the
 * money is gone.
 *
 * <p>The route that matched also brings its guardrails: the agents to run over A2A before and after
 * the chosen one, resolved like an agent's peers — a missing or disabled one is dropped with a
 * warning. With no route matching there are none.
 *
 * <p>Both refusals — an unusable agent and an exhausted budget — are the same kind of answer to the
 * caller: "not now, and here is why", a 409 with a sentence, not a 500. The agent surfaces it as the
 * chat panel's reply.
 *
 * <p><strong>A caller that names the agent</strong> — an A2A call — goes through {@link #handleNamed}:
 * no routing, because the agent is decided, and the same budgets. Its guardrails are those of the
 * first enabled route that targets that agent and matches the caller on the {@link #A2A_CHANNEL}
 * channel, so a route for one console's prompts does not apply here, and one with no channel does.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class ResolveByContextUseCase {

    private final RouteRepository routes;
    private final ResolveAgentConfigUseCase resolveAgentConfig;
    private final CheckBudgetUseCase checkBudget;
    private final AgentRepository agents;

    /** The channel of a call that came over A2A: what a route says to apply to those. */
    public static final String A2A_CHANNEL = "a2a";

    /**
     * The catalogue-wide default agent (baton.default-agent-id): the last word when no route matches and
     * the request names no default. The request's own default — the caller sends one per console —
     * comes first; this is for a caller inside the cluster that names none.
     */
    @org.springframework.beans.factory.annotation.Value("${baton.default-agent-id:assistant}")
    String defaultAgentId = "assistant";

    public String defaultAgentId() {
        return defaultAgentId;
    }

    /** What the agent knows about a request: who is asking, and from where. */
    public record RequestContext(String userId, List<String> roles, String tenant, String locale,
                                 String route, String channel, String defaultAgentId, String username) {

        /** Without the username: callers that predate Claude Code agents. */
        public RequestContext(String userId, List<String> roles, String tenant, String locale,
                              String route, String channel, String defaultAgentId) {
            this(userId, roles, tenant, locale, route, channel, defaultAgentId, null);
        }

        /** As before channels: from any console. */
        public RequestContext(String userId, List<String> roles, String tenant, String locale,
                              String route, String defaultAgentId) {
            this(userId, roles, tenant, locale, route, null, defaultAgentId);
        }
    }

    /** A budget stood in the way. Distinct from AgentNotUsable so the message can say which. */
    public static class BudgetExceededException extends RuntimeException {
        public BudgetExceededException(String message) {
            super(message);
        }
    }

    @Transactional(readOnly = true)
    public ResolveAgentConfigUseCase.Resolved handle(RequestContext context) {
        var route = route(context);
        var agentId = route != null ? route.getTargetAgentId()
                : context.defaultAgentId() != null && !context.defaultAgentId().isBlank() ? context.defaultAgentId()
                : defaultAgentId;
        return guarded(withinBudget(agentId, context), route);
    }

    /** The agent the caller named, within budget, with the guardrails of the route that covers it. */
    @Transactional(readOnly = true)
    public ResolveAgentConfigUseCase.Resolved handleNamed(String agentId, RequestContext context) {
        var resolved = withinBudget(agentId, context);
        for (var route : routes.findEnabledOrderedByPriority()) {
            if (agentId.equals(route.getTargetAgentId()) && route.matches(context.roles(), context.tenant(),
                    context.locale(), context.route(), A2A_CHANNEL)) {
                return guarded(resolved, route);
            }
        }
        return resolved;
    }

    private ResolveAgentConfigUseCase.Resolved withinBudget(String agentId, RequestContext context) {
        var resolved = resolveAgentConfig.handle(agentId);
        var claudeCode = resolved.claudeCode();
        if (claudeCode != null && !claudeCode.mayBeUsedBy(context.username(), context.userId(),
                isService(context.username()))) {
            // Someone's own subscription. A route that sends somebody else here is a routing
            // mistake; answering would spend the owner's plan on a stranger.
            throw new ResolveAgentConfigUseCase.AgentNotUsableException("Agent '" + agentId
                    + "' is " + claudeCode.owner() + "'s own Claude Code: only they can use it");
        }
        var verdict = checkBudget.check(agentId, resolved.llm().id(), context.userId(),
                context.tenant());
        if (!verdict.allowed()) {
            var e = verdict.exceeded();
            throw new BudgetExceededException("Budget '" + e.name() + "' is spent: "
                    + e.spent() + " of " + e.limit() + " tokens this " + e.period()
                    + " for " + e.scope() + " '" + e.subjectId() + "'. Try again after it resets.");
        }
        return resolved;
    }

    /**
     * Whether the caller is a Baton service rather than a person: a client-credentials token,
     * whose username Keycloak gives as {@code service-account-<client>}.
     */
    @org.springframework.beans.factory.annotation.Value("${baton.service-account-prefix:service-account-}")
    String serviceAccountPrefix = "service-account-";

    boolean isService(String username) {
        return username != null && username.startsWith(serviceAccountPrefix);
    }

    private ResolveAgentConfigUseCase.Resolved guarded(ResolveAgentConfigUseCase.Resolved resolved, Route route) {
        if (route == null) {
            return resolved;
        }
        var warnings = new ArrayList<String>();
        var guardrails = route.getGuardrails();
        var resolvedGuardrails = new ResolveAgentConfigUseCase.ResolvedGuardrails(
                guardrails(guardrails.input(), "Input", warnings),
                guardrails(guardrails.output(), "Output", warnings),
                guardrails.failure().name());
        if (!warnings.isEmpty()) {
            log.warn("Route {} resolved with {} guardrail warning(s): {}", route.getId(), warnings.size(), warnings);
        }
        return resolved.withGuardrails(resolvedGuardrails, warnings);
    }

    private List<ResolveAgentConfigUseCase.ResolvedGuardrail> guardrails(List<String> ids, String side,
                                                                       List<String> warnings) {
        var out = new ArrayList<ResolveAgentConfigUseCase.ResolvedGuardrail>();
        for (var id : ids) {
            var found = agents.findById(new AgentId(id));
            if (found.isEmpty()) {
                warnings.add(side + " guardrail '" + id + "' is no longer in the catalogue — skipped");
                continue;
            }
            var agent = found.get();
            if (!agent.isUsable()) {
                warnings.add(side + " guardrail '" + agent.getName() + "' is disabled — skipped");
                continue;
            }
            out.add(new ResolveAgentConfigUseCase.ResolvedGuardrail(id, agent.getName().value(),
                    resolveAgentConfig.a2aUrl(id)));
        }
        return out;
    }

    /** The first enabled rule that matches, or null when none does and the caller's default stands. */
    private Route route(RequestContext ctx) {
        for (var route : routes.findEnabledOrderedByPriority()) {
            if (route.matches(ctx.roles(), ctx.tenant(), ctx.locale(), ctx.route(), ctx.channel())) {
                log.debug("Route '{}' matched — using agent '{}'", route.getId(), route.getTargetAgentId());
                return route;
            }
        }
        return null;
    }
}
