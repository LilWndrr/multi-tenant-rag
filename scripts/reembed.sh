#!/usr/bin/env bash
# After changing a profile's embedding model: gives every chunk a vector from its tenant's current model, then deletes
# the old model's vectors (ReEmbedder, docs/decisions.md, Task 32). Applies the api's migrations first, since a new model
# comes with an index for it. Needs Postgres and OPENROUTER_API_KEY; safe to run again. Stop the worker first.
set -euo pipefail
cd "$(dirname "$0")/.."
if [ -f .env ]; then
  set -a
  . ./.env
  set +a
fi
./mvnw -q -B install -DskipTests
(cd api && ../mvnw -q -B spring-boot:run -Dspring-boot.run.arguments="--spring.main.web-application-type=none --spring.main.banner-mode=off --logging.level.root=WARN")
(cd worker && ../mvnw -q -B spring-boot:run -Dspring-boot.run.arguments="--rag.reembed=true --rag.ingestion.enabled=false --spring.main.web-application-type=none --spring.main.banner-mode=off --logging.level.root=WARN")
