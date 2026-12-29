package com.example.api.eval;

import com.example.api.retrieve.RetrievedChunk;
import com.example.common.eval.EvalSet;
import com.example.common.eval.EvalSets;
import com.example.common.tenant.TenantTransactions;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

// Runs one benchmark variant in both languages instead of serving; started by scripts/benchmark.sh, which explains the
// settings. Each answer is written as soon as it is there, so an interrupted run continues where it stopped: the
// numbers to rag.benchmark.out, the texts to rag.benchmark.texts, which is not in git.
@Component
@ConditionalOnProperty(name = "rag.benchmark.out")
public class BenchmarkRunner implements ApplicationRunner {

    static final int GIVE_UP_AFTER = 5;   // failures in a row: something is down
    private static final List<String> SETTINGS = List.of("rag.models.chat", "rag.models.chat-temperature",
            "rag.models.chat-providers", "rag.models.chat-fallbacks", "rag.models.chat-reasoning", "rag.chat.sources",
            "rag.eval.git-commit", "rag.eval.git-dirty");

    private record Side(EvalSet set, EvalPipeline.EvalTenant tenant, List<RetrievedChunk> corpus, Map<String, EvalSet.Case> cases) {}

    private record Question(Side side, EvalSet.Case evalCase) {}

    private final Benchmark benchmark;
    private final EvalPipeline pipeline;
    private final AnswerJudge judge;
    private final TenantTransactions tenantTransactions;
    private final JdbcClient jdbc;
    private final Environment env;
    private final JsonMapper json;

    public BenchmarkRunner(Benchmark benchmark, EvalPipeline pipeline, AnswerJudge judge, TenantTransactions tenantTransactions,
                           JdbcClient jdbc, Environment env, JsonMapper json) {
        this.benchmark = benchmark;
        this.pipeline = pipeline;
        this.judge = judge;
        this.tenantTransactions = tenantTransactions;
        this.jdbc = jdbc;
        this.env = env;
        this.json = json;
    }

    @Override
    public void run(ApplicationArguments args) throws IOException {
        Path out = Path.of(env.getRequiredProperty("rag.benchmark.out"));
        Path texts = Path.of(env.getRequiredProperty("rag.benchmark.texts"));
        Benchmark.Variant variant = new Benchmark.Variant(env.getRequiredProperty("rag.benchmark.variant"),
                env.getProperty("rag.benchmark.run", Integer.class, 1),
                EvalPipeline.Search.valueOf(env.getProperty("rag.benchmark.search", "HYBRID")),
                env.getProperty("rag.benchmark.reranker", Boolean.class, true),
                env.getProperty("rag.benchmark.corpus", Boolean.class, false),
                env.getProperty("rag.benchmark.answers", Boolean.class, true));
        BigDecimal limit = env.getRequiredProperty("rag.benchmark.limit-usd", BigDecimal.class);

        List<Side> sides = new ArrayList<>();
        for (String file : env.getRequiredProperty("rag.benchmark.sets").split(",")) {
            sides.add(side(Path.of(file.strip()), variant));
        }
        List<Question> questions = questions(sides, wanted(sides), variant);
        Files.createDirectories(out.toAbsolutePath().getParent());
        Files.createDirectories(texts.toAbsolutePath().getParent());
        Set<String> done = done(out);
        Files.writeString(Path.of(out.toString().replace(".jsonl", ".config.json")), json.writeValueAsString(config(variant, sides)) + "\n");

        int failuresInARow = 0;
        int asked = 0;
        for (Question q : questions) {
            if (done.contains(q.side().tenant().profile().id() + " " + q.evalCase().id())) {
                continue;
            }
            BigDecimal spent = jdbc.sql("select coalesce(sum(cost_usd), 0) from model_calls").query(BigDecimal.class).single();
            if (spent.compareTo(limit) >= 0) {
                throw new IllegalStateException("SPENDING LIMIT: $" + spent + " of $" + limit + " used, stopped before " + q.evalCase().id());
            }
            Benchmark.Row row = benchmark.ask(variant, q.side().tenant(), q.side().corpus(), q.evalCase());
            append(texts, row.text());
            append(out, row.numbers());
            asked++;
            failuresInARow = row.failed() ? failuresInARow + 1 : 0;
            if (failuresInARow == GIVE_UP_AFTER) {
                throw new IllegalStateException(GIVE_UP_AFTER + " questions in a row failed; see model_calls");
            }
        }
        System.out.printf("variant %s, run %d: %d asked, %d already there%n", variant.name(), variant.run(), asked, questions.size() - asked);
        System.out.flush();
    }

    private Side side(Path file, Benchmark.Variant variant) throws IOException {
        Path dataRoot = Path.of(env.getProperty("rag.eval.data-root", "../demo/data"));
        EvalSet set = EvalSets.load(file, dataRoot);
        EvalPipeline.EvalTenant tenant = pipeline.tenant(set);
        List<RetrievedChunk> corpus = variant.corpus() ? articles(dataRoot.resolve(set.corpus()).resolve("files")) : List.of();
        checkPassages(set, variant.corpus() ? corpus : chunks(tenant));
        Map<String, EvalSet.Case> cases = new LinkedHashMap<>();
        set.cases().forEach(c -> cases.put(c.id(), c));
        return new Side(set, tenant, corpus, cases);
    }

    // a passage no chunk contains can't be found, and would look like a weaker language (docs/decisions.md, Task 35)
    static void checkPassages(EvalSet set, List<RetrievedChunk> chunks) {
        List<String> missing = set.cases().stream().filter(c -> c.expected().stream()
                .anyMatch(p -> chunks.stream().noneMatch(chunk -> RetrievalScore.matches(chunk, p)))).map(EvalSet.Case::id).toList();
        if (!missing.isEmpty()) {
            throw new IllegalStateException(set.tenant() + ": no chunk has the expected passage of " + missing);
        }
    }

    private List<RetrievedChunk> chunks(EvalPipeline.EvalTenant tenant) {
        return tenantTransactions.run(tenant.id(), () -> jdbc.sql(
                        "select c.id, d.file_name, c.content from chunks c join documents d on d.id = c.document_id")
                .query((rs, n) -> new RetrievedChunk(rs.getLong("id"), null, rs.getString("file_name"), null, rs.getString("content"), 0))
                .list());
    }

    private static List<RetrievedChunk> articles(Path folder) throws IOException {
        List<RetrievedChunk> articles = new ArrayList<>();
        try (Stream<Path> files = Files.list(folder)) {
            for (Path file : files.sorted().toList()) {
                articles.add(new RetrievedChunk(articles.size() + 1, null, file.getFileName().toString(), null,
                        Files.readString(file).strip(), 0));
            }
        }
        return articles;
    }

    // the question ids asked for, in their order, or all
    private List<String> wanted(List<Side> sides) throws IOException {
        List<String> all = List.copyOf(sides.getFirst().cases().keySet());
        for (Side side : sides) {
            if (!all.equals(List.copyOf(side.cases().keySet()))) {
                throw new IllegalStateException("the sets don't have the same questions");
            }
        }
        String file = env.getProperty("rag.benchmark.questions", "");
        if (file.isBlank()) {
            return all;
        }
        List<String> ids = Files.readAllLines(Path.of(file)).stream().map(String::strip).filter(s -> !s.isEmpty()).toList();
        if (!all.containsAll(ids)) {
            throw new IllegalStateException(file + " has a question id the sets don't have");
        }
        return ids;
    }

    // Languages alternate, and take turns at going first, so a slow hour or a warm cache favours neither. A corpus
    // variant asks one language after the other: its prompts are cheap only while the provider still has the last one.
    // Search alone has nothing to score for an unanswerable question.
    private static List<Question> questions(List<Side> sides, List<String> ids, Benchmark.Variant variant) {
        List<Question> questions = new ArrayList<>();
        if (variant.corpus()) {
            sides.forEach(side -> ids.forEach(id -> questions.add(new Question(side, side.cases().get(id)))));
        } else {
            for (int i = 0; i < ids.size(); i++) {
                for (Side side : i % 2 == 0 ? sides : sides.reversed()) {
                    questions.add(new Question(side, side.cases().get(ids.get(i))));
                }
            }
        }
        return questions.stream().filter(q -> variant.answers() || q.evalCase().answerable()).toList();
    }

    private Set<String> done(Path out) throws IOException {
        Set<String> done = new HashSet<>();
        if (Files.exists(out)) {
            for (String line : Files.readAllLines(out)) {
                JsonNode row = json.readTree(line);
                done.add(row.get("language").asString() + " " + row.get("id").asString());
            }
        }
        return done;
    }

    private void append(Path file, Map<String, Object> row) throws IOException {
        Files.writeString(file, json.writeValueAsString(row) + "\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND);
    }

    private Map<String, Object> config(Benchmark.Variant variant, List<Side> sides) {
        Map<String, Object> config = new LinkedHashMap<>();
        config.put("variant", variant);
        SETTINGS.forEach(key -> config.put(key, env.getProperty(key)));
        config.put("candidates", EvalPipeline.CANDIDATES);
        config.put("judge", judge.model());
        config.put("profiles", sides.stream().map(side -> side.tenant().profile()).toList());
        return config;
    }
}
