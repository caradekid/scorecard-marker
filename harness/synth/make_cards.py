#!/usr/bin/env python3
"""Synthetic scorecard photos with an exact truth file, to measure the reader on many cards.

Not AI image generation: the numbers are invented first (so the truth is exact), the card is drawn with code, the digits are
drawn stroke by stroke with random slant, wobble and sloppiness (a handwriting-like imitation, not real handwriting), and the
page is then degraded like a phone photo (rotation, perspective, blur, shadow, noise, JPEG).

What it measures: how the reader copes with layout, light and geometry. What it does NOT measure: real handwriting. Use real
photos for that.

    pip install pillow numpy
    python3 harness/synth/make_cards.py --n 20 --difficulty medium --seed 1
Writes fixtures/synth-<difficulty>-<seed>-<k>.jpg and truth/synth-<difficulty>-<seed>-<k>.json (both git-ignored).
Then run harness/run_all.sh.
"""
import argparse, io, json, math, os, random
import numpy as np
from PIL import Image, ImageDraw, ImageFilter, ImageFont

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))

# ---------------------------------------------------------------- handwriting-like digits
# Strokes in a unit box (x right, y down). "s" = smooth curve through the points, "p" = straight segments.
GLYPHS = {
    "0": [[("s", [(.5, 0), (.15, .15), (.05, .5), (.15, .85), (.5, 1), (.85, .85), (.95, .5), (.85, .15), (.5, 0)])]],
    "1": [[("p", [(.3, .25), (.55, 0), (.55, 1)])], [("p", [(.3, .25), (.55, 0), (.55, 1)]), ("p", [(.25, 1), (.85, 1)])]],
    "2": [[("s", [(.1, .2), (.3, .02), (.65, .02), (.9, .2), (.8, .5), (.1, 1)]), ("p", [(.1, 1), (.95, 1)])]],
    "3": [[("s", [(.1, .1), (.45, 0), (.85, .15), (.8, .4), (.4, .5)]), ("s", [(.4, .5), (.85, .6), (.9, .85), (.5, 1), (.1, .9)])]],
    "4": [[("p", [(.7, 0), (.05, .65), (.95, .65)]), ("p", [(.7, 0), (.7, 1)])],
          [("p", [(.15, 0), (.1, .6), (.9, .6)]), ("p", [(.75, .05), (.75, 1)])]],
    "5": [[("p", [(.85, 0), (.2, 0), (.15, .45)]), ("s", [(.15, .45), (.6, .35), (.9, .6), (.8, .9), (.45, 1), (.1, .9)])]],
    "6": [[("s", [(.8, .05), (.4, .2), (.12, .6), (.2, .95), (.55, 1), (.88, .8), (.75, .55), (.4, .55), (.15, .7)])]],
    "7": [[("p", [(.1, 0), (.9, 0), (.4, 1)])], [("p", [(.1, 0), (.9, 0), (.4, 1)]), ("p", [(.3, .5), (.7, .5)])]],
    "8": [[("s", [(.5, .5), (.15, .35), (.3, .02), (.7, .02), (.85, .35), (.5, .5), (.12, .7), (.25, .98), (.75, .98), (.9, .7), (.5, .5)])]],
    "9": [[("s", [(.85, .3), (.6, .02), (.25, .05), (.12, .3), (.3, .55), (.7, .5), (.85, .3)]), ("s", [(.85, .3), (.8, .7), (.45, 1)])]],
}


def catmull(points, steps=8):
    p = [points[0]] + list(points) + [points[-1]]
    out = []
    for i in range(1, len(p) - 2):
        p0, p1, p2, p3 = p[i - 1], p[i], p[i + 1], p[i + 2]
        for k in range(steps):
            t = k / steps
            out.append(tuple(0.5 * ((2 * p1[j]) + (-p0[j] + p2[j]) * t + (2 * p0[j] - 5 * p1[j] + 4 * p2[j] - p3[j]) * t * t
                                    + (-p0[j] + 3 * p1[j] - 3 * p2[j] + p3[j]) * t ** 3) for j in range(2)))
    out.append(points[-1])
    return out


def draw_glyph(d, ch, cx, cy, h, rng, sloppy, color, width):
    """Draw one digit centred at (cx, cy), height h pixels, on ImageDraw d (RGBA)."""
    strokes = rng.choice(GLYPHS[ch])
    rot = rng.gauss(0, 0.05 * sloppy)
    shear = rng.gauss(0.1, 0.1 * sloppy)
    sx = rng.uniform(0.85, 1.15)
    jit = 0.03 * sloppy
    w = h * 0.6 * sx
    cos, sin = math.cos(rot), math.sin(rot)

    def tr(pt):
        x = (pt[0] - 0.5) + shear * (0.5 - pt[1]) + rng.gauss(0, jit)
        y = (pt[1] - 0.5) + rng.gauss(0, jit)
        x, y = x * w, y * h
        return (cx + x * cos - y * sin, cy + x * sin + y * cos)

    for kind, pts in strokes:
        tp = [tr(p) for p in pts]
        line = catmull(tp) if kind == "s" else tp
        d.line(line, fill=color, width=width, joint="curve")
        for x, y in (line[0], line[-1]):
            d.ellipse([x - width / 2, y - width / 2, x + width / 2, y + width / 2], fill=color)


def write_text(img, text, box, rng, sloppy, pen, scale=3):
    """Handwrite `text` inside box=(x0,y0,x1,y1) on the RGB image."""
    x0, y0, x1, y1 = box
    bw, bh = x1 - x0, y1 - y0
    if not text.isdigit():  # names: a plain font, slightly rotated (names are not scored)
        f = font(int(bh * 0.5))
        layer = Image.new("RGBA", (int(bw), int(bh)), (0, 0, 0, 0))
        ImageDraw.Draw(layer).text((bw * 0.1, bh * 0.2), text, font=f, fill=pen[0])
        layer = layer.rotate(rng.gauss(0, 3 * sloppy), resample=Image.BICUBIC)
        img.paste(layer, (int(x0), int(y0)), layer)
        return
    h = min(bh * rng.uniform(0.5, 0.68), bw * 0.85 / max(len(text), 1) / 0.72)
    layer = Image.new("RGBA", (int(bw * scale), int(bh * scale)), (0, 0, 0, 0))
    d = ImageDraw.Draw(layer)
    adv = h * 0.78
    total = adv * (len(text) - 1)
    cx0 = bw / 2 - total / 2 + rng.gauss(0, bw * 0.03 * sloppy)
    cy = bh / 2 + rng.gauss(0, bh * 0.05 * sloppy)
    color, width = pen
    for i, ch in enumerate(text):
        draw_glyph(d, ch, (cx0 + i * adv) * scale, (cy + rng.gauss(0, 0.02 * bh * sloppy)) * scale, h * scale, rng, sloppy, color,
                   max(2, int(width * scale)))
    layer = layer.resize((int(bw), int(bh)), Image.LANCZOS)
    img.paste(layer, (int(x0), int(y0)), layer)


def wobble_loop(img, box, shape, rng, sloppy, pen):
    """A hand-drawn circle or square around a cell."""
    x0, y0, x1, y1 = box
    cx, cy = (x0 + x1) / 2, (y0 + y1) / 2
    r = min(x1 - x0, y1 - y0) * 0.42
    pts = []
    if shape == "CIRCLE":
        start = rng.uniform(0, 2 * math.pi)
        for k in range(0, 44):
            a = start + k * (2 * math.pi * 1.08 / 43)
            rr = r * (1 + 0.05 * math.sin(3 * a + 1) + rng.gauss(0, 0.015 * sloppy))
            pts.append((cx + rr * math.cos(a), cy + rr * math.sin(a)))
    else:
        o = [(-r, -r), (r, -r + rng.gauss(0, 2)), (r + rng.gauss(0, 2), r), (-r, r + rng.gauss(0, 2)), (-r + rng.gauss(0, 2), -r + 3)]
        pts = [(cx + x + rng.gauss(0, 1.2 * sloppy), cy + y + rng.gauss(0, 1.2 * sloppy)) for x, y in o]
    d = ImageDraw.Draw(img)
    d.line(pts, fill=pen[0], width=max(2, int(pen[1])), joint="curve")


# ---------------------------------------------------------------- the card
def font(size):
    for p in ("/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf", "/System/Library/Fonts/Supplemental/Arial Bold.ttf",
              "/System/Library/Fonts/Helvetica.ttc", "/Library/Fonts/Arial.ttf"):
        if os.path.exists(p):
            return ImageFont.truetype(p, size)
    return ImageFont.load_default(size)


def printed(d, text, box, size, color):
    x0, y0, x1, y1 = box
    f = font(size)
    bb = d.textbbox((0, 0), str(text), font=f)
    d.text(((x0 + x1) / 2 - (bb[0] + bb[2]) / 2, (y0 + y1) / 2 - (bb[1] + bb[3]) / 2), str(text), font=f, fill=color)


def make_data(rng, k):
    pars = [4] * 18
    for i in rng.sample(range(18), 4):
        pars[i] = 3
    for i in rng.sample([j for j in range(18) if pars[j] == 4], 4):
        pars[i] = 5
    si = rng.sample(range(1, 19), 18)
    players = []
    letters = rng.sample(["T", "H", "M", "J", "R", "A", "L", "P", "C", "D"], 4)
    for i in range(rng.choice([1, 2, 3, 4, 4])):
        skill = rng.uniform(0.2, 2.2)
        strokes = [max(1, min(10, p + int(round(rng.gauss(skill, 0.95))) if rng.random() > 0.04 else p + rng.randint(-1, 1))) for p in pars]
        players.append({"name": letters[i], "strokes": strokes,
                        "out": sum(strokes[:9]), "in": sum(strokes[9:]), "total": sum(strokes)})
    return pars, si, players


def render_card(rng, layout, pars, si, players, opts, sloppy, pen):
    """Returns (RGB card image, nothing). Boxes depend on the layout; all handwriting goes through write_text."""
    paper = tuple(int(c) for c in rng.choice([(250, 248, 240), (244, 240, 228), (255, 255, 255), (236, 244, 236), (248, 238, 224)]))
    ink = (30, 40, 120) if rng.random() < 0.5 else (170, 30, 30)
    grid = (60, 90, 140) if ink[0] < 100 else (150, 60, 60)
    np_ = len(players)
    marks = opts["marks"]
    hand = []  # (text, box, shape or None)

    def put(text, box, shape=None, pre_wrong=None):
        hand.append((str(text), box, shape, pre_wrong))

    def mark_for(i, h):
        s, p = players[i]["strokes"][h], pars[h]
        if marks and s < p:
            return "CIRCLE"
        if marks and s >= p + 2:
            return "SQUARE"
        return None

    if layout == "vertical":
        cw = [110, 70] + [100] * np_
        rows_front = list(range(9)) + ["OUT"]
        rows_back = list(range(9, 18)) + ["IN", "TOT"] + (["HCP", "NET"] if opts["net"] else [])
        rh = 62
        gap = 50
        W = 2 * sum(cw) + gap + 60
        H = 130 + rh * (max(len(rows_front), len(rows_back)) + 1) + 40
        img = Image.new("RGB", (W, H), paper)
        d = ImageDraw.Draw(img)
        for t, (rows, x0) in enumerate(((rows_front, 30), (rows_back, 30 + sum(cw) + gap))):
            y0 = 90
            xs = [x0]
            for w in cw:
                xs.append(xs[-1] + w)
            printed(d, "OUT" if t == 0 else "IN", (x0, 20, x0 + 140, 80), 34, ink)
            for j, lab in enumerate(["HOLE", "PAR"]):
                printed(d, lab, (xs[j], y0, xs[j + 1], y0 + rh), 18, ink)
            for i in range(np_):
                put(players[i]["name"], (xs[2 + i] + 8, y0 + 4, xs[3 + i] - 8, y0 + rh - 4))
            for r, lab in enumerate(rows):
                top = y0 + rh * (r + 1)
                bot = top + rh
                d.line([(x0, top), (xs[-1], top)], fill=grid, width=2)
                if isinstance(lab, int):
                    printed(d, lab + 1, (xs[0], top, xs[1], bot), 26, ink)
                    printed(d, pars[lab], (xs[1], top, xs[2], bot), 26, ink)
                    for i in range(np_):
                        b = (xs[2 + i] + 6, top + 4, xs[3 + i] - 6, bot - 4)
                        put(players[i]["strokes"][lab], b, mark_for(i, lab), opts["wrong"] and rng.random() < opts["fix"])
                else:
                    printed(d, {"OUT": "OUT", "IN": "IN", "TOT": "TOTAL", "HCP": "HCP", "NET": "NET"}[lab], (xs[0], top, xs[1], bot), 16, ink)
                    if lab in ("OUT", "IN", "TOT"):
                        printed(d, sum(pars[:9]) if lab == "OUT" else sum(pars[9:]) if lab == "IN" else sum(pars), (xs[1], top, xs[2], bot), 22, ink)
                    for i in range(np_):
                        pl = players[i]
                        val = {"OUT": pl["out"], "IN": pl["in"], "TOT": pl["total"], "HCP": pl.get("handicap"), "NET": pl.get("net")}[lab]
                        put(val, (xs[2 + i] + 6, top + 4, xs[3 + i] - 6, bot - 4))
            for x in xs:
                d.line([(x, y0), (x, y0 + rh * (len(rows) + 1))], fill=grid, width=2)
            d.line([(x0, y0 + rh * (len(rows) + 1)), (xs[-1], y0 + rh * (len(rows) + 1))], fill=grid, width=2)
    else:
        # horizontal: "stacked" = front table above back table; "wide" = one long table
        groups = [(list(range(9)), "OUT"), (list(range(9, 18)), "IN")]
        tables = [[groups[0]], [groups[1]]] if layout == "stacked" else [groups]
        cwl, cwh, cwx = 150, 86, 110
        rh = 74
        ph = 96
        extras = ["TOT"] + (["HCP", "NET"] if opts["net"] else [])
        widths = []
        for tb in tables:
            n = sum(len(g[0]) + 1 for g in tb) + (len(extras) if tb is tables[-1] else 0)
            widths.append(cwl + n * cwh)
        W = max(widths) + 60
        Hh = 40 + sum((2 + (1 if opts["si"] else 0)) * rh + np_ * ph + 50 for _ in tables)
        img = Image.new("RGB", (W, Hh), paper)
        d = ImageDraw.Draw(img)
        y = 30
        for tb in tables:
            cols = [("label", None)]
            for holes, ex in tb:
                cols += [("hole", h) for h in holes] + [(ex, None)]
            if tb is tables[-1]:
                cols += [(e, None) for e in extras]
            xs = [30]
            for c in cols:
                xs.append(xs[-1] + (cwl if c[0] == "label" else cwh))
            row_labels = ["HOLE", "PAR"] + (["SI"] if opts["si"] else [])
            top = y
            for r, lab in enumerate(row_labels):
                b0, b1 = top + r * rh, top + (r + 1) * rh
                printed(d, lab, (xs[0], b0, xs[1], b1), 22, ink)
                for j, c in enumerate(cols[1:], start=1):
                    box = (xs[j], b0, xs[j + 1], b1)
                    if c[0] == "hole":
                        text = {"HOLE": c[1] + 1, "PAR": pars[c[1]], "SI": si[c[1]]}[lab]
                        printed(d, text, box, 26, ink)
                    elif lab == "HOLE":
                        printed(d, {"TOT": "TOTAL", "HCP": "HCP", "NET": "NET"}.get(c[0], c[0]), box, 20, ink)
                    elif lab == "PAR" and c[0] in ("OUT", "IN", "TOT"):
                        printed(d, sum(pars[:9]) if c[0] == "OUT" else sum(pars[9:]) if c[0] == "IN" else sum(pars), box, 22, ink)
            ptop = top + len(row_labels) * rh
            for i in range(np_):
                b0, b1 = ptop + i * ph, ptop + (i + 1) * ph
                put(players[i]["name"], (xs[0] + 8, b0 + 6, xs[1] - 8, b1 - 6))
                for j, c in enumerate(cols[1:], start=1):
                    box = (xs[j] + 4, b0 + 5, xs[j + 1] - 4, b1 - 5)
                    pl = players[i]
                    if c[0] == "hole":
                        put(pl["strokes"][c[1]], box, mark_for(i, c[1]), opts["wrong"] and rng.random() < opts["fix"])
                    else:
                        val = {"OUT": pl["out"], "IN": pl["in"], "TOT": pl["total"], "HCP": pl.get("handicap"), "NET": pl.get("net")}[c[0]]
                        put(val, box)
            bottom = ptop + np_ * ph
            for r in range(len(row_labels) + np_ + 1):
                yy = top + r * rh if r <= len(row_labels) else ptop + (r - len(row_labels)) * ph
                d.line([(xs[0], yy), (xs[-1], yy)], fill=grid, width=2)
            for x in xs:
                d.line([(x, top), (x, bottom)], fill=grid, width=2)
            y = bottom + 50

    # handwriting on top
    for text, box, shape, fix in hand:
        if fix and text.isdigit():
            # a correction: the wrong digit struck through on the left, the right one clearly legible on the right
            x0, y0, x1, y1 = box
            mid = x0 + (x1 - x0) * 0.46
            wrong = str((int(text) % 9) + 1)
            write_text(img, wrong, (x0, y0, mid, y1), rng, sloppy, pen)
            ImageDraw.Draw(img).line([(x0 + 3, y1 - 8), (mid - 3, y0 + 8)], fill=pen[0], width=3)
            write_text(img, text, (mid, y0, x1, y1), rng, sloppy, pen)
        else:
            write_text(img, text, box, rng, sloppy, pen)
        if shape:
            wobble_loop(img, box, shape, rng, sloppy, pen)
    return img


# ---------------------------------------------------------------- the photo
DIFF = {  # rotation deg, perspective, blur px, noise sigma, sloppiness, shadow, longest side, corrections
    "easy": (2, 0.01, 0.3, 2, 0.5, 0.10, 1500, 0.0),
    "medium": (6, 0.03, 0.8, 4, 0.9, 0.25, 1200, 0.01),
    "hard": (12, 0.06, 1.4, 7, 1.4, 0.45, 900, 0.04),
}


def perspective_coeffs(src, dst):
    a = []
    for (x, y), (u, v) in zip(dst, src):
        a += [[x, y, 1, 0, 0, 0, -u * x, -u * y], [0, 0, 0, x, y, 1, -v * x, -v * y]]
    b = [c for p in src for c in p]
    return np.linalg.solve(np.array(a, dtype=float), np.array(b, dtype=float))


def photo(card, rng, diff):
    rot, persp, blur, noise, sloppy, shadow, side, _ = DIFF[diff]
    bg = rng.choice([(34, 100, 52), (120, 86, 56), (150, 150, 150), (225, 225, 220), (70, 70, 74)])
    pad = int(max(card.size) * rng.uniform(0.08, 0.22))
    W, H = card.width + 2 * pad, card.height + 2 * pad
    canvas = Image.new("RGB", (W, H), bg)
    canvas.paste(card, (pad, pad))
    # perspective: move the four corners a little
    j = persp * min(W, H)
    dst = [(rng.uniform(0, j), rng.uniform(0, j)), (W - rng.uniform(0, j), rng.uniform(0, j)),
           (W - rng.uniform(0, j), H - rng.uniform(0, j)), (rng.uniform(0, j), H - rng.uniform(0, j))]
    src = [(0, 0), (W, 0), (W, H), (0, H)]
    canvas = canvas.transform((W, H), Image.PERSPECTIVE, perspective_coeffs(src, dst), Image.BICUBIC, fillcolor=bg)
    canvas = canvas.rotate(rng.uniform(-rot, rot), resample=Image.BICUBIC, expand=True, fillcolor=bg)
    s = side / max(canvas.size)
    canvas = canvas.resize((int(canvas.width * s), int(canvas.height * s)), Image.LANCZOS)
    a = np.asarray(canvas).astype(np.float32)
    h, w = a.shape[:2]
    yy, xx = np.mgrid[0:h, 0:w]
    ang = rng.uniform(0, 2 * math.pi)
    grad = (xx / w - 0.5) * math.cos(ang) + (yy / h - 0.5) * math.sin(ang)
    a *= (1 - shadow * (grad + 0.5))[..., None] * rng.uniform(0.9, 1.05)
    if rng.random() < 0.5:  # a soft shadow band, like a hand or a phone
        cx = rng.uniform(0.2, 0.8) * w
        a *= (1 - shadow * 0.8 * np.exp(-((xx - cx) / (0.12 * w)) ** 2))[..., None]
    img = Image.fromarray(np.clip(a, 0, 255).astype(np.uint8)).filter(ImageFilter.GaussianBlur(blur))
    a = np.asarray(img).astype(np.float32) + np.random.default_rng(rng.randint(0, 10**9)).normal(0, noise, (h, w, 1))
    img = Image.fromarray(np.clip(a, 0, 255).astype(np.uint8))
    buf = io.BytesIO()
    img.save(buf, "JPEG", quality=rng.randint(55, 85))
    return Image.open(io.BytesIO(buf.getvalue()))


def build_truth(cid, rng, pars, si, players, opts):
    marks_conv = {"CIRCLE": "UNDER_PAR", "SQUARE": "DOUBLE_OR_WORSE"} if opts["marks"] else {}
    rows = []
    for p in players:
        row = {"name": p["name"], "strokes": p["strokes"], "out": p["out"], "in": p["in"], "total": p["total"]}
        if opts["marks"]:
            row["marks"] = [("CIRCLE" if s < par else "SQUARE" if s >= par + 2 else None) for s, par in zip(p["strokes"], pars)]
        if opts["net"]:
            row["handicap"], row["net"] = p["handicap"], p["net"]
        rows.append(row)
    holes = [{"n": i + 1, "par": pars[i], **({"si": si[i]} if opts["si"] else {})} for i in range(18)]
    return {"id": cid, "course": {"name": "Synthetic", "holes": holes}, "markConvention": marks_conv, "players": rows,
            "notes": ["synthetic card: numbers invented, truth exact"]}


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--n", type=int, default=10)
    ap.add_argument("--difficulty", choices=list(DIFF), default="medium")
    ap.add_argument("--seed", type=int, default=1)
    ap.add_argument("--layout", choices=["vertical", "stacked", "wide", "mixed"], default="mixed")
    a = ap.parse_args()
    os.makedirs(os.path.join(ROOT, "fixtures"), exist_ok=True)
    os.makedirs(os.path.join(ROOT, "truth"), exist_ok=True)
    for k in range(a.n):
        rng = random.Random(f"{a.seed}-{a.difficulty}-{k}")
        pars, si, players = make_data(rng, k)
        opts = {"marks": rng.random() < 0.35, "net": rng.random() < 0.4, "si": rng.random() < 0.4,
                "wrong": DIFF[a.difficulty][7] > 0, "fix": DIFF[a.difficulty][7]}
        for p in players:
            if opts["net"]:
                p["handicap"] = rng.randint(0, 30)
                p["net"] = p["total"] - p["handicap"]
        layout = rng.choice(["vertical", "stacked", "wide"]) if a.layout == "mixed" else a.layout
        sloppy = DIFF[a.difficulty][4]
        penkind = rng.choice([((25, 25, 35), 2.6), ((35, 45, 130), 2.4), ((95, 95, 100), 3.2)])  # black, blue, pencil
        card = render_card(rng, layout, pars, si, players, opts, sloppy, penkind)
        img = photo(card, rng, a.difficulty)
        cid = f"synth-{a.difficulty}-{a.seed}-{k:02d}"
        img.save(os.path.join(ROOT, "fixtures", cid + ".jpg"), quality=92)
        json.dump(build_truth(cid, rng, pars, si, players, opts), open(os.path.join(ROOT, "truth", cid + ".json"), "w"), indent=1)
        print(cid, layout, f"{len(players)} players", "marks" if opts["marks"] else "", "net" if opts["net"] else "")


if __name__ == "__main__":
    main()
