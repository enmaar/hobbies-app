#!/usr/bin/env python3
"""Makes the app's small Lottie animations (self-made, so no licence strings attached).

Run:  python3 scripts/make_lottie.py
Writes app/src/main/assets/fx/*.json. Each one is 200x200 at 60 fps and about 1.2 s long.
Only simple Lottie features are used (shape layers, rect/ellipse/star/path, fill, stroke,
trim paths, animated transforms) so they play the same on every phone.
"""
import json
import math
import os

FR = 60
W = H = 200
OUT = os.path.join(os.path.dirname(__file__), "..", "app", "src", "main", "assets", "fx")

EASE_OUT = ({"x": [0.2], "y": [1]}, {"x": [0.4], "y": [0]})
EASE_IN_OUT = ({"x": [0.5], "y": [1]}, {"x": [0.5], "y": [0]})
BOUNCE = ({"x": [0.3], "y": [1.5]}, {"x": [0.5], "y": [0]})  # a little overshoot


def hexc(h, a=1.0):
    h = h.lstrip("#")
    return [int(h[i:i + 2], 16) / 255 for i in (0, 2, 4)] + [a]


def static(v):
    return {"a": 0, "k": v}


def anim(keys, ease=EASE_OUT):
    """keys: list of (frame, value). Values may be numbers or lists."""
    k = []
    for n, (t, v) in enumerate(keys):
        v = v if isinstance(v, list) else [v]
        kf = {"t": t, "s": v}
        if n < len(keys) - 1:
            kf["i"], kf["o"] = ease[0], ease[1]
        k.append(kf)
    return {"a": 1, "k": k}


def ks(p=(100, 100), a=(0, 0), s=100, r=0, o=100):
    def wrap(v, dims):
        if isinstance(v, dict):
            return v
        if dims == 1:
            return static(v)
        if isinstance(v, (int, float)):
            v = [v, v, 100]  # a plain number is a scale
        v = list(v)
        if len(v) == 2:
            v.append(0)
        return static(v)
    return {"o": wrap(o, 1), "r": wrap(r, 1), "p": wrap(p, 3), "a": wrap(a, 3), "s": wrap(s, 3)}


def tr(p=(0, 0), s=100, r=0, o=100, a=(0, 0)):
    def w(v):
        return v if isinstance(v, dict) else static(v if not isinstance(v, tuple) else list(v))
    return {"ty": "tr", "p": w(p), "a": w(a), "s": w([s, s] if isinstance(s, (int, float)) else s),
            "r": w(r), "o": w(o), "sk": static(0), "sa": static(0)}


def fill(color, o=100):
    return {"ty": "fl", "c": static(color), "o": o if isinstance(o, dict) else static(o), "r": 1}


def stroke(color, w=6, o=100):
    return {"ty": "st", "c": static(color), "o": o if isinstance(o, dict) else static(o), "w": static(w), "lc": 2, "lj": 2, "ml": 4}


def rect(w, h, r=0, p=(0, 0)):
    return {"ty": "rc", "d": 1, "s": static([w, h]), "p": static(list(p)), "r": static(r)}


def ellipse(w, h=None, p=(0, 0)):
    size = w if isinstance(w, dict) else static([w, h if h is not None else w])
    return {"ty": "el", "d": 1, "s": size, "p": static(list(p))}


def star(points, outer, inner, p=(0, 0)):
    return {"ty": "sr", "sy": 1, "d": 1, "pt": static(points), "p": static(list(p)), "r": static(0),
            "ir": static(inner), "is": static(0), "or": static(outer), "os": static(0)}


def path(pts, closed=True):
    z = [[0, 0] for _ in pts]
    return {"ty": "sh", "ks": static({"i": z, "o": z, "v": [list(p) for p in pts], "c": closed})}


def trim(end, start=None):
    return {"ty": "tm", "s": start if start else static(0), "e": end, "o": static(0), "m": 1}


def group(*items, transform=None):
    return {"ty": "gr", "it": list(items) + [transform or tr()]}


_ind = [0]


def layer(name, shapes, ip=0, op=None, **k):
    _ind[0] += 1
    return {"ddd": 0, "ind": _ind[0], "ty": 4, "nm": name, "sr": 1, "ks": ks(**k), "ao": 0,
            "shapes": shapes, "ip": ip, "op": op if op is not None else 999, "st": 0, "bm": 0}


def comp(name, op, layers):
    for l in layers:
        l["op"] = min(l["op"], op)
    # Lottie draws the first layer on top.
    return {"v": "5.7.4", "fr": FR, "ip": 0, "op": op, "w": W, "h": H, "nm": name, "ddd": 0, "assets": [], "layers": layers}


def burst_sparkles(n, color, start, dist, size=9, dur=40, center=(100, 100), spin=True, offset=0.0):
    """Little stars that fly out from the centre and fade."""
    out = []
    for i in range(n):
        ang = offset + i * 2 * math.pi / n
        ex, ey = center[0] + dist * math.cos(ang), center[1] + dist * math.sin(ang)
        out.append(layer(
            f"spark{i}", [group(star(4, size, size * 0.38), fill(color))],
            ip=start, p=anim([(start, [center[0], center[1], 0]), (start + dur, [ex, ey, 0])]),
            s=anim([(start, [20, 20, 100]), (start + dur * 0.35, [120, 120, 100]), (start + dur, [40, 40, 100])]),
            r=anim([(start, 0), (start + dur, 180 if spin else 0)]),
            o=anim([(start, 100), (start + dur * 0.6, 100), (start + dur, 0)]),
        ))
    return out


def ring(color, start, end_size, dur=30, width=5, center=(100, 100)):
    return layer("ring", [group(ellipse(anim([(start, [10, 10]), (start + dur, [end_size, end_size])])), stroke(color, width))],
                 ip=start, p=center, o=anim([(start, 90), (start + dur, 0)]))


# --------------------------------------------------------------------------------------------- chest

def chest():
    op = 78
    gold, wood, dark, band = hexc("FFD27A"), hexc("A0612E"), hexc("6B3A17"), hexc("E3B04B")
    layers = []
    layers += burst_sparkles(7, gold, 26, 78, size=8, dur=40, center=(100, 92), offset=-math.pi / 2 - 1.2)
    # coins popping up
    for i, dx in enumerate((-26, 0, 26)):
        s = 24 + i * 3
        layers.append(layer(f"coin{i}", [group(ellipse(18), fill(gold), stroke(hexc("B8801F"), 3))], ip=s,
                            p=anim([(s, [100, 100, 0]), (s + 18, [100 + dx, 46, 0]), (s + 40, [100 + dx * 1.3, 70, 0])]),
                            o=anim([(s, 100), (s + 30, 100), (s + 40, 0)])))
    # lid: hinge at the back edge, swings open
    lid = group(rect(92, 26, 6, (0, -13)), fill(wood), stroke(dark, 4))
    lid_band = group(rect(14, 26, 2, (0, -13)), fill(band))
    layers.append(layer("lid", [lid_band, lid], p=anim([(0, [128, 88, 0]), (8, [146, 82, 0]), (14, [146, 88, 0])], BOUNCE),
                        a=(46, 0), r=anim([(0, 0), (14, 0), (24, 40), (op, 36)], BOUNCE),
                        s=anim([(0, [60, 60, 100]), (12, [100, 100, 100])], BOUNCE)))
    # glow coming out of the open chest
    layers.append(layer("glow", [group(ellipse(70, 40), fill(hexc("FFE9A8", 1)))], ip=16, p=(100, 90),
                        s=anim([(16, [10, 10, 100]), (30, [130, 130, 100]), (op, [110, 110, 100])]),
                        o=anim([(16, 0), (24, 80), (op, 30)])))
    body = group(rect(92, 52, 8, (0, 26)), fill(wood), stroke(dark, 4))
    body_band = group(rect(14, 52, 2, (0, 26)), fill(band))
    lock = group(rect(14, 16, 3, (0, 14)), fill(gold), stroke(dark, 2))
    layers.append(layer("body", [lock, body_band, body], p=(100, 88),
                        s=anim([(0, [60, 60, 100]), (12, [100, 100, 100]), (16, [104, 96, 100]), (22, [100, 100, 100])], BOUNCE)))
    return comp("chest", op, layers)


# --------------------------------------------------------------------------------------------- level up

def level_up():
    op = 78
    gold, light = hexc("FFD27A"), hexc("FFF4D6")
    arrow = path([(0, -46), (36, -6), (14, -6), (14, 40), (-14, 40), (-14, -6), (-36, -6)])
    layers = [
        layer("arrow", [group(arrow, fill(gold), stroke(light, 4))],
              p=anim([(0, [100, 150, 0]), (18, [100, 96, 0]), (40, [100, 100, 0]), (op, [100, 94, 0])], BOUNCE),
              s=anim([(0, [40, 40, 100]), (18, [112, 112, 100]), (30, [100, 100, 100])], BOUNCE),
              o=anim([(0, 0), (8, 100)])),
    ]
    layers += burst_sparkles(8, light, 14, 82, size=9, dur=42)
    layers += burst_sparkles(6, gold, 22, 60, size=6, dur=36, offset=0.4)
    layers.append(ring(gold, 12, 190, dur=32, width=6))
    layers.append(ring(light, 22, 150, dur=30, width=3))
    return comp("level_up", op, layers)


# --------------------------------------------------------------------------------------------- boss kill

def boss_kill():
    op = 78
    red, white, dark = hexc("FF5A7A"), hexc("FFFFFF"), hexc("7A1F35")
    layers = []
    # two slashes drawn across, one after the other
    for i, (a, b, s) in enumerate((((40, 40), (160, 160), 4), ((160, 40), (40, 160), 14))):
        layers.append(layer(f"slash{i}", [group(path([a, b], closed=False), trim(anim([(s, 0), (s + 9, 100)])), stroke(white, 9))], ip=s,
                            p=(0, 0), o=anim([(s, 100), (s + 30, 100), (s + 44, 0)])))
    layers.append(ring(red, 22, 200, dur=30, width=8))
    # shards flying away
    for i in range(10):
        ang = i * 2 * math.pi / 10 + 0.2
        d = 70 + (i % 3) * 12
        s = 22
        layers.append(layer(f"shard{i}", [group(path([(0, -8), (6, 6), (-6, 6)]), fill(red if i % 2 else white))], ip=s,
                            p=anim([(s, [100, 100, 0]), (s + 36, [100 + d * math.cos(ang), 100 + d * math.sin(ang), 0])]),
                            r=anim([(s, 0), (s + 36, 240)]), o=anim([(s, 100), (s + 24, 100), (s + 36, 0)])))
    # the boss "core" cracks and pops
    layers.append(layer("core", [group(ellipse(64), fill(dark), stroke(red, 5))], p=(100, 100),
                        s=anim([(0, [100, 100, 100]), (6, [92, 108, 100]), (14, [108, 92, 100]), (22, [130, 130, 100]), (30, [0, 0, 100])]),
                        o=anim([(0, 100), (22, 100), (30, 0)])))
    return comp("boss_kill", op, layers)


# --------------------------------------------------------------------------------------------- streak flame

def flame():
    op = 72
    outer, mid, core = hexc("FF6B3D"), hexc("FFA94D"), hexc("FFE08A")

    def drop(h, w):
        # a flame shape: rounded bottom, pointy top
        return {"ty": "sh", "ks": static({
            "v": [[0, -h], [w, h * 0.25], [0, h * 0.6], [-w, h * 0.25]],
            "i": [[0, 0], [w * 0.1, -h * 0.55], [w * 0.6, 0], [0, h * 0.35]],
            "o": [[0, 0], [0, h * 0.35], [-w * 0.6, 0], [-w * 0.1, -h * 0.55]],
            "c": True})}

    flick = lambda a, b: anim([(0, [100, 70, 100]), (10, [a, b, 100]), (22, [96, 104, 100]), (34, [104, 98, 100]), (48, [98, 106, 100]), (op, [100, 100, 100])], BOUNCE)
    layers = []
    for i, dx in enumerate((-18, 10, 24, -6)):
        s = 6 + i * 12
        layers.append(layer(f"ember{i}", [group(ellipse(7), fill(core))], ip=s,
                            p=anim([(s, [100 + dx * 0.4, 120, 0]), (s + 34, [100 + dx, 40, 0])]), o=anim([(s, 100), (s + 34, 0)])))
    layers.append(layer("core", [group(drop(26, 14), fill(core))], p=(100, 128), a=(0, 0), s=flick(106, 112)))
    layers.append(layer("mid", [group(drop(44, 24), fill(mid))], p=(100, 126), s=flick(104, 110)))
    layers.append(layer("outer", [group(drop(62, 36), fill(outer))], p=(100, 124), s=flick(108, 104),
                        o=anim([(0, 0), (8, 100)])))
    return comp("flame", op, layers)


# --------------------------------------------------------------------------------------------- home

def home():
    op = 78
    wall, roof, door, win, green = hexc("F3E3C3"), hexc("E0645A"), hexc("8A5A3B"), hexc("FFE08A"), hexc("9BE38B")
    house = [
        group(rect(18, 26, 3, (0, 31)), fill(door)),
        group(rect(16, 16, 2, (-24, 12)), fill(win)),
        group(rect(16, 16, 2, (24, 12)), fill(win)),
        group(rect(86, 62, 4, (0, 13)), fill(wall)),
        group(path([(-56, -16), (0, -58), (56, -16)]), fill(roof)),
        group(rect(12, 22, 1, (28, -42)), fill(roof)),
    ]
    layers = burst_sparkles(8, green, 18, 84, size=9, dur=40)
    layers.append(ring(green, 14, 190, dur=30, width=6))
    layers.append(layer("house", house, p=anim([(0, [100, 150, 0]), (16, [100, 104, 0]), (26, [100, 108, 0])], BOUNCE),
                        s=anim([(0, [30, 30, 100]), (16, [112, 112, 100]), (28, [100, 100, 100])], BOUNCE),
                        o=anim([(0, 0), (6, 100)])))
    return comp("home", op, layers)


if __name__ == "__main__":
    os.makedirs(OUT, exist_ok=True)
    for name, fn in (("chest", chest), ("level_up", level_up), ("boss_kill", boss_kill), ("flame", flame), ("home", home)):
        _ind[0] = 0
        with open(os.path.join(OUT, f"{name}.json"), "w") as f:
            json.dump(fn(), f, separators=(",", ":"))
        print("wrote", name)
