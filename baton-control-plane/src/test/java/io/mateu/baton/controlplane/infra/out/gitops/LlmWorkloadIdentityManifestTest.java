package io.mateu.baton.controlplane.infra.out.gitops;

import io.mateu.baton.controlplane.application.out.gitops.manifest.LlmManifest;
import org.junit.jupiter.api.Test;

import java.util.TreeMap;

import static org.assertj.core.api.Assertions.assertThat;

class LlmWorkloadIdentityManifestTest {

    @Test
    void gitops_declares_it_in_yaml() {
        var files = new TreeMap<String, String>();
        files.put("claude.yaml", """
                kind: llm
                id: claude
                provider: ANTHROPIC
                model: claude-haiku-5-5
                workloadIdentity:
                  organizationId: org-1
                  federationRuleId: fdrl_1
                  workspaceId: wrkspc_1
                  identityTokenFile: /var/run/secrets/anthropic/token
                """);
        LlmManifest llm = YamlCatalogueParser.parse(files, "test").llms().getFirst();
        assertThat(llm.credentialEnv()).isNull();
        assertThat(llm.workloadIdentity().federationRuleId()).isEqualTo("fdrl_1");
        assertThat(llm.workloadIdentity().workspaceId()).isEqualTo("wrkspc_1");
        assertThat(llm.workloadIdentity().serviceAccountId()).isNull();
    }

    @Test
    void without_it_the_entry_keeps_its_key() {
        var files = new TreeMap<String, String>();
        files.put("claude.yaml", """
                kind: llm
                id: claude
                provider: ANTHROPIC
                model: claude-haiku-5-5
                credentialEnv: ANTHROPIC_API_KEY
                """);
        assertThat(YamlCatalogueParser.parse(files, "test").llms().getFirst().workloadIdentity()).isNull();
    }
}
