package com.example.api.eval;

import com.example.api.TestcontainersConfiguration;
import com.example.api.tenant.TenantService;
import com.example.common.eval.EvalSet;
import com.example.common.model.ChatMessage;
import com.example.common.model.ModelCall;
import com.example.common.model.ModelCallLogger;
import com.example.common.model.ModelChatResponse;
import com.example.common.model.ModelEmbedResponse;
import com.example.common.model.ModelGateway;
import com.example.common.model.ModelRerankResponse;
import com.example.common.model.Usage;
import com.example.common.profile.LanguageProfiles;
import com.example.common.tenant.TenantTransactions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// A run over the real retrievers, generator, Postgres and V9, with the model provider replaced: one case per outcome
@SpringBootTest(properties = "rag.eval.pause-ms=0")
@Import(TestcontainersConfiguration.class)
class AnswerEvaluationTest {

    @Autowired
    AnswerEvaluation evaluation;
    @Autowired
    EvalRunRepository runs;
    @Autowired
    ModelCallLogger callLogger;
    @Autowired
    TenantService tenantService;
    @Autowired
    TenantTransactions tenantTransactions;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    LanguageProfiles profiles;

    @MockitoBean
    ModelGateway modelGateway;

    private String tenantName;

    @BeforeEach
    void tenantWithAChunk_andAProvider() {
        tenantName = "t-" + UUID.randomUUID();
        UUID tenant = tenantService.create(tenantName, "en").id();
        tenantTransactions.run(tenant, () -> {
            UUID doc = jdbc.sql("""
                            insert into documents (tenant_id, file_name, content_type, size_bytes, checksum, s3_key, status)
                            values (:tenant, 'scheduler.md', 'text/markdown', 10, decode(md5(random()::text), 'hex'), 'k', 'ready')
                            returning id""").param("tenant", tenant).query(UUID.class).single();
            return jdbc.sql("""
                            insert into chunks (tenant_id, document_id, ordinal, content, token_count, ts_config)
                            values (:tenant, :doc, 0, 'The scheduler interval is one minute by default. Breaks, colour, unreadable.', 1,
                                    cast(:config as regconfig))""")
                    .param("tenant", tenant).param("doc", doc).param("config", profiles.get("en").textSearchConfig()).update();
        });
        float[] vector = new float[profiles.get("en").embeddingDimensions()];
        Arrays.fill(vector, 0.01f);
        // like the real gateway, every call is logged: the evaluation checks that none was skipped
        when(modelGateway.embed(any(), anyList())).thenAnswer(inv -> {
            callLogger.createModelCall(inv.getArgument(0), "openrouter", "m/embed", "ok", new Usage(5, 0, 0, null), 1);
            return new ModelEmbedResponse(List.of(vector), "m/embed", new Usage(5, 0, 0, null));
        });
        when(modelGateway.rerank(any(), anyString(), anyList())).thenAnswer(inv -> {
            List<ModelRerankResponse.Score> scores = new ArrayList<>();
            for (int i = 0; i < inv.<List<String>>getArgument(2).size(); i++) {
                scores.add(new ModelRerankResponse.Score(i, 0.9));
            }
            callLogger.createModelCall(inv.getArgument(0), "openrouter", "m/rerank", "ok", new Usage(100, 0, 0, null), 1);
            return new ModelRerankResponse(scores, "m/rerank", new Usage(100, 0, 0, null));
        });
        // answers by what the question asks, and logs its cost like the real gateway
        when(modelGateway.stream(any(), any(), anyList())).thenAnswer(inv -> {
            ModelCall call = inv.getArgument(0);
            String prompt = question(inv.<List<ChatMessage>>getArgument(2));
            if (prompt.contains("breaks")) {
                throw new IllegalStateException("provider down");
            }
            String text = prompt.contains("colour") ? profiles.get("en").prompts().noAnswer()
                    : "The scheduler interval is one minute [1].";
            inv.<Consumer<String>>getArgument(1).accept(text);
            callLogger.createModelCall(call, "openrouter", call.model(), "ok",
                    new Usage(100, 10, 0, new BigDecimal("0.0004")), 5);
            return new ModelChatResponse(text, call.model(), new Usage(100, 10, 0, new BigDecimal("0.0004")));
        });
        when(modelGateway.chat(any(), anyList())).thenAnswer(inv -> {
            String prompt = question(inv.<List<ChatMessage>>getArgument(1));
            String reply = prompt.contains("unreadable") ? "I would say correct."
                    : "{\"reason\": \"same\", \"correctness\": \"correct\", \"unsupported_claims\": [\"the moon is cheese\"]}";
            return new ModelChatResponse(reply, "m/judge", new Usage(1, 1, 0, null));
        });
    }

    // the chunk has every question's words, so the relevance gate lets each through; the mocks read the question alone
    private static String question(List<ChatMessage> messages) {
        String prompt = messages.getLast().content();
        return prompt.substring(prompt.indexOf("<question>"), prompt.indexOf("</question>"));
    }

    private EvalSet set(String... questions) {
        List<EvalSet.Case> cases = new ArrayList<>();
        for (String q : questions) {
            boolean unanswerable = q.contains("colour");
            cases.add(new EvalSet.Case("case-" + cases.size(), unanswerable ? EvalSet.Type.UNANSWERABLE : EvalSet.Type.LOOKUP, "en", q,
                    unanswerable ? null : "One minute.",
                    unanswerable ? List.of() : List.of(new EvalSet.Passage("scheduler.md", "one minute by default")), null));
        }
        return new EvalSet(tenantName, "en", "sample", cases);
    }

    @Test
    void everyOutcome_isRecorded_withCitationsCostAndGrade() {
        List<AnswerResult> results = evaluation.run(set("What is the scheduler interval?", "What colour is the scheduler interval?",
                "What is the unreadable scheduler interval?", "What breaks the scheduler interval?"), 1);

        assertThat(results).extracting(AnswerResult::outcome).containsExactly(AnswerResult.Outcome.GRADED,
                AnswerResult.Outcome.REFUSED, AnswerResult.Outcome.UNGRADED, AnswerResult.Outcome.FAILED);
        AnswerResult graded = results.getFirst();
        assertThat(graded.right()).isTrue();
        assertThat(graded.hallucinated()).isTrue();
        assertThat(graded.citesAllExpected()).isTrue();
        assertThat(graded.costUsd()).isEqualByComparingTo("0.0004");
        assertThat(results.get(1).right()).isTrue();   // the refusal of an unanswerable case
        // a refusal is recognised by the code, and a failed answer has nothing to grade
        verify(modelGateway, times(2)).chat(any(), anyList());
    }

    @Test
    void aRun_isSaved_withItsConfigurationAndEveryAnswer() {
        List<AnswerResult> results = evaluation.run(set("What is the scheduler interval?", "What colour is the scheduler interval?"), 2);

        UUID run = runs.save(tenantName, "abc123", false, 2, Map.of("judge", "m/judge"),
                Map.of("all", AnswerSummary.of(results)), results);

        Map<String, Object> saved = jdbc.sql("""
                        select git_commit, repeats, config ->> 'judge' as judge, (summary -> 'all' ->> 'answers')::int as answers,
                               (summary -> 'all' ->> 'rightlyRefused')::float8 as refused
                        from eval_runs where id = :id""").param("id", run).query().singleRow();
        assertThat(saved).containsEntry("git_commit", "abc123").containsEntry("repeats", 2).containsEntry("judge", "m/judge")
                .containsEntry("answers", 4).containsEntry("refused", 1.0);
        assertThat(jdbc.sql("select case_id || ' ' || repeat || ' ' || outcome || ' ' || coalesce(correctness, '-') from eval_answers "
                        + "where run_id = :id order by repeat, case_id").param("id", run).query(String.class).list())
                .containsExactly("case-0 1 graded correct", "case-1 1 refused -", "case-0 2 graded correct", "case-1 2 refused -");
        assertThat(jdbc.sql("select unsupported_claims ->> 0 from eval_answers where run_id = :id and case_id = 'case-0' and repeat = 1")
                .param("id", run).query(String.class).single()).isEqualTo("the moon is cheese");
    }

    // chat would answer from the retriever's order; scoring that would blame the pipeline for the reranker's outage
    @Test
    void aQuestionWhoseRerankingFailed_isTriedAgain_thenLeftOut() {
        doThrow(new IllegalStateException("rerank down")).when(modelGateway).rerank(any(), anyString(), anyList());

        List<AnswerResult> results = evaluation.run(set("What is the scheduler interval?"), 1);

        assertThat(results).extracting(AnswerResult::outcome).containsExactly(AnswerResult.Outcome.FAILED);
        verify(modelGateway, times(EvalPipeline.ATTEMPTS)).rerank(any(), anyString(), anyList());
    }

    // a retired model or a missing key fails every answer: scoring that would look like a quality drop
    @Test
    void whenTheFirstAnswersAllFail_theRunStops() {
        String breaks = "What breaks the scheduler interval?";

        assertThatThrownBy(() -> evaluation.run(set(breaks, breaks, breaks, breaks, breaks, "What is the scheduler interval?"), 1))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("all failed");
    }
}
