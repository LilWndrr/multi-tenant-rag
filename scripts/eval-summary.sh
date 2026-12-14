#!/usr/bin/env bash
# An evaluation's log as Markdown for GitHub's run page: the verdict, then the score tables without the stack traces.
#   scripts/eval-summary.sh "Retrieval evaluation" eval.log >> "$GITHUB_STEP_SUMMARY"
set -euo pipefail
title=$1
log=$2

if [ -f "$log" ] && grep -q '^every threshold met' "$log"; then
  echo "## ✅ $title: every threshold met"
elif [ -f "$log" ] && grep -q '^BELOW THRESHOLD' "$log"; then
  echo "## ❌ $title: quality below threshold"
else
  echo "## ⚠️ $title: couldn't evaluate"
  echo
  echo "No scores: a step failed, often a model provider that is down. This says nothing about quality; run it again."
fi
echo
echo '```'
if [ -f "$log" ]; then
  # from the first table, or the reason it stopped, on; the sample's path points at a file that stays in the runner
  sed -n '/^== /,$p' "$log" \
    | grep -vE '^\s+at |^\s+\.\.\. |^Caused by|^\[ERROR\]|^java\.|^[0-9]{4}-[0-9]{2}-[0-9]{2}T|^sample to grade' || true
  grep -oE "couldn.t evaluate[^\"]*" "$log" | sort -u || true
fi
echo '```'
