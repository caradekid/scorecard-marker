#!/usr/bin/env python3
"""Does the reader's photo judgement separate wrong rows from right ones?

    python3 harness/quality_report.py [pattern]      (reads truth/, out/<name>.json and out/<name>.decisions.json)

One line per legibility the merged card carries (GOOD, FAIR, POOR, or "none" for readings made before the field existed):
rows, rows with a wrong scored cell, how they were decided, and the rows asked ONLY because the reader doubts the whole row
(code ROW_DOUBTED), split into wrong and right. That last pair is the question this report exists for: if rows doubted as a
whole are always right when the photo is GOOD, the rule could be relaxed there; if some are wrong, it must stay.
This is evidence to look at, not a rule: nothing in the policy reads the field yet.
"""
import fnmatch, glob, json, os, sys

sys.path.insert(0, os.path.dirname(__file__))
from eval import wrong_cells  # noqa: E402

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), ".."))
ORDER = ["GOOD", "FAIR", "POOR", "none"]


def tally(cards):
    """cards: iterable of (truth, merged card, decisions). Returns {legibility: counters}."""
    g = {}
    for truth, pred, dec in cards:
        leg = (pred.get("imageQuality") or {}).get("legibility", "none")
        a = g.setdefault(leg, dict(photos=0, rows=0, wrong=0, ACCEPT=0, ACCEPT_WITH_FLAG=0, ASK=0, silent=0,
                                   doubt_only_wrong=0, doubt_only_right=0))
        a["photos"] += 1
        by = {d["player"]: d for d in dec}
        for t, p in zip(truth["players"], pred["players"]):
            d = by.get(p["name"])
            if d is None:
                continue
            wrong = bool(wrong_cells(t, p, truth["course"], pred["course"]))
            a["rows"] += 1
            a["wrong"] += wrong
            a[d["decision"]] += 1
            if wrong and d["decision"] == "ACCEPT":
                a["silent"] += 1
            codes = {q.get("code") for q in d["questions"]}
            if d["decision"] == "ASK" and codes == {"ROW_DOUBTED"}:
                a["doubt_only_wrong" if wrong else "doubt_only_right"] += 1
    return g


def load(pattern="*"):
    for tp in sorted(glob.glob(os.path.join(ROOT, "truth", "*.json"))):
        name = os.path.basename(tp)[:-5]
        op, dp = (os.path.join(ROOT, "out", name + s) for s in (".json", ".decisions.json"))
        if fnmatch.fnmatch(name, pattern) and os.path.exists(op) and os.path.exists(dp):
            yield tuple(json.load(open(x)) for x in (tp, op, dp))


def main():
    g = tally(load(sys.argv[1] if len(sys.argv) > 1 else "*"))
    if not g:
        print("QUALITY nothing scored yet")
        return
    for leg in ORDER:
        a = g.get(leg)
        if a:
            print(f"QUALITY {leg:<5} {a['photos']:>3} photos {a['rows']:>4} rows | wrong {a['wrong']:>3} | ACCEPT {a['ACCEPT']} FLAG {a['ACCEPT_WITH_FLAG']} "
                  f"ASK {a['ASK']} | SILENT {a['silent']} | asked only for whole-row doubt: {a['doubt_only_wrong']} wrong, {a['doubt_only_right']} right")
    if set(g) == {"none"}:
        print("QUALITY these readings were made before the reader reported imageQuality: read the photos again to fill it")
    if any("code" not in q for _, _, dec in load(sys.argv[1] if len(sys.argv) > 1 else "*") for d in dec for q in d["questions"]):
        print("QUALITY some decision files have no codes: run harness/redecide.sh first")


if __name__ == "__main__":
    main()
