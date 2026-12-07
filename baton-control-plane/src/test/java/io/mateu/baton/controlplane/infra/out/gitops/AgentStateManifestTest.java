package io.mateu.baton.controlplane.infra.out.gitops;

import io.mateu.baton.controlplane.application.out.gitops.manifest.AgentManifest;
import org.junit.jupiter.api.Test;

import java.util.TreeMap;

import static org.assertj.core.api.Assertions.assertThat;

class AgentStateManifestTest {

    @Test
    void gitops_declares_it_in_yaml() {
        var files = new TreeMap<String, String>();
        files.put("booking.yaml", """
                kind: agent
                id: booking
                llm: llm
                systemPrompt: You book hotels.
                historyMessages: 30
                state:
                  destination: {type: string, description: City or hotel}
                  checkIn: date
                  nights: {type: integer, min: 1, max: 30}
                  language: {type: string, scope: user}
                """);
        AgentManifest agent = YamlCatalogueParser.parse(files, "test").agents().getFirst();
        assertThat(agent.historyMessages()).isEqualTo(30);
        assertThat(agent.state()).containsOnlyKeys("destination", "checkIn", "nights", "language");
        assertThat(agent.state().get("checkIn")).isEqualTo("date");
    }
}
