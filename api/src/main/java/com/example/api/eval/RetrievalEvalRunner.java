package com.example.api.eval;

import com.example.api.retrieve.RetrievedChunk;
import com.example.common.eval.EvalSet;
import com.example.common.eval.EvalSets;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

// Runs the retrieval evaluation instead of serving: scripts/eval-retrieval.sh starts the api with
// rag.eval.retrieval set to the eval files (comma-separated) and no web server. Prints a report per file.
// Questions are scored, never logged: the report holds case ids and numbers only.
@Component
@ConditionalOnProperty(name = "rag.eval.retrieval")
public class RetrievalEvalRunner implements ApplicationRunner {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final RetrievalEvaluation evaluation;
    private final List<Path> files;
    private final Path dataRoot;

    public RetrievalEvalRunner(RetrievalEvaluation evaluation, @Value("${rag.eval.retrieval}") List<String> files,
                               @Value("${rag.eval.data-root:../demo/data}") Path dataRoot) {
        this.evaluation = evaluation;
        this.files = files.stream().map(String::strip).map(Path::of).toList();   // a comma list arrives as strings
        this.dataRoot = dataRoot;
    }

    @Override
    public void run(ApplicationArguments args) throws IOException {
        List<String> missed = new ArrayList<>();
        for (Path file : files) {
            EvalSet set = EvalSets.load(file, dataRoot);
            RetrievalEvaluation.Report report = evaluation.run(set);
            System.out.print(RetrievalReportPrinter.print(report));
            missed.addAll(EvalThresholds.missed(report));
            Path details = Path.of("target", "eval", set.tenant() + "-retrieval.json");
            Files.createDirectories(details.getParent());
            Files.writeString(details, JSON.writeValueAsString(details(report)));
        }
        EvalThresholds.finish(missed);
        System.out.flush();
    }

    // the reranked chunks of every scored case with their text, for reviewing labels: is a chunk that outranks the
    // expected passage just as good an answer? In api/target, not in git: RAGTurk's text may not be committed.
    private static List<Map<String, Object>> details(RetrievalEvaluation.Report report) {
        List<Map<String, Object>> rows = new ArrayList<>();
        // the best vector similarity of every case, answerable or not: what the relevance gate's threshold is set from
        for (RetrievalEvaluation.CaseResult r : report.results()) {
            rows.add(Map.of("case", r.evalCase().id(), "answerable", r.evalCase().answerable(),
                    "bestVectorSimilarity", r.vector().isEmpty() ? 0 : r.vector().getFirst().score()));
        }
        for (RetrievalEvaluation.CaseResult r : report.scored()) {
            rows.add(Map.of("case", r.evalCase().id(), "type", r.evalCase().type(), "vector", scores(r.vectorScore()),
                    "fused", scores(r.fusedScore()), "reranked", scores(r.rerankedScore())));
            for (int i = 0; i < r.reranked().size(); i++) {
                RetrievedChunk chunk = r.reranked().get(i);
                rows.add(Map.of("case", r.evalCase().id(), "position", i + 1, "file", chunk.fileName(),
                        "hit", r.evalCase().expected().stream().anyMatch(p -> RetrievalScore.matches(chunk, p)),
                        "text", chunk.content()));
            }
        }
        return rows;
    }

    // case by case, so two configurations can be compared on the same questions (scripts/eval-experiment.sh)
    private static Map<String, Object> scores(RetrievalScore score) {
        return Map.of("recallAt", score.recallAt(), "reciprocalRank", score.reciprocalRank());
    }
}
