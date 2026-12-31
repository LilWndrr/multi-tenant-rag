# Benchmark design: what does a RAG system lose in Turkish?

Written on 2026-12-29, before any full run (Task 36). Changes after the first full run go in the log at the end, with the reason; nothing above it is quietly edited.

**Question:** the same content and the same questions go through the same pipeline, once in English and once in Turkish. How much accuracy is lost and how much extra is paid in Turkish, in each part of the pipeline?

## What is fixed

- **Data:** `eval/parallel/bench-en.yaml` and `bench-tr.yaml`: 127 questions, the same in both languages, about the same 35 articles (96 lookups, 9 comparisons, 10 multi-step, 12 unanswerable). How they were chosen, and their limits: `docs/decisions.md`, Task 35.
- **Models:** embeddings `perplexity/pplx-embed-v1-0.6b` (1024 dimensions), reranker `cohere/rerank-5-fast`, answers `deepseek/deepseek-v4.1-flash` (temperature 0, reasoning off), answered by the provider DeepInfra only, so prices and times are not a mix of providers.
- **Search:** 20 candidates, 6 sources in the prompt. Each language uses its own profile: prompt, stemming, locale.
- **The relevance gate is off in every variant.** Its limits were measured for one model and chunk size, and would favour the baseline. Unanswerable questions are therefore left to the answer model.

## Variants

One thing changes at a time, compared with variant 1.

| # | Variant | Settings | Answers scored |
|---|---|---|---|
| 1 | Baseline | vector and full-text search, reranker, chunks of 400 tokens, overlap 50 | all questions, 3 runs |
| 2 | Vector search only | 1 without full-text search | all, 1 run |
| 3 | Full-text search only | 1 without vector search | all, 1 run |
| 4 | No reranker | 1 with the merged order as it is | all, 1 run |
| 5 | No stemming | 1 with Postgres's `simple` configuration in both languages | none, search scores only |
| 6 | Equal words per chunk | Turkish at 900 tokens, English at 180 | all, 1 run |
| 7 | Whole corpus | all 35 articles in the prompt, no search | 30 questions, 1 run |

- **Search is scored for variants 1 to 6 on every question.** It costs cents and has no randomness worth repeating.
- **2 and 3 keep the reranker,** so what changes is only where its candidates come from. Their order before the reranker is scored too.
- **5 has no answers** because it changes only one of the two searches, and answers cost money. `simple` also keeps the stop words, so it removes stemming and stop words together.
- **6 exists because 400 tokens are not the same amount of text:** 284 words on average in English, 121 in Turkish. Two pairs hold equal words: English 400 with Turkish 900 (284 and 283 words), and English 180 with Turkish 400 (122 and 121 words). The overlap is an eighth of the size, as in the baseline. The sizes were measured with the real chunker (`benchmark/ChunkWords.java`).
- **7 is a reference, not a competitor.** It has no search, so what is left of the gap belongs to the answer model. It is compared with variant 1 on the same 30 questions. The articles come first, in the same order in both languages, and the question last.

## What is measured

- **Search:** Recall@1 and MRR. Recall@6 is reported, but it was already 1.00 in both languages after the reranker, so it can't show a gap there.
- **Answers:** the share judged correct (main score); partly correct; wrongly refused; answers with a claim no source supports; unanswerable questions rightly refused.
- **Cost:** dollars per right answer, without the judge. The answer model's tokens are counted at one fixed price ($0.14 per million in, $0.42 out, nothing off for cached text); what was billed is reported next to it. Indexing cost separately.
- **Speed:** time to the first token and to the whole answer, median and 95th percentile. English and Turkish questions alternate, so a slow hour hits both (except in variant 7, see Order and money).
- **Tokens per word** for each model (Task 37).

All of them per language and per question type. Comparison and multi-step have 9 and 10 questions, which is too few for conclusions on their own.

## What we expect

The gap is English minus Turkish, in points.

| | Expectation | Confirmed if |
|---|---|---|
| H1 | Turkish needs far more tokens per word | at least 1.5 times as many, for the answer model and for the embedding model |
| H2 | Full-text search has the largest search gap | its Recall@1 gap, before the reranker, is larger than that of vector search |
| H3 | The reranker helps Turkish more | the gap in correct answers is larger in variant 4 than in variant 1 |
| H4 | Part of the gap comes from chunks holding less text | the gap in correct answers is smaller in both equal-word pairs than in variant 1 |
| H5 | A gap remains without search | in variant 7, fewer correct answers in Turkish |
| H6 | Turkish costs more for the same text | the cost per right answer of Turkish at 900 is at least 1.5 times that of English at 400 |

**Already seen, so not blind:** the search scores of variant 1 (Task 35), before and after the reranker. Recall@1 was 0.73 / 0.77 (English / Turkish) for vector search, 0.89 / 0.85 merged and 0.97 / 0.95 reranked. Turkish was ahead in vector search, which is part of why we expect H2. The chunker's token counter (not a model's) already showed the difference in H1. The answer model has also been asked these questions without documents, to remove the ones it knew. No answer of the pipeline has been scored on this data yet.

## How a result is decided

- **Paired by question.** Both languages answer the same question, so the gap is computed per question and then averaged.
- **95% interval** by drawing the questions again with replacement, 10,000 times, seed 36. For variant 1 the three runs of a question are averaged first.
- **For H2 to H6: confirmed** if the interval lies wholly on the expected side of the limit, **refuted** if wholly on the other side, **undecided** otherwise. H1 has no sampling error: it is a count over the whole corpus.
- **Undecided is a result** and is published as one. With 115 answerable questions, gaps of a few points will often be undecided, and H5, on 24, will only show a large one.
- **Repeat noise:** the three runs of variant 1 show how often a verdict changes by itself. A difference smaller than that is not called a difference, whatever its interval says.
- Anything we notice beyond H1 to H6 is reported as an observation, not as a finding.

## The judge

- `moonshotai/kimi-k3.2-flash`, which passed 44 of 44 verdicts on answers with known grades. `z-ai/glm-5.3:free` may replace it only if it passes the same test, agrees with Kimi on at least 95% of the pilot answers, and Kimi would cost more than $1 for the full runs. This is decided after the pilot and before the first full run; **one judge grades everything.**
- In variants 1 to 6 the judge sees the sources the answer model saw. In variant 7 it sees only the articles the answer cites and those with the expected passage: all 35 for every answer would cost more than the rest of the benchmark.
- About 10% of the verdicts in each language are graded by hand without seeing the judge's (Task 39), and the agreement is published per language. If it differs by more than 5 points between the languages, the answer scores are published with that warning first.

## Order and money

Hard limit: **$4** of the $7.49 on the account, pilot included. The key gets this limit at OpenRouter as well.

| Step | Answers | Estimate |
|---|---|---|
| Pilot: 20 questions per language on variants 1 and 3, and 3 on variant 7 | 86 | $0.16 (measured) |
| Variants 1 to 4 and 6: answers, search and reranking, at up to $0.0005 each | 1,778 | $0.90 |
| Grading them, at up to $0.0009 each | about 1,500 | $1.35 |
| Variant 7 with grading | 60 | $0.25 |
| Embeddings and search-only runs | | $0.20 |
| **Total** | | **about $2.90** |

The prices are the pilot's, for prompts that are not cached.

**Variant 7 is the uncertain one.** The 35 articles are 196,000 tokens in English and 369,000 in Turkish for the answer model (Task 37). DeepInfra charged us about $0.15 per million, so 30 questions per language cost about $2.50 at full price. Repeated text is far cheaper when it comes from the provider's cache, so variant 7 asks its questions back to back, one language after the other, and does not alternate. The pilot measures how much is really cached; without it, variant 7 gets as many questions as the limit allows, in the order of the list below, the same ones in both languages.

**Order of the full runs:** search scores of 1 to 6; then answers for 1 (first run), 4, 3, 6, 2, 7, and last the second and third runs of 1. If the money runs out, what is missing is missing from the end of this list, and the results say so.

**The pilot is for finding mistakes and prices.** Its answers are not part of the results and no setting is tuned on them. It may change the design only through the log below.

## Checks before each run

1. Every expected passage is in at least one chunk, in both languages. In Task 35, four Turkish passages were cut in two and looked like a language gap.
2. Both languages have the same number of questions, and no answer comes from the cache.
3. The working tree is committed, so the run's commit is what ran.

## Failures

- A failed call is tried again up to 3 times. After that it counts as failed, is left out of both languages for that question, and is listed.
- If more than 5% of a run fails, the run is repeated, not repaired. Both runs are kept.
- An answer the judge could not grade is graded again by the same judge, not by hand.

## What is stored

- For every answer: run, commit, variant, language, question id, verdict, the ranks of the expected passages, tokens, cost, times, provider. This goes in `benchmark/results/` in git, and every published number must be computable from it.
- The answers and sources themselves stay on the machine: they repeat SQuAD-TR, whose changed text may not be shared (CC BY-NC-ND 4.0). What of them can be published is decided in Task 40.

## Limits of this benchmark

- One model per role, one pipeline, one corpus of encyclopedia text. It says what this system loses, not what every RAG system loses.
- The Turkish is translated, partly by machine, not written in Turkish.
- Questions the answer model could answer without documents were removed, so the scores may be lower than on everyday questions.
- One related paper is still unread (`docs/decisions.md`, Task 35), so we don't claim to be the first.

## How it is run (Task 38)

`scripts/benchmark.sh` runs the variants and `benchmark/report.py` computes every score and verdict from the stored rows. The samples below are in `benchmark/samples/`.

## The fixed samples

Drawn at random per type, before any answer was seen.

Pilot (20):

- lookup: `1973-oil-crisis-1`, `amazon-rainforest-2`, `black-death-5`, `computational-complexity-theory-1`, `fresno-california-1`, `immune-system-1`, `imperialism-3`, `jacksonville-florida-2`, `rhine-4`, `steam-engine-5`
- comparison: `constantinople-epidemics`, `jacksonville-white-share`, `sky-orbits`, `warsaw-protestants`
- multi-step: `clerkenwell-bodies`, `jacksonville-pier`, `rhineland-gap`
- unanswerable: `route-99-speed-limit`, `setanta-subscribers`, `toyota-victoria-jobs`

Variant 7 (30; the pilot uses the first of the lookups, comparisons and unanswerable ones):

- lookup: `black-death-2`, `construction-1`, `construction-3`, `oxygen-2`, `prime-number-2`, `scottish-parliament-1`, `scottish-parliament-3`, `steam-engine-2`, `steam-engine-4`, `steam-engine-5`, `university-of-chicago-1`, `university-of-chicago-5`, `victoria-australia-2`, `yuan-dynasty-4`
- comparison: `dora-fay`, `jacksonville-white-share`, `plague-norway-venice`, `sky-orbits`, `victoria-gauges`
- multi-step: `chicago-second-plan`, `fresno-interstate-9`, `harvard-bridge`, `retired-network`, `san-mateo-founder`
- unanswerable: `harvard-mba-fees`, `regenstein-height`, `rhine-gorge-visitors`, `route-99-speed-limit`, `setanta-subscribers`, `technician-pay`

## Changes before the first full run

- **2026-12-29, before the pilot:** the sizes of variant 6 are measured instead of guessed (900 and 180, were about 940 and 170). Answers come from one provider without a fallback; the design had DeepInfra, then Fireworks.
- **2026-12-29, the pilot:** it ran from an uncommitted working tree, unlike what check 3 asks, because its purpose is to find mistakes in that code. The full runs refuse to start that way.
- **2026-12-29, after the pilot** (86 answers, $0.16, `benchmark/results/pilot/`):
  - Cost is computed from tokens at a fixed price. DeepInfra billed the same model at three prices, and variant 3's prompts were 55 to 62% cached because variant 1 had just asked the same questions. Billed dollars would have made whatever runs later look cheaper.
  - For the same reason times are compared between the languages within a variant, not between variants.
  - Variant 7 is cheap after its first question: over 99% of the prompt came from the cache. All 30 questions fit.
  - The judge stays Kimi. It would cost about $1.40 for the full runs, so a free judge was allowed to be tried, but its daily limit would spread the grading over two days, and the total fits the limit without it.

## Changes after the first full run

- **2026-12-29, before any grading by hand:** the hand check has two parts. The published agreement comes from 80 random verdicts per language, no question twice. 98% of all verdicts are "correct", so these say little about the rest: every different answer the judge marked down is added (4 in English, 8 in Turkish beyond the random ones), mixed in without a mark, and reported on its own. The person also ticks questions or sources that are hard to understand, because reading the lost answers showed awkward translations. That tick changes no score. `benchmark/judge_check.py` draws the sample and computes the agreement.
- **2026-12-31, the check by hand was not done by hand:** there was no time for a person to grade 172 answers, so an AI model, Claude Opus 5.6, graded the same sample by the same rules. This is weaker than what is asked above, and every publication of the answer scores must say that no person checked the grades.
- **2026-12-31, what is published (Task 40):** the rows, as planned, and no answers or sources. The Turkish ones repeat SQuAD-TR. The English ones could be shared under CC BY-SA, but are left out so that both languages can be checked in the same way. `report.py` also prints what each variant changes in each language against variant 1: an observation, for the question what helps Turkish most.
