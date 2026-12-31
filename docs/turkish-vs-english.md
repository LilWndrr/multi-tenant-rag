# What does a RAG system lose in Turkish?

*31 December 2026. Code, scores and every number here: this repository.*

A RAG system finds passages in your documents and lets a language model answer from them. Most are built and tuned in English. We gave one the same 35 articles and the same 127 questions in English and in Turkish, then took its parts away one at a time.

- **With the whole pipeline we could not show a gap:** 95.9% of answers were correct in English, 94.5% in Turkish. The difference of 1.4 points could be chance (95% interval: -1.4 to +4.6).
- **Turkish needs the whole pipeline; English hardly notices.** Without the reranker, or with full-text search alone, Turkish lost about 7 points and English changed by less than 1.
- **Turkish loses by refusing.** The model says it found no answer, usually with the right passage in front of it.
- **The same text costs more.** The answer model reads 1.88 times as many tokens for the same articles.

**No person checked the grades,** apart from two answers. One AI model graded the answers and another graded a sample again (see "Can the grades be trusted?").

## What we did

Documents are cut into chunks of 400 tokens. Two searches, by meaning (vector) and by words (full-text), find 20 candidates. A reranker picks the best 6, and the answer model writes from those. Each variant changes one thing.

Of the 127 questions, 115 have an answer in the articles and 12 do not. We dropped questions the answer model could already answer without the documents. The variants, the expectations and the rule that decides each were [written down before the first full run](../benchmark/DESIGN.md).

| Part | Model |
|---|---|
| Embeddings | `perplexity/pplx-embed-v1-0.6b` |
| Reranker | `cohere/rerank-5-fast` |
| Answers | `deepseek/deepseek-v4.1-flash` |
| Grading | `moonshotai/kimi-k3.2-flash` |

## The gap, part by part

Correct answers in percent. The gap is English minus Turkish, in points, with its 95% interval.

| Variant | English | Turkish | Gap |
|---|---|---|---|
| Whole pipeline (3 runs) | 95.9 | 94.5 | +1.4 (-1.4 to +4.6) |
| Vector search only | 97.4 | 92.2 | +5.2 (+0.0 to +10.4) |
| Full-text search only | 95.7 | 87.0 | +8.7 (+2.6 to +14.8) |
| No reranker | 96.5 | 87.8 | +8.7 (+2.6 to +14.8) |
| Equal words per chunk (English 180 tokens, Turkish 900) | 97.4 | 89.6 | +7.8 (+1.7 to +13.9) |
| No search: all 35 articles in the prompt (24 questions) | 83.3 | 58.3 | +25.0 (+8.3 to +41.7) |

All 12 unanswerable questions were refused every time, in both languages. The last variant got 6 of them.

**Search on its own.** How often the right passage came first, before the reranker:

| Search | English | Turkish | Gap |
|---|---|---|---|
| Vector | 72.6 | 76.5 | -3.9 (-13.9 to +5.7) |
| Full-text | 89.6 | 81.7 | +7.8 (+1.3 to +14.8) |
| Full-text without stemming, stop words kept | 90.4 | 78.3 | +12.2 (+4.8 to +19.6) |
| Both searches | 88.7 | 85.2 | +3.5 (-3.5 to +10.9) |

After the reranker, the right passage came first in 93.5 to 97.4% of cases in every variant that used it, in both languages.

## What helps Turkish most

Vector search and the reranker. We could not tell which of the two helps more. This is what taking a part away did to correct answers, in points:

| Taken away | English | Turkish |
|---|---|---|
| Vector search | -0.3 (-3.2 to +2.0) | **-7.5 (-13.3 to -2.0)** |
| Reranker | +0.6 (-1.7 to +3.2) | **-6.7 (-12.2 to -1.7)** |
| Full-text search | +1.4 (-0.9 to +4.1) | -2.3 (-6.1 to +0.9) |

- **An English test would have misled us.** It says the reranker can go, which saves about a third of the cost of an answer. In Turkish that would have cost 6.7 points.
- **Larger Turkish chunks did not help.** 400 tokens hold about 284 English words but only 121 Turkish ones, so we also tried 900 tokens for Turkish. Its answers got 4.9 points worse, which is barely more than the noise between runs.
- **The next thing to work on is refusals.** Across the variants with search, Turkish had 56 wrong refusals, and in 50 of them every passage needed was in the prompt. The search had done its job. We have not tried to fix this yet.

## What it costs

Dollars per 1,000 correct answers, without grading:

| Variant | English | Turkish |
|---|---|---|
| Whole pipeline | 0.54 | 0.54 |
| Vector search only | 0.53 | 0.55 |
| Full-text search only | 0.54 | 0.58 |
| No reranker | 0.37 | 0.44 |
| Equal words per chunk | 0.26 | 1.21 |
| No search, at full price | 32.56 | 78.70 |

The whole pipeline costs the same in both languages only because a Turkish chunk of 400 tokens holds less text. For about the same amount of text (Turkish at 900 tokens, English at 400), a correct Turkish answer costs **2.23 times** as much (2.12 to 2.37).

The reason is how models cut words into tokens, and it differs by model:

| Model | Tokens per word, English | Tokens per word, Turkish | Same articles, Turkish / English |
|---|---|---|---|
| DeepSeek V4.1 Flash (answers) | 1.28 | 3.09 | 1.88 |
| Perplexity embeddings | 1.34 | 2.57 | 1.50 |
| BGE-M3 embeddings (not used here) | 1.47 | 1.86 | 0.99 |

Answers are priced at one fixed rate per token, because the provider billed the same model at several prices. With no search, what we were billed was far lower: over 99% of that prompt came from the provider's cache.

## What we expected

| | Expectation | Result |
|---|---|---|
| H1 | Turkish needs at least 1.5 times as many tokens per word | **Confirmed:** 2.41 times for the answer model, 1.92 for the embedding model |
| H2 | Full-text search has a larger search gap than vector search | **Undecided:** larger by 11.7 points (-0.4 to +23.9) |
| H3 | Without the reranker the gap in correct answers is larger | **Confirmed:** by 7.2 points (+2.3 to +12.8) |
| H4 | With equal words per chunk the gap is smaller | **Refuted:** with large Turkish chunks it was 4.9 points larger (+0.3 to +9.9), barely above the noise |
| H5 | A gap remains without search | **Confirmed:** 25.0 points (+8.3 to +41.7), on 24 questions |
| H6 | For the same text, a correct answer costs at least 1.5 times as much in Turkish | **Confirmed:** 2.23 times (2.12 to 2.37) |

Everything else on this page is an observation we made afterwards, not something we set out to test.

## Can the grades be trusted?

The plan was for a person to check about 10% of the grades. That did not happen. Claude Opus 5.6 graded 80 random answers per language by the same rules and gave the same verdict on 77 in English and all 80 in Turkish.

In the three it disagreed on, the judge had been the more generous one, all in English. If the judge favours a language, it is English, and the real gap would be smaller. Two AI models can still share a mistake. Refusals do not depend on the judge: they are recognised by their fixed wording.

## Limits

- **One system, one set of articles.** Another model, or other documents, may behave differently.
- **The Turkish is translated,** mostly by machine. Some questions and passages read awkwardly, and we did not measure how many lost points that explains.
- **Small numbers.** With 115 questions, a gap of a few points is hard to tell from chance. Only the whole pipeline ran three times. Between those runs, 6 English and 5 Turkish questions of 127 changed verdict.
- **With no search, two things are mixed:** the Turkish prompt is also 1.86 times as long. On the same 24 questions the whole pipeline scored 97.2% in both languages.
- **We do not claim to be the first.** The closest study we found, [Qi et al. 2025](https://arxiv.org/html/2504.00597), hands the model the right paragraph and has no search. We know of [one related paper](https://openreview.net/pdf/76419f50d3f790d31e57518a58790e5b90a91d17.pdf) that we have not read.

**Not part of this comparison:** the project also has test questions for Kubernetes documentation in English and for [RAGTurk](https://arxiv.org/abs/2602.03652) in Turkish. Different documents in each language would mix the language with the content, so those scores are kept apart, in the [decision log](decisions.md) (Task 34). The LaRA dataset has not been scored.

## Check it or run it again

- **Check the numbers, free:** `python benchmark/report.py full` and `python benchmark/report.py search` compute the scores, costs and intervals from the [stored rows](../benchmark/results). Token counts are in [`tokens.json`](../benchmark/results/tokens.json). The remaining details are in [the full results](../benchmark/RESULTS.md).
- **Run one variant yourself,** for a few cents: see [the README](../README.md#rerun-the-benchmark).

**What is published:** the code, the questions as references, and one row per answer with its verdict, search ranks, tokens, cost and times. The answers and the articles are not. SQuAD-TR's licence does not allow changed copies to be shared, and the Turkish answers and sources repeat its text. The English ones are left out as well, so both languages can be checked in the same way.

**Data:** [XQuAD](https://github.com/google-deepmind/xquad) and [SQuAD 2.0](https://rajpurkar.github.io/SQuAD-explorer/) (CC BY-SA 4.0), and [SQuAD-TR](https://github.com/boun-tabi/SQuAD-TR) (CC BY-NC-ND 4.0). The rerun downloads them; none of their text is in this repository.
