#!/usr/bin/env bash
# Runs every photo in fixtures/ whose name matches a truth file (fixtures/green-two-rows.webp <-> truth/green-two-rows.json).
# Photos with no truth file are still read and validated, just not scored.
#   harness/run_all.sh                    every photo
#   harness/run_all.sh 'synth-hard-2-*'   only photos whose name matches the pattern (saves model calls)
#   SKIP_DONE=1 harness/run_all.sh '...'  skip photos that already have out/<name>.decisions.json (resume after a usage limit;
#                                         they still count in the SUMMARY and AGGREGATE, only the model calls are saved)
# The AGGREGATE at the end always covers every scored photo already in out/, not only this run.
set -uo pipefail
cd "$(dirname "$0")/.."
shopt -s nullglob
mkdir -p out
./gradlew -q :core:jvmMainClasses >/dev/null || exit 1
names=(); failed=()
for img in fixtures/*.webp fixtures/*.png fixtures/*.jpg fixtures/*.jpeg; do
  name="$(basename "${img%.*}")"
  [[ -z "${1:-}" || "$name" == $1 ]] || continue
  names+=("$name")
  if [ -n "${SKIP_DONE:-}" ] && [ -f "out/$name.decisions.json" ] && [ -f "out/$name.report.txt" ]; then
    echo "################ $name (already done, skipped)"; continue
  fi
  echo "################ $name"
  if [ -f "truth/$name.json" ]; then args=("$img" "truth/$name.json"); else args=("$img"); fi
  harness/run.sh "${args[@]}" 2>&1 | tee "out/$name.report.txt" || { echo "FAILED: $name"; failed+=("$name"); }
done
[ "${#names[@]}" -gt 0 ] || { echo "No photos in fixtures/. Put them there first."; exit 1; }
echo; echo "================ SUMMARY"
for name in "${names[@]}"; do
  if [[ " ${failed[*]-} " == *" $name "* ]]; then line="FAILED"
  else line="$(grep -E '^(TOTAL|STROKES|SILENT ERRORS)' "out/$name.report.txt" | tr '\n' ' ')"; line="${line:-not scored (no truth file)}"
  fi
  echo "$name: $line"
done
echo; echo "================ AGGREGATE (all scored photos together; synthetic groups are layout/light only, not handwriting)"
python3 harness/aggregate.py || true
echo; echo "================ QUALITY (the reader's judgement of each photo against what turned out wrong; evidence, not a rule)"
python3 harness/quality_report.py || true
# Non-zero exit when any photo failed, so scripts and CI do not read a broken run as a pass.
if [ "${#failed[@]}" -gt 0 ]; then echo; echo "${#failed[@]} of ${#names[@]} photo(s) failed: ${failed[*]}"; exit 1; fi
