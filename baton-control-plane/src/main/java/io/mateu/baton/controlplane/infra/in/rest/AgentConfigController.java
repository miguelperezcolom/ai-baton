package io.mateu.baton.controlplane.infra.in.rest;

import io.mateu.baton.controlplane.application.usecases.agent.ResolveAgentConfigUseCase;
import io.mateu.baton.controlplane.application.usecases.agent.ResolveByContextUseCase;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * The one endpoint that hands out a resolved agent configuration, credential included.
 *
 * <p><strong>This must never be routed through the ingress.</strong> It is deliberately not under
 * the Mateu UI's namespace; exposing {@code /internal/**} publicly would put every API key this
 * deployment holds one leaked service token away. The protection is the
 * {@code X-Baton-Service-Token} service token that every {@code /internal/**} call must carry, plus
 * keeping the Service cluster-internal.
 *
 * <p>The {@code /internal} prefix is not decoration: it is what makes a future public route
 * obviously wrong to whoever writes it.
 */
@RestController
@RequestMapping("/internal/agents")
@RequiredArgsConstructor
@Slf4j
public class AgentConfigController {

    final ResolveAgentConfigUseCase resolveAgentConfig;
    final ResolveByContextUseCase resolveByContext;

    /** The shape a consumer gets. Same as Resolved, minus nothing — named here so it is greppable. */
    @GetMapping("/{agentId}/config")
    public ResponseEntity<?> config(@PathVariable("agentId") String agentId) {
        try {
            return ResponseEntity.ok(resolveAgentConfig.handle(agentId));
        } catch (ResolveAgentConfigUseCase.AgentNotUsableException e) {
            // 409 rather than 404: the agent may well exist, and the caller's retry should not be
            // "create it" but "someone has to fix the catalogue". The message says which.
            log.warn("Agent config refused for {}: {}", agentId, e.getMessage());
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(new Problem(agentId, e.getMessage()));
        }
    }

    /**
     * The context-aware sibling of {@code /config}: the agent posts who is asking and from where,
     * and gets back the configuration of the agent the routes chose — refused with a 409 if that
     * agent is unusable or a budget is spent. This is the endpoint the agent calls once it knows how
     * to route; {@code /config} stays for a caller that names an agent directly.
     */
    @PostMapping("/resolve")
    public ResponseEntity<?> resolve(@RequestBody ResolveRequest request) {
        return answer(request.defaultAgentId(), () -> resolveByContext.handle(context(request)));
    }

    /**
     * As {@code /resolve} for a caller that names the agent — an A2A call: no routing, the same
     * budgets, and the guardrails of the route that covers that agent over A2A.
     */
    @PostMapping("/{agentId}/resolve")
    public ResponseEntity<?> resolveNamed(@PathVariable("agentId") String agentId,
                                          @RequestBody ResolveRequest request) {
        return answer(agentId, () -> resolveByContext.handleNamed(agentId, context(request)));
    }

    private static ResolveByContextUseCase.RequestContext context(ResolveRequest request) {
        return new ResolveByContextUseCase.RequestContext(
                request.userId(), request.roles() == null ? List.of() : request.roles(),
                request.tenant(), request.locale(), request.route(), request.channel(),
                request.defaultAgentId(), request.username());
    }

    private ResponseEntity<?> answer(String agentId, java.util.function.Supplier<?> resolve) {
        try {
            return ResponseEntity.ok(resolve.get());
        } catch (ResolveByContextUseCase.BudgetExceededException e) {
            log.warn("Resolve refused (budget) for default agent {}: {}", agentId, e.getMessage());
            return ResponseEntity.status(HttpStatus.CONFLICT).body(new Problem(agentId, e.getMessage()));
        } catch (ResolveAgentConfigUseCase.AgentNotUsableException e) {
            log.warn("Resolve refused for agent {}: {}", agentId, e.getMessage());
            return ResponseEntity.status(HttpStatus.CONFLICT).body(new Problem(agentId, e.getMessage()));
        }
    }

    /** What the agent posts to {@code /resolve}: its identity read from the token, plus context. */
    public record ResolveRequest(String userId, String username, List<String> roles, String tenant,
                                 String locale, String route, String channel, String defaultAgentId) {
    }

    /**
     * The catalogue's default agent: the one that answers a prompt no route matches and that names
     * no default of its own. The agent pod asks it to know what to serve — and what to keep a
     * last-good copy of — when nothing in the request says.
     */
    @GetMapping("/default")
    public DefaultAgent defaultAgent() {
        return new DefaultAgent(resolveByContext.defaultAgentId());
    }

    public record DefaultAgent(String agentId) {
    }

    public record Problem(String agentId, String reason) {}
}
