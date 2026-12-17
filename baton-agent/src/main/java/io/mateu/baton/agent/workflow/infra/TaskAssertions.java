package io.mateu.baton.agent.workflow.infra;

import com.nimbusds.jwt.SignedJWT;

import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The engine-signed assertion each agent task arrived with (EventConductor, design/security-context.md
 * phase 3), by invocation, until it expires. It is the subject token a tool call on behalf of the
 * process's initiator is exchanged from.
 *
 * <p>Kept in memory only, never in the workflow store: it is a short-lived credential. A worker that
 * restarts mid-task has none for that task, and a tool on behalf of the initiator then fails the step
 * (the engine redelivers it with a fresh assertion), never falls back to the worker's identity.
 */
public final class TaskAssertions {

    private static final int MAX = 10_000;

    private record Held(String assertion, Instant expiresAt) {}

    private final Map<String, Held> held = new ConcurrentHashMap<>();
    private final Clock clock;

    public TaskAssertions() {
        this(Clock.systemUTC());
    }

    TaskAssertions(Clock clock) {
        this.clock = clock;
    }

    public void remember(String invocationId, String assertion) {
        if (invocationId == null || assertion == null || assertion.isBlank()) return;
        Instant expiresAt;
        try {
            var exp = SignedJWT.parse(assertion).getJWTClaimsSet().getExpirationTime();
            expiresAt = exp == null ? clock.instant().plusSeconds(600) : exp.toInstant();
        } catch (java.text.ParseException e) {
            return; // not a JWS: nothing to exchange from (the IdP would refuse it anyway)
        }
        var now = clock.instant();
        if (held.size() >= MAX) held.values().removeIf(h -> !now.isBefore(h.expiresAt()));
        held.put(invocationId, new Held(assertion, expiresAt));
    }

    public Optional<String> find(String invocationId) {
        var h = invocationId == null ? null : held.get(invocationId);
        if (h == null) return Optional.empty();
        if (!clock.instant().isBefore(h.expiresAt())) {
            held.remove(invocationId, h);
            return Optional.empty();
        }
        return Optional.of(h.assertion());
    }
}
