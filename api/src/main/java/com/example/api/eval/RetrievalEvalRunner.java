package com.example.api.eval;

import com.example.common.eval.EvalSet;
import com.example.common.eval.EvalSets;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.util.List;

// Runs the retrieval evaluation instead of serving: scripts/eval-retrieval.sh starts the api with
// rag.eval.retrieval set to the eval files (comma-separated) and no web server. Prints a report per file.
// Questions are scored, never logged: the report holds case ids and numbers only.
@Component
@ConditionalOnProperty(name = "rag.eval.retrieval")
public class RetrievalEvalRunner implements ApplicationRunner {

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
    public void run(ApplicationArguments args) {
        for (Path file : files) {
            EvalSet set = EvalSets.load(file, dataRoot);
            System.out.print(RetrievalReportPrinter.print(evaluation.run(set)));
        }
        System.out.flush();
    }
}
