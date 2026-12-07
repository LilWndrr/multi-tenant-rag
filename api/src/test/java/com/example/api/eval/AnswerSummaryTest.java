package com.example.api.eval;

import com.example.common.eval.EvalSet;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

// Rates counted by hand from a small run
class AnswerSummaryTest {

    private static final EvalSet.Case ANSWERABLE = new EvalSet.Case("a", EvalSet.Type.LOOKUP, "en", "q", "ref",
            List.of(new EvalSet.Passage("a.md", null)), null);
    private static final EvalSet.Case COMPARISON = new EvalSet.Case("c", EvalSet.Type.COMPARISON, "en", "q", "ref",
            List.of(new EvalSet.Passage("a.md", null), new EvalSet.Passage("b.md", null)), null);
    private static final EvalSet.Case UNANSWERABLE = new EvalSet.Case("u", EvalSet.Type.UNANSWERABLE, "en", "q", null, List.of(), null);

    private static AnswerResult graded(EvalSet.Case c, AnswerJudge.Correctness correctness, int claims, boolean cites, boolean citesAll, int ms) {
        List<String> unsupported = new ArrayList<>();
        for (int i = 0; i < claims; i++) {
            unsupported.add("claim " + i);
        }
        return new AnswerResult(c, 1, AnswerResult.Outcome.GRADED, "text", new AnswerJudge.Grade("r", correctness, unsupported),
                cites, citesAll, ms / 2, ms, new BigDecimal("0.0005"));
    }

    private static AnswerResult other(EvalSet.Case c, AnswerResult.Outcome outcome, int ms) {
        return new AnswerResult(c, 1, outcome, "text", null, false, false, ms / 2, ms, new BigDecimal("0.0002"));
    }

    private static final List<AnswerResult> RUN = List.of(
            graded(ANSWERABLE, AnswerJudge.Correctness.CORRECT, 0, true, true, 1000),
            graded(ANSWERABLE, AnswerJudge.Correctness.CORRECT, 1, true, true, 2000),      // right, with an invented extra
            graded(COMPARISON, AnswerJudge.Correctness.PARTIAL, 0, true, false, 3000),
            other(ANSWERABLE, AnswerResult.Outcome.REFUSED, 500),                           // wrongly refused
            other(UNANSWERABLE, AnswerResult.Outcome.REFUSED, 600),                         // rightly refused
            graded(UNANSWERABLE, AnswerJudge.Correctness.INCORRECT, 2, false, false, 4000), // answered anyway
            other(ANSWERABLE, AnswerResult.Outcome.FAILED, 9000),
            graded(ANSWERABLE, AnswerJudge.Correctness.INCORRECT, 0, false, false, 5000));

    @Test
    void rates_areCountedOverTheAnswersTheyAreAbout() {
        AnswerSummary s = AnswerSummary.of(RUN);

        assertThat(s.answers()).isEqualTo(8);
        assertThat(s.failed()).isEqualTo(1);
        assertThat(s.correct()).isCloseTo(2 / 5.0, within(1e-9));          // 5 answerable scored, the failed one left out
        assertThat(s.partial()).isCloseTo(1 / 5.0, within(1e-9));
        assertThat(s.wronglyRefused()).isCloseTo(1 / 5.0, within(1e-9));
        assertThat(s.rightlyRefused()).isCloseTo(1 / 2.0, within(1e-9));
        assertThat(s.hallucinated()).isCloseTo(2 / 5.0, within(1e-9));     // of the 5 graded answers
        assertThat(s.citesExpected()).isCloseTo(3 / 4.0, within(1e-9));    // of the 4 answered answerable cases
        assertThat(s.citesAllExpected()).isCloseTo(2 / 4.0, within(1e-9));
    }

    // cost of everything, failures included, over the answers a user would call right: 2 correct and 1 right refusal
    @Test
    void costPerRightAnswer_countsRightRefusals() {
        AnswerSummary s = AnswerSummary.of(RUN);

        assertThat(s.costUsd()).isEqualByComparingTo("0.0031");
        assertThat(s.costPerRightAnswer()).isEqualByComparingTo("0.00103333");
    }

    // seven scored answers: 500 600 1000 2000 3000 4000 5000
    @Test
    void latency_isOverScoredAnswers_byNearestRank() {
        AnswerSummary s = AnswerSummary.of(RUN);

        assertThat(s.latencyP50Ms()).isEqualTo(2000);
        assertThat(s.latencyP95Ms()).isEqualTo(5000);
        assertThat(s.firstTokenP50Ms()).isEqualTo(1000);
    }

    @Test
    void aType_isScoredAlone_andAMissingOneHasNoRates() {
        assertThat(AnswerSummary.of(RUN, EvalSet.Type.COMPARISON).partial()).isEqualTo(1.0);
        AnswerSummary none = AnswerSummary.of(RUN, EvalSet.Type.MULTI_STEP);
        assertThat(none.answers()).isZero();
        assertThat(none.correct()).isNull();
        assertThat(none.latencyP50Ms()).isNull();
        assertThat(none.costPerRightAnswer()).isNull();
    }
}
