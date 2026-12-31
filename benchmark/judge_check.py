"""Checks the judge: someone else grades a sample of the benchmark's answers without being shown the judge's verdicts
(benchmark/DESIGN.md, Task 39). No model calls, no cost. Standard library only.

    python benchmark/judge_check.py grade       # opens the grading page; stop and continue whenever you like
    python benchmark/judge_check.py report      # agreement per language; shows the judge's verdicts, so grade first

The page reads the answers from benchmark/private/full/, which exist only on the machine that ran the benchmark.
The grades have no text and go to benchmark/results/judge-check.jsonl; another file can be given as the last argument.
judge-check-claude.jsonl holds the grades of an AI model, Claude Opus 5.6, not of a person.

The sample, per language: 80 random verdicts, no question twice (about 10%), which the agreement rate is computed from.
Nearly all verdicts are "correct", so 80 random ones say little about the others: every different answer the judge
marked down is added, mixed in, and reported on its own.
"""

import json
import random
import sys
import webbrowser
from http.server import BaseHTTPRequestHandler, HTTPServer
from pathlib import Path

HERE = Path(__file__).resolve().parent
RESULTS, TEXTS = HERE / "results" / "full", HERE / "private" / "full"
PAGE = HERE / "judge_check.html"
LANGUAGES, SAMPLE, SEED, PORT = ("en", "tr"), 80, 39, 8739
CORRECTNESS = ("correct", "partial", "incorrect")


def key(r):
    return f"{r['variant']}:{r['run']}:{r['language']}:{r['id']}"


def read(folder):
    rows = {}
    for file in sorted(folder.glob("variant-*.jsonl")):
        for line in file.read_text(encoding="utf-8").splitlines():
            r = json.loads(line)
            rows[key(r)] = r
    return rows


def marked_down(r):
    return r["correctness"] != "correct" or r["unsupportedClaims"] > 0


def random_sample(verdicts):
    """the keys of the random part, per language"""
    sample = {}
    for lang in LANGUAGES:
        keys = sorted(k for k, r in verdicts.items() if r["language"] == lang and r["outcome"] == "graded")
        random.Random(SEED).shuffle(keys)
        first = {}
        for k in keys:
            first.setdefault(verdicts[k]["id"], k)
        sample[lang] = list(first.values())[:SAMPLE]
    return sample


def everything(verdicts, texts):
    """the random part and the answers marked down, each different answer once, in a fixed mixed order"""
    chosen = [k for keys in random_sample(verdicts).values() for k in keys]
    same = lambda k: (verdicts[k]["language"], verdicts[k]["id"], texts[k]["answer"].strip())
    seen = {same(k) for k in chosen}
    for k in sorted(verdicts):
        if verdicts[k]["outcome"] == "graded" and marked_down(verdicts[k]) and same(k) not in seen:
            seen.add(same(k))
            chosen.append(k)
    random.Random(SEED).shuffle(chosen)
    return chosen


def load_grades(file):
    if not file.exists():
        return {}
    return {g["key"]: g for g in map(json.loads, file.read_text(encoding="utf-8").splitlines())}


def grade(file):
    verdicts, texts = read(RESULTS), read(TEXTS)
    if not texts:
        sys.exit(f"no answers in {TEXTS}: they exist only where the benchmark ran")
    order, grades = everything(verdicts, texts), load_grades(file)
    # the judge's verdict stays here: the page only gets what a grader may see
    items = [{"key": k, "language": texts[k]["language"], "wholeCorpus": texts[k]["variant"] == "7",
              **{f: texts[k][f] for f in ("question", "reference", "answer", "sources")}} for k in order]

    class Handler(BaseHTTPRequestHandler):
        def do_GET(self):
            if not self.local():
                return
            if self.path == "/":
                self.reply(PAGE.read_bytes(), "text/html")
            elif self.path == "/items":
                self.reply(json.dumps({"items": items, "grades": grades}).encode(), "application/json")
            else:
                self.send_error(404)

        def do_POST(self):
            if not self.local():
                return
            try:
                g = json.loads(self.rfile.read(int(self.headers.get("Content-Length", 0))))
                clean = {"key": g["key"], "correctness": g["correctness"], "unsupported": g["unsupported"],
                         "badTranslation": g["badTranslation"]}
                ok = clean["key"] in order and clean["correctness"] in CORRECTNESS \
                    and all(isinstance(clean[f], bool) for f in ("unsupported", "badTranslation"))
            except (ValueError, KeyError, TypeError):
                ok = False
            if not ok:
                self.send_error(400)
                return
            grades[clean["key"]] = clean
            part = file.with_suffix(".part")     # an interrupted write can't lose the grades so far
            part.write_text("".join(json.dumps(grades[k]) + "\n" for k in order if k in grades), encoding="utf-8")
            part.replace(file)
            self.reply(b"{}", "application/json")

        def local(self):
            """only this page may ask: another site could point its own name at this machine"""
            mine = f"127.0.0.1:{PORT}"
            if self.headers.get("Host") == mine and self.headers.get("Origin", f"http://{mine}") == f"http://{mine}":
                return True
            self.send_error(403)
            return False

        def reply(self, body, kind):
            self.send_response(200)
            self.send_header("Content-Type", f"{kind}; charset=utf-8")
            self.send_header("Content-Length", str(len(body)))
            self.send_header("Cache-Control", "no-store")
            self.end_headers()
            self.wfile.write(body)

        def log_message(self, *_):
            pass

    server = HTTPServer(("127.0.0.1", PORT), Handler)
    print(f"{len(grades)} of {len(items)} graded. Page: http://127.0.0.1:{PORT}   Stop with Ctrl+C, grades are kept.", flush=True)
    webbrowser.open(f"http://127.0.0.1:{PORT}")
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        print(f"{len(grades)} of {len(items)} graded.")


def share(part, whole):
    return f"{part} of {whole} ({100 * part / whole:.1f}%)" if whole else "-"


def report(file):
    verdicts, grades = read(RESULTS), load_grades(file)
    sample = random_sample(verdicts)
    missing = sum(k not in grades for keys in sample.values() for k in keys)
    if missing:
        print(f"NOT FINISHED: {missing} of the random answers have no grade yet\n")
    agree = {
        "Correctness": lambda k: grades[k]["correctness"] == verdicts[k]["correctness"],
        "Unsupported claims (any or none)": lambda k: grades[k]["unsupported"] == (verdicts[k]["unsupportedClaims"] > 0),
    }
    rates = {name: {} for name in agree}
    print(f"Agreement between the judge and the grades in {file.name}\n\n| | English | Turkish |\n|---|---|---|")
    parts = {"random sample": lambda k, lang: k in sample[lang],
             "answers the judge marked down": lambda k, lang: marked_down(verdicts[k])}
    for part, belongs in parts.items():
        for name, same in agree.items():
            cells = []
            for lang in LANGUAGES:
                keys = [k for k in grades if verdicts[k]["language"] == lang and belongs(k, lang)]
                right = sum(map(same, keys))
                cells.append(share(right, len(keys)))
                if part == "random sample" and keys:
                    rates[name][lang] = 100 * right / len(keys)
            print(f"| {name}, {part} | {' | '.join(cells)} |")
    cells = [share(sum(grades[k]["badTranslation"] for k in sample[lang] if k in grades), sum(k in grades for k in sample[lang]))
             for lang in LANGUAGES]
    print(f"| Question or sources hard to understand, random sample | {' | '.join(cells)} |\n")
    for name, by in rates.items():
        if len(by) == 2:
            gap = by["en"] - by["tr"]
            print(f"{name}: the languages differ by {gap:+.1f} points" + (
                " - MORE THAN 5: the answer scores are published with this warning first" if abs(gap) > 5 else ", within the 5 allowed"))
    print("\nDisagreements (judge -> grader):")
    for k in sorted(grades):
        judge = verdicts[k]
        said = f"{judge['correctness']}{', unsupported claim' if judge['unsupportedClaims'] else ''}"
        grader = f"{grades[k]['correctness']}{', unsupported claim' if grades[k]['unsupported'] else ''}"
        if said != grader:
            print(f"- {k}{'' if k in sample[judge['language']] else ' (not in the random sample)'}: {said} -> {grader}")


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8")
    commands = {"grade": grade, "report": report}
    if len(sys.argv) not in (2, 3) or sys.argv[1] not in commands:
        sys.exit(__doc__)
    commands[sys.argv[1]](Path(sys.argv[2]) if len(sys.argv) == 3 else HERE / "results" / "judge-check.jsonl")
