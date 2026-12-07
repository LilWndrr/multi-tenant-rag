package com.example.api.eval;

import com.example.common.eval.EvalSet;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

class AnswerReportTest {

    private static AnswerResult graded(String id, String answer) {
        EvalSet.Case c = new EvalSet.Case(id, EvalSet.Type.LOOKUP, "en", "q, with \"quotes\"", "ref",
                List.of(new EvalSet.Passage("a.md", null)), null);
        return new AnswerResult(c, 1, AnswerResult.Outcome.GRADED, answer,
                new AnswerJudge.Grade("fine", AnswerJudge.Correctness.CORRECT, List.of()), true, true, 1, 2, BigDecimal.ZERO);
    }

    @Test
    void theSample_isATenth_atLeastFive_andTheSameForTheSameRun() {
        List<AnswerResult> seventy = IntStream.range(0, 70).mapToObj(i -> graded("c" + i, "a")).toList();

        assertThat(AnswerReport.sample(seventy, "run-1")).hasSize(7).isEqualTo(AnswerReport.sample(seventy, "run-1"));
        assertThat(AnswerReport.sample(seventy.subList(0, 20), "run-1")).hasSize(5);
        assertThat(AnswerReport.sample(seventy.subList(0, 3), "run-1")).hasSize(3);
    }

    // model and document text opened in a spreadsheet: quoted, and never a formula
    @Test
    void theCsv_quotesItsCells_andDefusesFormulas() {
        String csv = AnswerReport.csv(List.of(graded("c", "=HYPERLINK(\"http://x\")\nline two")));

        assertThat(csv).startsWith("﻿\"case\"").contains("\"q, with \"\"quotes\"\"\"")
                .contains("\"'=HYPERLINK(\"\"http://x\"\")\nline two\"");
    }
}
