#!/usr/bin/env bash
# Re-runs ONLY the decision step over readings already saved in out/, with the current Kotlin policy. No model calls, no cost.
# Use it after a policy change so the AGGREGATE does not mix old and new decisions.
#   harness/redecide.sh                    every out/<name>.json that has a truth file or a decisions file
#   harness/redecide.sh 'synth-hard-3-*'   only names matching the pattern
set -uo pipefail
cd "$(dirname "$0")/.."
shopt -s nullglob
./gradlew -q :core:jvmMainClasses >/dev/null || exit 1
n=0
for f in out/*.json; do
  name="$(basename "${f%.json}")"
  case "$name" in *.decisions|*.a|*.b) continue;; esac
  [[ -z "${1:-}" || "$name" == $1 ]] || continue
  [ -f "out/$name.decisions.json" ] || [ -f "truth/$name.json" ] || continue
  ./gradlew -q :core:cli --args="decide $f" 2>/dev/null | grep -v '^Picked up' > "out/$name.decisions.json.tmp" \
    && mv "out/$name.decisions.json.tmp" "out/$name.decisions.json" || { echo "FAILED: $name"; rm -f "out/$name.decisions.json.tmp"; continue; }
  n=$((n+1))
done
echo "re-decided $n reading(s) with the current policy"
python3 harness/aggregate.py
