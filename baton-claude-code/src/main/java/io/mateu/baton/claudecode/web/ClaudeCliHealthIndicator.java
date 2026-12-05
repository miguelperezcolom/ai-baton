package io.mateu.baton.claudecode.web;

import io.mateu.baton.claudecode.run.TurnRunner;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.stereotype.Component;

/** Ready only when the {@code claude} CLI answers: without it no turn can run. */
@Component("claudeCli")
public class ClaudeCliHealthIndicator implements HealthIndicator {

    private final TurnRunner runner;
    private volatile String version;

    public ClaudeCliHealthIndicator(TurnRunner runner) {
        this.runner = runner;
    }

    @Override
    public Health health() {
        if (version == null) {
            version = runner.version();
        }
        return version == null
                ? Health.down().withDetail("claude", "the CLI does not answer `claude --version`").build()
                : Health.up().withDetail("claude", version).build();
    }
}
