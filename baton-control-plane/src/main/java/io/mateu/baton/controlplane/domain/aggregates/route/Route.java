package io.mateu.baton.controlplane.domain.aggregates.route;

import io.mateu.baton.controlplane.domain.aggregates.route.vo.Guardrails;
import io.mateu.baton.controlplane.domain.aggregates.route.vo.RouteId;
import io.mateu.baton.controlplane.domain.aggregates.shared.vo.Enabled;
import io.mateu.baton.controlplane.domain.aggregates.shared.vo.Name;
import io.mateu.baton.controlplane.domain.aggregates.shared.vo.Time;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.Collection;

/**
 * A rule that picks which agent answers, given who is asking and where from.
 *
 * <p>Five conditions, each optional: a required {@code role}, a {@code tenant}, a {@code locale}, a
 * {@code routePrefix} (the UI screen the prompt came from) and a {@code channel} (the console). A null condition means "don't care", so
 * a rule with none set matches everything — a catch-all default — and a rule with several set is an
 * AND of them. The routes are tried in {@code priority} order and the first match wins, which is
 * what makes a specific rule beat a general one: give it a lower number.
 *
 * <p>The match lives in the aggregate because it is the rule's own logic, not the resolver's — the
 * resolver's job is only to try the rules in order and take the first {@link #matches} that returns
 * true.
 *
 * <p>A route may also put guardrail agents around the agent it picks ({@link Guardrails}). Never the
 * target itself: an agent judging its own input or output is not a guardrail.
 */
@NoArgsConstructor
@AllArgsConstructor
@Getter
public class Route {

    RouteId id;
    Name name;
    /** Lower is tried first. Ties are broken by nothing in particular, so avoid them. */
    int priority;
    String role;
    String tenant;
    String locale;
    String routePrefix;
    /**
     * The console the prompt came from — {@code data-plane}, {@code control-plane} or
     * {@code front-office}, sent with the prompt (X-Agent-Channel), typically set from the host the
     * user came in on. The screens alone cannot tell them apart: two consoles may share a route.
     */
    String channel;
    String targetAgentId;
    Guardrails guardrails;
    Enabled enabled;
    Time created;

    public static Route of(RouteId id, Name name, int priority, String role, String tenant,
                           String locale, String routePrefix, String channel, String targetAgentId,
                           Guardrails guardrails) {
        var route = new Route();
        route.guardrails = checked(targetAgentId, guardrails);
        route.id = id;
        route.name = name;
        route.priority = priority;
        route.role = blankToNull(role);
        route.tenant = blankToNull(tenant);
        route.locale = blankToNull(locale);
        route.routePrefix = blankToNull(routePrefix);
        route.channel = blankToNull(channel);
        route.targetAgentId = targetAgentId;
        route.enabled = Enabled.yes();
        route.created = new Time(LocalDateTime.now());
        return route;
    }

    public void update(Name name, int priority, String role, String tenant, String locale,
                       String routePrefix, String channel, String targetAgentId, Guardrails guardrails,
                       Enabled enabled) {
        // First, so a refused update leaves nothing half-applied.
        this.guardrails = checked(targetAgentId, guardrails);
        this.name = name;
        this.priority = priority;
        this.role = blankToNull(role);
        this.tenant = blankToNull(tenant);
        this.locale = blankToNull(locale);
        this.routePrefix = blankToNull(routePrefix);
        this.channel = blankToNull(channel);
        this.targetAgentId = targetAgentId;
        this.enabled = enabled;
    }

    private static Guardrails checked(String targetAgentId, Guardrails guardrails) {
        var g = guardrails == null ? Guardrails.none() : guardrails;
        if (targetAgentId != null && g.mentions(targetAgentId)) {
            throw new IllegalArgumentException("Agent '" + targetAgentId
                    + "' is this route's target and cannot also be one of its guardrails");
        }
        return g;
    }

    public Guardrails getGuardrails() {
        return guardrails == null ? Guardrails.none() : guardrails;
    }

    public boolean isUsable() {
        return enabled.value();
    }

    /** True when every condition this route sets is satisfied by the request. Unset conditions pass. */
    public boolean matches(Collection<String> roles, String reqTenant, String reqLocale, String reqRoute) {
        return matches(roles, reqTenant, reqLocale, reqRoute, null);
    }

    /** As above, and the console it came from: a route with a channel matches only prompts from it. */
    public boolean matches(Collection<String> roles, String reqTenant, String reqLocale, String reqRoute,
                           String reqChannel) {
        if (channel != null && (reqChannel == null || !channel.equalsIgnoreCase(reqChannel))) {
            return false;
        }
        if (role != null && (roles == null || !roles.contains(role))) {
            return false;
        }
        if (tenant != null && !tenant.equals(reqTenant)) {
            return false;
        }
        if (locale != null && (reqLocale == null || !locale.equalsIgnoreCase(reqLocale))) {
            return false;
        }
        if (routePrefix != null && (reqRoute == null || !reqRoute.startsWith(routePrefix))) {
            return false;
        }
        return true;
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }
}
