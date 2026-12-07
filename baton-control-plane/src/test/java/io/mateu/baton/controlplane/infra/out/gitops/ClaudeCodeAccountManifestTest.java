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
                taskTimeoutMinutes: 600
                notifyEmail: ana@example.com
                notifyUrl: https://ntfy.sh/ana-tasks
                remoteControl: true
                pluginMarketplaces: [anthropics/claude-plugins-official]
                plugins: [commit-commands@claude-plugins-official]
                skills: [https://github.com/ana/skills.git]
                """);
        files.put("my-code.yaml", """
                kind: agent
                id: my-code
                systemPrompt: You work on my repositories.
                claudeCode: mine
                """);

        var account = YamlCatalogueParser.parse(files, "test").claudeCodeAccounts().getFirst();

        assertThat(account.owner()).isEqualTo("ana");
        assertThat(account.tokenEnv()).isEqualTo("ANA_CLAUDE_CODE_TOKEN");
        assertThat(account.permissionMode()).isEqualTo(ClaudeCodePermissionMode.PLAN);
        assertThat(account.allowedTools()).containsExactly("Read", "Bash(git:*)");
        assertThat(account.maxTurns()).isEqualTo(30);
        assertThat(account.allowServiceCallers()).isNull();
        assertThat(account.taskTimeoutMinutes()).isEqualTo(600);
        assertThat(account.notifyEmail()).isEqualTo("ana@example.com");
        assertThat(account.notifyUrl()).isEqualTo("https://ntfy.sh/ana-tasks");
        assertThat(account.remoteControl()).isTrue();
        assertThat(account.pluginMarketplaces()).containsExactly("anthropics/claude-plugins-official");
        assertThat(account.plugins()).containsExactly("commit-commands@claude-plugins-official");
        assertThat(account.skills()).containsExactly("https://github.com/ana/skills.git");
        var agent = YamlCatalogueParser.parse(files, "test").agents().getFirst();
        assertThat(agent.claudeCode()).isEqualTo("mine");
        assertThat(agent.llm()).isNull();
    }
}
