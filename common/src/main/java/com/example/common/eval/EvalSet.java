package com.example.common.eval;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

// One eval/<tenant>.yaml: the questions a tenant's answers are scored on (eval/README.md, docs/decisions.md, Task 28).
// corpus names the folder under the demo data root (demo/data/<corpus>/files) that the expected passages are checked in.
public record EvalSet(String tenant, String profile, String corpus, List<Case> cases) {

    public enum Type {
        @JsonProperty("lookup") LOOKUP,
        @JsonProperty("comparison") COMPARISON,
        @JsonProperty("multi-step") MULTI_STEP,
        @JsonProperty("unanswerable") UNANSWERABLE
    }

    // A case is written out (question, answer, expected) or refers to a dataset question whose text is filled in
    // at load time (ragturk), so the dataset's text is never committed. An unanswerable case has neither an answer
    // nor expected passages.
    public record Case(String id, Type type, String language, String question, String answer,
                       List<Passage> expected, DatasetRef ragturk) {

        public boolean answerable() {
            return type != Type.UNANSWERABLE;
        }

        Case resolved(String question, String answer, List<Passage> expected) {
            return new Case(id, type, language, question, answer, expected, ragturk);
        }
    }

    // A retrieved chunk is a hit if it comes from file and, when quote is given, contains it (spaces normalised).
    // A file and a quote rather than a chunk id, so a case stays valid when chunking changes.
    public record Passage(String file, String quote) {}

    // the n-th question (from 1) the dataset gives for file, in the order of its questions.json
    public record DatasetRef(String file, Integer n) {}
}
