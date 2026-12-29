"""Counts the tokens each model needs for the same 35 articles in English and Turkish (Task 37, benchmark/DESIGN.md, H1).

    python demo/prepare.py --parallel      # first: downloads the articles
    python benchmark/token_cost.py         # about $0.09; needs OPENROUTER_API_KEY, and Java for the chunker's count
    python benchmark/token_cost.py --show  # prints the table again from the saved counts, no calls

A model's count is the one in its usage response, which is what is paid for. What the request adds around the text
(chat markup, start and end tokens) is measured with a one-token text and taken off. Saves numbers only, no text.
Standard library only.
"""

import argparse
import datetime
import json
import os
import subprocess
import sys
import time
import urllib.error
import urllib.request
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
RESULTS = ROOT / "benchmark" / "results" / "tokens.json"
LANGUAGES = ("en", "tr")
CHUNKER = "chunker (cl100k)"
CHAT_MODEL = "deepseek/deepseek-v4.1-flash"
EMBEDDING_MODELS = ("perplexity/pplx-embed-v1-0.6b", "baai/bge-m3")
MODELS = (CHAT_MODEL, *EMBEDDING_MODELS, CHUNKER)


def post(path, body):
    request = urllib.request.Request("https://openrouter.ai/api/v1/" + path, data=json.dumps(body).encode(),
                                     headers={"Authorization": "Bearer " + os.environ["OPENROUTER_API_KEY"],
                                              "Content-Type": "application/json"})
    for attempt in range(4):
        try:
            with urllib.request.urlopen(request, timeout=120) as response:
                reply = json.load(response)
            if "usage" in reply:
                return reply
            problem = "no usage in the reply"
        except urllib.error.HTTPError as e:
            problem = f"HTTP {e.code}"
        except OSError as e:
            problem = type(e).__name__
        time.sleep(2 ** attempt)
    raise SystemExit(f"{body['model']}: {problem}")


def chat_usage(text):
    reply = post("chat/completions", {"model": CHAT_MODEL, "max_tokens": 1, "temperature": 0, "reasoning": {"enabled": False},
                                      "provider": {"order": ["DeepInfra", "Fireworks"]},
                                      "messages": [{"role": "user", "content": text}], "usage": {"include": True}})
    return reply["usage"]["prompt_tokens"], reply["usage"].get("cost") or 0, reply.get("provider")


def embedding_usage(model, texts):
    reply = post("embeddings", {"model": model, "input": texts})
    return reply["usage"]["prompt_tokens"], reply["usage"].get("cost") or 0, reply.get("provider")


def chunker_tokens(files):
    jars = sorted(Path.home().glob(".m2/repository/com/knuddels/jtokkit/*/jtokkit-*.jar"))
    if not jars:
        raise SystemExit("jtokkit is not in ~/.m2: build the project once (./mvnw package)")
    java = Path(os.environ["JAVA_HOME"]) / "bin" / "java" if os.environ.get("JAVA_HOME") else "java"
    out = subprocess.run([str(java), "-cp", str(jars[-1]), str(ROOT / "benchmark" / "ChunkerTokens.java"), *map(str, files)],
                         check=True, capture_output=True, text=True).stdout
    return [int(line) for line in out.split()]


def count():
    files = {lang: sorted((ROOT / "demo" / "data" / f"parallel-{lang}" / "files").glob("*.md")) for lang in LANGUAGES}
    names = [f.name for f in files["en"]]
    if not names or names != [f.name for f in files["tr"]]:
        raise SystemExit("the articles are missing: run python demo/prepare.py --parallel")

    added = {CHAT_MODEL: chat_usage("a")[0] - 1}
    for model in EMBEDDING_MODELS:
        added[model] = embedding_usage(model, ["a"])[0] - 1

    def article(job):
        lang, file = job
        text = file.read_text(encoding="utf-8").strip()
        # one paragraph per input: an embedding model takes only so many tokens at once, and cuts off the rest
        paragraphs = [p for p in text.split("\n") if p.strip()]
        row = {"language": lang, "file": file.name, "words": len(text.split()), "characters": len(text), "tokens": {}}
        tokens, cost, provider = chat_usage(text)
        row["tokens"][CHAT_MODEL] = tokens - added[CHAT_MODEL]
        providers = {CHAT_MODEL: provider}
        for model in EMBEDDING_MODELS:
            tokens, price, providers[model] = embedding_usage(model, paragraphs)
            row["tokens"][model] = tokens - added[model] * len(paragraphs)
            cost += price
        return row, cost, providers

    jobs = [(lang, f) for lang in LANGUAGES for f in files[lang]]
    with ThreadPoolExecutor(6) as pool:
        done = list(pool.map(article, jobs))
    for (row, _, _), tokens in zip(done, chunker_tokens([f for _, f in jobs])):
        row["tokens"][CHUNKER] = tokens
    providers = {m: sorted({str(p[m]) for _, _, p in done}) for m in (CHAT_MODEL, *EMBEDDING_MODELS)}
    RESULTS.parent.mkdir(parents=True, exist_ok=True)
    RESULTS.write_text(json.dumps({"date": datetime.date.today().isoformat(), "cost_usd": round(sum(c for _, c, _ in done), 5),
                                   "providers": providers, "added_per_input": added, "articles": [r for r, _, _ in done]},
                                  indent=1) + "\n", encoding="utf-8")


def show():
    saved = json.loads(RESULTS.read_text(encoding="utf-8"))
    rows = {lang: [r for r in saved["articles"] if r["language"] == lang] for lang in LANGUAGES}
    total = {lang: {"words": sum(r["words"] for r in rows[lang]), "characters": sum(r["characters"] for r in rows[lang]),
                    **{m: sum(r["tokens"][m] for r in rows[lang]) for m in MODELS}} for lang in LANGUAGES}
    en, tr = total["en"], total["tr"]
    print(f"{len(rows['en'])} articles; words {en['words']:,} en, {tr['words']:,} tr; "
          f"characters {en['characters']:,} en, {tr['characters']:,} tr; cost ${saved['cost_usd']}\n")
    print("| Counter | Tokens en | Tokens tr | Per word en | Per word tr | Per word, tr / en | Same content, tr / en | Range over articles |")
    print("|---|---|---|---|---|---|---|---|")
    for m in MODELS:
        ratios = [t["tokens"][m] / e["tokens"][m] for e, t in zip(rows["en"], rows["tr"])]
        a, b = en[m] / en["words"], tr[m] / tr["words"]
        print(f"| `{m}` | {en[m]:,} | {tr[m]:,} | {a:.2f} | {b:.2f} | {b / a:.2f} | {tr[m] / en[m]:.2f} "
              f"| {min(ratios):.2f} to {max(ratios):.2f} |")


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8")
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--show", action="store_true", help="print the table from the saved counts, without calls")
    if not parser.parse_args().show:
        count()
    show()
