# Benchmark results

What we expected and how each result is decided: `DESIGN.md`. This file grows as the runs finish.

| | Expectation | Result |
|---|---|---|
| H1 | Turkish needs at least 1.5 times as many tokens per word | **Confirmed**: 2.41 times for the answer model, 1.92 for the embedding model |
| H2 to H6 | | not run yet |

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
