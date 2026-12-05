package io.mateu.baton.controlplane.infra.out.gitops;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.mateu.baton.controlplane.application.usecases.flow.FlowDefinitions;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.TreeMap;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The catalogue docker compose loads (deploy/compose/eventconductor/catalogue) reads, and its flows
 * are definitions the engine accepts: an example that breaks should break the build, not the demo.
 */
class ComposeExampleCatalogueTest {

    private static final Path CATALOGUE = Path.of("../deploy/compose/eventconductor/catalogue");

    @Test
    void the_compose_example_catalogue_reads_and_its_flows_are_valid() throws Exception {
        var files = new TreeMap<String, String>();
        try (var paths = Files.list(CATALOGUE)) {
            for (var path : paths.filter(p -> p.toString().endsWith(".yaml")).toList()) {
                files.put(path.getFileName().toString(), Files.readString(path));
            }
        }

        var catalogue = YamlCatalogueParser.parse(files, CATALOGUE.toString());

        assertThat(catalogue.flows()).extracting(f -> f.id()).contains("support-to-helpdesk");
        assertThat(catalogue.apiMcps()).extracting(a -> a.id()).contains("helpdesk");
        var definitions = new FlowDefinitions();
        for (var flow : catalogue.flows()) {
            var json = definitions.normalize(flow.id(), flow.name(),
                    new ObjectMapper().writeValueAsString(flow.definition()));
            // Its API steps name an operation the catalogue exposes.
            if (flow.id().equals("support-to-helpdesk")) {
                assertThat(json).contains("/ops/helpdesk/create_ticket");
            }
        }
    }
}
