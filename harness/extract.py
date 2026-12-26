#!/usr/bin/env python3
"""Reads a golf scorecard photo with a vision model and writes JSON in the ScoreCard shape.

Two backends, same prompt and schema:
  api         Anthropic API (needs ANTHROPIC_API_KEY, billed per use). Used when the key is set.
  claude-cli  Claude Code in headless mode (`claude -p`), which runs on your Claude subscription: no API key.
              Used when there is no key and `claude` is on the PATH. Force one with EXTRACT_BACKEND.

Readings need a key or a logged-in Claude Code, so the tests never call a model.
Usage:
    python3 harness/extract.py fixtures/card.jpg out/card.json                       one reading
    python3 harness/extract.py --pair fixtures/card.jpg out/a.json out/b.json        two independent readings
Then validate with: ./gradlew -q :core:cli --args="validate out/card.json"
"""
import base64, json, mimetypes, os, re, shutil, subprocess, sys

MODEL = os.environ.get("EXTRACT_MODEL", "claude-sonnet-5-5")

RULES = """Rules:
- Copy what is written. Never change a number so that sums work out: another program checks the sums.
- If a digit is ambiguous, put your best reading in `strokes` and the other plausible readings in `alternatives` for that hole.
- Use null for a blank or illegible cell.
- Record circles or squares around scores as marks, and say in `markConvention` what this card seems to mean by them (or leave it empty if unclear).
- Copy printed OUT, IN, TOTAL, handicap and NET exactly as printed, even if they look wrong.
- Give `confidence` per stroke cell from 0 to 1. Use below 0.9 whenever a digit is ambiguous, overwritten or struck out.
- Lists are aligned to the holes in `course.holes`, hole 1 first.
- Fill `imageQuality` for the photo as a whole: `legibility` GOOD (every digit is clear), FAIR (some digits take effort) or POOR (you could not read parts of it with certainty), and `issues` with what gets in the way. This is separate from the per-cell `confidence`, which you keep giving as before."""

PROMPT = "Transcribe this golf scorecard. Return it only through the tool.\n" + RULES

# Second, independent reading: same card, same schema, but a different way of looking at it, so that a slip in one
# reading is unlikely to repeat in the other. Two misreads that cancel inside a nine pass every sum check; a cell where
# the two readings differ does not.
PROMPT_B = ("Transcribe this golf scorecard. Return it only through the tool.\n"
            "Read it in an unusual order on purpose: first the par row, then the scores one hole at a time starting at hole 18 "
            "and going back to hole 1 (all players for each hole), and the printed OUT, IN and TOTAL last. "
            "Look at each digit on its own. Return the lists in normal order, hole 1 first.\n" + RULES)

LEGIBILITY = ["GOOD", "FAIR", "POOR"]
ISSUES = ["BLUR", "LOW_RESOLUTION", "GLARE", "SHADOW", "CROPPED", "ANGLE", "OCCLUDED"]

TOOL = {
    "name": "record_scorecard",
    "description": "Structured transcription of one scorecard",
    "input_schema": {
        "type": "object",
        "required": ["id", "course", "players", "imageQuality"],
        "properties": {
            "id": {"type": "string"},
            "course": {"type": "object", "required": ["name", "holes"], "properties": {
                "name": {"type": "string"},
                "holes": {"type": "array", "items": {"type": "object", "required": ["n", "par"], "properties": {
                    "n": {"type": "integer"}, "par": {"type": "integer"}, "si": {"type": ["integer", "null"]}}}}}},
            "markConvention": {"type": "object", "additionalProperties": {
                "type": "string", "enum": ["UNDER_PAR", "BOGEY", "DOUBLE_OR_WORSE", "OVER_PAR"]}},
            "players": {"type": "array", "items": {"type": "object", "required": ["name", "strokes"], "properties": {
                "name": {"type": "string"},
                "strokes": {"type": "array", "items": {"type": ["integer", "null"]}},
                "alternatives": {"type": "array", "items": {"type": "array", "items": {"type": "integer"}}},
                "confidence": {"type": "array", "items": {"type": ["number", "null"]}},
                "marks": {"type": "array", "items": {"type": ["string", "null"], "enum": ["CIRCLE", "DOUBLE_CIRCLE", "SQUARE", "DOUBLE_SQUARE", None]}},
                "putts": {"type": "array", "items": {"type": ["integer", "null"]}},
                "gir": {"type": "array", "items": {"type": ["boolean", "null"]}},
                "fairway": {"type": "array", "items": {"type": ["boolean", "null"]}},
                "cumulative": {"type": "array", "items": {"type": ["integer", "null"]}},
                "out": {"type": ["integer", "null"]}, "in": {"type": ["integer", "null"]},
                "total": {"type": ["integer", "null"]}, "handicap": {"type": ["integer", "null"]},
                "net": {"type": ["integer", "null"]},
                "puttsFront": {"type": ["integer", "null"]}, "puttsBack": {"type": ["integer", "null"]},
                "puttsTotal": {"type": ["integer", "null"]}}}},
            "notes": {"type": "array", "items": {"type": "string"}},
            "imageQuality": {"type": "object", "required": ["legibility"], "properties": {
                "legibility": {"type": "string", "enum": LEGIBILITY},
                "issues": {"type": "array", "items": {"type": "string", "enum": ISSUES}}}},
        },
    },
}


def normalise(card: dict) -> dict:
    """Keeps `imageQuality` inside what the Kotlin core accepts, whatever the model wrote: an unknown legibility drops the
    field (the core then knows nothing, which is true), an unknown issue is dropped."""
    q = card.get("imageQuality")
    if q is None:
        return card
    leg = str(q.get("legibility", "")).strip().upper() if isinstance(q, dict) else ""
    if leg not in LEGIBILITY:
        card.pop("imageQuality")
        return card
    raw = q.get("issues") if isinstance(q.get("issues"), list) else []
    issues = [i for i in dict.fromkeys(str(x).strip().upper().replace(" ", "_") for x in raw) if i in ISSUES]
    card["imageQuality"] = {"legibility": leg, "issues": issues}
    return card


def extract_cli(image_path: str, prompt_text: str = PROMPT, model: str = "") -> dict:
    """Same job through `claude -p`, using the logged-in subscription."""
    path = os.path.abspath(image_path)
    prompt = (f"Use the Read tool to open the image file at {path}. It is a golf scorecard.\n\n{prompt_text}\n\n"
              "Reply with only the JSON object that follows the schema, no other text.")
    cmd = ["claude", "-p", prompt, "--output-format", "json", "--json-schema", json.dumps(TOOL["input_schema"]),
           "--allowedTools", "Read", "--add-dir", os.path.dirname(path)]
    model = model or os.environ.get("EXTRACT_MODEL", "")
    if model:
        cmd += ["--model", model]
    out = subprocess.run(cmd, capture_output=True, text=True, timeout=600)
    try:
        envelope = json.loads(out.stdout)
    except json.JSONDecodeError:
        raise RuntimeError(f"claude -p did not return JSON (exit {out.returncode}): {out.stdout[:300]} {out.stderr[:300]}")
    if envelope.get("is_error"):
        raise RuntimeError(f"claude -p error: {envelope.get('result')}")
    if isinstance(envelope.get("structured_output"), dict):
        return envelope["structured_output"]
    text = envelope.get("result", "")
    text = re.sub(r"^```(?:json)?|```$", "", text.strip(), flags=re.M).strip()
    start, end = text.find("{"), text.rfind("}")
    if start < 0 or end < start:
        raise RuntimeError(f"no JSON object in the reply: {text[:300]}")
    return json.loads(text[start:end + 1])


def extract(image_path: str, prompt_text: str = PROMPT, model: str = "") -> dict:
    return normalise(_extract(image_path, prompt_text, model))


def _extract(image_path: str, prompt_text: str = PROMPT, model: str = "") -> dict:
    backend = os.environ.get("EXTRACT_BACKEND") or ("api" if os.environ.get("ANTHROPIC_API_KEY") else "claude-cli")
    if backend == "claude-cli":
        if not shutil.which("claude"):
            sys.exit("No ANTHROPIC_API_KEY and no `claude` command found. Install Claude Code or set the key.")
        print("backend: claude-cli (your Claude subscription, no API key)", file=sys.stderr)
        return extract_cli(image_path, prompt_text, model)
    print("backend: api", file=sys.stderr)
    import anthropic  # pip install anthropic

    media = mimetypes.guess_type(image_path)[0] or "image/jpeg"
    data = base64.standard_b64encode(open(image_path, "rb").read()).decode()
    client = anthropic.Anthropic()
    msg = client.messages.create(
        model=model or MODEL, max_tokens=4096, tools=[TOOL],
        tool_choice={"type": "tool", "name": TOOL["name"]},
        messages=[{"role": "user", "content": [
            {"type": "image", "source": {"type": "base64", "media_type": media, "data": data}},
            {"type": "text", "text": prompt_text}]}],
    )
    for block in msg.content:
        if block.type == "tool_use":
            return block.input
    raise RuntimeError("model returned no tool call")


def extract_pair(image_path: str) -> tuple:
    """Two independent readings, run in parallel. EXTRACT_MODEL_B can pick another model for the second one."""
    from concurrent.futures import ThreadPoolExecutor
    with ThreadPoolExecutor(max_workers=2) as pool:
        a = pool.submit(extract, image_path, PROMPT)
        b = pool.submit(extract, image_path, PROMPT_B, os.environ.get("EXTRACT_MODEL_B", ""))
        return a.result(), b.result()


def write(obj: dict, path: str) -> None:
    os.makedirs(os.path.dirname(path) or ".", exist_ok=True)
    json.dump(obj, open(path, "w"), indent=1, ensure_ascii=False)
    print("wrote", path)


if __name__ == "__main__":
    args = sys.argv[1:]
    try:
        if len(args) == 4 and args[0] == "--pair":
            a, b = extract_pair(args[1])
            write(a, args[2]); write(b, args[3])
        elif len(args) == 2:
            write(extract(args[0]), args[1])
        else:
            sys.exit(__doc__)
    except RuntimeError as e:
        sys.exit(f"extraction failed: {e}")
