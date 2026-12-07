package com.example.api.eval;

import com.example.common.eval.EvalSet;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

// Compares a run with the thresholds in its eval file (docs/decisions.md, Task 32). Each result is a line to print.
final class EvalThresholds {

    // more than this share of answers lost to failed calls, and the rest says too little
    static final double MAX_LEFT_OUT = 0.1;

    private EvalThresholds() {
    }

    static List<String> missed(RetrievalEvaluation.Report report) {
        List<String> missed = new ArrayList<>();
        EvalSet.Thresholds t = report.set().thresholds();
        if (t != null) {
            List<RetrievalScore> scores = report.scored().stream().map(RetrievalEvaluation.CaseResult::rerankedScore).toList();
            atLeast("Recall@6", scores.stream().mapToDouble(s -> s.recallAt(6)).average().orElse(0), t.recall(), missed);
            atLeast("MRR", scores.stream().mapToDouble(RetrievalScore::reciprocalRank).average().orElse(0), t.mrr(), missed);
        }
        return named(report.set(), missed);
    }

    static List<String> missed(EvalSet set, AnswerSummary s) {
        if (s.failed() + s.ungraded() > MAX_LEFT_OUT * s.answers()) {
            throw new IllegalStateException("couldn't evaluate " + set.tenant() + ": " + s.failed() + " failed and "
                    + s.ungraded() + " ungraded of " + s.answers() + " answers");
        }
        List<String> missed = new ArrayList<>();
        EvalSet.Thresholds t = set.thresholds();
        if (t != null) {
            atLeast("correct answers", s.correct(), t.correct(), missed);
            atLeast("refused unanswerable questions", s.rightlyRefused(), t.refused(), missed);
            if (s.hallucinated() != null && s.hallucinated() > t.hallucinated() + 1e-9) {
                missed.add(String.format(Locale.ROOT, "answers with unsupported claims %.3f, at most %.3f allowed",
                        s.hallucinated(), t.hallucinated()));
            }
        }
        return named(set, missed);
    }

    private static void atLeast(String what, Double score, double minimum, List<String> missed) {
        if (score != null && score < minimum - 1e-9) {
            missed.add(String.format(Locale.ROOT, "%s %.3f, at least %.3f needed", what, score, minimum));
        }
    }

    private static List<String> named(EvalSet set, List<String> missed) {
        return missed.stream().map(m -> set.tenant() + ": " + m).toList();
    }

    // after every set has run and been printed, so one low score doesn't hide the others
    static void finish(List<String> missed) {
        if (missed.isEmpty()) {
            System.out.println("\nevery threshold met");
            return;
        }
        System.out.println("\nBELOW THRESHOLD\n  " + String.join("\n  ", missed));
        System.out.flush();
        throw new IllegalStateException("quality below threshold: " + String.join("; ", missed));
    }
}
