#!/usr/bin/env bash
# Retrieval evaluation (docs/decisions.md, Task 30): runs every eval/*.yaml, or the files given, through the same
# retrieval and reranking as /v1/chat, without the answer model, and prints Recall@k, MRR and nDCG per tenant.
# Needs the compose stack, the seeded demo tenants (./demo/seed.sh) and OPENROUTER_API_KEY in .env: the query
# embedding costs almost nothing, reranking about $0.0001 per question.
#   scripts/eval-retrieval.sh                              # every eval set
#   scripts/eval-retrieval.sh eval/demo-ragturk-wiki.yaml  # one
set -euo pipefail
cd "$(dirname "$0")/.."

if [ "$#" -eq 0 ]; then
  set -- eval/*.yaml
fi
files=""
for f in "$@"; do
  files="${files:+$files,}../$f"     # the api runs from its module folder
done

if [ -f .env ]; then     # CI sets the key in the environment instead
  set -a
  . ./.env
  set +a
fi

./mvnw -q -pl common,api -am install -DskipTests
cd api
../mvnw -q spring-boot:run -Dspring-boot.run.arguments="--rag.eval.retrieval=$files --spring.main.web-application-type=none --spring.main.banner-mode=off --logging.level.root=WARN"
