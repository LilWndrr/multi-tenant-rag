package com.example.api.eval;

import com.example.api.retrieve.RetrievedChunk;
import com.example.common.eval.EvalSet;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

// Runs an eval set's questions through retrieval exactly as /v1/chat does, without the answer model, and scores two
// stages (docs/decisions.md, Task 30):
//   fused:    the hybrid retriever's candidates (vector + full-text, fused, after the relevance gate), what the
//             reranker receives
//   reranked: the reranker's top few, what reaches the prompt
// Unanswerable cases aren't scored, but the relevance gate's verdict on every case is counted.
// Model calls (query embedding, reranking) are logged in model_calls under the tenant, with their usual purposes.
@Component
public class RetrievalEvaluation {

    private final EvalPipeline pipeline;

    public RetrievalEvaluation(EvalPipeline pipeline) {
        this.pipeline = pipeline;
    }

    public record CaseResult(EvalSet.Case evalCase, List<RetrievedChunk> fused, List<RetrievedChunk> reranked,
                             RetrievalScore fusedScore, RetrievalScore rerankedScore, List<RetrievedChunk> vector,
                             RetrievalScore vectorScore) {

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
        EvalPipeline.EvalTenant tenant = pipeline.tenant(set);
        List<CaseResult> results = new ArrayList<>();
        for (EvalSet.Case c : set.cases()) {
            pipeline.pace();
            EvalPipeline.Retrieved r = pipeline.retrieve(tenant, c.question(), true);
            results.add(c.answerable()
                    ? new CaseResult(c, r.fused(), r.reranked(), RetrievalScore.of(c.expected(), r.fused()),
                    RetrievalScore.of(c.expected(), r.reranked()), r.vector(), RetrievalScore.of(c.expected(), r.vector()))
                    : new CaseResult(c, r.fused(), r.reranked(), null, null, r.vector(), null));
        }
        return new Report(set, List.copyOf(results));
    }
}
