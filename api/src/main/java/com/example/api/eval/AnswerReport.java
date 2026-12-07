package com.example.api.eval;

import com.example.common.eval.EvalSet;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Random;

// What a run prints (case ids and numbers), and the sample it exports for a person to grade (with the texts)
final class AnswerReport {

    private AnswerReport() {
    }

    static String print(EvalSet set, List<AnswerResult> results, String run) {
        AnswerSummary all = AnswerSummary.of(results);
        StringBuilder out = new StringBuilder();
        out.append(String.format(Locale.ROOT, "%n== %s (profile %s): %d answers, run %s%n%n", set.tenant(), set.profile(),
                all.answers(), run));
        out.append(String.format(Locale.ROOT, "  %-13s %7s %8s %8s %8s %8s %8s %8s %8s%n", "type", "answers", "correct",
                "partial", "refused", "halluc.", "cites 1+", "cites all", "p50 s"));
        for (EvalSet.Type type : EvalSet.Type.values()) {
            AnswerSummary s = AnswerSummary.of(results, type);
            if (s.answers() > 0) {
                out.append(row(EvalRunRepository.name(type), s, type == EvalSet.Type.UNANSWERABLE));
            }
        }
        out.append(String.format(Locale.ROOT, "%nanswerable: %s correct, %s partial, %s wrongly refused%n", pct(all.correct()),
                pct(all.partial()), pct(all.wronglyRefused())));
        out.append(String.format(Locale.ROOT, "unanswerable: %s refused%n", pct(all.rightlyRefused())));
        out.append(String.format(Locale.ROOT, "hallucination rate: %s of graded answers have a claim no source supports%n",
                pct(all.hallucinated())));
        out.append(String.format(Locale.ROOT, "citations: %s cite an expected passage, %s cite every one%n",
                pct(all.citesExpected()), pct(all.citesAllExpected())));
        out.append(String.format(Locale.ROOT, "latency: p50 %s s, p95 %s s, first token p50 %s s%n", secs(all.latencyP50Ms()),
                secs(all.latencyP95Ms()), secs(all.firstTokenP50Ms())));
        out.append(String.format(Locale.ROOT, "cost: $%s for the run without the judge, $%s per right answer%n",
                money(all.costUsd()), all.costPerRightAnswer() == null ? "-" : money(all.costPerRightAnswer())));
        if (all.failed() + all.ungraded() > 0) {
            out.append(String.format(Locale.ROOT, "left out: %d failed, %d not graded%n", all.failed(), all.ungraded()));
        }
        List<String> look = results.stream().filter(r -> r.scored() && (!r.right() || r.hallucinated()))
                .map(r -> String.format(Locale.ROOT, "  %-40s #%d %s%s", r.evalCase().id(), r.repeat(),
                        r.outcome() == AnswerResult.Outcome.REFUSED ? "refused"
                                : EvalRunRepository.name(r.grade().correctness()),
                        r.hallucinated() ? ", unsupported claims: " + r.grade().unsupportedClaims().size() : ""))
                .toList();
        if (!look.isEmpty()) {
            out.append("to look at (eval_answers has the answers and the judge's reasons):\n").append(String.join("\n", look)).append('\n');
        }
        return out.toString();
    }

    private static String row(String label, AnswerSummary s, boolean unanswerable) {
        return String.format(Locale.ROOT, "  %-13s %7d %8s %8s %8s %8s %8s %8s %8s%n", label, s.answers(),
                unanswerable ? "-" : pct(s.correct()), unanswerable ? "-" : pct(s.partial()),
                pct(unanswerable ? s.rightlyRefused() : s.wronglyRefused()), pct(s.hallucinated()),
                unanswerable ? "-" : pct(s.citesExpected()), unanswerable ? "-" : pct(s.citesAllExpected()),
                secs(s.latencyP50Ms()));
    }

    // 10% of the graded answers, at least 5, for a person to grade: how far the judge can be trusted on this set.
    // Seeded by the run, so the same run always gives the same sample.
    static List<AnswerResult> sample(List<AnswerResult> results, String run) {
        List<AnswerResult> graded = new ArrayList<>(results.stream()
                .filter(r -> r.outcome() == AnswerResult.Outcome.GRADED).toList());
        Collections.shuffle(graded, new Random(run.hashCode()));
        return graded.subList(0, Math.min(graded.size(), Math.max(5, (int) Math.ceil(graded.size() * 0.1))));
    }

    static String csv(List<AnswerResult> sample) {
        StringBuilder out = new StringBuilder("﻿");   // Excel reads UTF-8 with it
        out.append(line(List.of("case", "repeat", "type", "question", "reference answer", "answer", "judge: correctness",
                "judge: unsupported claims", "judge: reason", "your correctness", "your unsupported claims", "notes")));
        for (AnswerResult r : sample) {
            out.append(line(Arrays.asList(r.evalCase().id(), String.valueOf(r.repeat()), EvalRunRepository.name(r.evalCase().type()),
                    r.evalCase().question(), r.evalCase().answer(), r.answer(), EvalRunRepository.name(r.grade().correctness()),
                    String.join("; ", r.grade().unsupportedClaims()), r.grade().reason(), "", "", "")));
        }
        return out.toString();
    }

    // quoted, and text starting like a formula is made plain, so a spreadsheet shows it instead of running it
    private static String line(List<String> cells) {
        return String.join(",", cells.stream().map(c -> {
            String text = c == null ? "" : c;
            if (!text.isEmpty() && "=+-@".indexOf(text.charAt(0)) >= 0) {
                text = "'" + text;
            }
            return "\"" + text.replace("\"", "\"\"") + "\"";
        }).toList()) + "\r\n";
    }

    private static String pct(Double rate) {
        return rate == null ? "-" : String.format(Locale.ROOT, "%.0f%%", rate * 100);
    }

    private static String secs(Integer ms) {
        return ms == null ? "-" : String.format(Locale.ROOT, "%.1f", ms / 1000.0);
    }

    private static String money(BigDecimal usd) {
        return usd.setScale(5, java.math.RoundingMode.HALF_UP).toPlainString();
    }
}
