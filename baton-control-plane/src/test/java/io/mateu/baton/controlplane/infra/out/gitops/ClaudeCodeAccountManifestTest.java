package io.mateu.baton.controlplane.infra.out.gitops;

import io.mateu.baton.controlplane.domain.aggregates.claudecode.vo.ClaudeCodePermissionMode;
import org.junit.jupiter.api.Test;

import java.util.TreeMap;

import static org.assertj.core.api.Assertions.assertThat;

class ClaudeCodeAccountManifestTest {

    @Test
    void reads_a_claude_code_account() {
        var files = new TreeMap<String, String>();
        files.put("mine.yaml", """
                kind: claudecode
                id: mine
                name: My Claude Code
                owner: ana
                tokenEnv: ANA_CLAUDE_CODE_TOKEN
                repositories: [https://github.com/ana/repo.git]
                model: opus
                permissionMode: PLAN
                allowedTools: [Read, "Bash(git:*)"]
                maxTurns: 30
                """);

        var account = YamlCatalogueParser.parse(files, "test").claudeCodeAccounts().getFirst();

        assertThat(account.owner()).isEqualTo("ana");
        assertThat(account.tokenEnv()).isEqualTo("ANA_CLAUDE_CODE_TOKEN");
        assertThat(account.permissionMode()).isEqualTo(ClaudeCodePermissionMode.PLAN);
        assertThat(account.allowedTools()).containsExactly("Read", "Bash(git:*)");
        assertThat(account.maxTurns()).isEqualTo(30);
        assertThat(account.allowServiceCallers()).isNull();
    }
}
