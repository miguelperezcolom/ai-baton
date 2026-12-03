package io.mateu.baton.controlplane.infra.config;

import io.mateu.baton.controlplane.application.out.query.AgentQueryService;
import io.mateu.baton.controlplane.application.out.query.LlmQueryService;
import io.mateu.baton.controlplane.application.out.query.McpQueryService;
import io.mateu.baton.controlplane.application.out.query.RagQueryService;
import io.mateu.baton.controlplane.application.usecases.agent.create.CreateAgentCommand;
import io.mateu.baton.controlplane.application.usecases.agent.create.CreateAgentUseCase;
import io.mateu.baton.controlplane.application.usecases.llm.create.CreateLlmCommand;
import io.mateu.baton.controlplane.application.usecases.llm.create.CreateLlmUseCase;
import io.mateu.baton.controlplane.application.usecases.mcp.create.CreateMcpCommand;
import io.mateu.baton.controlplane.application.usecases.mcp.create.CreateMcpUseCase;
import io.mateu.baton.controlplane.application.usecases.rag.create.CreateRagCommand;
import io.mateu.baton.controlplane.application.usecases.rag.create.CreateRagUseCase;
import io.mateu.baton.controlplane.domain.aggregates.llm.vo.LlmProvider;
import io.mateu.baton.controlplane.domain.aggregates.mcp.vo.McpTransport;
import io.mateu.baton.controlplane.domain.aggregates.rag.vo.RagKind;
import io.mateu.baton.controlplane.infra.out.crypto.AesGcmSecretCipher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A working first start: onto empty catalogues, one model, an
 * embedding model with a RAG source holding Baton's own documentation, any MCP servers named in
 * {@code BATON_SEED_MCP_SERVERS}, and an assistant agent composed from them — so the chat panel
 * answers the moment the console opens. Everything seeded is an ordinary entry, edited or deleted
 * from the console like any other.
 */
@Configuration
public class CatalogueSeeder {

    private static final Logger log = LoggerFactory.getLogger(CatalogueSeeder.class);

    static final String LLM_ID = "default-llm";
    static final String EMBEDDINGS_ID = "embeddings";
    static final String DOCS_RAG_ID = "baton-docs";

    @Bean
    ApplicationRunner seedCatalogues(
            LlmQueryService llms, McpQueryService mcps, RagQueryService rags, AgentQueryService agents,
            CreateLlmUseCase createLlm, CreateMcpUseCase createMcp, CreateRagUseCase createRag,
            CreateAgentUseCase createAgent,
            AesGcmSecretCipher cipher,
            HandbookIngester handbookIngester,
            @Value("${baton.seed.enabled:true}") boolean enabled,
            @Value("${baton.gitops.enabled:false}") boolean gitopsEnabled,
            @Value("${baton.seed.agent-id:assistant}") String agentId,
            @Value("${baton.seed.llm.provider:ANTHROPIC}") String provider,
            @Value("${baton.seed.llm.model:claude-sonnet-5-5}") String model,
            @Value("${baton.seed.llm.base-url:}") String baseUrl,
            @Value("${baton.seed.llm.api-key:}") String apiKey,
            @Value("${baton.seed.embeddings.model:intfloat/multilingual-e5-small}") String embeddingModel,
            @Value("${baton.seed.embeddings.base-url:}") String embeddingBaseUrl,
            @Value("${baton.seed.embeddings.api-key:local}") String embeddingApiKey,
            @Value("${baton.seed.rag-url:}") String ragUrl,
            @Value("${baton.seed.mcp-servers:}") String mcpServers) {
        return args -> {
            if (!enabled) {
                return;
            }
            if (llms.count() > 0 || mcps.count() > 0 || rags.count() > 0 || agents.count() > 0) {
                log.info("The catalogues already hold entries — nothing seeded.");
                return;
            }
            if (!cipher.isConfigured()) {
                log.error("The catalogues are empty and BATON_CRYPTO_KEY is not set, so nothing was seeded: "
                        + "a model's credential could not be stored. Set it and restart.");
                return;
            }

            log.info("The catalogues are empty — seeding a first assistant.");
            if (gitopsEnabled) {
                // This runs before the startup sync. What it creates is console-owned, which the
                // reconciler never touches: a repository entry with one of these ids is skipped.
                log.info("GitOps is enabled too: the seeded entries stay console-owned. Set "
                        + "BATON_SEED_ENABLED=false when the repository should own everything.");
            }

            var llmProvider = LlmProvider.valueOf(provider.trim().toUpperCase());
            // An empty key is expected: the catalogued model then says "missing credential" in the
            // console until someone pastes one, which is where the key belongs anyway.
            createLlm.handle(new CreateLlmCommand(LLM_ID, "Default model", llmProvider, model,
                    blank(baseUrl) ? null : baseUrl, 0.2, 4096, apiKey));

            var mcpIds = new ArrayList<String>();
            parseServers(mcpServers).forEach((id, url) -> {
                createMcp.handle(new CreateMcpCommand(id, id, url,
                        url.endsWith("/sse") ? McpTransport.SSE : McpTransport.STREAMABLE_HTTP, 60L,
                        "Seeded from BATON_SEED_MCP_SERVERS."));
                mcpIds.add(id);
            });

            var ragIds = new ArrayList<String>();
            if (!blank(ragUrl) && !blank(embeddingBaseUrl)) {
                createLlm.handle(new CreateLlmCommand(EMBEDDINGS_ID, "Embeddings",
                        LlmProvider.OPENAI_COMPATIBLE, embeddingModel, embeddingBaseUrl, 0.0, 256,
                        // The store refuses a blank key even for a local server that needs none.
                        blank(embeddingApiKey) ? "local" : embeddingApiKey));
                createRag.handle(new CreateRagCommand(DOCS_RAG_ID, "Baton documentation",
                        RagKind.PGVECTOR, ragUrl, "baton_docs_vectors", EMBEDDINGS_ID, 5,
                        "Baton's own documentation: what each catalogue is, how agents are resolved, "
                                + "routes, guardrails, budgets, A2A, GitOps, security and the "
                                + "EventConductor integration. Search it for how-to questions about Baton."));
                ragIds.add(DOCS_RAG_ID);
            }

            createAgent.handle(new CreateAgentCommand(agentId, "Assistant", defaultPrompt(), LLM_ID,
                    mcpIds, ragIds, List.of(),
                    "The console's assistant. Answers questions about Baton and this deployment. "
                            + "Seeded on first start; edit it freely."));

            // The documentation is embedded in the background: the embeddings server may still be
            // starting. The source is attached now because it will not stay empty.
            if (!ragIds.isEmpty()) {
                handbookIngester.ingestInBackground(DOCS_RAG_ID);
            }

            log.info("Seeded model '{}' ({} {}){}, {} MCP server(s), {} RAG source(s) and agent '{}'.",
                    LLM_ID, llmProvider, model, blank(apiKey) ? " without a credential yet" : "",
                    mcpIds.size(), ragIds.size(), agentId);
        };
    }

    /** {@code id=url,id2=url2} — whitespace tolerated, malformed pairs skipped with a warning. */
    static Map<String, String> parseServers(String spec) {
        var servers = new LinkedHashMap<String, String>();
        if (blank(spec)) {
            return servers;
        }
        for (var pair : spec.split(",")) {
            var parts = pair.trim().split("=", 2);
            if (parts.length != 2 || blank(parts[0]) || blank(parts[1])) {
                log.warn("Ignoring '{}' in BATON_SEED_MCP_SERVERS: expected id=url.", pair.trim());
                continue;
            }
            servers.put(parts[0].trim(), parts[1].trim());
        }
        return servers;
    }

    private String defaultPrompt() {
        try {
            return new ClassPathResource("default-agent-prompt.txt").getContentAsString(StandardCharsets.UTF_8);
        } catch (Exception e) {
            log.warn("Could not read default-agent-prompt.txt; seeding a minimal prompt", e);
            return "You are a helpful assistant. Use the tools you have; when one fails, say what failed "
                    + "instead of guessing.";
        }
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}
