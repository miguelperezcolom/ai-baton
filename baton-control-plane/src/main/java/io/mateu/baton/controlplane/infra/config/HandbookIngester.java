package io.mateu.baton.controlplane.infra.config;

import io.mateu.baton.controlplane.application.usecases.rag.ingest.IngestTextCommand;
import io.mateu.baton.controlplane.application.usecases.rag.ingest.IngestTextUseCase;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Loads the bundled handbook into a RAG source, once, in the background.
 *
 * <p>It exists because of two facts that pull against each other. Ingestion is deliberately an admin
 * action with no endpoint — the catalogue is not a document pipeline — yet a fresh installation should come up
 * with a RAG source that already answers, not an empty one that teaches the model the source is
 * useless. The reconciliation is to ingest a small, bundled corpus at first start, the same moment
 * and under the same "only when empty" guard as the catalogue seed, so it runs exactly once and
 * never re-adds on a restart (ingestion is not idempotent — the same text twice is stored twice).
 *
 * <p><strong>In the background, and patient about it.</strong> The first embedding call reaches the
 * embeddings server (Ollama in compose), which may still be pulling its model when the control plane starts,
 * so a synchronous ingest here would either block startup or fail the race. Instead this runs on a
 * daemon thread and retries for a couple of minutes. If it ultimately cannot — the server never came up —
 * it gives up loudly and leaves the source attached but empty, which an operator can fill from the
 * console; it never takes the control plane down over documents.
 */
@Component
public class HandbookIngester {

    private static final Logger log = LoggerFactory.getLogger(HandbookIngester.class);
    private static final int MAX_ATTEMPTS = 18;
    private static final long RETRY_MILLIS = 10_000;

    private final IngestTextUseCase ingestText;

    public HandbookIngester(IngestTextUseCase ingestText) {
        this.ingestText = ingestText;
    }

    /** Kick off a one-time ingestion of the bundled handbook into {@code ragId}, off the main thread. */
    public void ingestInBackground(String ragId) {
        var docs = loadDocs();
        if (docs.isEmpty()) {
            log.warn("No handbook documents were bundled (classpath baton-docs/**/*.md) — nothing to ingest.");
            return;
        }
        var thread = new Thread(() -> ingestWithRetry(ragId, docs), "handbook-ingest");
        thread.setDaemon(true);
        thread.start();
    }

    private void ingestWithRetry(String ragId, List<String> docs) {
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            try {
                int chunks = 0;
                for (var doc : docs) {
                    chunks += ingestText.handle(new IngestTextCommand(ragId, doc));
                }
                log.info("Handbook ingested into RAG source '{}': {} chunk(s) from {} document(s).",
                        ragId, chunks, docs.size());
                return;
            } catch (Exception e) {
                // Almost always the embeddings server not being ready yet on the first attempts. Log at info while
                // retrying so it does not read as an error until it actually gives up.
                log.info("Handbook ingest attempt {}/{} not ready ({}). Retrying in {}s.",
                        attempt, MAX_ATTEMPTS, e.getMessage(), RETRY_MILLIS / 1000);
                try {
                    Thread.sleep(RETRY_MILLIS);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }
        log.warn("Gave up ingesting the handbook after {} attempts. RAG source '{}' is attached but "
                + "empty — ingest it from the console once the embedding model is reachable.",
                MAX_ATTEMPTS, ragId);
    }

    private List<String> loadDocs() {
        var texts = new ArrayList<String>();
        try {
            var resources = new PathMatchingResourcePatternResolver()
                    .getResources("classpath:baton-docs/**/*.md");
            // Sorted by path so the corpus ingests in a stable order.
            java.util.Arrays.sort(resources, java.util.Comparator.comparing(HandbookIngester::pathOf));
            for (var resource : resources) {
                try (var in = resource.getInputStream()) {
                    texts.add(asPlainMarkdown(new String(in.readAllBytes(), StandardCharsets.UTF_8)));
                }
            }
        } catch (Exception e) {
            log.warn("Could not read bundled handbook documents: {}", e.toString());
        }
        return texts;
    }

    private static String pathOf(Resource resource) {
        try {
            return resource.getURL().toString();
        } catch (Exception e) {
            return String.valueOf(resource.getFilename());
        }
    }

    private static final java.util.regex.Pattern FRONTMATTER =
            java.util.regex.Pattern.compile("\\A---\\R(.*?)\\R---\\R?", java.util.regex.Pattern.DOTALL);
    private static final java.util.regex.Pattern TITLE =
            java.util.regex.Pattern.compile("(?m)^title:\\s*(.+)$");

    /**
     * The site's pages carry YAML frontmatter for the docs generator. The model needs none of it but
     * the title, which becomes the page's heading so each chunk still says what it is about.
     */
    static String asPlainMarkdown(String page) {
        var frontmatter = FRONTMATTER.matcher(page);
        if (!frontmatter.find()) {
            return page;
        }
        var body = page.substring(frontmatter.end()).stripLeading();
        var title = TITLE.matcher(frontmatter.group(1));
        if (!title.find()) {
            return body;
        }
        var text = title.group(1).strip();
        if (text.length() >= 2 && (text.startsWith("\"") && text.endsWith("\"")
                || text.startsWith("'") && text.endsWith("'"))) {
            text = text.substring(1, text.length() - 1).replace("\\\"", "\"");
        }
        return "# " + text + "\n\n" + body;
    }
}
