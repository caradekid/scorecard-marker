#!/usr/bin/env python3
"""One step: a scorecard photo in, the decision per player out.

    python3 harness/decide.py card.jpg            decisions and the questions to ask
    python3 harness/decide.py --json card.jpg     the same answer as POST /v1/decide (docs/INTEGRATION.md)

Reads the photo twice with extract.py (two model calls), then the Kotlin core decides. Writes no files.
"""
import json, os, subprocess, sys, tempfile

from extract import extract_pair

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
JAR = os.path.join(ROOT, "core", "build", "libs", "scorecard-service.jar")


def build() -> None:
    """Before the model calls, so a missing Java or a broken build costs nothing."""
    done = subprocess.run([os.path.join(ROOT, "gradlew"), "-q", ":core:serviceJar"], cwd=ROOT, stdout=sys.stderr)
    if done.returncode != 0:
        sys.exit("The Kotlin build failed, so the photo was not read. It needs Java 17 or later.")


def decide(readings: list) -> dict:
    java = os.path.join(os.environ["JAVA_HOME"], "bin", "java") if os.environ.get("JAVA_HOME") else "java"
    with tempfile.TemporaryDirectory() as tmp:  # the readings hold players' names: do not leave them behind
        path = os.path.join(tmp, "request.json")
        with open(path, "w", encoding="utf-8") as f:
            json.dump({"readings": readings}, f)
        done = subprocess.run([java, "-Dfile.encoding=UTF-8", "-Dstdout.encoding=UTF-8", "-jar", JAR, "request", path],
                              capture_output=True, encoding="utf-8")
    if done.returncode != 0:
        sys.exit(done.stderr.strip() or "The decision step failed.")
    return json.loads(done.stdout)


def report(response: dict) -> str:
    lines = []
    for row in response["decisions"]:
        lines.append(f"{row['player']}: {row['decision']}")
        for q in row["questions"]:
            holes = ", ".join(str(h) for h in q["holes"])
            line = f"  ask: {f'hole {holes}: ' if holes else ''}{q['reason']}"
            if q.get("options"):
                line += f". Options: {' or '.join(str(o) for o in q['options'])}"
            if q.get("suggestion"):
                line += ". Suggested, not applied: " + ", ".join(f"hole {h} = {v}" for h, v in q["suggestion"].items())
            lines.append(line)
        lines += [f"  note: {n}" for n in row["notes"]]
    return "\n".join(lines)


def main(args: list) -> None:
    as_json = "--json" in args
    args = [a for a in args if a != "--json"]
    if len(args) != 1 or args[0].startswith("-"):
        sys.exit(__doc__)
    if not os.path.isfile(args[0]):
        sys.exit(f"No such photo: {args[0]}")
    build()
    try:
        readings = list(extract_pair(args[0]))
    except RuntimeError as e:
        sys.exit(f"Reading the photo failed: {e}")
    response = decide(readings)
    print(json.dumps(response, indent=1, ensure_ascii=False) if as_json else report(response))


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8")
    main(sys.argv[1:])
