package com.example.api.eval;

import com.example.api.retrieve.HybridRetriever;
import com.example.api.retrieve.Reranker;
import com.example.api.retrieve.RetrievedChunk;
import com.example.common.eval.EvalSet;
import com.example.common.profile.LanguageProfile;
import com.example.common.profile.LanguageProfiles;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

// Runs an eval set's questions through retrieval exactly as /v1/chat does, without the answer model, and scores two
// stages (docs/decisions.md, Task 30):
//   fused:    the hybrid retriever's candidates (vector + full-text, fused, after the relevance gate), what the
//             reranker receives
//   reranked: the reranker's top few, what reaches the prompt
// Unanswerable cases aren't scored, but the relevance gate's verdict on every case is counted.
// Model calls (query embedding, reranking) are logged in model_calls under the tenant, with their usual purposes.
@Component
public class RetrievalEvaluation {

    static final int CANDIDATES = 20;

    private final HybridRetriever retriever;
    private final Reranker reranker;
    private final LanguageProfiles profiles;
    private final JdbcClient jdbc;
    private final int sources;
    private final long pauseMs;

    // pauseMs: the free embedding model allows about 20 requests a minute, so one question every 3.2 s by default
    public RetrievalEvaluation(HybridRetriever retriever, Reranker reranker, LanguageProfiles profiles, JdbcClient jdbc,
                               @Value("${rag.chat.sources:6}") int sources,
                               @Value("${rag.eval.pause-ms:3200}") long pauseMs) {
        this.retriever = retriever;
        this.reranker = reranker;
        this.profiles = profiles;
        this.jdbc = jdbc;
        this.sources = sources;
        this.pauseMs = pauseMs;
    }

    public record CaseResult(EvalSet.Case evalCase, List<RetrievedChunk> fused, List<RetrievedChunk> reranked,
                             RetrievalScore fusedScore, RetrievalScore rerankedScore) {

        // the relevance gate gave the question no sources: right for an unanswerable case, a miss for the others
        public boolean gated() {
            return fused.isEmpty();
        }
    }

    public record Report(EvalSet set, List<CaseResult> results) {

        public List<CaseResult> scored() {
            return results.stream().filter(r -> r.evalCase().answerable()).toList();
        }

        public Map<EvalSet.Type, List<CaseResult>> scoredByType() {
            Map<EvalSet.Type, List<CaseResult>> byType = new EnumMap<>(EvalSet.Type.class);
            for (CaseResult r : scored()) {
                byType.computeIfAbsent(r.evalCase().type(), t -> new ArrayList<>()).add(r);
            }
            return byType;
        }
    }

    public Report run(EvalSet set) {
        Tenant tenant = tenant(set.tenant());
        if (!tenant.profile().equals(set.profile())) {
            throw new IllegalStateException(set.tenant() + " uses profile " + tenant.profile() + ", the eval set says "
                    + set.profile());
        }
        LanguageProfile profile = profiles.get(tenant.profile());
        List<CaseResult> results = new ArrayList<>();
        for (EvalSet.Case c : set.cases()) {
            pause();
            List<RetrievedChunk> fused = retriever.retrieve(tenant.id(), profile, c.question(), CANDIDATES);
            List<RetrievedChunk> reranked = reranker.rerank(tenant.id(), profile, c.question(), fused, sources);
            results.add(c.answerable()
                    ? new CaseResult(c, fused, reranked, RetrievalScore.of(c.expected(), fused),
                    RetrievalScore.of(c.expected(), reranked))
                    : new CaseResult(c, fused, reranked, null, null));
        }
        return new Report(set, List.copyOf(results));
    }

    private void pause() {
        try {
            Thread.sleep(pauseMs);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted", e);
        }
    }

    private record Tenant(UUID id, String profile) {}

    private Tenant tenant(String name) {
        return jdbc.sql("select id, language_profile from tenants where name = :name")
                .param("name", name)
                .query((rs, n) -> new Tenant(rs.getObject("id", UUID.class), rs.getString("language_profile")))
                .optional()
                .orElseThrow(() -> new IllegalStateException("no tenant named " + name + "; run ./demo/seed.sh"));
    }
}
