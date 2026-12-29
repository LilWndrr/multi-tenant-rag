package com.example.common.eval;

import org.junit.jupiter.api.Test;

import java.net.URISyntaxException;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

// Fixtures: a three-file corpus and a questions.json in the dataset's shape under eval/data/sample, made up for the
// test, so it runs without the downloaded demo data
class EvalSetsTest {

    private static Path resource(String name) {
        try {
            return Path.of(EvalSetsTest.class.getResource("/eval/" + name).toURI());
        } catch (URISyntaxException e) {
            throw new IllegalStateException(e);
        }
    }

    private static final Path DATA = resource("data");

    @Test
    void aValidSet_loads_withEveryTypeAndBothKindsOfCase() {
        EvalSet set = EvalSets.load(resource("valid.yaml"), DATA);

        assertThat(set.tenant()).isEqualTo("demo-sample");
        assertThat(set.profile()).isEqualTo("en");
        assertThat(set.cases()).extracting(EvalSet.Case::id)
                .containsExactly("jobs-retry", "job-vs-pod", "kulup-kurulus", "swarm");
        assertThat(set.cases()).extracting(EvalSet.Case::type).containsExactly(
                EvalSet.Type.LOOKUP, EvalSet.Type.COMPARISON, EvalSet.Type.LOOKUP, EvalSet.Type.UNANSWERABLE);
        assertThat(set.cases().get(1).expected()).extracting(EvalSet.Passage::file).containsExactly("jobs.md", "pods.md");
    }

    @Test
    void alternativesAndThresholds_load() {
        EvalSet set = EvalSets.load(resource("valid.yaml"), DATA);

        assertThat(set.cases().get(1).expected().getLast().or())
                .containsExactly(new EvalSet.Passage("jobs.md", "A Job retries a failed Pod"));
        assertThat(set.thresholds()).isEqualTo(new EvalSet.Thresholds(0.9, 0.8, 0.85, 1.0, 0.05));
    }

    @Test
    void brokenAlternativesAndThresholds_areReported() {
        assertThatThrownBy(() -> EvalSets.parse(resource("broken/alternatives.yaml")))
                .hasMessageStartingWith("alternatives.yaml: 3 problem(s)")
                .hasMessageContaining("thresholds needs recall, mrr, correct, refused and hallucinated, each 0 to 1")
                .hasMessageContaining("nested: an alternative can't have alternatives")
                .hasMessageContaining("no-file: an expected passage has no file");
    }

    // the dataset's text is filled in at load time, so it never has to be committed
    @Test
    void aDatasetReference_getsItsQuestionAnswerAndFileFromTheDataset() {
        EvalSet.Case c = EvalSets.load(resource("valid.yaml"), DATA).cases().get(2);

        assertThat(c.question()).isEqualTo("Kulüp ne zaman kuruldu?");
        assertThat(c.answer()).isEqualTo("1930 yılında.");
        assertThat(c.expected()).containsExactly(new EvalSet.Passage("kulup.md", null));
        assertThat(c.answerable()).isTrue();
    }

    // the same id gives the same question in every language's corpus, with the words around its answer as the passage
    @Test
    void aReferenceById_getsItsQuestionAnswerAndPassageFromTheDataset() {
        EvalSet.Case c = EvalSets.load(resource("xquad.yaml"), DATA).cases().getFirst();

        assertThat(c.question()).isEqualTo("Kulüp ne zaman kuruldu?");
        assertThat(c.answer()).isEqualTo("1930 yılında.");
        assertThat(c.expected()).containsExactly(new EvalSet.Passage("kulup.md", "Kulüp 1930 yılında"));
    }

    @Test
    void brokenReferencesById_areReported() {
        assertThatThrownBy(() -> EvalSets.parse(resource("broken/xquad.yaml")))
                .hasMessageStartingWith("xquad.yaml: 4 problem(s)")
                .hasMessageContaining("with-question: a xquad case takes its question, answer and file from the dataset")
                .hasMessageContaining("unanswerable: xquad questions all have answers")
                .hasMessageContaining("both-datasets: a case refers to one dataset, ragturk or xquad, not both")
                .hasMessageContaining("blank: xquad has no question id");
        assertThatThrownBy(() -> EvalSets.load(resource("broken/xquad-not-in-dataset.yaml"), DATA))
                .hasMessageContaining("no-such-question: the dataset has no question q99");
    }

    // a position stands for words that may not be committed; loaded, it is an ordinary quote
    @Test
    void positions_becomeTheWordsFoundThere() {
        List<EvalSet.Case> cases = EvalSets.load(resource("positions.yaml"), DATA).cases();

        assertThat(cases.get(0).expected()).containsExactly(
                new EvalSet.Passage("kulup.md", "Kulüp 1930 yılında kuruldu."),
                new EvalSet.Passage("kulup.md", "Kulübün iç saha maçları", List.of(new EvalSet.Passage("kulup.md", "Kulüp"))));
        assertThat(cases.get(1).expected()).containsExactly(new EvalSet.Passage("jobs.md", "A Job retries a failed Pod",
                List.of(new EvalSet.Passage("pods.md", "smallest deployable unit:"))));
    }

    @Test
    void brokenPositions_areReported() {
        assertThatThrownBy(() -> EvalSets.parse(resource("broken/positions.yaml")))
                .hasMessageStartingWith("positions.yaml: 3 problem(s)")
                .hasMessageContaining("not-a-position: position \"3\" is not line:first-last word")
                .hasMessageContaining("backwards: position \"3:9-2\" is not line:first-last word")
                .hasMessageContaining("quote-and-position: an expected passage has a quote or a position (at), not both");
        assertThatThrownBy(() -> EvalSets.load(resource("broken/positions-not-in-corpus.yaml"), DATA))
                .hasMessageStartingWith("positions-not-in-corpus.yaml: 2 problem(s)")
                .hasMessageContaining("past-the-line: there is no 3:8-99 in kulup.md")
                .hasMessageContaining("past-the-file: there is no 40:1-2 in pods.md");
    }

    @Test
    void anUnanswerableCase_expectsNothing() {
        EvalSet.Case c = EvalSets.load(resource("valid.yaml"), DATA).cases().get(3);

        assertThat(c.answerable()).isFalse();
        assertThat(c.answer()).isNull();
        assertThat(c.expected()).isEmpty();
    }

    // parse needs no corpus: the dataset question stays a reference until load
    @Test
    void parse_checksTheFileAlone() {
        EvalSet set = EvalSets.parse(resource("valid.yaml"));

        assertThat(set.cases().get(2).question()).isNull();
        assertThat(set.cases().get(2).ragturk()).isEqualTo(new EvalSet.DatasetRef("kulup.md", 1, null));
    }

    // one run shows every mistake, not one per fix
    @Test
    void everyStructuralProblem_isReported_atOnce() {
        assertThatThrownBy(() -> EvalSets.parse(resource("broken/many-problems.yaml")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageStartingWith("many-problems.yaml: 9 problem(s)")
                .hasMessageContaining("Bad_Id: id is missing or not lowercase")
                .hasMessageContaining("no-type: type is missing")
                .hasMessageContaining("no-language: language is missing")
                .hasMessageContaining("no-answer: answer is missing")
                .hasMessageContaining("no-expected: expected is missing")
                .hasMessageContaining("unanswerable-with-answer: an unanswerable case has no answer")
                .hasMessageContaining("ragturk-with-question: a ragturk case takes its question")
                .hasMessageContaining("no-expected: id is used twice")
                .hasMessageContaining("an expected quote is blank");
    }

    @Test
    void aMisspelledKey_failsToParse() {
        assertThatThrownBy(() -> EvalSets.parse(resource("broken/typo.yaml")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("typo.yaml: cannot parse")
                .hasMessageContaining("expectd");
    }

    @Test
    void againstTheCorpus_missingFilesWrongQuotesAndUnknownDatasetQuestions_areReported() {
        assertThatThrownBy(() -> EvalSets.load(resource("broken/not-in-corpus.yaml"), DATA))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageStartingWith("not-in-corpus.yaml: 5 problem(s)")
                .hasMessageContaining("wrong-alternative: the quote is not in pods.md")
                .hasMessageContaining("missing-file: expected file services.md is not in the corpus")
                .hasMessageContaining("wrong-quote: the quote is not in jobs.md")
                .hasMessageContaining("outside-the-corpus: expected file ../questions.json is not in the corpus")
                .hasMessageContaining("no-such-dataset-question: the dataset has 2 questions for kulup.md, not 3");
    }

    @Test
    void aCorpusThatIsNotDownloaded_saysHowToGetIt() {
        assertThatThrownBy(() -> EvalSets.load(resource("broken/no-corpus.yaml"), DATA))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("corpus not found")
                .hasMessageContaining("./demo/seed.sh");
    }

    @Test
    void quotes_compareWithLineBreaksAndSpacesNormalised() {
        assertThat(EvalSets.normalise("  The backoffLimit defaults to\n6   retries.\n"))
                .isEqualTo("The backoffLimit defaults to 6 retries.");
        assertThat(List.of("a\tb", "a \n b", "a  b")).allSatisfy(s -> assertThat(EvalSets.normalise(s)).isEqualTo("a b"));
    }
}
