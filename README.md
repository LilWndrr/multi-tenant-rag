# multi-tenant-rag

[![CI](https://github.com/LilWndrr/multi-tenant-rag/actions/workflows/ci.yml/badge.svg)](https://github.com/LilWndrr/multi-tenant-rag/actions/workflows/ci.yml)

A multi-tenant RAG platform: Java 21, Spring Boot 4, Postgres with pgvector, and OpenRouter behind a `ModelGateway` that logs the token counts and cost of every call.

**[What does a RAG system lose in Turkish?](docs/turkish-vs-english.md)** The same articles and questions through this pipeline in English and in Turkish: what each part is worth, and what it costs.

## Modules

- `common`: model gateway, language profiles, shared code
- `api`: tenant admin, API keys, the public `/v1` API; owns the Flyway migrations
- `worker`: background jobs
- `widget`: the chat for a client's website (TypeScript, not a Maven module)
- `admin`: the admin app for clients, keys and limits (React, not a Maven module)

## Run locally

Requirements: JDK 21 and Docker.

```bash
docker compose up -d
./mvnw verify
```

`./mvnw verify` uses Testcontainers, so Docker must be running. Tests that call OpenRouter run only when `OPENROUTER_API_KEY` is set.

Language-specific settings live in `common/src/main/resources/profiles/`; `scripts/check-no-language-names.sh` keeps them out of Java code.

## The admin app

With Node.js 24 and the API running on port 8080:

```bash
cd admin
npm ci
npm run dev
```

Open <http://localhost:5175> and log in with the `ADMIN_TOKEN` from `.env`.

## The chat widget

`widget/` holds the chat a client adds to a website, with one line and no build step on their side:

```html
<script src="https://.../widget.js" data-key="pk_..."></script>
```

- `data-key`: a public key that allows the page's address.
- `data-api`: the API's address, if it isn't the one the script comes from.
- `data-lang`: `en` or `tr`, if the page's `<html lang>` isn't right.

To try it you need Node.js 24, the API on port 8080 and a tenant with documents. Make a public key that allows `http://localhost:5174`:

```bash
curl -X POST localhost:8080/admin/tenants/TENANT_ID/api-keys \
  -H "Authorization: Bearer $ADMIN_TOKEN" -H "Content-Type: application/json" \
  -d '{"name":"widget test","type":"public","allowedOrigins":["http://localhost:5174"]}'
```

Then start the test page and paste the key at <http://localhost:5174>:

```bash
cd widget
npm ci
npm test
npm run demo
```

## Rerun the benchmark

To check the published numbers without any calls or cost, with Python 3 only:

```bash
python benchmark/report.py full
python benchmark/report.py search
```

To run one variant yourself you need JDK 21 (`JAVA_HOME` set), Docker running, Python 3, Bash (Git Bash on Windows) and an [OpenRouter](https://openrouter.ai/settings/keys) key with some credit. Start from a fresh clone; the run refuses uncommitted changes.

```bash
export OPENROUTER_API_KEY=...            # or put it in .env, see .env.example
python demo/prepare.py --parallel        # downloads the articles, never committed
OUT=benchmark/reruns/mine bash scripts/benchmark.sh search 3
```

This scores full-text search with the reranker (variant 3) on the 115 questions that have an answer, in both languages, for about $0.04, in a throwaway database. Allow a few minutes for the downloads. The scores are printed at the end; compare them with "Variant 3" from the free check above.

- **With answers and grading:** `full 3` instead of `search 3`, for about $0.40. Replies can differ a little between runs.
- **Other variants:** see the table in [benchmark/DESIGN.md](benchmark/DESIGN.md). Variant 7 has no search, so only `full 7` works.
- **`OUT` is needed:** the published answers are already in `benchmark/results/`, and answered questions are not asked again.
- **Spending** stops at $4 per `OUT` folder; `LIMIT=1` sets another limit.

The articles have their own licences, and one of them is non-commercial: [demo/README.md](demo/README.md#the-parallel-articles-benchmark-only).

Design choices are recorded in [docs/decisions.md](docs/decisions.md).

## Licence

The code and the benchmark's scores are under the [MIT licence](LICENSE). The datasets are not part of this repository and keep their own licences: [demo/README.md](demo/README.md). The Kubernetes questions in `eval/` quote its documentation (CC BY 4.0, © The Kubernetes Authors).
