#!/usr/bin/env bash
# Scores another configuration without touching yours (docs/decisions.md, Task 34): copies the working tree, puts the
# given embedding model and chunk size in the copy's profiles, seeds a throwaway Postgres and runs the retrieval
# evaluation there. Your database, profiles and installed jars stay as they are. Needs Docker and OPENROUTER_API_KEY.
#   scripts/eval-experiment.sh perplexity/pplx-embed-v1-0.6b 1024 400 50     # model, dimensions, chunk size, overlap
#   ANSWERS=1 scripts/eval-experiment.sh baai/bge-m3 1024 200 25             # the answer evaluation too (about $0.25)
#   RERANKER=none EVALS=eval/demo-ragturk-wiki.yaml ANSWERS=1 REPEATS=3 scripts/eval-experiment.sh ...   # answers without it
#   LABEL=bench EVALS="$(echo eval/parallel/*.yaml)" scripts/eval-experiment.sh ...   # the two-language benchmark sets
# Results: target/eval-experiments/[<LABEL>-]<model>-<size>-<overlap>/. The reranker's effect on retrieval needs no run of its
# own: the fused table is without it, the reranked one with it. SOURCES (default 12) is how many reranked chunks are scored, so small
# chunks can be compared at the same number of tokens and not only at the same number of chunks.
# The relevance gate is off: its limits belong to one model and chunk size, and are measured again for a chosen one.
set -euo pipefail
cd "$(dirname "$0")/.."
if [ "$#" -ne 4 ]; then
  sed -n '2,14p' "$0" >&2
  exit 2
fi
model=$1 dimensions=$2 size=$3 overlap=$4
root=$(pwd -W 2>/dev/null || pwd)     # Git Bash: a path Java understands
name="$(basename "$model")-$size-$overlap"
if [ "${RERANKER:-}" = none ]; then
  name="$name-no-reranker"
fi
if [ -n "${LABEL:-}" ]; then
  name="$LABEL-$name"     # another set of questions must not overwrite the first one's results
fi
out="target/eval-experiments/$name"
copy="target/eval-experiments/src"
container=rag-eval-experiment
port=${EXPERIMENT_PORT:-5544}

if [ -f .env ]; then
  set -a
  . ./.env
  set +a
fi
export SPRING_DATASOURCE_URL="jdbc:postgresql://localhost:$port/rag"
export RAG_EVAL_VECTORS="$root/$out/vectors" RAG_EVAL_DATA_ROOT="$root/demo/data"
mkdir -p "$out"
rm -rf "$copy"
mkdir -p "$copy"
git ls-files -co --exclude-standard | tar -cf - -T - | tar -xf - -C "$copy"

for profile in "$copy"/common/src/main/resources/profiles/*.yaml; do
  sed -i -E \
    -e "s|^(embedding-model:) [^ ]+|\1 $model|" \
    -e "s|^(embedding-dimensions:) [0-9]+|\1 $dimensions|" \
    -e "s|^(  size:) [0-9]+|\1 $size|" \
    -e "s|^(  overlap:) [0-9]+|\1 $overlap|" \
    -e "s|^(  min-vector-similarity:) [0-9.]+|\1 0|" \
    -e "s|^(  min-text-score:) [0-9.]+|\1 0|" "$profile"
  if [ "${RERANKER:-}" = none ]; then
    sed -i -E "s|^(reranker:) [^ ]+|\1 null|" "$profile"
    grep -qE "^reranker: null( |\$)" "$profile" || { echo "$(basename "$profile"): couldn't switch the reranker off" >&2; exit 1; }
  fi
  # a renamed key would otherwise score the old configuration under the new name
  for line in "embedding-model: $model" "embedding-dimensions: $dimensions" "  size: $size" "  overlap: $overlap" \
              "  min-vector-similarity: 0" "  min-text-score: 0"; do
    grep -qE "^$line( |\$)" "$profile" || { echo "$(basename "$profile"): couldn't set '$line'" >&2; exit 1; }
  done
done

docker rm -f "$container" >/dev/null 2>&1 || true
docker run -d --rm --name "$container" -e POSTGRES_USER=rag -e POSTGRES_PASSWORD=rag -e POSTGRES_DB=rag \
  -p "$port:5432" pgvector/pgvector:pg16 >/dev/null
trap 'docker rm -f "$container" >/dev/null 2>&1 || true' EXIT
# over TCP: the image's first start runs a temporary server that listens only on the socket
until docker exec "$container" pg_isready -q -h 127.0.0.1 -U rag; do sleep 1; done

echo "== $name"
(cd "$copy" && ./mvnw -q -B package -DskipTests)
quiet="--spring.main.web-application-type=none --spring.main.banner-mode=off --logging.level.root=WARN"
files=""
for f in ${EVALS:-eval/*.yaml}; do
  files="${files:+$files,}../$f"     # the api and the worker run from their module folders
done
(cd "$copy/api" && java -jar target/api-*.jar $quiet)     # applies the migrations
(cd "$copy/worker" && java -jar target/worker-*.jar --rag.eval.seed=$files --rag.ingestion.enabled=false $quiet)
# every model gets the index the chosen one has, so they are searched alike
docker exec "$container" psql -q -U rag -d rag -c "create index on chunk_embeddings using hnsw
  ((embedding::halfvec($dimensions)) halfvec_cosine_ops) where model = '$model'" -c "analyze"

# below a threshold is a result here, not a failure; without the details file the run itself failed
(cd "$copy/api" && java -jar target/api-*.jar --rag.eval.retrieval=$files --rag.chat.sources="${SOURCES:-12}" $quiet) \
  > "$out/retrieval.log" 2>&1 || true
if ! grep -qE '^(every threshold met|BELOW THRESHOLD)' "$out/retrieval.log"; then
  tail -30 "$out/retrieval.log" >&2
  exit 1
fi
if [ "${ANSWERS:-}" = 1 ]; then
  (cd "$copy/api" && java -jar target/api-*.jar --rag.eval.answers=$files --rag.eval.repeats="${REPEATS:-1}" $quiet) \
    > "$out/answers.log" 2>&1 || true
fi
cp "$copy"/api/target/eval/* "$out/"
docker exec "$container" psql -U rag -d rag -Atc "copy (select t.name, d.file_name, c.content from chunks c
  join documents d on d.id = c.document_id join tenants t on t.id = c.tenant_id) to stdout with (format csv)" > "$out/chunks.csv"
grep -vE '^\s+at ' "$out/retrieval.log" | sed -n '/^== /,/^every threshold\|^BELOW/p'
echo "results: $out"
