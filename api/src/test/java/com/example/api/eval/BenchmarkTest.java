package com.example.api.eval;

import com.example.api.TestcontainersConfiguration;
import com.example.api.retrieve.RetrievedChunk;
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
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// Each variant swaps the step it says and nothing else, over the real search and Postgres with the models replaced
@SpringBootTest(properties = "rag.eval.pause-ms=0")
@Import(TestcontainersConfiguration.class)
class BenchmarkTest {

    @Autowired
    Benchmark benchmark;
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

    private EvalPipeline.EvalTenant tenant;
    private List<ChatMessage> judged;
    private String answerText;
    private boolean judgeDown;

    private final EvalSet.Case evalCase = new EvalSet.Case("case-1", EvalSet.Type.LOOKUP, "en", "What is the scheduler interval?",
            "One minute.", List.of(new EvalSet.Passage("scheduler.md", "one minute by default")), null);

    @BeforeEach
    void tenantWithAChunk_andAProvider() {
        UUID id = tenantService.create("t-" + UUID.randomUUID(), "en").id();
        tenant = new EvalPipeline.EvalTenant(id, profiles.get("en"));
        answerText = "One minute [1].";
        judgeDown = false;
        tenantTransactions.run(id, () -> {
            UUID doc = jdbc.sql("""
                            insert into documents (tenant_id, file_name, content_type, size_bytes, checksum, s3_key, status)
                            values (:tenant, 'scheduler.md', 'text/markdown', 10, decode(md5(random()::text), 'hex'), 'k', 'ready')
                            returning id""").param("tenant", id).query(UUID.class).single();
            return jdbc.sql("""
                            insert into chunks (tenant_id, document_id, ordinal, content, token_count, ts_config)
                            values (:tenant, :doc, 0, 'The scheduler interval is one minute by default.', 1, cast(:config as regconfig))""")
                    .param("tenant", id).param("doc", doc).param("config", tenant.profile().textSearchConfig()).update();
        });
        float[] vector = new float[tenant.profile().embeddingDimensions()];
        Arrays.fill(vector, 0.01f);
        when(modelGateway.embed(any(), anyList())).thenAnswer(inv -> {
            callLogger.createModelCall(inv.getArgument(0), "openrouter", "m/embed", "ok", new Usage(5, 0, 0, null), 1);
            return new ModelEmbedResponse(List.of(vector), "m/embed", new Usage(5, 0, 0, null));
        });
        when(modelGateway.rerank(any(), anyString(), anyList())).thenAnswer(inv -> {
            callLogger.createModelCall(inv.getArgument(0), "openrouter", "m/rerank", "ok", new Usage(100, 0, 0, null), 1);
            List<ModelRerankResponse.Score> scores = new ArrayList<>();
            for (int i = 0; i < inv.<List<String>>getArgument(2).size(); i++) {
                scores.add(new ModelRerankResponse.Score(i, 0.9));
            }
            return new ModelRerankResponse(scores, "m/rerank", new Usage(100, 0, 0, null));
        });
        when(modelGateway.stream(any(), any(), anyList())).thenAnswer(inv -> {
            ModelCall call = inv.getArgument(0);
            Usage usage = new Usage(100, 10, 40, new BigDecimal("0.0004"));
            inv.<Consumer<String>>getArgument(1).accept(answerText);
            callLogger.createModelCall(call, "openrouter", call.model(), "ok", usage, 5);
            return new ModelChatResponse(answerText, call.model(), usage);
        });
        when(modelGateway.chat(any(), anyList())).thenAnswer(inv -> {
            if (judgeDown) {
                throw new IllegalStateException("judge down");
            }
            judged = inv.getArgument(1);
            Usage usage = new Usage(200, 20, 0, new BigDecimal("0.001"));
            callLogger.createModelCall(inv.getArgument(0), "openrouter", "m/judge", "ok", usage, 5);
            return new ModelChatResponse("{\"reason\": \"same\", \"correctness\": \"correct\", \"unsupported_claims\": []}", "m/judge", usage);
        });
    }

    private static Benchmark.Variant variant(EvalPipeline.Search search, boolean reranker, boolean answers) {
        return new Benchmark.Variant("v", 1, search, reranker, false, answers);
    }

    @Test
    void theBaseline_recordsRanksGradeAndTheCostOfEachStep() {
        Map<String, Object> row = benchmark.ask(variant(EvalPipeline.Search.HYBRID, true, true), tenant, List.of(), evalCase).numbers();

        assertThat(row).containsEntry("outcome", "graded").containsEntry("correctness", "correct").containsEntry("language", "en")
                .containsEntry("foundAt", List.of(1)).containsEntry("rerankedAt", List.of(1)).containsEntry("citedExpected", 1L);
        assertThat(calls(row)).containsOnlyKeys("query-embedding", "rerank", "answer", "judge");
        assertThat((BigDecimal) calls(row).get("answer").get("usd")).isEqualByComparingTo("0.0004");
        assertThat((BigDecimal) calls(row).get("judge").get("usd")).isEqualByComparingTo("0.001");
        assertThat(calls(row).get("answer")).containsEntry("cached", 40L);
        // the published half must not carry any of the texts (benchmark/DESIGN.md, What is stored)
        assertThat(row.toString()).doesNotContain("scheduler", "minute");
    }

    @Test
    void fullTextOnly_embedsNothing_andWithoutTheReranker_nothingIsReranked() {
        Map<String, Object> row = benchmark.ask(variant(EvalPipeline.Search.TEXT, false, false), tenant, List.of(), evalCase).numbers();

        assertThat(row).containsEntry("outcome", "searched").containsEntry("foundAt", List.of(1));
        verify(modelGateway, never()).embed(any(), anyList());
        verify(modelGateway, never()).rerank(any(), anyString(), anyList());
        verify(modelGateway, never()).stream(any(), any(), anyList());
    }

    // the chunk has no vector, so vector search alone can't find it although full-text search would
    @Test
    void vectorOnly_doesNotUseFullTextSearch() {
        Map<String, Object> row = benchmark.ask(variant(EvalPipeline.Search.VECTOR, true, false), tenant, List.of(), evalCase).numbers();

        assertThat((List<?>) row.get("foundAt")).containsOnlyNulls().hasSize(1);
        verify(modelGateway, times(1)).embed(any(), anyList());
    }

    @Test
    void withTheWholeCorpus_theJudgeGetsOnlyTheCitedAndTheExpectedArticles_renumbered() {
        List<RetrievedChunk> corpus = List.of(article(1, "other.md", "Unrelated."), article(2, "scheduler.md", "It is one minute by default."),
                article(3, "third.md", "Never cited."), article(4, "cited.md", "Also here."));
        answerText = "One minute [4], or [1, 4] and [9].";

        Benchmark.Row row = benchmark.ask(new Benchmark.Variant("7", 1, EvalPipeline.Search.HYBRID, true, true, true), tenant, corpus, evalCase);

        String prompt = judged.getLast().content();
        assertThat(prompt).contains("other.md", "scheduler.md", "cited.md").doesNotContain("third.md")
                .contains("One minute [3], or [1, 3] and [9].");
        assertThat(row.numbers()).doesNotContainKey("foundAt").containsEntry("citedExpected", 0L);
        verify(modelGateway, never()).embed(any(), anyList());
    }

    @Test
    void anAnswerTheJudgeCannotGrade_isKeptAsUngraded_afterThreeTries() {
        judgeDown = true;

        Benchmark.Row row = benchmark.ask(variant(EvalPipeline.Search.HYBRID, true, true), tenant, List.of(), evalCase);

        assertThat(row.numbers()).containsEntry("outcome", "ungraded");
        verify(modelGateway, times(Benchmark.ATTEMPTS)).chat(any(), anyList());
    }

    @Test
    void aPassageNoChunkContains_stopsTheRun() {
        EvalSet set = new EvalSet("t", "en", "sample", List.of(evalCase));

        assertThatThrownBy(() -> BenchmarkRunner.checkPassages(set, List.of(article(1, "scheduler.md", "It is one minute by"),
                article(2, "scheduler.md", "minute by default.")))).hasMessageContaining("case-1");
    }

    private static RetrievedChunk article(long id, String file, String content) {
        return new RetrievedChunk(id, null, file, null, content, 0);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Map<String, Object>> calls(Map<String, Object> row) {
        return (Map<String, Map<String, Object>>) row.get("calls");
    }
}
