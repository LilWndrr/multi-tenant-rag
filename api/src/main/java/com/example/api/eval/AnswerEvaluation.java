package com.example.api.eval;

import com.example.api.answer.Answer;
import com.example.api.answer.Generator;
import com.example.common.eval.EvalSet;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

// Asks every case of an eval set, repeats times, through the same pipeline as /v1/chat (without the answer cache), and
// grades each answer (docs/decisions.md, Task 31). A refusal needs no judge: the code recognises the no-answer sentence.
@Component
public class AnswerEvaluation {

    private static final Logger log = LoggerFactory.getLogger(AnswerEvaluation.class);

    // if the first answers all fail, something is down (a retired model, a missing key): stop, don't score the outage
    static final int GIVE_UP_AFTER = 5;

    private final EvalPipeline pipeline;
    private final Generator generator;
    private final AnswerJudge judge;
    private final JdbcClient jdbc;

    public AnswerEvaluation(EvalPipeline pipeline, Generator generator, AnswerJudge judge, JdbcClient jdbc) {
        this.pipeline = pipeline;
        this.generator = generator;
        this.judge = judge;
        this.jdbc = jdbc;
    }

    public List<AnswerResult> run(EvalSet set, int repeats) {
        EvalPipeline.EvalTenant tenant = pipeline.tenant(set);
        List<AnswerResult> results = new ArrayList<>();
        for (int repeat = 1; repeat <= repeats; repeat++) {
            for (EvalSet.Case c : set.cases()) {
                results.add(answer(tenant, c, repeat));
                if (results.size() == GIVE_UP_AFTER
                        && results.stream().allMatch(r -> r.outcome() == AnswerResult.Outcome.FAILED)) {
                    throw new IllegalStateException("the first " + GIVE_UP_AFTER + " answers all failed; see model_calls");
                }
            }
        }
        return results;
    }

    private AnswerResult answer(EvalPipeline.EvalTenant tenant, EvalSet.Case c, int repeat) {
        pipeline.pace();
        long callsBefore = lastCallId();
        long start = System.nanoTime();
        AtomicLong firstToken = new AtomicLong();
        EvalPipeline.Retrieved retrieved;
        Answer answer;
        try {
            retrieved = pipeline.retrieve(tenant, c.question(), false);
            answer = generator.generate(tenant.id(), tenant.profile(), c.question(), retrieved.reranked(),
                    token -> firstToken.compareAndSet(0, System.nanoTime()));
        } catch (RuntimeException e) {
            log.warn("{} (repeat {}) failed: {}", c.id(), repeat, e.getClass().getSimpleName());
            return new AnswerResult(c, repeat, AnswerResult.Outcome.FAILED, null, null, false, false, 0,
                    millis(start, System.nanoTime()), costSince(callsBefore, tenant.id()));
        }
        int latency = millis(start, System.nanoTime());
        int first = firstToken.get() == 0 ? latency : millis(start, firstToken.get());
        BigDecimal cost = costSince(callsBefore, tenant.id());

        long cited = c.expected().stream().filter(p -> answer.citations().stream()
                .anyMatch(citation -> RetrievalScore.matches(citation.chunk(), p))).count();
        boolean citesAll = !c.expected().isEmpty() && cited == c.expected().size();
        if (!answer.answered()) {
            return new AnswerResult(c, repeat, AnswerResult.Outcome.REFUSED, answer.text(), null, false, false, first,
                    latency, cost);
        }
        AnswerJudge.Grade grade = null;
        try {
            grade = judge.grade(c.question(), c.answerable() ? c.answer() : AnswerJudge.NOT_IN_DOCUMENTS,
                    retrieved.reranked(), answer.text());
        } catch (RuntimeException e) {
            log.warn("the judge failed on {} (repeat {}): {}", c.id(), repeat, e.getClass().getSimpleName());
        }
        return new AnswerResult(c, repeat, grade == null ? AnswerResult.Outcome.UNGRADED : AnswerResult.Outcome.GRADED,
                answer.text(), grade, cited > 0, citesAll, first, latency, cost);
    }

    private static int millis(long from, long to) {
        return (int) ((to - from) / 1_000_000);
    }

    private long lastCallId() {
        return jdbc.sql("select coalesce(max(id), 0) from model_calls").query(Long.class).single();
    }

    // the calls are logged before the gateway returns, and cases run one at a time
    private BigDecimal costSince(long callId, UUID tenantId) {
        return jdbc.sql("select coalesce(sum(cost_usd), 0) from model_calls where id > :id and tenant_id = :tenant")
                .param("id", callId).param("tenant", tenantId).query(BigDecimal.class).single();
    }
}
