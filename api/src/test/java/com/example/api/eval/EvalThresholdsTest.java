package com.example.api.eval;

import com.example.common.eval.EvalSet;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class EvalThresholdsTest {

    private static final EvalSet.Case CASE = new EvalSet.Case("a", EvalSet.Type.LOOKUP, "en", "q", "r",
            List.of(new EvalSet.Passage("a.md", null)), null);
    private static final EvalSet SET = new EvalSet("demo", "en", "sample",
            new EvalSet.Thresholds(0.75, 0.75, 0.8, 1.0, 0.1), List.of(CASE));

    // recall and reciprocal rank of two cases, averaged
    private static RetrievalEvaluation.Report report(EvalSet set, double first, double second) {
        return new RetrievalEvaluation.Report(set, List.of(result(first), result(second)));
    }

    private static RetrievalEvaluation.CaseResult result(double score) {
        RetrievalScore s = new RetrievalScore(new double[]{score, score, score, score}, score, score);
        return new RetrievalEvaluation.CaseResult(CASE, List.of(), List.of(), s, s, List.of(), s);
    }

    private static AnswerSummary answers(int failed, double correct, double refused, double hallucinated) {
        return new AnswerSummary(40, failed, 0, correct, 0.0, 0.0, refused, hallucinated, 1.0, 1.0, BigDecimal.ONE, null, 1, 1, 1);
    }

    @Test
    void retrieval_atTheThreshold_passes_andBelowItNamesEachScore() {
        assertThat(EvalThresholds.missed(report(SET, 1.0, 0.5))).isEmpty();
        assertThat(EvalThresholds.missed(report(SET, 1.0, 0.4))).containsExactly(
                "demo: Recall@6 0.700, at least 0.750 needed", "demo: MRR 0.700, at least 0.750 needed");
    }

    @Test
    void answers_needEnoughRight_andFewUnsupportedClaims() {
        assertThat(EvalThresholds.missed(SET, answers(0, 0.8, 1.0, 0.1))).isEmpty();
        assertThat(EvalThresholds.missed(SET, answers(0, 0.7, 0.9, 0.2))).containsExactly(
                "demo: correct answers 0.700, at least 0.800 needed",
                "demo: refused unanswerable questions 0.900, at least 1.000 needed",
                "demo: answers with unsupported claims 0.200, at most 0.100 allowed");
    }

    // an outage is not a low score
    @Test
    void tooManyFailedAnswers_isNotAnEvaluation() {
        assertThat(EvalThresholds.missed(SET, answers(4, 0.9, 1.0, 0.0))).isEmpty();
        assertThatThrownBy(() -> EvalThresholds.missed(SET, answers(5, 0.9, 1.0, 0.0))).hasMessageStartingWith("couldn't evaluate");
    }

    @Test
    void aSetWithoutThresholds_neverFails() {
        assertThat(EvalThresholds.missed(report(new EvalSet("demo", "en", "sample", List.of(CASE)), 0, 0))).isEmpty();
    }

    @Test
    void aMissedThreshold_failsTheRun() {
        assertThatCode(() -> EvalThresholds.finish(List.of())).doesNotThrowAnyException();
        assertThatThrownBy(() -> EvalThresholds.finish(List.of("demo: MRR low"))).hasMessageContaining("quality below threshold");
    }
}
