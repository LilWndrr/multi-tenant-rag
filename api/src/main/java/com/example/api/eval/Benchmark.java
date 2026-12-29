package com.example.api.eval;

import com.example.api.answer.Answer;
import com.example.api.answer.Generator;
import com.example.api.retrieve.RetrievedChunk;
import com.example.common.eval.EvalSet;
import com.example.common.profile.LanguageProfile;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

// Asks one benchmark question with one variant of the pipeline (benchmark/DESIGN.md, Task 38). The same steps as
// AnswerEvaluation, but any of them can be swapped or left out, and it keeps every number the results are computed from.
@Component
public class Benchmark {

    private static final Logger log = LoggerFactory.getLogger(Benchmark.class);

    static final int ATTEMPTS = 3;
    private static final Pattern MARKER = Pattern.compile("\\[(\\d+(?:\\s*,\\s*\\d+)*)]");
    private static final Pattern NUMBER = Pattern.compile("\\d+");

    // reranker: false keeps the search's own order
    // corpus:   every article goes in the prompt and nothing is searched
    // answers:  false scores the search only
    public record Variant(String name, int run, EvalPipeline.Search search, boolean reranker, boolean corpus, boolean answers) {}

    // numbers: what may be published; text: the question, answer and sources, which stay on the machine
    public record Row(Map<String, Object> numbers, Map<String, Object> text) {

        boolean failed() {
            return numbers.get("outcome").equals("failed");
        }
    }

    private record Reply(EvalPipeline.Retrieved retrieved, Answer answer, int firstTokenMs, int latencyMs) {}

    private final EvalPipeline pipeline;
    private final Generator generator;
    private final AnswerJudge judge;
    private final JdbcClient jdbc;

    public Benchmark(EvalPipeline pipeline, Generator generator, AnswerJudge judge, JdbcClient jdbc) {
        this.pipeline = pipeline;
        this.generator = generator;
        this.judge = judge;
        this.jdbc = jdbc;
    }

    // corpus: the articles for a corpus variant, otherwise empty
    public Row ask(Variant variant, EvalPipeline.EvalTenant tenant, List<RetrievedChunk> corpus, EvalSet.Case c) {
        EvalPipeline.EvalTenant asked = variant.reranker() ? tenant
                : new EvalPipeline.EvalTenant(tenant.id(), withoutReranker(tenant.profile()));
        long before = jdbc.sql("select coalesce(max(id), 0) from model_calls").query(Long.class).single();
        Map<String, Object> numbers = new LinkedHashMap<>();
        Map<String, Object> text = new LinkedHashMap<>();
        for (Map<String, Object> row : List.of(numbers, text)) {
            row.put("variant", variant.name());
            row.put("run", variant.run());
            row.put("language", tenant.profile().id());
            row.put("id", c.id());
        }
        numbers.put("type", EvalRunRepository.name(c.type()));

        Reply reply = withAttempts(c, "the question", () -> reply(variant, asked, corpus, c));
        if (reply == null) {
            numbers.put("outcome", "failed");
        } else {
            if (!variant.corpus()) {
                numbers.put("foundAt", positions(c, reply.retrieved().fused()));
                numbers.put("rerankedAt", positions(c, reply.retrieved().reranked()));
            }
            if (reply.answer() == null) {
                numbers.put("outcome", "searched");
            } else {
                grade(variant, c, reply, numbers, text);
            }
        }
        numbers.put("calls", calls(before, tenant.id()));
        return new Row(numbers, text);
    }

    private Reply reply(Variant variant, EvalPipeline.EvalTenant tenant, List<RetrievedChunk> corpus, EvalSet.Case c) {
        long start = System.nanoTime();
        EvalPipeline.Retrieved retrieved = variant.corpus() ? new EvalPipeline.Retrieved(corpus, corpus, List.of())
                : pipeline.retrieve(tenant, c.question(), false, variant.search());
        if (!variant.answers()) {
            return new Reply(retrieved, null, 0, 0);
        }
        AtomicLong firstToken = new AtomicLong();
        Answer answer = generator.generate(tenant.id(), tenant.profile(), c.question(), retrieved.reranked(),
                token -> firstToken.compareAndSet(0, System.nanoTime()));
        long end = System.nanoTime();
        return new Reply(retrieved, answer, millis(start, firstToken.get() == 0 ? end : firstToken.get()), millis(start, end));
    }

    private void grade(Variant variant, EvalSet.Case c, Reply reply, Map<String, Object> numbers, Map<String, Object> text) {
        Answer answer = reply.answer();
        List<RetrievedChunk> sources = variant.corpus() ? citedOrExpected(c, reply) : reply.retrieved().reranked();
        String reference = c.answerable() ? c.answer() : AnswerJudge.NOT_IN_DOCUMENTS;
        long cited = c.expected().stream().filter(p -> answer.citations().stream()
                .anyMatch(citation -> RetrievalScore.matches(citation.chunk(), p))).count();
        // a refusal is recognised by the code and needs no judge
        AnswerJudge.Grade grade = !answer.answered() ? null : withAttempts(c, "the judge",
                () -> judge.grade(c.question(), reference, sources, renumbered(answer.text(), reply.retrieved().reranked(), sources)));

        numbers.put("outcome", !answer.answered() ? "refused" : grade == null ? "ungraded" : "graded");
        if (grade != null) {
            numbers.put("correctness", EvalRunRepository.name(grade.correctness()));
            numbers.put("unsupportedClaims", grade.unsupportedClaims().size());
        }
        numbers.put("citedExpected", cited);
        numbers.put("expected", c.expected().size());
        numbers.put("firstTokenMs", reply.firstTokenMs());
        numbers.put("latencyMs", reply.latencyMs());

        text.put("question", c.question());
        text.put("reference", reference);
        text.put("answer", answer.text());
        text.put("grade", grade);
        text.put("sources", sources.stream().map(s -> List.of(s.fileName(), s.headingPath() == null ? "" : s.headingPath(), s.content())).toList());
    }

    // null when every attempt failed
    private static <T> T withAttempts(EvalSet.Case c, String what, Supplier<T> call) {
        for (int attempt = 1; attempt <= ATTEMPTS; attempt++) {
            try {
                return call.get();
            } catch (RuntimeException e) {
                log.warn("{}: {} failed (attempt {}): {}", c.id(), what, attempt, e.getClass().getSimpleName());
            }
        }
        return null;
    }

    // for each expected passage, where it is in the list (from 1), or null
    static List<Integer> positions(EvalSet.Case c, List<RetrievedChunk> ranked) {
        List<Integer> positions = new ArrayList<>();
        for (EvalSet.Passage passage : c.expected()) {
            Integer at = null;
            for (int i = 0; i < ranked.size() && at == null; i++) {
                at = RetrievalScore.matches(ranked.get(i), passage) ? i + 1 : null;
            }
            positions.add(at);
        }
        return positions;
    }

    // the judge can't be sent the whole corpus for every answer: it gets the articles the answer cites and those that
    // have the expected passages, in their usual order
    private static List<RetrievedChunk> citedOrExpected(EvalSet.Case c, Reply reply) {
        Set<Long> cited = reply.answer().citations().stream().map(citation -> citation.chunk().id()).collect(Collectors.toSet());
        return reply.retrieved().reranked().stream().filter(article -> cited.contains(article.id())
                || c.expected().stream().anyMatch(p -> RetrievalScore.matches(article, p))).toList();
    }

    // the answer's [n] point into all sources; the judge sees only some, numbered from 1
    static String renumbered(String answer, List<RetrievedChunk> all, List<RetrievedChunk> shown) {
        if (all.size() == shown.size()) {
            return answer;
        }
        return MARKER.matcher(answer).replaceAll(marker -> Matcher.quoteReplacement(
                NUMBER.matcher(marker.group()).replaceAll(number -> {
                    int n = number.group().length() > 6 ? 0 : Integer.parseInt(number.group());
                    int now = n < 1 || n > all.size() ? -1 : shown.indexOf(all.get(n - 1));
                    return now < 0 ? number.group() : String.valueOf(now + 1);
                })));
    }

    // tokens, dollars and failures of this question's calls by purpose (query-embedding, rerank, answer, judge);
    // questions run one at a time, and the judge's calls have no tenant
    private Map<String, Object> calls(long before, UUID tenant) {
        record Calls(String purpose, long input, long output, long cached, BigDecimal usd, long errors) {}
        Map<String, Object> calls = new LinkedHashMap<>();
        jdbc.sql("""
                        select purpose, sum(input_tokens) as input, sum(output_tokens) as output, sum(cached_tokens) as cached,
                               coalesce(sum(cost_usd), 0) as usd, count(*) filter (where status <> 'ok') as errors
                        from model_calls where id > :before and (tenant_id = :tenant or purpose = 'judge')
                        group by purpose order by min(id)""")
                .param("before", before).param("tenant", tenant).query(Calls.class).list()
                .forEach(p -> calls.put(p.purpose(), Map.of("input", p.input(), "output", p.output(), "cached", p.cached(),
                        "usd", p.usd(), "errors", p.errors())));
        return calls;
    }

    private static LanguageProfile withoutReranker(LanguageProfile p) {
        return new LanguageProfile(p.id(), p.embeddingModel(), p.embeddingDimensions(), null, p.chunk(), p.textSearchConfig(),
                p.locale(), p.retrieval(), p.prompts());
    }

    private static int millis(long from, long to) {
        return (int) ((to - from) / 1_000_000);
    }
}
