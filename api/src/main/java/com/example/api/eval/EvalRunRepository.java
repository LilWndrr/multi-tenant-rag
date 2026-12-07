package com.example.api.eval;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

// eval_runs and eval_answers (V9)
@Repository
public class EvalRunRepository {

    private final JdbcClient jdbc;
    private final JsonMapper json;

    public EvalRunRepository(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    @Transactional
    public UUID save(String evalSet, String gitCommit, boolean gitDirty, int repeats, Map<String, Object> config,
                     Map<String, Object> summary, List<AnswerResult> results) {
        UUID run = jdbc.sql("""
                        insert into eval_runs (eval_set, git_commit, git_dirty, repeats, config, summary)
                        values (:set, :commit, :dirty, :repeats, cast(:config as jsonb), cast(:summary as jsonb)) returning id""")
                .param("set", evalSet).param("commit", gitCommit).param("dirty", gitDirty).param("repeats", repeats)
                .param("config", json.writeValueAsString(config)).param("summary", json.writeValueAsString(summary))
                .query(UUID.class).single();
        for (AnswerResult r : results) {
            AnswerJudge.Grade grade = r.grade();
            jdbc.sql("""
                            insert into eval_answers (run_id, case_id, repeat, type, outcome, answer, correctness,
                                unsupported_claims, judge_reason, cites_expected, cites_all_expected, first_token_ms,
                                latency_ms, cost_usd)
                            values (:run, :case, :repeat, :type, :outcome, :answer, :correctness,
                                cast(:claims as jsonb), :reason, :cites, :citesAll, :first, :latency, :cost)""")
                    .param("run", run).param("case", r.evalCase().id()).param("repeat", r.repeat())
                    .param("type", name(r.evalCase().type())).param("outcome", name(r.outcome()))
                    .param("answer", r.answer())
                    .param("correctness", grade == null ? null : name(grade.correctness()))
                    .param("claims", grade == null ? null : json.writeValueAsString(grade.unsupportedClaims()))
                    .param("reason", grade == null ? null : grade.reason())
                    .param("cites", r.citesExpected()).param("citesAll", r.citesAllExpected())
                    .param("first", r.firstTokenMs()).param("latency", r.latencyMs()).param("cost", r.costUsd())
                    .update();
        }
        return run;
    }

    static String name(Enum<?> value) {
        return value.name().toLowerCase(Locale.ROOT).replace('_', '-');
    }
}
