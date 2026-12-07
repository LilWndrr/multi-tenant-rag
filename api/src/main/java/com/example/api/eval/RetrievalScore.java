package com.example.api.eval;

import com.example.api.retrieve.RetrievedChunk;
import com.example.common.eval.EvalSet;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

// How well one ranked list of chunks covers a case's expected passages (docs/decisions.md, Task 30).
//   a hit:      a chunk from the passage's file that contains its quote (spaces normalised), or any chunk of the file
//               when the passage has no quote; an alternative (or) counts as the passage itself
//   Recall@k:   the share of expected passages with a hit in the first k chunks
//   RR:         1 / the position of the first hit, 0 without one (averaged over cases: MRR)
//   nDCG@k:     a chunk gains 1 when it is the first hit for a passage, 0 otherwise (a second chunk of an already found
//               passage adds nothing), discounted by log2(position + 1); divided by the best possible for that many
//               passages. Order-aware like RR, but counts every passage, which matters for comparisons.
public record RetrievalScore(double[] recallAt, double reciprocalRank, double ndcg) {

    // the cut-offs reported, in order: the first chunk, the first three, what reaches the prompt, all candidates
    public static final int[] KS = {1, 3, 6, 20};
    public static final int NDCG_K = 6;

    private static final Pattern SPACES = Pattern.compile("\\s+");

    public double recallAt(int k) {
        for (int i = 0; i < KS.length; i++) {
            if (KS[i] == k) {
                return recallAt[i];
            }
        }
        throw new IllegalArgumentException("not a reported cut-off: " + k);
    }

    public static RetrievalScore of(List<EvalSet.Passage> expected, List<RetrievedChunk> ranked) {
        if (expected.isEmpty()) {
            throw new IllegalArgumentException("an unanswerable case has nothing to score");
        }
        double[] recall = new double[KS.length];
        Set<Integer> found = new HashSet<>();
        double reciprocalRank = 0;
        double dcg = 0;
        int ki = 0;
        for (int i = 0; i < ranked.size(); i++) {
            boolean newHit = false;
            for (int p = 0; p < expected.size(); p++) {
                if (matches(ranked.get(i), expected.get(p))) {
                    if (reciprocalRank == 0) {
                        reciprocalRank = 1.0 / (i + 1);
                    }
                    newHit |= found.add(p);
                }
            }
            if (newHit && i < NDCG_K) {
                dcg += 1 / log2(i + 2);
            }
            while (ki < KS.length && KS[ki] == i + 1) {
                recall[ki++] = (double) found.size() / expected.size();
            }
        }
        // a list shorter than a cut-off covers at that cut-off what it covers in full
        while (ki < KS.length) {
            recall[ki++] = (double) found.size() / expected.size();
        }
        double ideal = 0;
        for (int i = 0; i < Math.min(expected.size(), NDCG_K); i++) {
            ideal += 1 / log2(i + 2);
        }
        return new RetrievalScore(recall, reciprocalRank, dcg / ideal);
    }

    // the passage itself, or one of its alternatives
    static boolean matches(RetrievedChunk chunk, EvalSet.Passage passage) {
        return matchesOne(chunk, passage) || passage.or().stream().anyMatch(other -> matchesOne(chunk, other));
    }

    private static boolean matchesOne(RetrievedChunk chunk, EvalSet.Passage passage) {
        if (!passage.file().equals(chunk.fileName())) {
            return false;
        }
        return passage.quote() == null || normalise(chunk.content()).contains(normalise(passage.quote()));
    }

    private static String normalise(String text) {
        return SPACES.matcher(text.strip()).replaceAll(" ");
    }

    private static double log2(double x) {
        return Math.log(x) / Math.log(2);
    }
}
