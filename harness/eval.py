#!/usr/bin/env python3
"""Cell-level accuracy of an extraction against a truth file.
    python3 harness/eval.py truth/santander.json out/santander.json
Compares strokes, putts, marks and printed totals per player (players matched by order).

With a third argument (output of `gradle :core:cli --args="decide out/card.json"` saved to a file) it also reports
the number that matters: rows registered without asking (ACCEPT) that contain a wrong stroke or printed figure (OUT/IN/TOTAL/HCP/NET), i.e. silent errors (wrong rows registered with only a note are counted next to it),
next to coverage (share of rows that did not need a question).
"""
import json, sys


def cells(player, course):
    """Cells keyed by hole number, not list position: a photo may show holes 7-18 where the truth has 10-18."""
    out = {}
    nums = [h["n"] for h in course["holes"]]
    for field in ("strokes", "putts", "marks", "gir", "fairway", "cumulative"):
        for i, v in enumerate(player.get(field, []) or []):
            out[f"{field}[{nums[i] if i < len(nums) else i + 1}]"] = v
    for field in ("out", "in", "total", "handicap", "net", "puttsFront", "puttsBack", "puttsTotal"):
        if field in player:
            out[field] = player[field]
    return out


SCORE_FIELDS = ("out", "in", "total", "handicap", "net")


def wrong_cells(t, p, truth_course, pred_course):
    """Score-relevant cells read wrong: every stroke and the printed OUT/IN/TOTAL/HCP/NET. A wrong printed figure registered
    silently changes the result (net, totals) just like a wrong stroke, so both count."""
    ct, cp = cells(t, truth_course), cells(p, pred_course)
    return [k for k, v in ct.items() if v is not None and (k.startswith("strokes[") or k in SCORE_FIELDS) and cp.get(k) != v]


def score(truth, pred):
    rows = []
    for t, p in zip(truth["players"], pred["players"]):
        ct, cp = cells(t, truth["course"]), cells(p, pred["course"])
        keys = [k for k, v in ct.items() if v is not None]
        ok = sum(1 for k in keys if cp.get(k) == ct[k])
        bad = [(k, ct[k], cp.get(k)) for k in keys if cp.get(k) != ct[k]]
        rows.append((t["name"], ok, len(keys), bad))
    return rows


def compare_readings(truth, a, b):
    """Wrong stroke cells of each reading alone, and how many are shared. Shared ones are invisible to double reading."""
    def wrong(read):
        out = set()
        for t, p in zip(truth["players"], read["players"]):
            ct, cp = cells(t, truth["course"]), cells(p, read["course"])
            out |= {(t["name"], k) for k, v in ct.items() if k.startswith("strokes[") and v is not None and cp.get(k) != v}
        return out
    wa, wb = wrong(a), wrong(b)
    total = sum(1 for t in truth["players"] for x in t["strokes"] if x is not None)
    print(f"reading A: {len(wa)} wrong stroke cells of {total}; reading B: {len(wb)}")
    print(f"wrong in both: {len(wa & wb)} (invisible to double reading); only A: {len(wa - wb)}, only B: {len(wb - wa)}")
    for who, cell in sorted(wa & wb):
        print(f"   both wrong: {who} {cell}")


if __name__ == "__main__":
    if len(sys.argv) == 5 and sys.argv[1] == "--readings":
        compare_readings(json.load(open(sys.argv[2])), json.load(open(sys.argv[3])), json.load(open(sys.argv[4])))
        sys.exit(0)
    if len(sys.argv) not in (3, 4):
        sys.exit(__doc__)
    truth, pred = (json.load(open(a)) for a in sys.argv[1:3])
    decisions = json.load(open(sys.argv[3])) if len(sys.argv) == 4 else None
    tot_ok = tot = 0
    for name, ok, n, bad in score(truth, pred):
        tot_ok += ok; tot += n
        print(f"{name}: {ok}/{n} cells ({100 * ok / max(n, 1):.1f}%)")
        for k, want, got in bad[:10]:
            print(f"   {k}: truth={want} read={got}")
    print(f"TOTAL {tot_ok}/{tot} ({100 * tot_ok / max(tot, 1):.1f}%)")
    sk = [(sum(1 for k, v in cells(t, truth["course"]).items() if k.startswith("strokes[") and v is not None
               and cells(p, pred["course"]).get(k) == v),
           sum(1 for k, v in cells(t, truth["course"]).items() if k.startswith("strokes[") and v is not None))
          for t, p in zip(truth["players"], pred["players"])]
    print(f"STROKES {sum(a for a, _ in sk)}/{sum(b for _, b in sk)} ({100 * sum(a for a, _ in sk) / max(sum(b for _, b in sk), 1):.1f}%)")
    if decisions:
        by = {d["player"]: d for d in decisions}
        silent = asked = noted = 0
        for t, p in zip(truth["players"], pred["players"]):
            d = by.get(p["name"])
            if d is None:
                continue
            if d["decision"] == "ASK":
                asked += 1
            elif wrong_cells(t, p, truth["course"], pred["course"]):
                if d["decision"] == "ACCEPT":
                    silent += 1
                elif d["decision"] == "ACCEPT_WITH_FLAG":
                    noted += 1
        n = len(decisions)
        extra = f" (+{noted} wrong but registered with only a note)" if noted else ""
        print(f"SILENT ERRORS {silent}/{n} rows{extra}, asked {asked}/{n} (coverage {100 * (n - asked) / max(n, 1):.0f}%)")
