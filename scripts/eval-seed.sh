#!/usr/bin/env bash
# Fills an EMPTY database with the corpora of eval/*.yaml, or of the files given, for an evaluation (docs/decisions.md,
# Task 32). For CI: your own database gets the demo tenants from ./demo/seed.sh, and this refuses to touch them.
# Needs only Postgres, and OPENROUTER_API_KEY for chunks not embedded before (all of them: about 3 minutes, $0.004).
# SPRING_DATASOURCE_URL points it, and the two eval scripts, at another database.
set -euo pipefail
cd "$(dirname "$0")/.."

if [ "$#" -eq 0 ]; then
  set -- eval/*.yaml
fi
files=""
for f in "$@"; do
  files="${files:+$files,}../$f"     # the worker runs from its module folder
done
if [ -f .env ]; then
  set -a
  . ./.env
  set +a
fi
python=python3
"$python" -c '' >/dev/null 2>&1 || python=python

prepare=""
case "$*" in *eval/parallel/*) prepare=--parallel ;; esac
"$python" -u -X utf8 demo/prepare.py $prepare
./mvnw -q -B install -DskipTests
# the api owns the migrations: started without a web server, it applies them and exits
(cd api && ../mvnw -q -B spring-boot:run -Dspring-boot.run.arguments="--spring.main.web-application-type=none --spring.main.banner-mode=off --logging.level.root=WARN")
(cd worker && ../mvnw -q -B spring-boot:run -Dspring-boot.run.arguments="--rag.eval.seed=$files --rag.ingestion.enabled=false --spring.main.web-application-type=none --spring.main.banner-mode=off --logging.level.root=WARN")
