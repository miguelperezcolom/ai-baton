package io.mateu.baton.claudecode;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

/** The service starts: every bean can be built from the configuration it ships with. */
@SpringBootTest(properties = {
        "baton.claude-code.workspaces=${java.io.tmpdir}/baton-claude-code-context-test",
        "baton.oidc.jwks-uri=http://localhost:1/certs",
        "baton.service-token=t"})
class ClaudeCodeApplicationTest {

    @Test
    void starts() {
    }
}
