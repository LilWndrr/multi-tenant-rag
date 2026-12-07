package com.example.api.eval;

import com.example.common.eval.EvalSet;

import java.math.BigDecimal;

// One answer to one case. grade is null unless the outcome is GRADED.
public record AnswerResult(EvalSet.Case evalCase, int repeat, Outcome outcome, String answer, AnswerJudge.Grade grade,
                           boolean citesExpected, boolean citesAllExpected, int firstTokenMs, int latencyMs,
                           BigDecimal costUsd) {

    public enum Outcome {
        GRADED,     // answered, and graded by the judge
        REFUSED,    // the no-answer sentence: right for an unanswerable case, wrong for the others; no judge needed
        UNGRADED,   // answered, but the judge failed: left out of the scores
        FAILED      // no answer: a model call failed, left out of the scores
    }

    public boolean scored() {
        return outcome == Outcome.GRADED || outcome == Outcome.REFUSED;
    }

    // what a user would call right: a correct answer, or a refusal when the documents don't have it
    public boolean right() {
        return evalCase.answerable()
                ? outcome == Outcome.GRADED && grade.correctness() == AnswerJudge.Correctness.CORRECT
                : outcome == Outcome.REFUSED;
    }

    public boolean hallucinated() {
        return outcome == Outcome.GRADED && !grade.unsupportedClaims().isEmpty();
    }
}
