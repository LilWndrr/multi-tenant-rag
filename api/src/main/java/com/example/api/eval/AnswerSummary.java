package com.example.api.eval;

import com.example.common.eval.EvalSet;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.function.Predicate;

// A run's scores (docs/decisions.md, Task 31), over every answer, so a case asked three times counts three times.
// Failed and ungraded answers are counted but left out of the rates. A rate with nothing to divide by is null.
public record AnswerSummary(
        int answers, int failed, int ungraded,
        Double correct,             // answerable: judged correct
        Double partial,             // answerable: judged partial
        Double wronglyRefused,      // answerable: refused although the documents have the answer
        Double rightlyRefused,      // unanswerable: refused
        Double hallucinated,        // graded answers with at least one claim no source supports
        Double citesExpected,       // answered answerable cases: at least one citation is an expected passage
        Double citesAllExpected,    // ... every expected passage is cited
        BigDecimal costUsd,         // the pipeline's model calls, without the judge's
        BigDecimal costPerRightAnswer,   // costUsd / answers that are right (correct, or a right refusal)
        Integer latencyP50Ms, Integer latencyP95Ms, Integer firstTokenP50Ms) {

    public static AnswerSummary of(List<AnswerResult> results) {
        List<AnswerResult> scored = results.stream().filter(AnswerResult::scored).toList();
        List<AnswerResult> answerable = scored.stream().filter(r -> r.evalCase().answerable()).toList();
        List<AnswerResult> unanswerable = scored.stream().filter(r -> !r.evalCase().answerable()).toList();
        List<AnswerResult> graded = scored.stream().filter(r -> r.outcome() == AnswerResult.Outcome.GRADED).toList();
        List<AnswerResult> answered = answerable.stream().filter(r -> r.outcome() == AnswerResult.Outcome.GRADED).toList();
        BigDecimal cost = results.stream().map(AnswerResult::costUsd).reduce(BigDecimal.ZERO, BigDecimal::add);
        long right = scored.stream().filter(AnswerResult::right).count();
        int[] latency = scored.stream().mapToInt(AnswerResult::latencyMs).sorted().toArray();
        int[] first = scored.stream().mapToInt(AnswerResult::firstTokenMs).sorted().toArray();
        return new AnswerSummary(
                results.size(), count(results, r -> r.outcome() == AnswerResult.Outcome.FAILED),
                count(results, r -> r.outcome() == AnswerResult.Outcome.UNGRADED),
                rate(answerable, AnswerResult::right),
                rate(answerable, r -> r.outcome() == AnswerResult.Outcome.GRADED
                        && r.grade().correctness() == AnswerJudge.Correctness.PARTIAL),
                rate(answerable, r -> r.outcome() == AnswerResult.Outcome.REFUSED),
                rate(unanswerable, AnswerResult::right),
                rate(graded, AnswerResult::hallucinated),
                rate(answered, AnswerResult::citesExpected),
                rate(answered, AnswerResult::citesAllExpected),
                cost, right == 0 ? null : cost.divide(BigDecimal.valueOf(right), 8, RoundingMode.HALF_UP),
                percentile(latency, 50), percentile(latency, 95), percentile(first, 50));
    }

    public static AnswerSummary of(List<AnswerResult> results, EvalSet.Type type) {
        return of(results.stream().filter(r -> r.evalCase().type() == type).toList());
    }

    // nearest rank: the smallest value that at least p percent of the values don't exceed
    static Integer percentile(int[] sorted, int p) {
        return sorted.length == 0 ? null : sorted[(int) Math.ceil(p / 100.0 * sorted.length) - 1];
    }

    private static int count(List<AnswerResult> results, Predicate<AnswerResult> what) {
        return (int) results.stream().filter(what).count();
    }

    private static Double rate(List<AnswerResult> of, Predicate<AnswerResult> what) {
        return of.isEmpty() ? null : (double) count(of, what) / of.size();
    }
}
