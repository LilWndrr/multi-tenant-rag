package com.example.common.eval;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.dataformat.yaml.YAMLMapper;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// Reads and checks eval/<tenant>.yaml (eval/README.md). A mistake in the set must fail loudly, not quietly lower a
// score, so every problem found is reported, all at once.
//   parse: the file on its own (fields, types, ids). Needs nothing else; CI can run it on every change.
//   load:  parse, then against the downloaded corpus: every expected file exists and holds its quote or
//          position, whose words are read into the quote, and dataset references are filled in from the dataset's questions.json. Needs ./demo/seed.sh to have run.
public final class EvalSets {

    private static final YAMLMapper YAML = YAMLMapper.builder()
            .propertyNamingStrategy(PropertyNamingStrategies.KEBAB_CASE)
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build();
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Pattern ID = Pattern.compile("[a-z0-9][a-z0-9-]*");
    private static final Pattern SPACES = Pattern.compile("\\s+");
    private static final Pattern POSITION = Pattern.compile("([1-9]\\d{0,5}):([1-9]\\d{0,5})-([1-9]\\d{0,5})");

    private EvalSets() {
    }

    public static EvalSet parse(Path file) {
        EvalSet set;
        try {
            set = YAML.readValue(file.toFile(), EvalSet.class);
        } catch (RuntimeException e) {
            throw new IllegalStateException(file.getFileName() + ": cannot parse: " + e.getMessage(), e);
        }
        List<String> problems = new ArrayList<>();
        checkStructure(set, problems);
        fail(file, problems);
        return set;
    }

    public static EvalSet load(Path file, Path dataRoot) {
        EvalSet set = parse(file);
        Path corpus = dataRoot.resolve(set.corpus());
        Path files = corpus.resolve("files").toAbsolutePath().normalize();
        if (!Files.isDirectory(files)) {
            throw new IllegalStateException(file.getFileName() + ": corpus not found at " + files
                    + "; run ./demo/seed.sh to download it (demo/prepare.py --parallel for the parallel corpora)");
        }
        List<String> problems = new ArrayList<>();
        Map<String, List<Map<String, Object>>> dataset = null;
        Map<String, Map<String, Object>> byId = null;
        List<EvalSet.Case> resolved = new ArrayList<>();
        for (EvalSet.Case c : set.cases()) {
            if (c.ragturk() != null) {
                if (dataset == null) {
                    dataset = datasetQuestions(corpus.resolve("questions.json"));
                }
                c = fromDataset(c, dataset, problems);
                if (c == null) {
                    continue;
                }
            }
            if (c.xquad() != null) {
                if (byId == null) {
                    byId = questionsById(corpus.resolve("questions.json"));
                }
                Map<String, Object> q = byId.get(c.xquad());
                if (q == null) {
                    problems.add(c.id() + ": the dataset has no question " + c.xquad());
                    continue;
                }
                c = c.resolved((String) q.get("question"), (String) q.get("answer"),
                        List.of(new EvalSet.Passage((String) q.get("file"), (String) q.get("quote"))));
            }
            if (c.expected() == null) {
                c = c.resolved(c.question(), c.answer(), List.of());   // unanswerable: nothing expected
            }
            List<EvalSet.Passage> expected = new ArrayList<>();
            for (EvalSet.Passage p : c.expected()) {
                List<EvalSet.Passage> or = new ArrayList<>();
                for (EvalSet.Passage other : p.or()) {
                    or.add(new EvalSet.Passage(other.file(), quoteOf(c.id(), files, other, problems)));
                }
                expected.add(new EvalSet.Passage(p.file(), quoteOf(c.id(), files, p, problems), or));
            }
            resolved.add(c.resolved(c.question(), c.answer(), List.copyOf(expected)));
        }
        fail(file, problems);
        return new EvalSet(set.tenant(), set.profile(), set.corpus(), set.thresholds(), List.copyOf(resolved));
    }

    private static void checkStructure(EvalSet set, List<String> problems) {
        require(set.tenant(), "tenant", problems);
        require(set.profile(), "profile", problems);
        require(set.corpus(), "corpus", problems);
        if (set.thresholds() != null) {
            EvalSet.Thresholds t = set.thresholds();
            for (Double value : Arrays.asList(t.recall(), t.mrr(), t.correct(), t.refused(), t.hallucinated())) {
                if (value == null || value < 0 || value > 1) {
                    problems.add("thresholds needs recall, mrr, correct, refused and hallucinated, each 0 to 1");
                    break;
                }
            }
        }
        if (set.cases() == null || set.cases().isEmpty()) {
            problems.add("cases is missing or empty");
            return;
        }
        Set<String> ids = new HashSet<>();
        for (int i = 0; i < set.cases().size(); i++) {
            EvalSet.Case c = set.cases().get(i);
            String at = c.id() == null || c.id().isBlank() ? "case " + (i + 1) : c.id();
            if (c.id() == null || !ID.matcher(c.id()).matches()) {
                problems.add(at + ": id is missing or not lowercase letters, digits and dashes");
            } else if (!ids.add(c.id())) {
                problems.add(at + ": id is used twice");
            }
            if (c.type() == null) {
                problems.add(at + ": type is missing (lookup, comparison, multi-step or unanswerable)");
            }
            if (c.language() == null || Locale.forLanguageTag(c.language()).getLanguage().isEmpty()) {
                problems.add(at + ": language is missing or not a language tag like en or tr");
            }
            if (c.ragturk() != null && c.xquad() != null) {
                problems.add(at + ": a case refers to one dataset, ragturk or xquad, not both");
            } else if (c.ragturk() != null) {
                checkDatasetRef(at, c, problems);
            } else if (c.xquad() != null) {
                checkTakesItsTextFromTheDataset(at, c, "xquad", problems);
                if (c.xquad().isBlank()) {
                    problems.add(at + ": xquad has no question id");
                }
            } else {
                checkWrittenOut(at, c, problems);
            }
        }
    }

    // the dataset gives the question, the answer and the file, so the case gives none of them
    private static void checkTakesItsTextFromTheDataset(String at, EvalSet.Case c, String dataset, List<String> problems) {
        if (c.question() != null || c.answer() != null || c.expected() != null) {
            problems.add(at + ": a " + dataset + " case takes its question, answer and file from the dataset; remove them");
        }
        if (c.type() == EvalSet.Type.UNANSWERABLE) {
            problems.add(at + ": " + dataset + " questions all have answers; an unanswerable case is written out");
        }
    }

    private static void checkDatasetRef(String at, EvalSet.Case c, List<String> problems) {
        checkTakesItsTextFromTheDataset(at, c, "ragturk", problems);
        if (c.ragturk().file() == null || c.ragturk().file().isBlank()) {
            problems.add(at + ": ragturk.file is missing");
        }
        if (c.ragturk().n() == null || c.ragturk().n() < 1) {
            problems.add(at + ": ragturk.n is missing or below 1");
        }
        for (EvalSet.Passage p : c.ragturk().passages()) {
            checkPosition(at, p, problems);
            p.or().forEach(other -> checkPosition(at, other, problems));
        }
    }

    private static void checkWrittenOut(String at, EvalSet.Case c, List<String> problems) {
        if (c.question() == null || c.question().isBlank()) {
            problems.add(at + ": question is missing");
        }
        if (c.type() == EvalSet.Type.UNANSWERABLE) {
            if (c.answer() != null || (c.expected() != null && !c.expected().isEmpty())) {
                problems.add(at + ": an unanswerable case has no answer and no expected passages");
            }
            return;
        }
        if (c.answer() == null || c.answer().isBlank()) {
            problems.add(at + ": answer is missing (a short expected answer)");
        }
        if (c.expected() == null || c.expected().isEmpty()) {
            problems.add(at + ": expected is missing (at least one file, with an optional quote)");
            return;
        }
        for (EvalSet.Passage p : c.expected()) {
            checkFields(at, p, problems);
            for (EvalSet.Passage other : p.or()) {
                checkFields(at, other, problems);
                if (!other.or().isEmpty()) {
                    problems.add(at + ": an alternative can't have alternatives; list them all under one or");
                }
            }
        }
    }

    private static void checkFields(String at, EvalSet.Passage p, List<String> problems) {
        if (p.file() == null || p.file().isBlank()) {
            problems.add(at + ": an expected passage has no file");
        }
        if (p.quote() != null && p.quote().isBlank()) {
            problems.add(at + ": an expected quote is blank; leave it out to match the whole file");
        }
        if (p.quote() != null && p.at() != null) {
            problems.add(at + ": an expected passage has a quote or a position (at), not both");
        }
        checkPosition(at, p, problems);
    }

    private static void checkPosition(String at, EvalSet.Passage p, List<String> problems) {
        if (p.at() == null) {
            return;
        }
        Matcher m = POSITION.matcher(p.at());
        if (!m.matches() || Integer.parseInt(m.group(2)) > Integer.parseInt(m.group(3))) {
            problems.add(at + ": position \"" + p.at() + "\" is not line:first-last word, like 7:1-12");
        }
    }

    private static EvalSet.Case fromDataset(EvalSet.Case c, Map<String, List<Map<String, Object>>> dataset,
                                            List<String> problems) {
        List<Map<String, Object>> forFile = dataset.getOrDefault(c.ragturk().file(), List.of());
        int n = c.ragturk().n();
        if (n > forFile.size()) {
            problems.add(c.id() + ": the dataset has " + forFile.size() + " questions for " + c.ragturk().file()
                    + ", not " + n);
            return null;
        }
        Map<String, Object> q = forFile.get(n - 1);
        return c.resolved((String) q.get("question"), (String) q.get("answer"), c.ragturk().passages());
    }

    private static Map<String, List<Map<String, Object>>> datasetQuestions(Path questionsJson) {
        Map<String, List<Map<String, Object>>> byFile = new HashMap<>();
        for (Map<String, Object> q : readQuestions(questionsJson)) {
            byFile.computeIfAbsent((String) q.get("file"), f -> new ArrayList<>()).add(q);
        }
        return byFile;
    }

    private static Map<String, Map<String, Object>> questionsById(Path questionsJson) {
        Map<String, Map<String, Object>> byId = new HashMap<>();
        for (Map<String, Object> q : readQuestions(questionsJson)) {
            byId.put((String) q.get("id"), q);
        }
        return byId;
    }

    private static List<Map<String, Object>> readQuestions(Path questionsJson) {
        if (!Files.isRegularFile(questionsJson)) {
            throw new IllegalStateException("dataset questions not found at " + questionsJson
                    + "; run ./demo/seed.sh to download them");
        }
        return JSON.readValue(questionsJson.toFile(), new TypeReference<>() {});
    }

    // Checks a passage against its file and gives its quote: its own, the words at its position, or null for any chunk.
    // A problem never repeats the file's words, only the position: they may be text that can't be published.
    private static String quoteOf(String id, Path files, EvalSet.Passage p, List<String> problems) {
        Path file = files.resolve(p.file()).normalize();
        if (!file.startsWith(files) || !Files.isRegularFile(file)) {
            problems.add(id + ": expected file " + p.file() + " is not in the corpus");
            return null;
        }
        if (p.at() != null) {
            return wordsAt(id, file, p, problems);
        }
        if (p.quote() != null && !normalise(read(file)).contains(normalise(p.quote()))) {
            problems.add(id + ": the quote is not in " + p.file());
        }
        return p.quote();
    }

    private static String wordsAt(String id, Path file, EvalSet.Passage p, List<String> problems) {
        Matcher m = POSITION.matcher(p.at());
        if (!m.matches()) {
            throw new IllegalStateException(id + ": position not checked by parse");
        }
        int line = Integer.parseInt(m.group(1));
        int first = Integer.parseInt(m.group(2));
        int last = Integer.parseInt(m.group(3));
        List<String> lines = read(file).lines().toList();
        String[] words = line > lines.size() ? new String[0] : normalise(lines.get(line - 1)).split(" ");
        if (last > words.length) {
            problems.add(id + ": there is no " + p.at() + " in " + p.file());
            return null;
        }
        return String.join(" ", Arrays.asList(words).subList(first - 1, last));
    }

    // the same text with line breaks and runs of spaces, as Markdown wraps it, compares equal
    static String normalise(String text) {
        return SPACES.matcher(text.strip()).replaceAll(" ");
    }

    private static String read(Path file) {
        try {
            return Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void require(String value, String field, List<String> problems) {
        if (value == null || value.isBlank()) {
            problems.add(field + " is missing");
        }
    }

    private static void fail(Path file, List<String> problems) {
        if (!problems.isEmpty()) {
            throw new IllegalStateException(file.getFileName() + ": " + problems.size() + " problem(s):\n  - "
                    + String.join("\n  - ", problems));
        }
    }
}
