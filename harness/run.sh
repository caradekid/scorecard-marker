#!/usr/bin/env bash
# One command: photo -> model reading -> validation and decision -> accuracy against a truth file.
#   export ANTHROPIC_API_KEY=...
#   harness/run.sh fixtures/card.webp truth/green-two-rows.json
set -euo pipefail
cd "$(dirname "$0")/.."
[ $# -ge 1 ] || { echo "usage: harness/run.sh <photo> [truth.json]"; exit 2; }
img="$1"; truth="${2:-}"
name="$(basename "${img%.*}")"
mkdir -p out

# Warm up Gradle first so its download messages never end up inside the JSON below.
./gradlew -q :core:jvmMainClasses >/dev/null

# Two independent readings by default (EXTRACT_READS=1 for one). A cell where they differ is asked, not guessed:
# that is the only thing that exposes two misreads cancelling inside a nine, which the sum checks cannot see.
if [ "${EXTRACT_READS:-2}" = "1" ]; then
  python3 harness/extract.py "$img" "out/$name.json"
  decide_args=""   # a row read once is at most ACCEPT_WITH_FLAG
else
  python3 harness/extract.py --pair "$img" "out/$name.a.json" "out/$name.b.json"
  echo; echo "== double read"
  ./gradlew -q :core:cli --args="merge out/$name.a.json out/$name.b.json" > "out/$name.json"
  decide_args=""
fi
echo; echo "== validation"
./gradlew -q :core:cli --args="validate out/$name.json"
./gradlew -q :core:cli --args="decide out/$name.json $decide_args" > "out/$name.decisions.json"
echo; echo "== decisions (ACCEPT / ACCEPT_WITH_FLAG / ASK)"
python3 - "out/$name.decisions.json" <<'PY'
import json, sys
for d in json.load(open(sys.argv[1])):
    print(f"{d['player']}: {d['decision']}")
    for q in d["questions"]:
        print(f"   ask: {q['reason']}" + (f"  options={q['options']}" if q.get('options') else ""))
    for n in d["notes"]:
        print(f"   note: {n}")
PY
if [ -n "$truth" ]; then
  echo; echo "== accuracy against $truth"
  python3 harness/eval.py "$truth" "out/$name.json" "out/$name.decisions.json"
  if [ -f "out/$name.a.json" ]; then
    echo; echo "== each reading alone (do the two make the same mistakes?)"
    python3 harness/eval.py --readings "$truth" "out/$name.a.json" "out/$name.b.json"
  fi
fi
