package com.example.api.eval;

import com.example.api.retrieve.RetrievedChunk;
import com.example.common.eval.EvalSet;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

// Expected values worked out by hand from the definitions in RetrievalScore
class RetrievalScoreTest {

    private static final UUID DOC = UUID.randomUUID();
    private static long ids;

    private static RetrievedChunk chunk(String file, String content) {
        return new RetrievedChunk(++ids, DOC, file, "", content, 0.5f);
    }

    private static RetrievedChunk other() {
        return chunk("other.md", "unrelated text");
    }

    private static final EvalSet.Passage LEASES = new EvalSet.Passage("leases.md", "node heartbeats and leader election");

    @Test
    void theAnsweringChunkFirst_scoresFull() {
        RetrievalScore s = RetrievalScore.of(List.of(LEASES), List.of(chunk("leases.md", "used for node heartbeats and leader election."), other()));

        assertThat(s.recallAt(1)).isEqualTo(1.0);
        assertThat(s.reciprocalRank()).isEqualTo(1.0);
        assertThat(s.ndcg()).isEqualTo(1.0);
    }

    // third place: RR 1/3, nDCG (1/log2 4) / (1/log2 2) = 0.5
    @Test
    void theAnsweringChunkThird_countsFromRecallAt3() {
        RetrievalScore s = RetrievalScore.of(List.of(LEASES),
                List.of(other(), other(), chunk("leases.md", "for node heartbeats and leader election"), other()));

        assertThat(s.recallAt(1)).isZero();
        assertThat(s.recallAt(3)).isEqualTo(1.0);
        assertThat(s.reciprocalRank()).isCloseTo(1.0 / 3, within(1e-9));
        assertThat(s.ndcg()).isCloseTo(0.5, within(1e-9));
    }

    // the right file but another section: with a quote, that's not the passage
    @Test
    void aChunkOfTheRightFileWithoutTheQuote_isNotAHit() {
        RetrievalScore s = RetrievalScore.of(List.of(LEASES), List.of(chunk("leases.md", "## Workloads\nCustom leases for your apps")));

        assertThat(s.recallAt(20)).isZero();
        assertThat(s.reciprocalRank()).isZero();
        assertThat(s.ndcg()).isZero();
    }

    @Test
    void theQuote_matchesAcrossLineBreaksAndSpaces() {
        RetrievalScore s = RetrievalScore.of(List.of(LEASES), List.of(chunk("leases.md", "node   heartbeats\nand leader\n election")));

        assertThat(s.recallAt(1)).isEqualTo(1.0);
    }

    @Test
    void withoutAQuote_anyChunkOfTheFileIsAHit() {
        RetrievalScore s = RetrievalScore.of(List.of(new EvalSet.Passage("CD.md", null)), List.of(other(), chunk("CD.md", "anything")));

        assertThat(s.recallAt(1)).isZero();
        assertThat(s.recallAt(3)).isEqualTo(1.0);
        assertThat(s.reciprocalRank()).isEqualTo(0.5);
    }

    // a comparison: one of two passages in the top 3, the other at 5. nDCG@6 = (1 + 1/log2 6) / (1 + 1/log2 3)
    @Test
    void twoPassages_recallCountsEach_andNdcgRewardsBothNearTheTop() {
        EvalSet.Passage a = new EvalSet.Passage("a.md", null);
        EvalSet.Passage b = new EvalSet.Passage("b.md", null);
        RetrievalScore s = RetrievalScore.of(List.of(a, b),
                List.of(chunk("a.md", "x"), other(), other(), other(), chunk("b.md", "y"), other()));

        assertThat(s.recallAt(3)).isEqualTo(0.5);
        assertThat(s.recallAt(6)).isEqualTo(1.0);
        assertThat(s.reciprocalRank()).isEqualTo(1.0);
        double expected = (1 + 1 / log2(6)) / (1 + 1 / log2(3));
        assertThat(s.ndcg()).isCloseTo(expected, within(1e-9));
    }

    // a second chunk of an already found passage adds nothing: it is not a second passage found
    @Test
    void duplicateChunksOfOnePassage_dontRaiseTheScore() {
        EvalSet.Passage a = new EvalSet.Passage("a.md", null);
        EvalSet.Passage b = new EvalSet.Passage("b.md", null);
        RetrievalScore s = RetrievalScore.of(List.of(a, b), List.of(chunk("a.md", "1"), chunk("a.md", "2"), chunk("a.md", "3")));

        assertThat(s.recallAt(20)).isEqualTo(0.5);
        assertThat(s.ndcg()).isCloseTo(1 / (1 + 1 / log2(3)), within(1e-9));
    }

    // docs often state a fact twice: any of the places is as good, and finding two of them is still one fact found
    @Test
    void anAlternative_countsAsThePassage_once() {
        EvalSet.Passage either = new EvalSet.Passage("leases.md", "node heartbeats",
                List.of(new EvalSet.Passage("nodes.md", "heartbeats use Leases")));
        EvalSet.Passage second = new EvalSet.Passage("b.md", null);

        RetrievalScore s = RetrievalScore.of(List.of(either, second),
                List.of(chunk("nodes.md", "The heartbeats use Leases."), chunk("leases.md", "node heartbeats"), chunk("nodes.md", "other")));

        assertThat(s.reciprocalRank()).isEqualTo(1.0);
        assertThat(s.recallAt(3)).isEqualTo(0.5);
    }

    // the relevance gate gave no sources: nothing found at any cut-off
    @Test
    void anEmptyList_scoresZero() {
        RetrievalScore s = RetrievalScore.of(List.of(LEASES), List.of());

        assertThat(s.recallAt(1)).isZero();
        assertThat(s.recallAt(20)).isZero();
        assertThat(s.reciprocalRank()).isZero();
        assertThat(s.ndcg()).isZero();
    }

    // six chunks hold what they hold: R@20 of a six-chunk list is its R@6
    @Test
    void aShortList_keepsItsRecallAtLargerCutoffs() {
        List<RetrievedChunk> six = new ArrayList<>(List.of(other(), other(), other(), other(), other()));
        six.add(chunk("leases.md", "node heartbeats and leader election"));

        RetrievalScore s = RetrievalScore.of(List.of(LEASES), six);

        assertThat(s.recallAt(3)).isZero();
        assertThat(s.recallAt(6)).isEqualTo(1.0);
        assertThat(s.recallAt(20)).isEqualTo(1.0);
    }

    // a hit after position 6 counts for recall and RR, not for nDCG@6
    @Test
    void aHitBeyondSix_isOutsideNdcgAt6() {
        List<RetrievedChunk> list = new ArrayList<>();
        for (int i = 0; i < 9; i++) {
            list.add(other());
        }
        list.add(chunk("leases.md", "node heartbeats and leader election"));

        RetrievalScore s = RetrievalScore.of(List.of(LEASES), list);

        assertThat(s.recallAt(6)).isZero();
        assertThat(s.recallAt(20)).isEqualTo(1.0);
        assertThat(s.reciprocalRank()).isCloseTo(0.1, within(1e-9));
        assertThat(s.ndcg()).isZero();
    }

    @Test
    void anUnanswerableCase_isNotScored() {
        assertThatThrownBy(() -> RetrievalScore.of(List.of(), List.of(other()))).isInstanceOf(IllegalArgumentException.class);
    }

    private static double log2(double x) {
        return Math.log(x) / Math.log(2);
    }
}
