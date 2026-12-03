package io.mateu.baton.controlplane.infra.out.gitops;

import io.mateu.baton.controlplane.application.out.gitops.CatalogueSource;
import io.mateu.baton.controlplane.application.out.gitops.DesiredCatalogue;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * The catalogue read from a directory on this machine — a checkout of the config repository, a
 * mounted volume, a Kubernetes ConfigMap. The same YAML, the same ownership rules as the GitHub
 * source: what is declared here is git-managed, and the console's own entries are left alone.
 *
 * <p>There is no webhook for a directory: it is read at startup and, with the poll on, at every
 * interval.
 */
@Component
@ConditionalOnExpression("${baton.gitops.enabled:false} and '${baton.gitops.source:github}' == 'directory'")
@Slf4j
public class DirectoryCatalogueSource implements CatalogueSource {

    private final Path directory;

    public DirectoryCatalogueSource(@Value("${baton.gitops.directory:}") String directory) {
        if (directory == null || directory.isBlank()) {
            throw new IllegalStateException("BATON_GITOPS_SOURCE is 'directory' but BATON_GITOPS_DIRECTORY is not set.");
        }
        this.directory = Path.of(directory);
        log.info("GitOps source: directory {}", this.directory.toAbsolutePath());
    }

    @Override
    public DesiredCatalogue fetch() {
        return YamlCatalogueParser.parse(yamlFiles(directory), directory.toString());
    }

    static SortedMap<String, String> yamlFiles(Path root) {
        if (!Files.isDirectory(root)) {
            throw new IllegalStateException("The GitOps directory " + root + " does not exist.");
        }
        var files = new TreeMap<String, String>();
        try (var paths = Files.walk(root)) {
            for (var p : (Iterable<Path>) paths::iterator) {
                var name = p.getFileName().toString();
                if (Files.isRegularFile(p) && (name.endsWith(".yaml") || name.endsWith(".yml"))) {
                    files.put(root.relativize(p).toString(), Files.readString(p, StandardCharsets.UTF_8));
                }
            }
        } catch (IOException e) {
            throw new IllegalStateException("Could not read the GitOps directory " + root, e);
        }
        return files;
    }
}
