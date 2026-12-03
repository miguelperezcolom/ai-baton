package io.mateu.baton.controlplane.domain.aggregates.rag;

import io.mateu.baton.controlplane.domain.aggregates.llm.vo.LlmId;
import io.mateu.baton.controlplane.domain.aggregates.rag.vo.RagId;
import io.mateu.baton.controlplane.domain.aggregates.rag.vo.RagKind;
import io.mateu.baton.controlplane.domain.aggregates.shared.vo.Enabled;
import io.mateu.baton.controlplane.domain.aggregates.shared.vo.Name;
import io.mateu.baton.controlplane.domain.aggregates.shared.vo.Time;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * A retrieval source: a vector store, a collection inside it, and the model that embedded it.
 *
 * <p>PGVECTOR sources are searched by the agents (a tool per source) and can be filled from the
 * console. The other kinds are catalogued only: an agent can name them, but nothing retrieves from
 * them yet. An entry is not evidence the store exists — which is what the probe is for.
 *
 * <p>The embedding model is an {@link LlmId} into the same catalogue, and it is not decoration:
 * a query has to be embedded by the model the collection was embedded with, or the vectors are in
 * different spaces and the retrieval returns confident nonsense rather than an error.
 */
@NoArgsConstructor
@AllArgsConstructor
@Getter
public class Rag {

    RagId id;
    Name name;
    RagKind kind;
    String connectionUrl;
    String collection;
    LlmId embeddingLlmId;
    int topK;
    String description;
    Enabled enabled;
    Time created;

    public static Rag of(RagId id, Name name, RagKind kind, String connectionUrl,
                         String collection, LlmId embeddingLlmId, int topK, String description) {
        var rag = new Rag();
        rag.id = id;
        rag.name = name;
        rag.kind = kind;
        rag.connectionUrl = connectionUrl;
        rag.collection = collection;
        rag.embeddingLlmId = embeddingLlmId;
        rag.topK = topK > 0 ? topK : 5;
        rag.description = description;
        rag.enabled = Enabled.yes();
        rag.created = new Time(LocalDateTime.now());
        return rag;
    }

    public void update(Name name, RagKind kind, String connectionUrl, String collection,
                       LlmId embeddingLlmId, int topK, String description, Enabled enabled) {
        this.name = name;
        this.kind = kind;
        this.connectionUrl = connectionUrl;
        this.collection = collection;
        this.embeddingLlmId = embeddingLlmId;
        this.topK = topK;
        this.description = description;
        this.enabled = enabled;
    }

    public boolean isUsable() {
        return enabled.value();
    }
}
