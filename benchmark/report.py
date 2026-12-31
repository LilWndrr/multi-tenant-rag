"""Computes the benchmark's scores from the stored runs (benchmark/DESIGN.md, Task 38). No calls, no cost.

    python benchmark/report.py full      # or pilot, search
    python benchmark/report.py search benchmark/reruns/mine      # runs of your own (scripts/benchmark.sh, OUT)

The rules of "How a result is decided" are written out here before the full runs. Standard library only.
"""

import json
import random
import statistics
import sys
from collections import defaultdict
from pathlib import Path

RESULTS = Path(__file__).resolve().parent / "results"
LANGUAGES = ("en", "tr")
TYPES = ("lookup", "comparison", "multi-step", "unanswerable")
DRAWS, SEED = 10_000, 36
# Dollars per token of the answer model, in and out: DeepInfra's middle price. It bills the same model at three prices
# (0.112, 0.14 and 0.21 per million in) and takes most off for a prompt it has just seen, so what a run was billed
# depends on luck and on which variant ran before it. The answer step is therefore priced from its tokens.
PRICE_IN, PRICE_OUT = 0.14e-6, 0.42e-6


# scores of one row: a number, or None when the row doesn't count for that score

def recall_at_1(stage):
    return lambda r: None if stage not in r or not r[stage] else sum(p == 1 for p in r[stage]) / len(r[stage])


def reciprocal_rank(stage):
    def score(r):
        if not r.get(stage):
            return None
        found = [p for p in r[stage] if p]
        return 1 / min(found) if found else 0
    return score


def scored(r):
    return r["outcome"] in ("graded", "refused")


def answerable(r):
    return r["type"] != "unanswerable"


def judged(what):
    return lambda r: None if not scored(r) or not answerable(r) else float(r.get("correctness") == what)


correct = judged("correct")
partial = judged("partial")


def wrongly_refused(r):
    return None if not scored(r) or not answerable(r) else float(r["outcome"] == "refused")


def rightly_refused(r):
    return None if not scored(r) or answerable(r) else float(r["outcome"] == "refused")


def unsupported(r):
    return None if r["outcome"] != "graded" else float(r["unsupportedClaims"] > 0)


def right(r):
    return None if not scored(r) else correct(r) if answerable(r) else rightly_refused(r)


def billed(r):
    return sum(c["usd"] for purpose, c in r["calls"].items() if purpose != "judge")


def cost(r):
    return sum(c["input"] * PRICE_IN + c["output"] * PRICE_OUT if purpose == "answer" else c["usd"]
               for purpose, c in r["calls"].items() if purpose != "judge")


def load(mode):
    """rows[variant][language][question id] = the rows of its runs"""
    rows = defaultdict(lambda: {lang: defaultdict(list) for lang in LANGUAGES})
    for file in sorted((RESULTS / mode).glob("variant-*.jsonl")):
        for line in file.read_text(encoding="utf-8").splitlines():
            r = json.loads(line)
            rows[r["variant"]][r["language"]][r["id"]].append(r)
    return rows


def per_question(rows, score):
    """the score of every question, averaged over its runs"""
    result = {}
    for case, runs in rows.items():
        values = [v for v in map(score, runs) if v is not None]
        if values:
            result[case] = statistics.fmean(values)
    return result


def interval(statistic, ids):
    """95% interval of statistic(ids) with the questions drawn again"""
    rng, ids = random.Random(SEED), sorted(ids)
    draws = sorted(statistic(rng.choices(ids, k=len(ids))) for _ in range(DRAWS))
    return draws[int(DRAWS * 0.025)], draws[int(DRAWS * 0.975) - 1]


def mean(values, ids):
    return statistics.fmean(values[i] for i in ids)


def difference(a, b):
    """a minus b over the questions both have, with its interval"""
    ids = sorted(a.keys() & b.keys())
    if not ids:
        return None
    return mean(a, ids) - mean(b, ids), interval(lambda drawn: mean(a, drawn) - mean(b, drawn), ids), len(ids)


def combined(*signed):
    """a sum of signed scores per question: gap minus gap, over the questions all of them have"""
    ids = sorted(set.intersection(*(set(values) for _, values in signed)))
    if not ids:
        return None
    total = {i: sum(sign * values[i] for sign, values in signed) for i in ids}
    return mean(total, ids), interval(lambda drawn: mean(total, drawn), ids), len(ids)


def verdict(result, limit=0.0):
    if result is None:
        return "not run"
    low, high = result[1]
    return "confirmed" if low > limit else "refuted" if high < limit else "undecided"


def show(result, points=True):
    if result is None:
        return "-"
    value, (low, high), n = result
    return f"{value * 100:+.1f} ({low * 100:+.1f} to {high * 100:+.1f}), {n} questions" if points \
        else f"{value:.2f} ({low:.2f} to {high:.2f}), {n} questions"


SCORES = [("Recall@1 before the reranker", recall_at_1("foundAt")), ("MRR before the reranker", reciprocal_rank("foundAt")),
          ("Recall@1", recall_at_1("rerankedAt")), ("MRR", reciprocal_rank("rerankedAt")),
          ("Correct", correct), ("Partly correct", partial), ("Wrongly refused", wrongly_refused),
          ("Unsupported claim", unsupported), ("Unanswerable, refused", rightly_refused)]


def tables(rows):
    for variant in sorted(rows):
        both = rows[variant]
        print(f"\n## Variant {variant}\n\n| | English | Turkish | Gap in points (95% interval) |\n|---|---|---|---|")
        for name, score in SCORES:
            en, tr = (per_question(both[lang], score) for lang in LANGUAGES)
            if en and tr:
                shared = en.keys() & tr.keys()     # a question missing in one language counts in neither
                if shared:
                    print(f"| {name} | {mean(en, shared) * 100:.1f} | {mean(tr, shared) * 100:.1f} | {show(difference(en, tr))} |")
        all_rows = {lang: [r for runs in both[lang].values() for r in runs] for lang in LANGUAGES}
        if any("latencyMs" in r for r in all_rows["en"]):
            cells = {lang: money_and_time(all_rows[lang]) for lang in LANGUAGES}
            for name in cells["en"]:
                print(f"| {name} | {cells['en'][name]} | {cells['tr'][name]} | |")
            print("\nCorrect by type (unanswerable: refused): " + "; ".join(
                f"{t} " + " / ".join(rate([r for r in all_rows[lang] if r["type"] == t]) for lang in LANGUAGES) for t in TYPES))
        for lang in LANGUAGES:
            lost = [f"{r['id']} ({r['outcome']})" for r in all_rows[lang] if r["outcome"] in ("failed", "ungraded")]
            if lost:
                print(f"\nNot scored, {lang}: {', '.join(lost)}")


def rate(rows):
    values = [v for v in map(right, rows) if v is not None]
    return f"{sum(values):.0f} of {len(values)}" if values else "-"


def money_and_time(rows):
    answered = [r for r in rows if "latencyMs" in r]
    clean = [r for r in answered if not any(c["errors"] for p, c in r["calls"].items() if p != "judge")]   # no retry in the time
    times = {key: sorted(r[key] for r in clean) for key in ("firstTokenMs", "latencyMs")}
    p95 = lambda values: values[max(0, -(-95 * len(values) // 100) - 1)]
    rights = sum(right(r) or 0 for r in rows)
    answer = [r["calls"]["answer"] for r in answered if "answer" in r["calls"]]
    judge = [r["calls"]["judge"]["usd"] for r in rows if "judge" in r["calls"]]
    cell = {"Dollars per right answer": f"{sum(map(cost, rows)) / rights:.6f}" if rights else "-",
            "Dollars per question": f"{sum(map(cost, rows)) / len(rows):.6f}",
            "Dollars per question, as billed": f"{sum(map(billed, rows)) / len(rows):.6f}",
            "Dollars per grade (judge)": f"{statistics.fmean(judge):.6f}" if judge else "-",
            "Answer model: tokens in, from the cache": f"{statistics.fmean(a['input'] for a in answer):,.0f}, "
                                                       f"{100 * sum(a['cached'] for a in answer) / sum(a['input'] for a in answer):.0f}%" if answer else "-"}
    for name, key in (("First token, median and p95 (ms)", "firstTokenMs"), ("Whole answer, median and p95 (ms)", "latencyMs")):
        cell[name] = f"{statistics.median(times[key]):,.0f}, {p95(times[key]):,}" if times[key] else "-"
    return cell


def expectations(answers, search):
    """H2 to H6 as DESIGN.md defines them"""
    def values(rows, variant, lang, score):
        return per_question(rows[variant][lang], score) if variant in rows else {}

    found = {(v, lang): values(search, v, lang, recall_at_1("foundAt")) for v in "23" for lang in LANGUAGES}
    ok = {(v, lang): values(answers, v, lang, correct) for v in "1467" for lang in LANGUAGES}
    print("\n## Expectations\n")
    h2 = combined((1, found["3", "en"]), (-1, found["3", "tr"]), (-1, found["2", "en"]), (1, found["2", "tr"]))
    print(f"- H2 {verdict(h2)}: gap of full-text search minus gap of vector search {show(h2)}")
    h3 = combined((1, ok["4", "en"]), (-1, ok["4", "tr"]), (-1, ok["1", "en"]), (1, ok["1", "tr"]))
    print(f"- H3 {verdict(h3)}: gap without the reranker minus gap with it {show(h3)}")
    # each pair changes one side of variant 1's gap, so the gap shrinks by what that side changes
    pairs = [difference(ok["6", "tr"], ok["1", "tr"]), difference(ok["1", "en"], ok["6", "en"])]
    each = [verdict(p) for p in pairs]
    h4 = "not run" if "not run" in each else "refuted" if "refuted" in each else "confirmed" if each == ["confirmed"] * 2 else "undecided"
    print(f"- H4 {h4}: the gap shrinks with large Turkish chunks by {show(pairs[0])}; with small English ones by {show(pairs[1])}")
    h5 = difference(ok["7", "en"], ok["7", "tr"])
    print(f"- H5 {verdict(h5)}: gap without search {show(h5)}")

    if "6" not in answers or "1" not in answers:
        print("- H6 not run")
        return
    sides = [(per_question(rows, cost), per_question(rows, right)) for rows in (answers["6"]["tr"], answers["1"]["en"])]
    ids = sorted(set.intersection(*(set(values) for side in sides for values in side)))

    def ratio(drawn):
        price = [sum(usd[i] for i in drawn) / max(sum(good[i] for i in drawn), 1e-9) for usd, good in sides]
        return price[0] / price[1]
    h6 = (ratio(ids), interval(ratio, ids), len(ids)) if ids else None
    print(f"- H6 {verdict(h6, 1.5)}: dollars per right answer, Turkish at 900 over English at 400 {show(h6, points=False)}")


def same_questions(rows):
    """variant 1 on the questions of variant 7, which only got a sample"""
    if "7" in rows and "1" in rows:
        en, tr = ({i: v for i, v in per_question(rows["1"][lang], correct).items() if i in rows["7"][lang]} for lang in LANGUAGES)
        print(f"- variant 1 on the questions of variant 7: correct {mean(en, en) * 100:.1f} / {mean(tr, tr) * 100:.1f}, gap {show(difference(en, tr))}")


def refusals(rows):
    """wrong refusals, and how many of them had every expected passage among the sources"""
    for variant in sorted(set(rows) - {"7"}):
        cells = []
        for lang in LANGUAGES:
            refused = [r for runs in rows[variant][lang].values() for r in runs if wrongly_refused(r)]
            cells.append(f"{sum(None not in r['rerankedAt'] for r in refused)} of {len(refused)}")
        print(f"- wrong refusals with every expected passage in the prompt, variant {variant}: {' / '.join(cells)}")


def against_baseline(rows):
    """what each change to the pipeline does to correct answers in each language (an observation, not one of H1 to H6)"""
    for variant in sorted(set(rows) - {"1", "7"}):
        if "1" in rows:
            cells = [show(difference(*(per_question(rows[v][lang], correct) for v in (variant, "1")))) for lang in LANGUAGES]
            print(f"- correct answers of variant {variant} minus variant 1: en {cells[0]}; tr {cells[1]}")


def noise(rows):
    """how often a verdict changes by itself: variant 1's three runs"""
    for lang in LANGUAGES:
        repeated = [[right(r) for r in runs] for runs in rows["1"][lang].values() if len(runs) > 1] if "1" in rows else []
        if repeated:
            print(f"- repeat noise, {lang}: {sum(len(set(v)) > 1 for v in repeated)} of {len(repeated)} questions changed verdict between runs")


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8")
    mode = sys.argv[1] if len(sys.argv) in (2, 3) else sys.exit(__doc__)
    if len(sys.argv) == 3:
        RESULTS = Path(sys.argv[2])
    loaded = load(mode)
    if not loaded:
        sys.exit(f"no runs in {RESULTS / mode}")
    tables(loaded)
    if mode == "full":
        expectations(loaded, load("search"))
        noise(loaded)
        same_questions(loaded)
        refusals(loaded)
        against_baseline(loaded)
