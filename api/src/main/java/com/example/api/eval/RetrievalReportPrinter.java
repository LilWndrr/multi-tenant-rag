package com.example.api.eval;

import com.example.common.eval.EvalSet;

import java.util.List;
import java.util.Locale;
import java.util.Map;

// The report as a table: one row per case type and one for all, for each stage, then the relevance gate's record
// and the cases the reranked list missed, so a reader can see which questions to look at.
final class RetrievalReportPrinter {

    private RetrievalReportPrinter() {
    }

    static String print(RetrievalEvaluation.Report report) {
        StringBuilder out = new StringBuilder();
        List<RetrievalEvaluation.CaseResult> scored = report.scored();
        out.append(String.format(Locale.ROOT, "%n== %s (profile %s): %d cases, %d scored%n",
                report.set().tenant(), report.set().profile(), report.results().size(), scored.size()));
        for (Stage stage : Stage.values()) {
            out.append(switch (stage) {
                case VECTOR -> "\nvector search alone (the embedding model's share)\n";
                case FUSED -> "\nfused (the reranker's input)\n";
                case RERANKED -> "\nreranked (what reaches the prompt)\n";
            });
            out.append(String.format(Locale.ROOT, "  %-12s %5s %6s %6s %6s %6s %6s %7s%n",
                    "type", "cases", "R@1", "R@3", "R@6", "R@20", "MRR", "nDCG@6"));
            for (Map.Entry<EvalSet.Type, List<RetrievalEvaluation.CaseResult>> e : report.scoredByType().entrySet()) {
                out.append(row(e.getKey().name().toLowerCase(Locale.ROOT).replace('_', '-'), e.getValue(), stage));
            }
            out.append(row("all", scored, stage));
        }
        long unanswerable = report.results().size() - scored.size();
        long gatedRight = report.results().stream().filter(r -> !r.evalCase().answerable() && r.gated()).count();
        long gatedWrong = scored.stream().filter(RetrievalEvaluation.CaseResult::gated).count();
        out.append(String.format(Locale.ROOT, "%nrelevance gate: refused %d of %d unanswerable cases (the answer model "
                + "handles the rest); wrongly refused %d of %d answerable ones%n", gatedRight, unanswerable, gatedWrong,
                scored.size()));
        List<RetrievalEvaluation.CaseResult> missed = scored.stream()
                .filter(r -> r.rerankedScore().recallAt(6) < 1).toList();
        if (!missed.isEmpty()) {
            out.append("not every expected passage in the reranked top 6:\n");
            for (RetrievalEvaluation.CaseResult r : missed) {
                out.append(String.format(Locale.ROOT, "  %-40s R@6 %.2f, fused R@20 %.2f%s%n", r.evalCase().id(),
                        r.rerankedScore().recallAt(6), r.fusedScore().recallAt(20), r.gated() ? " (gated)" : ""));
            }
        }
        return out.toString();
    }

    enum Stage { VECTOR, FUSED, RERANKED }

    private static String row(String label, List<RetrievalEvaluation.CaseResult> results, Stage stage) {
        double[] sums = new double[RetrievalScore.KS.length + 2];
        for (RetrievalEvaluation.CaseResult r : results) {
            RetrievalScore s = switch (stage) {
                case VECTOR -> r.vectorScore();
                case FUSED -> r.fusedScore();
                case RERANKED -> r.rerankedScore();
            };
            for (int i = 0; i < RetrievalScore.KS.length; i++) {
                sums[i] += s.recallAt(RetrievalScore.KS[i]);
            }
            sums[RetrievalScore.KS.length] += s.reciprocalRank();
            sums[RetrievalScore.KS.length + 1] += s.ndcg();
        }
        int n = Math.max(1, results.size());
        // the reranked list holds 6, so R@20 there is R@6 again: shown as a dash
        String r20 = stage == Stage.RERANKED ? "     -" : String.format(Locale.ROOT, "%6.2f", sums[3] / n);
        return String.format(Locale.ROOT, "  %-12s %5d %6.2f %6.2f %6.2f %s %6.2f %7.2f%n", label, results.size(),
                sums[0] / n, sums[1] / n, sums[2] / n, r20, sums[4] / n, sums[5] / n);
    }
}
