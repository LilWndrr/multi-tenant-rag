package com.example.api.eval;

import com.example.api.retrieve.FullTextRetriever;
import com.example.api.retrieve.HybridRetriever;
import com.example.api.retrieve.Reranker;
import com.example.api.retrieve.RetrievedChunk;
import com.example.api.retrieve.VectorRetriever;
import com.example.common.eval.EvalSet;
import com.example.common.profile.LanguageProfile;
import com.example.common.profile.LanguageProfiles;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;

// The retrieval half of /v1/chat for both evaluations: the same retriever, reranker and limits, without the answer
// cache, which would serve a repeated question instead of running the pipeline.
@Component
public class EvalPipeline {

    static final int CANDIDATES = 20;
    static final int ATTEMPTS = 3;

    // which search finds the reranker's candidates; chat uses HYBRID, the others are for the benchmark (Task 38)
    public enum Search { HYBRID, VECTOR, TEXT }

    private final HybridRetriever retriever;
    private final VectorRetriever vectorRetriever;
    private final FullTextRetriever fullTextRetriever;
    private final Reranker reranker;
    private final LanguageProfiles profiles;
    private final JdbcClient jdbc;
    private final int sources;
    private final long pauseMs;
    private long lastQuestionAt;

    // pauseMs: time between questions, for a model with a per-minute limit (the free Nemotron allowed about 20, so
    // 3200 suited it); none by default, since the paid embedding model has no such limit
    public EvalPipeline(HybridRetriever retriever, VectorRetriever vectorRetriever, FullTextRetriever fullTextRetriever,
                        Reranker reranker, LanguageProfiles profiles, JdbcClient jdbc,
                        @Value("${rag.chat.sources:6}") int sources, @Value("${rag.eval.pause-ms:0}") long pauseMs) {
        this.retriever = retriever;
        this.vectorRetriever = vectorRetriever;
        this.fullTextRetriever = fullTextRetriever;
        this.reranker = reranker;
        this.profiles = profiles;
        this.jdbc = jdbc;
        this.sources = sources;
        this.pauseMs = pauseMs;
    }

    public record EvalTenant(UUID id, LanguageProfile profile) {}

    // fused: the reranker's input; reranked: what reaches the prompt; vector: vector search alone, the embedding model's
    // own share, without the full-text search and the relevance gate (comparing embedding models, Task 32)
    public record Retrieved(List<RetrievedChunk> fused, List<RetrievedChunk> reranked, List<RetrievedChunk> vector) {}

    public EvalTenant tenant(EvalSet set) {
        record Row(UUID id, String profile) {}
        Row row = jdbc.sql("select id, language_profile from tenants where name = :name")
                .param("name", set.tenant())
                .query((rs, n) -> new Row(rs.getObject("id", UUID.class), rs.getString("language_profile")))
                .optional()
                .orElseThrow(() -> new IllegalStateException("no tenant named " + set.tenant() + "; run ./demo/seed.sh"));
        if (!row.profile().equals(set.profile())) {
            throw new IllegalStateException(set.tenant() + " uses profile " + row.profile() + ", the eval set says "
                    + set.profile());
        }
        return new EvalTenant(row.id(), profiles.get(row.profile()));
    }

    // waits until pauseMs after the last question; called before timing starts, so it isn't counted as latency
    public synchronized void pace() {
        long wait = lastQuestionAt + pauseMs - System.currentTimeMillis();
        if (wait > 0) {
            try {
                Thread.sleep(wait);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("interrupted", e);
            }
        }
        lastQuestionAt = System.currentTimeMillis();
    }

    // Chat keeps going when a model call fails: the reranker falls back to the retriever's order. Right for a user, wrong
    // here: an outage would be scored as a quality drop. So a question whose embedding or reranking didn't succeed is
    // tried again, and then the run stops: it couldn't evaluate, which is not the same as a low score.
    // withVector: also vector search alone, an extra embedding call that /v1/chat doesn't make; the answer evaluation,
    // which counts the cost of an answer, leaves it out (the list is empty then)
    public Retrieved retrieve(EvalTenant tenant, String question, boolean withVector) {
        return retrieve(tenant, question, withVector, Search.HYBRID);
    }

    public Retrieved retrieve(EvalTenant tenant, String question, boolean withVector, Search search) {
        for (int attempt = 1; ; attempt++) {
            long before = jdbc.sql("select coalesce(max(id), 0) from model_calls").query(Long.class).single();
            Retrieved retrieved = retrieveOnce(tenant, question, withVector, search);
            List<String> succeeded = jdbc.sql("select distinct purpose from model_calls "
                            + "where id > :before and tenant_id = :tenant and status = 'ok'")
                    .param("before", before).param("tenant", tenant.id()).query(String.class).list();
            boolean reranks = tenant.profile().reranker() != null && !retrieved.fused().isEmpty();
            boolean embeds = search != Search.TEXT || withVector;
            String skipped = embeds && !succeeded.contains("query-embedding") ? "query embedding"
                    : reranks && !succeeded.contains("rerank") ? "reranking" : null;
            if (skipped == null) {
                return retrieved;
            }
            if (attempt == ATTEMPTS) {
                throw new IllegalStateException("couldn't evaluate: " + skipped + " failed " + ATTEMPTS + " times");
            }
            pace();
        }
    }

    private Retrieved retrieveOnce(EvalTenant tenant, String question, boolean withVector, Search search) {
        List<RetrievedChunk> fused = switch (search) {
            case HYBRID -> retriever.retrieve(tenant.id(), tenant.profile(), question, CANDIDATES);
            case VECTOR -> vectorRetriever.retrieve(tenant.id(), tenant.profile(), question, CANDIDATES);
            case TEXT -> fullTextRetriever.retrieve(tenant.id(), tenant.profile(), question, CANDIDATES);
        };
        return new Retrieved(fused, reranker.rerank(tenant.id(), tenant.profile(), question, fused, sources),
                withVector ? vectorRetriever.retrieve(tenant.id(), tenant.profile(), question, CANDIDATES) : List.of());
    }
}
