#!/usr/bin/env bash
# The language benchmark's runs (benchmark/DESIGN.md, Task 38), in a throwaway Postgres: your database and profiles stay
# as they are. Needs Docker, Java, OPENROUTER_API_KEY and the articles (python demo/prepare.py --parallel).
#   scripts/benchmark.sh pilot                        # variants 1 and 3 on 20 questions, 7 on 3
#   scripts/benchmark.sh search 1 2 3 4 5 6           # search scores only, every question
#   scripts/benchmark.sh full 1 4 3 6 2 7 1:2 1:3     # answers; 1:2 is the second run of variant 1
# Interrupted? The same command continues: answers already in the results file aren't asked again.
# Money: stops at LIMIT dollars (default 4) over all runs together, counted in benchmark/results/spending.csv.
# Numbers go to benchmark/results/<mode>/, texts and logs to benchmark/private/, which is not in git.
# A run of your own: OUT=benchmark/reruns/mine scripts/benchmark.sh search 3. The published answers are in
# benchmark/results, so without OUT there is nothing left to ask. OUT also starts its own count of the money.
set -euo pipefail
cd "$(dirname "$0")/.."
mode=${1:-}
case "$mode" in
  pilot) shift; if [ "$#" -eq 0 ]; then set -- 1 3 7; fi ;;
  search | full) shift ;;
  *) sed -n '2,12p' "$0" >&2; exit 2 ;;
esac
if [ "$#" -eq 0 ]; then
  sed -n '2,12p' "$0" >&2
  exit 2
fi
for run in "$@"; do
  [[ "$run" =~ ^[1-7](:[1-9])?$ ]] || { echo "not a variant: $run" >&2; exit 2; }
done

root=$(pwd -W 2>/dev/null || pwd)     # Git Bash: a path Java understands
python=python3
"$python" -c '' >/dev/null 2>&1 || python=python
commit=$(git rev-parse HEAD)
dirty=false
# the results themselves don't count: a second run would always find the first one's
if [ -n "$(git status --porcelain -- . ':!benchmark/results')" ]; then
  dirty=true
fi
if [ "$mode" != pilot ] && [ "$dirty" = true ]; then
  echo "commit first: a run must be repeatable from its commit (benchmark/DESIGN.md, Checks before each run)" >&2
  exit 1
fi
if [ -f .env ]; then
  set -a
  . ./.env
  set +a
fi

limit=${LIMIT:-4}
results=${OUT:-benchmark/results}
results=${results%/}
case "$results" in
  /* | [A-Za-z]:* | *\\*) echo "OUT is a folder inside the project, like benchmark/reruns/mine" >&2; exit 2 ;;
esac
private=benchmark/private
if [ "$results" != benchmark/results ]; then private=$results/private; fi
ledger=$results/spending.csv
copy=target/benchmark/src
container=rag-benchmark
port=${BENCHMARK_PORT:-5545}
export SPRING_DATASOURCE_URL="jdbc:postgresql://localhost:$port/rag"
export RAG_EVAL_DATA_ROOT="$root/demo/data"
mkdir -p "$results/$mode" "$private/logs" target/benchmark
[ -f "$ledger" ] || echo "date,mode,index,runs,usd" > "$ledger"
quiet="--spring.main.web-application-type=none --spring.main.banner-mode=off --logging.level.root=WARN"
sets="$root/eval/parallel/bench-en.yaml,$root/eval/parallel/bench-tr.yaml"
index="" ran=""

sql() { docker exec "$container" psql -q -U rag -d rag -v ON_ERROR_STOP=1 -At "$@"; }

# writes what this database's calls cost to the ledger, then removes it
close_index() {
  if [ -n "$index" ]; then
    local usd
    usd=$(sql -c "select coalesce(sum(cost_usd), 0) from model_calls" 2>/dev/null) || usd="unknown"
    echo "$(date +%F),$mode,$index,${ran# },$usd" >> "$ledger"
    index="" ran=""
  fi
  docker rm -f "$container" >/dev/null 2>&1 || true
}
trap close_index EXIT

# base: as deployed; simple: no stemming; words: chunks of one language hold as many words as the other's in base
open_index() {
  close_index
  local en="400 50" tr="400 50" config=""
  case "$1" in
    simple) config=simple ;;
    words) en="180 22" tr="900 112" ;;     # benchmark/ChunkWords.java
  esac
  echo "== index $1"
  rm -rf "$copy"
  mkdir -p "$copy"
  git ls-files -co --exclude-standard | tar -cf - -T - | tar -xf - -C "$copy"
  local lang size overlap profile
  for lang in en tr; do
    if [ "$lang" = en ]; then read -r size overlap <<< "$en"; else read -r size overlap <<< "$tr"; fi
    profile="$copy/common/src/main/resources/profiles/$lang.yaml"
    sed -i -E \
      -e "s|^(  size:) [0-9]+|\1 $size|" \
      -e "s|^(  overlap:) [0-9]+|\1 $overlap|" \
      -e "s|^(  min-vector-similarity:) [0-9.]+|\1 0|" \
      -e "s|^(  min-text-score:) [0-9.]+|\1 0|" "$profile"
    if [ -n "$config" ]; then
      sed -i -E "s|^(text-search-config:) [^ ]+|\1 $config|" "$profile"
    fi
    # a renamed key would otherwise run the usual settings under this index's name
    for line in "  size: $size" "  overlap: $overlap" "  min-vector-similarity: 0" "  min-text-score: 0" \
                ${config:+"text-search-config: $config"}; do
      grep -qE "^$line( |\$)" "$profile" || { echo "$lang.yaml: couldn't set '$line'" >&2; exit 1; }
    done
  done
  docker run -d --rm --name "$container" -e POSTGRES_USER=rag -e POSTGRES_PASSWORD=rag -e POSTGRES_DB=rag \
    -p "$port:5432" pgvector/pgvector:pg16 >/dev/null
  # over TCP: the image's first start runs a temporary server that listens only on the socket
  until docker exec "$container" pg_isready -q -h 127.0.0.1 -U rag; do sleep 1; done
  (cd "$copy" && ./mvnw -q -B package -DskipTests)
  (cd "$copy/api" && java -jar target/api-*.jar $quiet)     # applies the migrations
  index=$1
  (cd "$copy/worker" && RAG_EVAL_VECTORS="$root/$private/vectors-$1" \
    java -jar target/worker-*.jar --rag.eval.seed="$sets" --rag.ingestion.enabled=false $quiet)
  sql -c "analyze"
}

for run in "$@"; do
  variant=${run%%:*} number=1
  if [ "$run" != "$variant" ]; then number=${run#*:}; fi
  needs=base settings="" questions=""
  case "$variant" in
    2) settings="--rag.benchmark.search=VECTOR" ;;
    3) settings="--rag.benchmark.search=TEXT" ;;
    4) settings="--rag.benchmark.reranker=false" ;;
    5) needs=simple ;;
    6) needs=words ;;
    7) settings="--rag.benchmark.corpus=true" questions=variant-7 ;;
  esac
  if [ "$mode" = pilot ]; then
    questions=pilot
    if [ "$variant" = 7 ]; then questions=pilot-variant-7; fi
  elif [ "$mode" = search ]; then
    [ "$variant" != 7 ] || { echo "variant 7 has no search" >&2; exit 2; }
    settings="$settings --rag.benchmark.answers=false"
  elif [ "$variant" = 5 ]; then
    echo "variant 5 is scored on search only" >&2
    exit 2
  fi
  if [ -n "$questions" ]; then
    settings="$settings --rag.benchmark.questions=$root/benchmark/samples/$questions.txt"
  fi
  if [ "$index" != "$needs" ]; then open_index "$needs"; fi
  # what the earlier databases left of the limit; an unknown amount stops everything until it is filled in by hand
  left=$("$python" - "$ledger" "$limit" <<'PY'
import csv, sys
print(f"{float(sys.argv[2]) - sum(float(r['usd']) for r in csv.DictReader(open(sys.argv[1]))):.6f}")
PY
  )
  name="variant-$variant-run-$number"
  ran="$ran $run"
  echo "== $mode, variant $variant, run $number (\$$left left, this index included)"
  if ! (cd "$copy/api" && java -jar target/api-*.jar $quiet $settings --rag.benchmark.sets="$sets" \
      --rag.benchmark.variant="$variant" --rag.benchmark.run="$number" --rag.benchmark.limit-usd="$left" \
      --rag.benchmark.out="$root/$results/$mode/$name.jsonl" \
      --rag.benchmark.texts="$root/$private/$mode/$name.jsonl" \
      --rag.chat.sources=6 --rag.models.chat-providers=DeepInfra --rag.models.chat-fallbacks=false \
      --rag.eval.git-commit="$commit" --rag.eval.git-dirty="$dirty") > "$private/logs/$mode-$name.log" 2>&1; then
    grep -m1 -oE 'SPENDING LIMIT.*|[0-9]+ questions in a row failed.*|no chunk has the expected.*' "$private/logs/$mode-$name.log" >&2 \
      || tail -30 "$private/logs/$mode-$name.log" >&2
    exit 1
  fi
  grep '^variant ' "$private/logs/$mode-$name.log"
done
close_index
echo "spent so far, all runs:"
cat "$ledger"
"$python" -X utf8 benchmark/report.py "$mode" "$results"
