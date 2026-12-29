package com.example.common.eval;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.Arrays;
import java.util.List;

// One eval/<tenant>.yaml: the questions a tenant's answers are scored on (eval/README.md, docs/decisions.md, Task 28).
// corpus names the folder under the demo data root (demo/data/<corpus>/files) that the expected passages are checked in.
public record EvalSet(String tenant, String profile, String corpus, Thresholds thresholds, List<Case> cases) {

    public EvalSet(String tenant, String profile, String corpus, List<Case> cases) {
        this(tenant, profile, corpus, null, cases);
    }

    // The scores a run must reach, 0 to 1; null (no thresholds in the file) never fails a run.
    //   recall, mrr:      retrieval, of the reranked chunks (Recall@6)
    //   correct, refused: answers, at least this share of answerable ones correct and of unanswerable ones refused
    //   hallucinated:     answers, at most this share with a claim no source supports
    public record Thresholds(Double recall, Double mrr, Double correct, Double refused, Double hallucinated) {}

    public enum Type {
        @JsonProperty("lookup") LOOKUP,
        @JsonProperty("comparison") COMPARISON,
        @JsonProperty("multi-step") MULTI_STEP,
        @JsonProperty("unanswerable") UNANSWERABLE
    }

    // A case is written out (question, answer, expected) or refers to a dataset question whose text is filled in
    // at load time, so the dataset's text is never committed: ragturk by file and number, xquad by question id, which
    // is the same in every language. An unanswerable case has neither an answer nor expected passages.
    public record Case(String id, Type type, String language, String question, String answer,
                       List<Passage> expected, DatasetRef ragturk, String xquad) {

        public Case(String id, Type type, String language, String question, String answer,
                    List<Passage> expected, DatasetRef ragturk) {
            this(id, type, language, question, answer, expected, ragturk, null);
        }

        public boolean answerable() {
            return type != Type.UNANSWERABLE;
        }

        Case resolved(String question, String answer, List<Passage> expected) {
            return new Case(id, type, language, question, answer, expected, ragturk, xquad);
        }
    }

    // A retrieved chunk is a hit if it comes from file and, when quote is given, contains it (spaces normalised).
    // A file and a quote rather than a chunk id, so a case stays valid when chunking changes.
    // at: where the quote is instead of its words, "line:first-last word" (from 1), for text that may not be committed;
    // the loader reads the words there into quote, so a loaded passage has only the quote.
    // or: other passages that state the same fact, any of which is as good (docs often say a thing in two places).
    public record Passage(String file, String quote, String at, List<Passage> or) {

        public Passage {
            or = or == null ? List.of() : List.copyOf(or);
        }

        public Passage(String file, String quote) {
            this(file, quote, null, List.of());
        }

        public Passage(String file, String quote, List<Passage> or) {
            this(file, quote, null, or);
        }
    }

    // the n-th question (from 1) the dataset gives for file, in the order of its questions.json
    // at: the passages of the file that answer it, each "line:first-last word", or several joined by " | " when any of
    // them will do. Without it, any chunk of the file counts.
    public record DatasetRef(String file, Integer n, List<String> at) {

        public DatasetRef {
            at = at == null ? List.of() : List.copyOf(at);
        }

        // one passage per entry; the ones after a "|" become its alternatives
        List<Passage> passages() {
            if (at.isEmpty()) {
                return List.of(new Passage(file, null));
            }
            return at.stream().map(entry -> {
                List<Passage> any = Arrays.stream(entry.split("\\|", -1))
                        .map(position -> new Passage(file, null, position.strip(), List.of())).toList();
                return new Passage(file, null, any.getFirst().at(), any.subList(1, any.size()));
            }).toList();
        }
    }
}
