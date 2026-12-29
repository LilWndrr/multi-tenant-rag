"""Downloads the demo corpora and converts them into files the API accepts (Markdown).

Nothing downloaded here goes in git: everything lands in demo/data/ (gitignored). Each corpus is pinned to an
exact upstream revision, so the files, and later the evaluation's expected passages, stay the same.
See demo/README.md for the sources and their licences.

    python demo/prepare.py            # the demo corpora: Kubernetes docs and the RAGTurk Wikipedia slice
    python demo/prepare.py --local    # also LaRA, for local evaluation only (never deployed)
    python demo/prepare.py --parallel # also the same articles in two languages, for the benchmark (never deployed)

Standard library only, so it runs anywhere Python 3.9+ does. Re-running reuses what is already downloaded.
"""

import argparse
import gzip
import hashlib
import json
import random
import re
import shutil
import subprocess
import sys
import urllib.parse
import urllib.request
from pathlib import Path

DATA = Path(__file__).resolve().parent / "data"

KUBERNETES_COMMIT = "14783102c018b7a79d99462fb6cdbd5473f157d6"
KUBERNETES_SECTION = "content/en/docs/concepts"

RAGTURK_REVISION = "86d35335d01b30869ab8eb392e380921fa1e2185"
RAGTURK_FOLDER = "formal_5k/dataset/json"
RAGTURK_SAMPLE_SEED = 19   # fixed, so the same articles are picked every time

LARA_COMMIT = "c17155376f4e708bce3c1659facd19886d75a5eb"
LARA_TYPES = ("book", "paper", "financial")

# SQuAD's address has no version in it, so each file is checked against the hash it had when the questions were chosen
XQUAD_COMMIT = "7d30520c717524000f0d9d2f9c10a069acd9d285"
SQUAD_TR_COMMIT = "ddbfca6193400be19f335a1eafd7e341c38e8dae"
PARALLEL_SOURCES = {
    "xquad.en.json": (f"https://raw.githubusercontent.com/google-deepmind/xquad/{XQUAD_COMMIT}/xquad.en.json",
                      "e4c57d1c9143aaa1c5d265ba5987a65f4e69528d2a98f29d6e75019b10344f29"),
    "xquad.tr.json": (f"https://raw.githubusercontent.com/google-deepmind/xquad/{XQUAD_COMMIT}/xquad.tr.json",
                      "92179a564774b7696100d144c1e10870d0a966b6fccbdd254a65b9d2ab1971cc"),
    "squad.en.json": ("https://rajpurkar.github.io/SQuAD-explorer/dataset/dev-v2.0.json",
                      "80a5225e94905956a6446d296ca1093975c4d3b3260f1d6c8f68bc2ab77182d8"),
    "squad.tr.json.gz": (f"https://raw.githubusercontent.com/boun-tabi/SQuAD-TR/{SQUAD_TR_COMMIT}/data/squad-tr-dev-v1.0.0.json.gz",
                         "2630dd72d015111df6a1e7186ef629960ea8f31bd166cf380cfa50e2c8798c82"),
}
# SQuAD-TR's own titles are half translated, so these are ours
PARALLEL_TR_TITLES = {
    "1973-oil-crisis": "1973 Petrol Krizi",
    "amazon-rainforest": "Amazon Yağmur Ormanları",
    "black-death": "Kara Ölüm",
    "civil-disobedience": "Sivil İtaatsizlik",
    "computational-complexity-theory": "Hesaplamalı Karmaşıklık Teorisi",
    "construction": "İnşaat",
    "ctenophora": "Taraklılar",
    "economic-inequality": "Ekonomik Eşitsizlik",
    "european-union-law": "Avrupa Birliği Hukuku",
    "force": "Kuvvet",
    "french-and-indian-war": "Fransız ve Kızılderili Savaşı",
    "fresno-california": "Fresno, Kaliforniya",
    "geology": "Jeoloji",
    "harvard-university": "Harvard Üniversitesi",
    "huguenot": "Huguenotlar",
    "immune-system": "Bağışıklık Sistemi",
    "imperialism": "Emperyalizm",
    "intergovernmental-panel-on-climate-change": "Hükümetlerarası İklim Değişikliği Paneli",
    "islamism": "İslamcılık",
    "jacksonville-florida": "Jacksonville, Florida",
    "normans": "Normanlar",
    "oxygen": "Oksijen",
    "packet-switching": "Paket Anahtarlama",
    "pharmacy": "Eczacılık",
    "prime-number": "Asal Sayı",
    "private-school": "Özel Okul",
    "rhine": "Ren Nehri",
    "scottish-parliament": "İskoç Parlamentosu",
    "sky-united-kingdom": "Sky (Birleşik Krallık)",
    "southern-california": "Güney Kaliforniya",
    "steam-engine": "Buhar Makinesi",
    "university-of-chicago": "Chicago Üniversitesi",
    "victoria-australia": "Victoria (Avustralya)",
    "warsaw": "Varşova",
    "yuan-dynasty": "Yuan Hanedanı",
}
# XQuAD's Turkish file has these characters decoded wrongly (a degree sign, a fraction bar, quotes, a dash); English has them right
GARBLED = {"\u00c2\u00b0": "\u00b0", "\u00e2\u201e": "\u2044", "\u00e2\u20ac\u02dc": "\u2018", "\u00e2\u20ac\u2122": "\u2019",
           "\u00e2\u20ac\u201c": "\u2013"}
QUOTE_WORDS = 5   # words kept on each side of an answer, so that a short one ("two") still names one place


def fetch(url):
    request = urllib.request.Request(url, headers={"User-Agent": "rag-platform-demo-seed"})
    with urllib.request.urlopen(request, timeout=60) as response:
        return response.read(), response.headers


def fetch_json(url):
    body, headers = fetch(url)
    return json.loads(body), headers


def write(path, text):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(text, encoding="utf-8")


def fresh_dir(path):
    if path.exists():
        shutil.rmtree(path)
    path.mkdir(parents=True)
    return path


# ---------------------------------------------------------------- Kubernetes docs (CC BY 4.0)

# {{% heading "whatsnext" %}} and friends are Hugo i18n keys; these are the English strings they render to
HUGO_HEADINGS = {
    "whatsnext": "What's next", "prerequisites": "Before you begin", "objectives": "Objectives",
    "cleanup": "Clean up", "synopsis": "Synopsis", "options": "Options", "seealso": "See also",
}


def hugo_to_markdown(text):
    """Turns Hugo shortcodes into the plain text they render as; anything unknown is dropped."""
    def tooltip(match):
        attrs = dict(re.findall(r'(\w+)="([^"]*)"', match.group(1)))
        return attrs.get("text") or attrs.get("term_id", "").replace("-", " ")

    text = re.sub(r"\{\{[<%]\s*glossary_tooltip\b(.*?)[%>]\}\}", tooltip, text, flags=re.S)
    text = re.sub(r'\{\{%\s*heading\s+"(\w+)"\s*%\}\}', lambda m: HUGO_HEADINGS.get(m.group(1), m.group(1)), text)
    text = re.sub(r"\{\{[<%]\s*(note|caution|warning)\b[^}]*[%>]\}\}", lambda m: m.group(1).capitalize() + ": ", text)
    text = re.sub(r'\{\{[<%]\s*tab\s+name="([^"]*)"[^}]*[%>]\}\}', r"\1: ", text)
    text = re.sub(r"\{\{[<%].*?[%>]\}\}", "", text, flags=re.S)   # closing tags, feature-state, code_sample, ...
    return re.sub(r"\n{3,}", "\n\n", text).strip() + "\n"


def front_matter(text):
    match = re.match(r"^---\s*\n(.*?)\n---\s*\n", text, flags=re.S)
    if not match:
        return {}, text
    fields = {}
    for line in match.group(1).splitlines():
        key, sep, value = line.partition(":")
        if sep and not line.startswith((" ", "\t", "-")):
            fields[key.strip()] = value.strip().strip("'\"")
    return fields, text[match.end():]


def prepare_kubernetes():
    out = DATA / "kubernetes-docs"
    checkout = DATA / "cache" / "kubernetes-website"
    if not (checkout / KUBERNETES_SECTION).exists():
        fresh_dir(checkout)
        git = ["git", "-C", str(checkout)]
        subprocess.run(git + ["init", "-q"], check=True)
        subprocess.run(git + ["remote", "add", "origin", "https://github.com/kubernetes/website.git"], check=True)
        subprocess.run(git + ["sparse-checkout", "set", KUBERNETES_SECTION], check=True)
        subprocess.run(git + ["fetch", "-q", "--depth", "1", "--filter=blob:none", "origin", KUBERNETES_COMMIT], check=True)
        subprocess.run(git + ["checkout", "-q", "FETCH_HEAD"], check=True)

    files = fresh_dir(out / "files")
    section = checkout / KUBERNETES_SECTION
    count = 0
    for source in sorted(section.rglob("*.md")):
        relative = source.relative_to(section).with_suffix("")
        parts = [p for p in relative.parts if p != "_index"] or ["index"]
        fields, body = front_matter(source.read_text(encoding="utf-8"))
        title = fields.get("title") or parts[-1].replace("-", " ").capitalize()
        url = "https://kubernetes.io/docs/concepts/" + "/".join(p for p in relative.parts if p != "_index") + "/"
        text = f"# {title}\n\n{hugo_to_markdown(body)}\nSource: {url}\n"
        write(files / ("concepts-" + "-".join(parts) + ".md"), text)
        count += 1
    print(f"kubernetes-docs: {count} files")


# ---------------------------------------------------------------- RAGTurk, Turkish Wikipedia part (CC BY-NC-SA 4.0)

def ragturk_file_names():
    """Every file in the folder; the Hugging Face tree API pages by 1000 through the Link header."""
    folder = urllib.parse.quote(RAGTURK_FOLDER, safe="")
    url = f"https://huggingface.co/api/datasets/metunlp/ragturk/tree/{RAGTURK_REVISION}/{folder}?limit=1000"
    names = []
    while url:
        entries, headers = fetch_json(url)
        names += [e["path"] for e in entries if e["type"] == "file" and e["path"].endswith(".json")]
        link = re.search(r'<([^>]+)>;\s*rel="next"', headers.get("Link", ""))
        url = link.group(1) if link else None
    return sorted(names)


def wiki_headings_to_markdown(content):
    """The article text keeps Wikipedia's inline "== Heading ==" markers; make them Markdown headings."""
    def heading(match):
        return "\n\n" + "#" * len(match.group(1)) + " " + match.group(2).strip() + "\n\n"
    return re.sub(r"\s*(={2,6})\s*([^=\n]+?)\s*\1\s*", heading, content).strip()


def prepare_ragturk(sample_size):
    out = DATA / "ragturk-wiki"
    cache = DATA / "cache" / "ragturk"
    names = random.Random(RAGTURK_SAMPLE_SEED).sample(ragturk_file_names(), sample_size)

    files = fresh_dir(out / "files")
    questions = []
    for name in sorted(names):
        cached = cache / Path(name).name
        if not cached.exists():
            body, _ = fetch(f"https://huggingface.co/datasets/metunlp/ragturk/resolve/{RAGTURK_REVISION}/{name}")
            cached.parent.mkdir(parents=True, exist_ok=True)
            cached.write_bytes(body)
        record = json.loads(cached.read_text(encoding="utf-8"))
        article = record["article"]
        if urllib.parse.urlparse(article["url"]).hostname != "tr.wikipedia.org":
            continue   # the demo only takes the Wikipedia part (see demo/README.md)
        file_name = Path(name).stem + ".md"
        text = f"# {article['title']}\n\n{wiki_headings_to_markdown(article['content'])}\n\nSource: {article['url']}\n"
        write(files / file_name, text)
        for item in record["questions"]["items"]:
            questions.append({"file": file_name, "question": item["question"], "answer": item["answer"],
                              "category": item["category"], "related_chunk_ids": item["related_chunk_ids"]})

    write(out / "questions.json", json.dumps(questions, ensure_ascii=False, indent=1))
    print(f"ragturk-wiki: {len(list(files.iterdir()))} files, {len(questions)} questions")


# ---------------------------------------------------------------- LaRA 32k (no data licence: local evaluation only)

def prepare_lara():
    out = DATA / "lara-32k"
    raw = f"https://raw.githubusercontent.com/Alibaba-NLP/LaRA/{LARA_COMMIT}/datasets"
    files = fresh_dir(out / "files")
    for kind in LARA_TYPES:
        listing, _ = fetch_json(f"https://api.github.com/repos/Alibaba-NLP/LaRA/contents/datasets/32k/{kind}?ref={LARA_COMMIT}")
        for entry in listing:
            body, _ = fetch(f"{raw}/32k/{kind}/{urllib.parse.quote(entry['name'])}")
            text = body.decode("utf-8", errors="replace")
            stem = Path(entry["name"]).stem
            if entry["name"].endswith(".txt"):   # the API takes Markdown, not plain text
                text = f"# {stem}\n\n{text.strip()}\n"
            write(files / f"{kind}-{re.sub(r'[^A-Za-z0-9._-]+', '_', stem)}.md", text)

    queries = fresh_dir(out / "queries")
    listing, _ = fetch_json(f"https://api.github.com/repos/Alibaba-NLP/LaRA/contents/datasets/query?ref={LARA_COMMIT}")
    for entry in listing:
        if entry["name"].startswith("32k_"):
            body, _ = fetch(f"{raw}/query/{entry['name']}")
            (queries / entry["name"]).write_bytes(body)
    print(f"lara-32k: {len(list(files.iterdir()))} files, {len(list(queries.iterdir()))} query files")


# ---------------------------------------------------------------- the same articles in two languages (XQuAD + SQuAD)

def parallel_source(name):
    url, expected = PARALLEL_SOURCES[name]
    cached = DATA / "cache" / "parallel" / name
    if not cached.exists():
        body, _ = fetch(url)
        cached.parent.mkdir(parents=True, exist_ok=True)
        cached.write_bytes(body)
    body = cached.read_bytes()
    if hashlib.sha256(body).hexdigest() != expected:
        raise OSError(f"{name} is not the version the questions were chosen from; delete {cached} to fetch it again")
    return json.loads(gzip.decompress(body) if name.endswith(".gz") else body)["data"]


def one_line(text):
    return " ".join(text.split())


def repaired(text):
    for wrong, right in GARBLED.items():
        text = text.replace(wrong, right)
    return text


def quote_around(paragraph, start, answer, document):
    """The answer with a few words of its sentence around it, more until the quote is found only once in the document.
    None if there is no such quote. Not past the sentence: chunks are cut between sentences, and a quote cut in two could never be found."""
    before, inside, after = paragraph[:start].split(), paragraph[start:start + len(answer)], paragraph[start + len(answer):]
    # an answer can begin or end inside a word ("1946" in "1946'da"); a quote starts and ends between words
    if before and not paragraph[start - 1].isspace():
        inside = before.pop() + inside
    if after and not after[0].isspace():
        glued = after.split()[0]
        inside, after = inside + glued, after[len(glued):]
    after = after.split()
    ends = [i for i, word in enumerate(before) if word.endswith((".", "!", "?"))]
    before = before[ends[-1] + 1:] if ends else before
    ends = [i for i, word in enumerate([inside] + after) if word.endswith((".", "!", "?"))]
    after = after[:ends[0]] if ends else after
    for width in range(QUOTE_WORDS, len(before) + len(after) + QUOTE_WORDS + 1):
        quote = one_line(" ".join(before[-width:] + [inside] + after[:width]))
        if document.count(quote) == 1:
            return quote
    return None   # its sentence is not enough to tell the place


def prepare_parallel():
    """SQuAD's 35 dev articles whole, in both languages. The professional translation (XQuAD) has 5 paragraphs of each,
    the ones with questions; the paragraphs between them are SQuAD-TR's machine translation. Question ids match."""
    squad = {"en": parallel_source("squad.en.json"), "tr": parallel_source("squad.tr.json.gz")}
    xquad = {lang: parallel_source(f"xquad.{lang}.json") for lang in squad}
    place = {q["id"]: (a, p) for a, article in enumerate(squad["en"])
             for p, paragraph in enumerate(article["paragraphs"]) for q in paragraph["qas"]}
    for lang in squad:
        texts = [[one_line(p["context"]) for p in article["paragraphs"]] for article in squad[lang]]
        asked = []
        for article in xquad[lang]:
            for paragraph in article["paragraphs"]:
                at = {place[q["id"]] for q in paragraph["qas"] if q["id"] in place}
                if len(at) == 1:   # none: the article, or this paragraph, is not in SQuAD 2.0's dev part
                    a, p = at.pop()
                    texts[a][p] = one_line(paragraph["context"])
                    asked.append((a, paragraph))
        out = DATA / f"parallel-{lang}"
        files = fresh_dir(out / "files")
        names = [re.sub(r"[^a-z0-9]+", "-", article["title"].lower()).strip("-") + ".md" for article in squad["en"]]
        documents = []
        for a, article in enumerate(squad[lang]):
            title = PARALLEL_TR_TITLES[names[a][:-3]] if lang == "tr" else article["title"].replace("_", " ")
            documents.append(f"# {title}\n\n" + "\n\n".join(texts[a]) + "\n")
            write(files / names[a], repaired(documents[a]))
        questions = []
        for a, paragraph in asked:
            for q in paragraph["qas"]:
                answer = q["answers"][0]
                quote = quote_around(paragraph["context"], answer["answer_start"], answer["text"], documents[a])
                if quote is None:
                    continue   # a case that asks for this question fails to load
                questions.append({"id": q["id"], "file": names[a], "question": one_line(q["question"]),
                                  "answer": one_line(answer["text"]), "quote": quote})
        write(out / "questions.json", repaired(json.dumps(questions, ensure_ascii=False, indent=1)))
        print(f"parallel-{lang}: {len(documents)} files, {len(questions)} questions")


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--local", action="store_true", help="also prepare LaRA, for local evaluation only")
    parser.add_argument("--parallel", action="store_true", help="also prepare the two-language benchmark corpus")
    parser.add_argument("--ragturk-articles", type=int, default=300, help="RAGTurk articles to sample (default 300)")
    args = parser.parse_args()

    prepare_kubernetes()
    prepare_ragturk(args.ragturk_articles)
    if args.local:
        prepare_lara()
    if args.parallel:
        prepare_parallel()


if __name__ == "__main__":
    try:
        main()
    except (OSError, subprocess.CalledProcessError) as e:
        sys.exit(f"prepare failed: {e}")
