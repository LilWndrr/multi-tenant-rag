#!/usr/bin/env bash
# Answer evaluation (docs/decisions.md, Task 31): asks every case of eval/*.yaml, or of the files given, through the
# same pipeline as /v1/chat, has a judge model grade the answers, prints the scores, saves the run in eval_runs, and
# writes a 10% sample to api/target/eval/*.csv to grade by hand.
# Needs the compose stack, the seeded demo tenants (./demo/seed.sh) and OPENROUTER_API_KEY in .env. Costs model money.
#   scripts/eval-answers.sh                                         # every eval set, each question once
#   REPEATS=3 scripts/eval-answers.sh eval/demo-ragturk-wiki.yaml   # one set, each question three times
set -euo pipefail
cd "$(dirname "$0")/.."

if [ "$#" -eq 0 ]; then
  set -- eval/*.yaml
fi
files=""
for f in "$@"; do
  files="${files:+$files,}../$f"     # the api runs from its module folder
done
commit=$(git rev-parse HEAD)
dirty=false
if [ -n "$(git status --porcelain)" ]; then
  dirty=true
fi

if [ -f .env ]; then     # CI sets the key in the environment instead
  set -a
  . ./.env
  set +a
fi

./mvnw -q -pl common,api -am install -DskipTests
cd api
../mvnw -q spring-boot:run -Dspring-boot.run.arguments="--rag.eval.answers=$files --rag.eval.repeats=${REPEATS:-1} --rag.eval.git-commit=$commit --rag.eval.git-dirty=$dirty --spring.main.web-application-type=none --spring.main.banner-mode=off --logging.level.root=WARN"
