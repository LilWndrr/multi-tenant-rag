package com.example.api.eval;

import com.example.common.eval.EvalSet;
import com.example.common.eval.EvalSets;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

// Runs the answer evaluation instead of serving: scripts/eval-answers.sh starts the api with rag.eval.answers set to
// the eval files and no web server. Each file's run is saved in eval_runs, printed, and sampled to a CSV for grading
// by hand. The CSV goes to api/target/eval, which is not in git: RAGTurk's text may not be committed (eval/README.md).
@Component
@ConditionalOnProperty(name = "rag.eval.answers")
public class AnswerEvalRunner implements ApplicationRunner {

    // everything that shapes an answer besides the profile, recorded with each run
    private static final List<String> SETTINGS = List.of("rag.models.chat", "rag.models.chat-temperature",
            "rag.models.chat-providers", "rag.models.chat-reasoning", "rag.models.rerank.timeout-ms", "rag.chat.sources");

    private final AnswerEvaluation evaluation;
    private final EvalPipeline pipeline;
    private final AnswerJudge judge;
    private final EvalRunRepository runs;
    private final Environment env;
    private final List<Path> files;

    public AnswerEvalRunner(AnswerEvaluation evaluation, EvalPipeline pipeline, AnswerJudge judge, EvalRunRepository runs,
                            Environment env, @Value("${rag.eval.answers}") List<String> files) {
        this.evaluation = evaluation;
        this.pipeline = pipeline;
        this.judge = judge;
        this.runs = runs;
        this.env = env;
        this.files = files.stream().map(String::strip).map(Path::of).toList();
    }

    @Override
    public void run(ApplicationArguments args) throws IOException {
        int repeats = env.getProperty("rag.eval.repeats", Integer.class, 1);
        Path dataRoot = Path.of(env.getProperty("rag.eval.data-root", "../demo/data"));
        List<String> missed = new ArrayList<>();
        for (Path file : files) {
            EvalSet set = EvalSets.load(file, dataRoot);
            List<AnswerResult> results = evaluation.run(set, repeats);
            UUID run = runs.save(set.tenant(), env.getProperty("rag.eval.git-commit", "unknown"),
                    env.getProperty("rag.eval.git-dirty", Boolean.class, true), repeats, config(set), summary(results), results);
            System.out.print(AnswerReport.print(set, results, run.toString()));
            Path csv = Path.of("target", "eval", set.tenant() + "-" + run + ".csv");
            Files.createDirectories(csv.getParent());
            Files.writeString(csv, AnswerReport.csv(AnswerReport.sample(results, run.toString())));
            System.out.println("sample to grade by hand: api/" + csv.toString().replace('\\', '/'));
            missed.addAll(EvalThresholds.missed(set, AnswerSummary.of(results)));
        }
        EvalThresholds.finish(missed);
        System.out.flush();
    }

    private Map<String, Object> config(EvalSet set) {
        Map<String, Object> config = new LinkedHashMap<>();
        SETTINGS.forEach(key -> config.put(key, env.getProperty(key)));
        config.put("candidates", EvalPipeline.CANDIDATES);
        config.put("judge", judge.model());
        config.put("profile", pipeline.tenant(set).profile());
        return config;
    }

    private static Map<String, Object> summary(List<AnswerResult> results) {
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("all", AnswerSummary.of(results));
        for (EvalSet.Type type : EvalSet.Type.values()) {
            summary.put(EvalRunRepository.name(type), AnswerSummary.of(results, type));
        }
        return summary;
    }
}
