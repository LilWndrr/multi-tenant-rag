# Evaluation sets

One file per demo tenant, `eval/<tenant>.yaml`: the questions its answers are scored on in Phase 4. Retrieval
scoring (Task 30) checks whether the expected passages are retrieved; answer scoring (Task 31) checks the answer,
its citations and its refusals. `EvalSets` in `common` reads and checks the files
(`common/src/main/java/com/example/common/eval/`).

## Format

```yaml
tenant: demo-kubernetes-docs      # the tenant's name
profile: en                       # its language profile
corpus: kubernetes-docs           # its folder under demo/data/: files in demo/data/<corpus>/files/
cases:
  - id: quota-rejection           # lowercase letters, digits and dashes; unique in the file
    type: lookup                  # lookup | comparison | multi-step | unanswerable
    language: en                  # the question's language, a BCP 47 tag
    question: What happens when creating a resource would exceed a namespace's ResourceQuota?
    answer: It is rejected with 403 Forbidden, naming the violated constraint.   # short expected answer
    expected:                     # passages that answer it: at least one for every type but unanswerable
      - file: concepts-policy-resource-quotas.md
        quote: status code `403 Forbidden`   # optional; without it, any chunk of the file counts

  - id: swarm-overlay
    type: unanswerable            # no answer, no expected: the right reply is the profile's no-answer sentence
    language: en
    question: How do I configure Docker Swarm overlay networks?

  - id: cd-ortaklik
    type: lookup
    language: tr
    ragturk: {file: CD.md, n: 1, at: ["3:11-15"]}  # a dataset question: its text, answer and file are filled in at
                                                   # load time; at: line 3, words 11 to 15 of the file answer it
```

- **Types:** `lookup` is one fact from one passage. `comparison` sets two things side by side, usually from two
  passages. `multi-step` needs facts combined, often from several passages. `unanswerable` is not in the documents:
  prefer near misses (on-topic, absent) to off-topic questions, which the relevance gate already catches.
- **Expected passages are a file and a quote, never a chunk id.** Chunk ids change whenever a document is ingested
  again or the chunker changes, which is what Phase 4 experiments with. A retrieved chunk is a hit if it comes from
  the file and, when a quote is given, contains it. Quotes are compared with line breaks and runs of spaces collapsed,
  so a quote can be copied from the Markdown file as it reads. Keep quotes short: the words that answer the question.
- **Alternatives** (`or`): documentation often states a fact in more than one place. List the other places under the
  passage, and any of them counts as finding it:

  ```yaml
  expected:
    - file: concepts-workloads-controllers-ttlafterfinished.md
      quote: TTL (time to live) mechanism to limit the lifetime of Job objects
      or:
        - file: concepts-workloads-controllers-job.md
          quote: Another way to clean up finished Jobs
  ```

  The rule for adding one: it must state the whole fact, not touch on it. To find candidates, run
  `scripts/eval-retrieval.sh` and read the chunks ranked above the expected one in `api/target/eval/*-retrieval.json`,
  for every case and not only the failing ones; otherwise the labels drift toward whatever the system returns.
- **Positions** (`at`): where the quote is, for text that may not be committed: `line:first-last word`, counted from 1 in
  the file under `demo/data/<corpus>/files`, words separated by spaces. The loader reads the words there and uses them as
  the quote. In a `ragturk` reference, `at` is a list with one entry per passage the answer needs, and ` | ` separates
  places that are equally good: `["3:17-26", "7:120-132 | 15:16-24"]`. A written-out passage takes one `at` in place of
  `quote`. A changed corpus file (`RAGTURK_REVISION` or the text clean-up in `demo/prepare.py`) moves the words without
  an error unless the line got too short, so check the positions again after such a change.
- **Thresholds** (`thresholds`, optional): the scores a run must reach, or `scripts/eval-retrieval.sh` (`recall` at 6 and
  `mrr`, after reranking) and `scripts/eval-answers.sh` (`correct`, `refused`, and at most `hallucinated`) fail. Raise
  them when scores improve for good. Lower one only with the reason in the commit: that is accepting worse answers.
- **Harder cases** (`hard-`): worded unlike the document, or needing several facts from a long one, and written from the
  documents before any configuration was scored on them (Task 34). The prefix only lets them be scored on their own.
- **Another configuration** (embedding model, chunk size, no reranker): `scripts/eval-experiment.sh` scores one in a
  throwaway database. Read what outranks the labels in every configuration before comparing them.
- **Dataset references** (`ragturk`): the `n`-th question (from 1) that RAGTurk gives for that file, in the order of
  `demo/data/ragturk-wiki/questions.json`. The case gives only its id, type, language and positions; the loader fills in
  the question, the answer and the file. The case's type is ours to set: RAGTurk's own categories (factual,
  interpretation) don't map onto these four.

- **Dataset references** (`xquad`): an XQuAD question by its id, which is the same in every language. The loader fills in
  the question, the answer, the file and, as the quote, the answer with a few words of its sentence around it.

## The two-language sets

`eval/parallel/bench-en.yaml` and `bench-tr.yaml` ask the same 127 questions about the same 35 articles, one tenant per
language, for the benchmark (Phase 5; `docs/decisions.md`, Task 35). Change both together: `EvalFilesTest` fails if
their cases differ. They are in their own folder so that the scripts and GitHub, which run `eval/*.yaml`, leave them out.

```bash
python demo/prepare.py --parallel
LABEL=bench EVALS="$(echo eval/parallel/*.yaml)" scripts/eval-experiment.sh perplexity/pplx-embed-v1-0.6b 1024 400 50
```

## What may be committed

| Corpus | Cases | Why |
|---|---|---|
| Kubernetes docs | written out, with quotes | CC BY 4.0: anywhere, with credit (© The Kubernetes Authors) |
| RAGTurk | `ragturk` references only; our own unanswerable cases written out | CC BY-NC-SA 4.0 is share-alike: committing its questions and answers would publish them under that licence, so they are read from the download |
| XQuAD, SQuAD, SQuAD-TR | `xquad` references; our own questions with positions (`at`), not quotes | SQuAD-TR is CC BY-NC-ND 4.0: changed copies of its text may not be shared |
| LaRA | **nothing** | no licence stated; it never leaves your machine (`demo/README.md`) |

## Checks

`EvalSets.parse` checks a file on its own: required fields, known types, valid ids and language tags, unanswerable
cases without answers or passages, answerable ones with both, dataset references without their own text. Unknown
keys fail, so a typo can't silently drop a field. `EvalSets.load` also checks against the downloaded corpus (run
`./demo/seed.sh` first): every expected file exists and holds its quote, and every dataset reference exists. Every
problem in a file is reported at once.

`EvalFilesTest` runs both on every `eval/*.yaml` in the build: `parse` always, `load` when `demo/data` is there.
