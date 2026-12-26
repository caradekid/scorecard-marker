#!/usr/bin/env python3
"""Totals across every scored photo in out/: what a single photo cannot tell you.

    python3 harness/aggregate.py            (reads truth/*.json and out/<name>.json + out/<name>.decisions.json)

Per group (real photos, synth-easy, synth-medium, synth-hard) and overall:
  rows, stroke cells right, ACCEPT / ACCEPT_WITH_FLAG / ASK counts,
  SILENT = rows that were ACCEPT with a wrong stroke or printed figure OUT/IN/TOTAL/HCP/NET (the number that matters),
  NOTED  = wrong rows registered with only a flag,
  CAUGHT = wrong rows that were asked,
  NEEDLESS = rows asked although every scored cell was right (the cost of caution),
and a 95% upper bound on the silent-error rate per row (exact binomial, "zero failures in n rows" is not "zero failure rate").
Synthetic cards measure layout, light and geometry. They do NOT measure real handwriting: keep the groups apart.
"""
import glob, json, os, re, sys
from math import comb

sys.path.insert(0, os.path.dirname(__file__))
from eval import cells, wrong_cells  # noqa: E402

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), ".."))


def upper_bound(k, n, conf=0.95):
    """Exact (Clopper-Pearson) upper bound of a binomial rate after k failures in n trials."""
    if n == 0:
        return 1.0
    if k >= n:
        return 1.0
    lo, hi = k / n, 1.0
    for _ in range(60):
        p = (lo + hi) / 2
        cdf = sum(comb(n, i) * p ** i * (1 - p) ** (n - i) for i in range(k + 1))
        if cdf > 1 - conf:
            lo = p
        else:
            hi = p
    return hi


def group_of(name):
    m = re.match(r"synth-(easy|medium|hard)-", name)
    return f"synth-{m.group(1)}" if m else "real"


def tally():
    g = {}
    missing = []
    for tp in sorted(glob.glob(os.path.join(ROOT, "truth", "*.json"))):
        name = os.path.basename(tp)[:-5]
        op, dp = (os.path.join(ROOT, "out", name + s) for s in (".json", ".decisions.json"))
        if not (os.path.exists(op) and os.path.exists(dp)):
            missing.append(name)
            continue
        truth, pred, dec = (json.load(open(x)) for x in (tp, op, dp))
        by = {d["player"]: d for d in dec}
        a = g.setdefault(group_of(name), dict(photos=0, rows=0, cells=0, right=0, ACCEPT=0, ACCEPT_WITH_FLAG=0, ASK=0,
                                              silent=0, noted=0, caught=0, needless=0, wrong_rows=0, bad_photos=[]))
        a["photos"] += 1
        for t, p in zip(truth["players"], pred["players"]):
            ct, cp = cells(t, truth["course"]), cells(p, pred["course"])
            keys = [k for k, v in ct.items() if k.startswith("strokes[") and v is not None]
            a["cells"] += len(keys)
            a["right"] += sum(1 for k in keys if cp.get(k) == ct[k])
            a["rows"] += 1
            d = by.get(p["name"])
            if d is None:
                continue
            a[d["decision"]] += 1
            wrong = bool(wrong_cells(t, p, truth["course"], pred["course"]))
            a["wrong_rows"] += wrong
            if d["decision"] == "ASK":
                a["caught" if wrong else "needless"] += 1
            elif wrong:
                a["silent" if d["decision"] == "ACCEPT" else "noted"] += 1
                if d["decision"] == "ACCEPT":
                    a["bad_photos"].append(f"{name}:{p['name']}")
    return g, missing


def line(label, a):
    ub = upper_bound(a["silent"], a["rows"])
    pct = lambda x, n: f"{100 * x / max(n, 1):.1f}%"
    return (f"{label:13} {a['photos']:3} photos {a['rows']:4} rows | strokes {a['right']}/{a['cells']} ({pct(a['right'], a['cells'])}) | "
            f"ACCEPT {a['ACCEPT']} FLAG {a['ACCEPT_WITH_FLAG']} ASK {a['ASK']} | SILENT {a['silent']} NOTED {a['noted']} "
            f"CAUGHT {a['caught']} NEEDLESS {a['needless']} | silent rate <= {100 * ub:.1f}% (95%)")


if __name__ == "__main__":
    g, missing = tally()
    if not g:
        sys.exit("No scored photos in out/. Run harness/run_all.sh first.")
    order = [k for k in ("real", "synth-easy", "synth-medium", "synth-hard") if k in g]
    tot = {k: 0 for k in next(iter(g.values())) if k != "bad_photos"}
    tot["bad_photos"] = []
    for k in order:
        print("AGGREGATE " + line(k, g[k]))
        for kk in tot:
            if kk != "bad_photos":
                tot[kk] += g[k][kk]
    if len(order) > 1:
        print("AGGREGATE " + line("ALL", tot))
    silent = [x for k in order for x in g[k]["bad_photos"]]
    if silent:
        print("AGGREGATE silent rows: " + ", ".join(silent))
    if missing:
        print(f"AGGREGATE not scored (no out/ files): {', '.join(missing)}")
