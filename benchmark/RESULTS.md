# Benchmark results

What we expected and how each result is decided: `DESIGN.md`. This file grows as the runs finish.

| | Expectation | Result |
|---|---|---|
| H1 | Turkish needs at least 1.5 times as many tokens per word | **Confirmed**: 2.41 times for the answer model, 1.92 for the embedding model |
| H2 | Full-text search has a larger search gap than vector search | **Undecided**: larger by 11.7 points (-0.4 to +23.9) |
| H3 | Without the reranker the gap in correct answers is larger | **Confirmed**: larger by 7.2 points (+2.3 to +12.8) |
| H4 | With equal words per chunk the gap is smaller | **Refuted**: with large Turkish chunks it was 4.9 points larger (0.3 to 9.9), barely above repeat noise; with small English chunks undecided |
| H5 | A gap remains without search | **Confirmed**: 25.0 points (+8.3 to +41.7), on only 24 questions |
| H6 | For the same text, a right answer costs at least 1.5 times as much in Turkish | **Confirmed**: 2.23 times (2.12 to 2.37) |

The gap is English minus Turkish, in points, with its 95% interval.

**In short:** with the whole pipeline, no gap in correct answers is shown (95.9% and 94.5%). Take the reranker or one of the two searches away, or put everything in the prompt, and Turkish loses more than English. It mostly loses by refusing to answer, not by answering wrongly.

**No person has checked the grades.** The answers were graded by one AI model and a sample was graded again by another (see "Is the judge right?"). They agree closely, but two models can share a mistake.

## Answers and search (Task 38, 2026-12-29)

The same 127 questions in both languages, 1,838 answers, all from commit `413eb1a`. No answer failed. Rows: `results/full/` and `results/search/`. To compute everything here again, without calls or cost: `python benchmark/report.py full` and `python benchmark/report.py search`.

Correct answers, 115 answerable questions (variant 7: 24):

| # | Variant | English | Turkish | Gap (95% interval) | Wrongly refused en / tr |
|---|---|---|---|---|---|
| 1 | Baseline, 3 runs | 95.9 | 94.5 | +1.4 (-1.4 to +4.6) | 2.3 / 4.6 |
| 2 | Vector search only | 97.4 | 92.2 | +5.2 (+0.0 to +10.4) | 1.7 / 6.1 |
| 3 | Full-text search only | 95.7 | 87.0 | +8.7 (+2.6 to +14.8) | 2.6 / 10.4 |
| 4 | No reranker | 96.5 | 87.8 | +8.7 (+2.6 to +14.8) | 1.7 / 8.7 |
| 6 | Equal words per chunk (English 180, Turkish 900) | 97.4 | 89.6 | +7.8 (+1.7 to +13.9) | 1.7 / 9.6 |
| 7 | Whole corpus in the prompt | 83.3 | 58.3 | +25.0 (+8.3 to +41.7) | 12.5 / 41.7 |

Expected passage ranked first (Recall@1), 115 questions:

| # | Variant | Before the reranker en / tr | Gap (95% interval) | After it en / tr |
|---|---|---|---|---|
| 1 | Baseline | 88.7 / 85.2 | +3.5 (-3.5 to +10.9) | 97.4 / 95.2 |
| 2 | Vector search only | 72.6 / 76.5 | -3.9 (-13.9 to +5.7) | 97.4 / 93.5 |
| 3 | Full-text search only | 89.6 / 81.7 | +7.8 (+1.3 to +14.8) | 97.4 / 95.2 |
| 5 | No stemming, stop words kept | 90.4 / 78.3 | +12.2 (+4.8 to +19.6) | 97.4 / 93.5 |
| 6 | Equal words per chunk | 87.0 / 86.5 | +0.4 (-7.0 to +8.3) | 97.0 / 97.0 |

Cost and time, without the judge:

| # | Variant | Dollars per 1,000 right answers en / tr | Whole answer, median ms en / tr |
|---|---|---|---|
| 1 | Baseline | 0.54 / 0.54 | 1,618 / 1,642 |
| 6 | Equal words per chunk | 0.26 / 1.21 | 1,454 / 1,747 |
| 7 | Whole corpus, at full price | 32.56 / 78.70 | 3,108 / 3,293 |

- **All unanswerable questions were refused,** in both languages and every variant.
- **What a missing part does in each language,** in points of correct answers against variant 1: without vector search -0.3 (-3.2 to +2.0) in English and -7.5 (-13.3 to -2.0) in Turkish; without the reranker +0.6 (-1.7 to +3.2) and -6.7 (-12.2 to -1.7); without full-text search +1.4 (-0.9 to +4.1) and -2.3 (-6.1 to +0.9). An observation: only the change of the gap in H3 was an expectation.
- **Repeat noise:** over the three baseline runs, 6 of 127 English and 5 of 127 Turkish questions changed verdict at least once (4.7% and 3.9%). The Turkish change in H4 is 4.9 points, from a single run, so it is weak evidence against larger chunks, not proof.
- **H6 is about equal text.** With 400 tokens per chunk in both languages a right answer costs the same, because Turkish then gets less text per chunk.
- **Variant 7 was billed far less** than the table says ($0.88 and $1.61 per 1,000 questions), since over 99% of its prompt came from the provider's cache.
- **Spent:** $2.45 of the $4 limit, pilot, search runs and judge included.

### What we noticed (observations, not findings)

- **Turkish loses by refusing.** In variants 1 to 6, 50 of 56 wrong Turkish refusals had every expected passage in the prompt, and all 17 English ones. For those the search had done its job and the answer model still said it found nothing.
- **Without search the difference is the answer model's.** On the same 24 questions the baseline scored 97.2% in both languages, against 83.3% and 58.3% for the whole corpus in the prompt. The Turkish prompt is also 1.86 times as long, so length and language can't be told apart here.
- **Better search scores did not mean better answers.** Variant 6 has the best Turkish Recall@1 but not the best Turkish answers.
- **Translation may explain part of it.** Reading the lost answers, several Turkish questions or passages were awkward or garbled translations. How many of the lost points this explains was not measured.

### One answer graded again

`university-of-chicago-5`, English, second baseline run: the network was down for about a minute and all three attempts to grade it failed. It was graded afterwards with the same judge, prompt and settings, as the design says, and is marked `regraded` in the row. No verdict in the first table depends on it.

## Is the judge right? (Task 39, 2026-12-31)

The design asked for a check by hand. **This is not one:** Claude Opus 5.6, an AI model from another family than the judge (Kimi K3.2 Flash) and the answer model (DeepSeek V4.1 Flash), graded the sample with the judge's own rules. Grades: `results/judge-check-claude.jsonl`. To repeat: `python benchmark/judge_check.py report benchmark/results/judge-check-claude.jsonl`.

| Same verdict as the judge | English | Turkish |
|---|---|---|
| Correctness, 80 random answers per language | 77 of 80 (96.2%) | 80 of 80 (100.0%) |
| Unsupported claims, the same answers | 80 of 80 (100.0%) | 79 of 80 (98.8%) |
| Correctness, all answers the judge marked down | 7 of 8 | 10 of 10 |

- **The languages differ by 3.8 points,** within the 5 the design allows. In all three disagreements about correctness the judge said "correct" and the check "partly correct", all in English. So if the judge favours a language, it is English, and the real gap would be smaller, not larger.
- **The judge is not fully consistent:** the same English answer, word for word, was "correct" in three runs and "partly correct" in one.
- **Limits:** the judge's verdicts were not shown during grading, but the same model had written the judge's instructions and had already read most of the marked-down answers with their verdicts, so agreement on those proves little. It checked claims against the best matching sentences of the cited sources, and against the full sources where in doubt.
- **Refusals are not part of this:** they are recognised by their fixed wording, not by the judge.

## Tokens for the same content (Task 37, 2026-12-29)

The same 35 articles in both languages: 152,497 English words, 119,385 Turkish words. Counts per article: `results/tokens.json`. To repeat: `python benchmark/token_cost.py`.

| Counter | Tokens en | Tokens tr | Per word en | Per word tr | Per word, tr / en | Same content, tr / en | Range over articles |
|---|---|---|---|---|---|---|---|
| `deepseek/deepseek-v4.1-flash` | 195,913 | 368,973 | 1.28 | 3.09 | 2.41 | 1.88 | 1.61 to 2.18 |
| `perplexity/pplx-embed-v1-0.6b` | 204,431 | 306,791 | 1.34 | 2.57 | 1.92 | 1.50 | 1.29 to 1.71 |
| `baai/bge-m3` | 224,858 | 222,089 | 1.47 | 1.86 | 1.26 | 0.99 | 0.94 to 1.03 |
| `chunker (cl100k)` | 199,212 | 353,022 | 1.31 | 2.96 | 2.26 | 1.77 | 1.50 to 2.03 |

- **Per word overstates the cost.** Turkish says the same in 22% fewer words, so the fairer number is "same content": the answer model reads 1.88 times as many tokens for the same articles, and that is what is paid for.
- **It is the tokenizer, not the language alone.** BGE-M3 needs the same number of tokens in both languages (0.99). The answer model splits Turkish words into about 3 pieces.
- **The chunker's counter is close to the answer model's** (1.77 against 1.88), so a chunk of 400 tokens is about as large for the answer model in both languages, but holds far less Turkish text.
- **Limits:** one corpus of encyclopedia text; the Turkish is translated, mostly by machine. The reranker is not in the table: it is billed per search, not per token.
