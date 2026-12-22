#!/usr/bin/env python3
"""Paid picture packs (P5-05b / P5-07b / P5-08b prep, D375): cut-outs + packs from the owner's decrypted lab pictures.

Runs only on a private machine: the pictures and the packs never enter this public repository (D317 route; owner card D376 pending).
Input: the decrypted lab pictures (`<key>.png`, exactly as the lab run wrote them) and each run's `paid-provenance.json`
(decrypted from the same encrypted log). Output: one zip per set (`paid-wardrobe.zip`, `paid-boss.zip`,
`paid-companion.zip`) that the app reads with `generation/PaidPack.kt`: `manifest.json` + flat PNG files.

Steps, in this order, for every picture of the approved set ([APPROVED]):
  1. the raw file's SHA-256 must equal the provenance record's file hash AND its journal hash (the exact paid output);
  2. the whole picture must decode;
  3. the cut-out (D318: transparent background, soft edges) with the profile the set table names ([PROFILE]); the
     background colour actually found must match that profile, so a mixed-up key colour is refused, never guessed;
  4. the result is checked: transparent corners and border, enough figure kept, the piece sheets' pieces found.
Every step is deterministic: the same inputs give byte-identical packs (fixed zip dates, stable PNG encoding).

  python3 scripts/paid-pack.py --raw <dir> [--raw <dir>...] --provenance <json> [--provenance <json>...] \
      [--set wardrobe|boss|companion|all] --out <folder>
  python3 scripts/paid-pack.py --cut <in.png> --profile grey|green --out <out.png>   (one picture, for checking by eye)
  python3 scripts/paid-pack.py --self-test [--fixture <zip>]
Needs Pillow and numpy.
"""
import argparse, hashlib, io, json, os, re, struct, sys, tempfile, zipfile

HEX = re.compile(r"[0-9a-f]{64}")

FORMAT = 1
KIND = "hobbies-paid-pack"
ROUTE = "lab-p5-paid"
TOOL_VERSION = 1
SETS = ["wardrobe", "boss", "companion", "titleboss", "titlepet"]
# D801: "titleboss" = each current title's own made-up boss in the 4 Home damage stages, "titlepet" = each title's own
# companion (look + 4 piece sheets), both from the D800 lab run (variants p8-ta-1/2/3/5). Which title each slot is for lives
# only in the private --title-map and inside the pack, never in this repository.
CUT_V2 = {"titleboss", "titlepet"}
# Owner 2026-12-21: the 1024 px title boss pack (43 MB) was too big to download on the phone, so these sets are scaled
# down after the cut (longest side, premultiplied so the soft edges stay clean). The classic Home and boss view never show more.
MAX_SIDE = {"titleboss": 640, "titlepet": 960}
# P8 P1 (D823, chosen in D824; output depends on the Pillow version, so rebuilds need a re-pin): Arena shows title bosses full-body at stage size, where only 1024 px stays sharp.
# --titleboss-side 1024 --palette builds that pack small enough to download (about 8 MB instead of 43 MB): each cut-out
# is checked first, then stored as an 8-bit palette PNG with a tRNS alpha table (the app accepts PNG colour type 3 with
# tRNS). Without these options the D801 pack is built exactly as before.
PALETTE = set()

BOSSES = ["chorus-gryphon", "brushstroke-kitsune", "page-revenant", "save-point-warden", "pixel-behemoth", "season-basilisk"]
COMPANIONS = ["c1", "c2", "c3", "c4", "c5", "c6"]
WARDROBE = ["base", "w4", "a2"]
# D386: the rig template each companion was painted for (the lab prompts: c3 owl and c6 raven are birds).
COMPANION_PLAN = {"c1": "QUAD", "c2": "QUAD", "c3": "BIRD", "c4": "QUAD", "c5": "QUAD", "c6": "BIRD"}
TITLEBOSSES = ["t1", "t2", "t3", "t4", "t5", "t6"]
TITLEPETS = ["p1", "p2", "p3", "p4", "p5", "p6"]
# D801: the lab key of each title pet (tp4 was refused for lack of provider credit, so the turtle is tp7 in p8-ta-5)
# and the rig template it was painted for (p3 owl and p6 raven are birds).
TITLEPET_LAB = {"p1": ("p8-ta-3", "tp1"), "p2": ("p8-ta-3", "tp2"), "p3": ("p8-ta-3", "tp3"),
                "p4": ("p8-ta-5", "tp7"), "p5": ("p8-ta-5", "tp5"), "p6": ("p8-ta-5", "tp6")}
TITLEPET_PLAN = {"p1": "QUAD", "p2": "QUAD", "p3": "BIRD", "p4": "QUAD", "p5": "QUAD", "p6": "BIRD"}
BOSS_NAME = re.compile(r"[A-Za-z0-9][A-Za-z0-9 '\-]{1,39}")


def approved():
    """The owner-approved pictures (2026-12-16): slot -> (set, lab variant, lab key). Nothing else can enter a pack.

    Boss stage 2 is the D332 repaint (variant p5-07b-r2); the first stage-2 set (p5-07b `-st2`) is NOT used."""
    a = {}
    for w in WARDROBE:
        a[f"wardrobe-{w}"] = ("wardrobe", "p5-05b-r1", f"w-{w}-r1")
    for b in BOSSES:
        a[f"boss-{b}-1"] = ("boss", "p5-07b", f"b-{b}-st1")
        a[f"boss-{b}-2"] = ("boss", "p5-07b-r2", f"b-{b}-st2-r2")
    for i, c in enumerate(COMPANIONS):
        v = "p5-08b-1" if i < 3 else "p5-08b-2"
        a[f"companion-{c}-look"] = ("companion", v, f"{c}-look")
        for f in range(1, 5):
            a[f"companion-{c}-form{f}"] = ("companion", v, f"{c}-form{f}")
    for i, t in enumerate(TITLEBOSSES):
        v = "p8-ta-1" if i < 3 else "p8-ta-2"
        for n in range(1, 5):
            a[f"titleboss-{t}-{n}"] = ("titleboss", v, f"tb{i + 1}-st{n}")
    for pid in TITLEPETS:
        v, k = TITLEPET_LAB[pid]
        a[f"titlepet-{pid}-look"] = ("titlepet", v, f"{k}-look")
        for f in range(1, 5):
            a[f"titlepet-{pid}-form{f}"] = ("titlepet", v, f"{k}-form{f}")
    return a


APPROVED = approved()
WARDROBE_VARIANTS = {v for (st, v, k) in APPROVED.values() if st == "wardrobe"}
# The lab asked for a green key (#00B140) where the figure itself is grey, silver or pale (the D332 stage-2 basilisk repaint
# too, checked on the decrypted picture); every other job asked for #C8C8C8. A picture whose background is the other key
# colour is refused (never guessed).
GREEN_KEYED = {"boss-save-point-warden-1", "boss-save-point-warden-2", "boss-season-basilisk-2"} | {s for s in APPROVED if s.startswith(("companion-c3-", "companion-c4-"))} \
    | {s for s in APPROVED if s.startswith(("titleboss-t3-", "titleboss-t4-", "titlepet-p3-", "titlepet-p4-"))}


def profile_of(slot):
    return "green" if slot in GREEN_KEYED else "grey"


PROFILES = {
    # key colour, soft ramp (colour distance lo..hi = transparent..opaque), how close to the key a whole pocket must be
    "grey": {"key": (200, 200, 200), "lo": 12.0, "hi": 26.0, "pocket": 6.0, "despill": False, "near": 40.0},
    "green": {"key": (0, 177, 64), "lo": 30.0, "hi": 80.0, "pocket": 30.0, "despill": True, "near": 70.0},
}


def sha(b):
    return hashlib.sha256(b).hexdigest()


def png_size(b):
    if b[:8] != b"\x89PNG\r\n\x1a\n" or b[12:16] != b"IHDR":
        raise ValueError("not a PNG")
    return struct.unpack(">II", b[16:24])


def decodes(b, what):
    from PIL import Image
    try:
        with Image.open(io.BytesIO(b)) as im:
            if im.format != "PNG":
                raise ValueError("not a PNG")
            im.load()
    except Exception as e:
        raise ValueError(f"{what} doesn't decode whole: {e}")


def background(a):
    """The median colour of the picture's outer ring (2 px)."""
    import numpy as np
    ring = np.concatenate([a[:2].reshape(-1, 3), a[-2:].reshape(-1, 3), a[:, :2].reshape(-1, 3), a[:, -2:].reshape(-1, 3)])
    return np.median(ring, axis=0)


def detect(a):
    """Which profile's key the picture's background is, or None (neither)."""
    import numpy as np
    bg = background(a)
    for name, p in PROFILES.items():
        if np.sqrt(((bg - np.array(p["key"], np.float32)) ** 2).sum()) < p["near"]:
            return name
    return None


def _components(mask, core=5):
    """Connected regions (4-neighbour, Pillow flood fill) of a bool mask that hold at least one core x core square:
    (labels, count). Specks smaller than that are skipped (they stay as they are). Pure numpy + Pillow, no scipy."""
    import numpy as np
    from PIL import Image, ImageDraw, ImageFilter
    m = Image.fromarray((mask * 255).astype(np.uint8)).copy()
    seeds = np.asarray(m.filter(ImageFilter.MinFilter(core))) == 255 if core > 1 else mask.copy()
    labels = np.zeros(mask.shape, np.int32)
    n = 0
    while seeds.any():
        y, x = np.unravel_index(np.argmax(seeds), seeds.shape)
        n += 1
        ImageDraw.floodfill(m, (int(x), int(y)), 100)
        region = np.asarray(m) == 100
        labels[region] = n
        seeds &= ~region
        m.paste(0, mask=Image.fromarray((region * 255).astype(np.uint8)))
    return labels, n


def cutout(png_bytes, profile):
    """D318: the figure on a transparent background with soft edges, from the lab's flat key colour.

    Every pixel near the key colour that is connected to the border fades out on a soft ramp. An enclosed pocket (a gap
    between legs, under a wing) is cleared too, but only when the whole pocket sits on the key colour (its median is
    within the profile's pocket distance), so a pale patch of fur is never punched out. The key colour mixed into soft
    edges is taken out again; green also gets a despill (no green fringe) along the edge."""
    import numpy as np
    from PIL import Image, ImageDraw, ImageFilter
    p = PROFILES[profile]
    a = np.asarray(Image.open(io.BytesIO(png_bytes)).convert("RGB")).astype(np.float32)
    key = background(a)
    d = np.sqrt(((a - key) ** 2).sum(-1))
    near = d < p["hi"]
    cand = Image.fromarray((near * 255).astype(np.uint8)).copy()  # writable: floodfill edits it in place
    h, w = d.shape
    for x, y in [(x, 0) for x in range(w)] + [(x, h - 1) for x in range(w)] + [(0, y) for y in range(h)] + [(w - 1, y) for y in range(h)]:
        if cand.getpixel((x, y)) == 255:
            ImageDraw.floodfill(cand, (x, y), 128)
    region = np.asarray(cand) == 128
    pockets = near & ~region
    if pockets.any():
        labels, n = _components(pockets)
        for i in range(1, n + 1):
            r = labels == i
            if float(np.median(d[r])) < p["pocket"]:
                region |= r
    alpha = np.ones(d.shape, np.float32)
    alpha[region] = np.clip((d[region] - p["lo"]) / (p["hi"] - p["lo"]), 0, 1)
    alpha = np.asarray(Image.fromarray((alpha * 255).round().astype(np.uint8)).filter(ImageFilter.GaussianBlur(0.8))).astype(np.float32) / 255
    k = alpha[..., None]
    col = np.where(k > 0.02, (a - (1 - k) * key) / np.maximum(k, 0.02), a)
    col = np.clip(col, 0, 255)
    if p["despill"]:
        edge = np.asarray(Image.fromarray(((alpha < 0.5) * 255).astype(np.uint8)).filter(ImageFilter.MaxFilter(7))) > 0
        band = edge | (alpha < 0.99)
        g = col[..., 1]
        cap = np.maximum(col[..., 0], col[..., 2])
        col[..., 1] = np.where(band & (g > cap), cap, g)
    out = io.BytesIO()
    Image.fromarray(np.dstack([col, alpha * 255]).round().astype(np.uint8), "RGBA").save(out, "PNG", optimize=True)
    return out.getvalue()


def cutout2(png_bytes, profile):
    """D801 cut-out (title bosses and pets): the same key-colour route as [cutout], tuned on the D800 pictures.

    grey: the border-connected key region, plus enclosed pockets that are clearly background (median distance < 12,
    30 px or more); then a band of pale, low-saturation painted haze within 28 px of the background fades out on a wider
    ramp (distance 26..70), so no pale halo box stays around a glow. green: the green key is nowhere on these figures, so
    every near-green pixel fades (lo 30 / hi 80), enclosed or not, with a despill. Both: thin smoke or sparks that reach the
    frame fade out over the outer 32 px (alpha only ever goes down there)."""
    import numpy as np
    from PIL import Image, ImageDraw, ImageFilter
    a = np.asarray(Image.open(io.BytesIO(png_bytes)).convert("RGB")).astype(np.float32)
    key = background(a)
    d = np.sqrt(((a - key) ** 2).sum(-1))
    h, w = d.shape
    if profile == "green":
        alpha = np.clip((d - 30.0) / 50.0, 0, 1)
    else:
        lo, hi, glow = 12.0, 26.0, 70.0
        cand = Image.fromarray(((d < hi) * 255).astype(np.uint8)).copy()
        for x, y in [(x, 0) for x in range(w)] + [(x, h - 1) for x in range(w)] + [(0, y) for y in range(h)] + [(w - 1, y) for y in range(h)]:
            if cand.getpixel((x, y)) == 255:
                ImageDraw.floodfill(cand, (x, y), 128)
        region = np.asarray(cand) == 128
        pockets = (d < hi) & ~region
        if pockets.any():
            labels, n = _components(pockets)
            for i in range(1, n + 1):
                r = labels == i
                if r.sum() >= 30 and float(np.median(d[r])) < 12.0:
                    region |= r
        near = np.asarray(Image.fromarray((region * 255).astype(np.uint8)).filter(ImageFilter.MaxFilter(57))) > 0
        sat = a.max(-1) - a.min(-1)
        haze = near & (d < glow) & (sat < 60) & ~region
        alpha = np.ones(d.shape, np.float32)
        alpha[region] = np.clip((d[region] - lo) / (hi - lo), 0, 1)
        alpha[haze] = np.clip((d[haze] - hi) / (glow - hi), 0, 1)
    alpha = np.asarray(Image.fromarray((alpha * 255).round().astype(np.uint8)).filter(ImageFilter.GaussianBlur(0.8))).astype(np.float32) / 255
    yy = np.minimum(np.arange(h), np.arange(h)[::-1])[:, None]
    xx = np.minimum(np.arange(w), np.arange(w)[::-1])[None, :]
    alpha = alpha * np.clip((np.minimum(yy, xx) - 4) / 28.0, 0, 1)
    k = alpha[..., None]
    col = np.clip(np.where(k > 0.02, (a - (1 - k) * key) / np.maximum(k, 0.02), a), 0, 255)
    if profile == "green":
        g = col[..., 1]
        cap = np.maximum(col[..., 0], col[..., 2])
        col[..., 1] = np.where((alpha < 0.999) | (g > cap + 40), np.minimum(g, cap), g)
    out = io.BytesIO()
    Image.fromarray(np.dstack([col, alpha * 255]).round().astype(np.uint8), "RGBA").save(out, "PNG", optimize=True)
    return out.getvalue()


def shrink(png_bytes, side):
    """The cut-out with its longest side at most [side] px (Lanczos on premultiplied colour; deterministic)."""
    from PIL import Image
    im = Image.open(io.BytesIO(png_bytes)).convert("RGBA")
    w, h = im.size
    if max(w, h) <= side:
        return png_bytes
    k = side / max(w, h)
    im = im.convert("RGBa").resize((max(1, round(w * k)), max(1, round(h * k))), Image.LANCZOS).convert("RGBA")
    out = io.BytesIO()
    im.save(out, "PNG", optimize=True)
    return out.getvalue()


def palette(png_bytes):
    """The checked cut-out as an 8-bit palette PNG with per-entry alpha (tRNS); deterministic, same size in pixels."""
    from PIL import Image
    im = Image.open(io.BytesIO(png_bytes)).convert("RGBA").quantize(256, method=Image.Quantize.FASTOCTREE)
    out = io.BytesIO()
    im.save(out, "PNG", optimize=True)
    return out.getvalue()


def check_cut(b, slot):
    """The cut-out is clean: transparent corners and border ring, the figure (mostly) kept, no key colour left on edges."""
    import numpy as np
    from PIL import Image
    im = Image.open(io.BytesIO(b))
    if im.mode == "P" and "transparency" in im.info:
        im = im.convert("RGBA")  # a palette cut-out (--palette) is checked on the bytes that ship
    if im.mode != "RGBA":
        raise ValueError(f"{slot}: the cut-out has no transparency")
    al = np.asarray(im.getchannel("A"))
    h, w = al.shape
    if any(al[y, x] > 8 for y, x in [(0, 0), (0, w - 1), (h - 1, 0), (h - 1, w - 1)]):
        raise ValueError(f"{slot} could not be cut out cleanly (is its background one flat key colour?)")
    ring = np.concatenate([al[0], al[-1], al[:, 0], al[:, -1]])
    if (ring > 8).mean() > 0.03:
        raise ValueError(f"{slot}: the figure touches the picture's edge or the background stayed (border not clear)")
    kept = (al > 128).mean()
    if kept < 0.02:
        raise ValueError(f"{slot}: the cut-out removed (almost) the whole figure")
    if kept > 0.9:
        raise ValueError(f"{slot}: the background was not removed")
    return float(kept)


def pieces(b, min_share=0.004):
    """The separate painted pieces on a piece sheet: bounding boxes [x, y, w, h] of the opaque regions, big ones only,
    ordered top row first, then left to right (rows split where a gap runs across the sheet). Display only."""
    import numpy as np
    from PIL import Image
    al = np.asarray(Image.open(io.BytesIO(b)).getchannel("A")) > 64
    small = Image.fromarray((al * 255).astype(np.uint8)).resize((al.shape[1] // 4, al.shape[0] // 4), Image.BOX)
    mask = np.asarray(small) > 40
    labels, n = _components(mask, core=3)
    boxes = []
    for i in range(1, n + 1):
        ys, xs = np.nonzero(labels == i)
        if len(ys) >= min_share * mask.size:
            boxes.append([int(xs.min()) * 4, int(ys.min()) * 4, int(xs.max() - xs.min() + 1) * 4, int(ys.max() - ys.min() + 1) * 4])
    rows = np.zeros(mask.shape[0], bool)
    for x, y, bw, bh in boxes:
        rows[y // 4:(y + bh) // 4] = True
    row_of = np.cumsum(np.diff(np.concatenate([[False], rows]).astype(int)) == 1)
    boxes.sort(key=lambda bx: (int(row_of[min(bx[1] // 4 + bx[3] // 8, len(row_of) - 1)]), bx[0]))
    return boxes


def load_provenance(provs):
    """All provenance records, united by (variant, key). Each output's file hash must equal its journal hash."""
    made = {}
    for prov in provs:
        if prov.get("kind") != "p5-paid-provenance" or prov.get("format") != 1 or not prov.get("variant"):
            raise ValueError("not a paid-picture provenance record")
        for o in prov.get("outputs", []):
            if not isinstance(o, dict) or not o.get("key"):
                raise ValueError("a provenance output without a key")
            if not all(isinstance(o.get(h), str) and HEX.fullmatch(o[h]) for h in ("fileSha256", "journalSha256")):
                raise ValueError(f"{o.get('key')}: the provenance record has no proper SHA-256")
            if o.get("journalSha256") != o.get("fileSha256"):
                raise ValueError(f"{o.get('key')}: the file is not what the journal recorded")
            k = (prov["variant"], o["key"])
            if k in made and made[k]["fileSha256"] != o["fileSha256"]:
                raise ValueError(f"{o['key']} is recorded twice with different pictures")
            made[k] = dict(o, run=prov.get("run"))
    return made


def find_raw(dirs, key):
    hits = [os.path.join(d, f"{key}.png") for d in dirs if os.path.isfile(os.path.join(d, f"{key}.png"))]
    return hits


def hero_of(hero_pack, provs=None):
    """D385 (ChatGPT F01): the wardrobe looks were painted from the owner's approved hero look. The pack names that hero by
    the SHA-256 of the hero pack's look picture (slot c1: the phone keeps it as the hero version's chosen look and compares
    the two). The hero pack's own provenance must name the same reference picture the wardrobe lab run painted from
    (pickSha256), so a look can't be bound to another hero."""
    with zipfile.ZipFile(hero_pack) as z:
        m = json.loads(z.read("manifest.json"))
    if m.get("kind") != "hobbies-hero-pack":
        raise ValueError("--hero-pack is not a hero pack")
    look = next((p for p in m.get("pictures", []) if p.get("slot") == "c1"), None)
    ref = (m.get("provenance") or {}).get("pickSha256")
    if not look or not HEX.fullmatch(str(look.get("sha256", ""))) or not HEX.fullmatch(str(ref or "")):
        raise ValueError("--hero-pack has no look picture or no reference provenance")
    if provs is not None:
        refs = {p.get("pickSha256") for p in provs if p.get("variant") in WARDROBE_VARIANTS}
        if refs != {ref}:
            raise ValueError("the hero pack's reference picture is not the one the wardrobe looks were painted from")
    return look["sha256"]


def canonical(m):
    """D385 (ChatGPT F01): the exact approved content of a pack, as one text the phone rebuilds byte for byte
    (`PaidPack.canonical`). Its SHA-256 is pinned in the app; the random nonce inside keeps the private parts (which title
    each companion is for) from being guessed from the public pin."""
    lines = ["hobbies-paid-pack-approved-v1", "nonce=" + m.get("nonce", ""), "route=" + m["route"], "set=" + m["set"], "hero=" + m.get("hero", "")]
    for cid in sorted(m.get("companions", {})):
        c = m["companions"][cid]
        lines.append(f"cmp={cid}|{c['item']}|{c['plan']}")
    # D801: only title boss packs carry these lines, so every earlier pack's seal is unchanged.
    for tid in sorted(m.get("titleBosses", {})):
        t = m["titleBosses"][tid]
        lines.append(f"tbs={tid}|{t['item']}|{t['name']}")
    for p in sorted(m["pictures"], key=lambda p: p["slot"]):
        boxes = ";".join(",".join(str(int(v)) for v in b) for b in p.get("pieces", []))
        lines.append(f"pic={p['slot']}|{p['sha256']}|{p['source']['sha256']}|{p['bytes']}|{p['width']}|{p['height']}|{p['mime']}|{boxes}")
    return "\n".join(lines) + "\n"


def approved_digest(m):
    return sha(canonical(m).encode("utf-8"))


def companion_map(path):
    """D386: the PRIVATE slot -> title map ({"c1": 12, ...}: the app's item ids); kept out of this repository."""
    raw = json.load(open(path))
    if set(raw) != set(COMPANIONS) or any(not isinstance(v, int) or v <= 0 for v in raw.values()) or len(set(raw.values())) != len(raw):
        raise ValueError("--companion-map must name a different positive item id for each of " + ", ".join(COMPANIONS))
    return {c: {"item": raw[c], "plan": COMPANION_PLAN[c]} for c in COMPANIONS}


def title_map(path):
    """D801: the PRIVATE title map, kept out of this repository:
    {"bosses": {"t1": {"item": 12, "name": "Made-up Name"}, ...}, "pets": {"p1": 12, ...}} (the app's item ids)."""
    raw = json.load(open(path))
    b, p = raw.get("bosses") or {}, raw.get("pets") or {}
    if set(b) != set(TITLEBOSSES) or any(not isinstance(v, dict) or type(v.get("item")) is not int or v["item"] <= 0
                                         or not BOSS_NAME.fullmatch(str(v.get("name", ""))) for v in b.values()) \
            or len({v["item"] for v in b.values()}) != len(b):
        raise ValueError("--title-map bosses must give each of t1..t6 a different positive item id and a plain name (2-40 letters)")
    if set(p) != set(TITLEPETS) or any(type(v) is not int or v <= 0 for v in p.values()) or len(set(p.values())) != len(p):
        raise ValueError("--title-map pets must give each of p1..p6 a different positive item id")
    return ({t: {"item": b[t]["item"], "name": b[t]["name"]} for t in TITLEBOSSES},
            {q: {"item": p[q], "plan": TITLEPET_PLAN[q]} for q in TITLEPETS})


def build(raw_dirs, provs, sets, out_dir, hero=None, companions=None, nonces=None, titles=None):
    """nonces: set -> 64 hex (a fixed one only for byte-identical test rebuilds); by default a fresh random one per pack."""
    made = load_provenance(provs)
    if "wardrobe" in sets and not (hero and HEX.fullmatch(hero)):
        raise ValueError("the wardrobe pack needs --hero-pack (the hero the looks were painted from)")
    if "companion" in sets and not companions:
        raise ValueError("the companion pack needs --companion-map (which title each companion is for)")
    if CUT_V2 & set(sets) and not titles:
        raise ValueError("the title boss and title pet packs need --title-map (which title each is for)")
    os.makedirs(out_dir, exist_ok=True)
    written = {}
    for s in sets:
        pictures, files = [], {}
        for slot, (st, variant, key) in APPROVED.items():
            if st != s:
                continue
            rec = made.get((variant, key))
            if rec is None:
                raise ValueError(f"{slot}: no provenance record for {variant}/{key}")
            want = rec["fileSha256"]
            raws = [p for p in find_raw(raw_dirs, key) if sha(open(p, "rb").read()) == want]
            if not raws:
                raise ValueError(f"{slot}: no file {key}.png with exactly the paid picture's bytes (variant {variant})")
            raw = open(raws[0], "rb").read()
            decodes(raw, slot)
            from PIL import Image
            import numpy as np
            found = detect(np.asarray(Image.open(io.BytesIO(raw)).convert("RGB")).astype(np.float32))
            prof = profile_of(slot)
            if found != prof:
                raise ValueError(f"{slot}: background is {found or 'neither key colour'}, the set table says {prof}")
            cut = shrink(cutout2(raw, prof), MAX_SIDE[s]) if s in CUT_V2 else cutout(raw, prof)
            kept = check_cut(cut, slot)
            if s in PALETTE:
                cut = palette(cut)
                check_cut(cut, slot)  # the quantized bytes that ship and get pinned are checked again
            w, h = png_size(cut)
            if max(w, h) > 4096:
                raise ValueError(f"{slot} is larger than 4096 px")
            name = f"{slot}.png"
            pic = {"slot": slot, "file": name, "sha256": sha(cut), "bytes": len(cut), "width": w, "height": h, "mime": "image/png",
                   "source": {"variant": variant, "run": str(rec.get("run") or ""), "key": key, "logicalKey": rec.get("logicalKey", ""),
                              "sha256": want, "profile": prof + ("-v2" if s in CUT_V2 else "")}}
            if "-form" in slot:
                bx = pieces(cut)
                if not 3 <= len(bx) <= 12:
                    raise ValueError(f"{slot}: found {len(bx)} pieces on the piece sheet (expected 3-12)")
                pic["pieces"] = bx
            pictures.append(pic)
            files[name] = cut
            print(f"  {slot}: {prof}, figure {kept:.0%}" + (f", {len(pic['pieces'])} pieces" if "pieces" in pic else ""))
        nonce = (nonces or {}).get(s) or os.urandom(32).hex()
        if not HEX.fullmatch(nonce):
            raise ValueError("a nonce must be 64 lower-case hex")
        manifest = {"format": FORMAT, "kind": KIND, "route": ROUTE, "set": s, "tool": TOOL_VERSION, "pictures": pictures, "nonce": nonce}
        if s == "wardrobe":
            manifest["hero"] = hero
        if s == "companion":
            manifest["companions"] = companions
        if s == "titleboss":
            manifest["titleBosses"] = titles[0]
        if s == "titlepet":
            manifest["companions"] = titles[1]
        path = os.path.join(out_dir, f"paid-{s}.zip")
        write_zip(path, manifest, files)
        written[s] = (path, manifest)
        print(f"  approved digest ({s}): {approved_digest(manifest)}  <- pin in PaidPack.APPROVED_PACKS")
    return written


def write_zip(path, manifest, files):
    """Deterministic zip: fixed date, fixed order, manifest first."""
    with zipfile.ZipFile(path, "w", zipfile.ZIP_DEFLATED) as z:
        def put(name, data):
            zi = zipfile.ZipInfo(name, date_time=(2026, 12, 16, 0, 0, 0))
            zi.compress_type = zipfile.ZIP_DEFLATED
            zi.external_attr = 0o644 << 16
            z.writestr(zi, data)
        put("manifest.json", json.dumps(manifest, indent=1, sort_keys=True))
        for p in manifest["pictures"]:
            put(p["file"], files[p["file"]])


# ---------------------------------------------------------------------------------------------------------------- tests

def self_test():
    import numpy as np
    from PIL import Image, ImageDraw
    d = tempfile.mkdtemp()
    raw = os.path.join(d, "raw"); os.makedirs(raw)

    def figure(key, size, slot):
        """A synthetic lab picture: a figure (or, for piece sheets, five pieces) on the flat key colour, with an enclosed
        pocket of background inside the figure and a pale patch of 'fur' that must stay."""
        im = Image.new("RGB", size, key)
        dr = ImageDraw.Draw(im)
        W, H = size
        if "-form" in slot:
            for i, (x, y) in enumerate([(0.1, 0.1), (0.4, 0.1), (0.7, 0.1), (0.25, 0.55), (0.6, 0.55)]):
                dr.ellipse((x * W, y * H, x * W + 0.22 * W, y * H + 0.3 * H), fill=(120 + i * 10, 70, 160))
        else:
            dr.rectangle((W * 0.2, H * 0.15, W * 0.8, H * 0.85), fill=(150, 60, 70))
            dr.rectangle((W * 0.4, H * 0.4, W * 0.6, H * 0.6), fill=key)  # enclosed pocket of key colour
            dr.rectangle((W * 0.25, H * 0.2, W * 0.32, H * 0.3), fill=(196, 196, 194) if key == (200, 200, 200) else (60, 200, 90))  # pale patch / greenish crystal near key
        # JPEG-like noise everywhere, like a real generator's background.
        a = np.asarray(im).astype(np.int16) + np.random.RandomState(len(slot)).randint(-2, 3, (H, W, 3))
        return Image.fromarray(np.clip(a, 0, 255).astype(np.uint8))

    provs = {}
    for slot, (st, variant, key) in APPROVED.items():
        kc = PROFILES[profile_of(slot)]["key"]
        size = (96, 64) if st == "companion" else (64, 96)
        if st in CUT_V2:  # the v2 cut fades the outer 32 px, so its pictures need room (the real ones are 1024+)
            size = (384, 256) if st == "titlepet" else (256, 384)
        figure(kc, size, slot).save(os.path.join(raw, f"{key}.png"), "PNG")
        h = sha(open(os.path.join(raw, f"{key}.png"), "rb").read())
        provs.setdefault(variant, {"kind": "p5-paid-provenance", "format": 1, "run": "1", "variant": variant, "pickSha256": None, "outputs": []})
        provs[variant]["outputs"].append({"key": key, "logicalKey": f"lab:{variant}/{key}:s1#1", "journalSha256": h, "fileSha256": h})
    # The unused first stage-2 boss set exists in the raw folder and in a provenance record, and must never be packed.
    for b in BOSSES:
        figure((200, 200, 200), (64, 96), "x").save(os.path.join(raw, f"b-{b}-st2.png"), "PNG")
        h = sha(open(os.path.join(raw, f"b-{b}-st2.png"), "rb").read())
        provs["p5-07b"]["outputs"].append({"key": f"b-{b}-st2", "journalSha256": h, "fileSha256": h})
    pl = list(provs.values())
    out = os.path.join(d, "out")
    HERO = "5" * 64
    CMAP = {c: {"item": 10 + i, "plan": COMPANION_PLAN[c]} for i, c in enumerate(COMPANIONS)}
    tm = os.path.join(d, "titles.json")
    json.dump({"bosses": {t: {"item": 20 + i, "name": f"Test Boss {i}"} for i, t in enumerate(TITLEBOSSES)},
               "pets": {q: 30 + i for i, q in enumerate(TITLEPETS)}}, open(tm, "w"))
    TM = title_map(tm)
    for bad in ({"bosses": {}, "pets": {}}, {"bosses": {t: {"item": 1, "name": "Same"} for t in TITLEBOSSES}, "pets": {q: 30 + i for i, q in enumerate(TITLEPETS)}},
                {"bosses": {t: {"item": 20 + i, "name": "<b>x</b>"} for i, t in enumerate(TITLEBOSSES)}, "pets": {q: 30 + i for i, q in enumerate(TITLEPETS)}}):
        json.dump(bad, open(tm, "w"))
        try:
            title_map(tm); raise AssertionError("accepted a bad title map")
        except ValueError:
            pass
    refuses_pre = []
    try:
        build([raw], pl, ["wardrobe"], out)
        refuses_pre.append("wardrobe without hero")
    except ValueError:
        pass
    try:
        build([raw], pl, ["companion"], out, HERO)
        refuses_pre.append("companion without map")
    except ValueError:
        pass
    try:
        build([raw], pl, ["titleboss"], out, HERO, CMAP)
        refuses_pre.append("title boss without title map")
    except ValueError:
        pass
    assert not refuses_pre, refuses_pre
    NONCES = {st: format(i + 7, "x") * 64 for i, st in enumerate(SETS)}
    w = build([raw], pl, SETS, out, HERO, CMAP, NONCES, TM)
    assert json.loads(zipfile.ZipFile(w["wardrobe"][0]).read("manifest.json"))["hero"] == HERO
    assert json.loads(zipfile.ZipFile(w["companion"][0]).read("manifest.json"))["companions"]["c6"] == {"item": 15, "plan": "BIRD"}
    counts = {s: len(m["pictures"]) for s, (p, m) in w.items()}
    assert counts == {"wardrobe": 3, "boss": 12, "companion": 30, "titleboss": 24, "titlepet": 30}, counts
    # D801: title bosses carry their private title + name; title pets their title + rig; both cut with v2.
    with zipfile.ZipFile(w["titleboss"][0]) as z:
        m = json.loads(z.read("manifest.json"))
        assert m["titleBosses"]["t6"] == {"item": 25, "name": "Test Boss 5"} and "companions" not in m
        assert {p["source"]["variant"] for p in m["pictures"]} == {"p8-ta-1", "p8-ta-2"}
        assert {p["source"]["profile"] for p in m["pictures"] if p["slot"].startswith("titleboss-t4-")} == {"green-v2"}
        assert "tbs=t1|20|Test Boss 0" in canonical(m)
        im = Image.open(io.BytesIO(z.read("titleboss-t1-3.png")))
        assert im.getpixel((0, 0))[3] == 0 and im.getpixel((128, 192))[3] < 10 and im.getpixel((70, 290))[3] == 255, "v2 cut"
    with zipfile.ZipFile(w["titlepet"][0]) as z:
        m = json.loads(z.read("manifest.json"))
        assert m["companions"]["p4"] == {"item": 33, "plan": "QUAD"} and m["companions"]["p6"]["plan"] == "BIRD"
        assert {p["source"]["key"] for p in m["pictures"] if p["slot"].startswith("titlepet-p4-")} == {"tp7-look"} | {f"tp7-form{f}" for f in range(1, 5)}
        assert all(len(p["pieces"]) == 5 for p in m["pictures"] if "-form" in p["slot"])
    # The title map is part of the seal (a changed title or name is another pack).
    tb = w["titleboss"][1]
    for edit in (lambda m: m["titleBosses"]["t2"].update(item=99), lambda m: m["titleBosses"]["t2"].update(name="Other")):
        m2 = json.loads(json.dumps(tb)); edit(m2)
        assert approved_digest(m2) != approved_digest(tb), "a title boss fact is outside the digest"
    assert max(png_size(zipfile.ZipFile(w["titleboss"][0]).read("titleboss-t1-1.png"))) <= MAX_SIDE["titleboss"]
    small = shrink(zipfile.ZipFile(w["titleboss"][0]).read("titleboss-t1-1.png"), 100)
    assert png_size(small) == (67, 100) and Image.open(io.BytesIO(small)).getpixel((0, 0))[3] == 0, png_size(small)
    # Earlier packs keep their exact seal text (no tbs lines without title bosses).
    assert "tbs=" not in canonical(w["companion"][1])
    with zipfile.ZipFile(w["boss"][0]) as z:
        names = z.namelist()
        assert names[0] == "manifest.json" and not any("st2.png" in n or n.endswith("-st2") for n in names), names
        m = json.loads(z.read("manifest.json"))
        assert all(p["source"]["variant"] == "p5-07b-r2" for p in m["pictures"] if p["slot"].endswith("-2")), "stage 2 must be the D332 repaint"
        for p in m["pictures"]:
            b = z.read(p["file"])
            assert sha(b) == p["sha256"] and len(b) == p["bytes"]
        # Cut-out: corners clear, figure kept, the enclosed key pocket cleared, the pale patch kept.
        im = Image.open(io.BytesIO(z.read("boss-pixel-behemoth-1.png")))
        assert im.getpixel((0, 0))[3] == 0 and im.getpixel((20, 70))[3] == 255, (im.getpixel((0, 0)), im.getpixel((20, 70)))
        assert im.getpixel((32, 48))[3] < 10, ("pocket", im.getpixel((32, 48)))
        assert im.getpixel((18, 23))[3] > 200, ("pale patch", im.getpixel((18, 23)))
        g = Image.open(io.BytesIO(z.read("boss-save-point-warden-2.png")))
        assert g.getpixel((0, 0))[3] == 0 and g.getpixel((32, 48))[3] < 10 and g.getpixel((20, 70))[3] == 255
        ga = np.asarray(g).astype(int)
        soft = (ga[..., 3] > 0) & (ga[..., 3] < 250)
        assert soft.any() and not (ga[soft][:, 1] > np.maximum(ga[soft][:, 0], ga[soft][:, 2]) + 1).any(), "green spill on the edge"
    with zipfile.ZipFile(w["companion"][0]) as z:
        m = json.loads(z.read("manifest.json"))
        sheets = [p for p in m["pictures"] if "-form" in p["slot"]]
        assert len(sheets) == 24 and all(len(p["pieces"]) == 5 for p in sheets), [len(p.get("pieces", [])) for p in sheets]
        assert sheets[0]["pieces"][0][1] < sheets[0]["pieces"][3][1], "top row first"
        assert {p["source"]["profile"] for p in m["pictures"] if p["slot"].startswith("companion-c3")} == {"green"}
    # Repeatable: the same inputs give byte-identical packs.
    w2 = build([raw], pl, ["boss"], os.path.join(d, "again"), HERO, CMAP, NONCES)
    assert open(w2["boss"][0], "rb").read() == open(w["boss"][0], "rb").read(), "not deterministic"
    # ChatGPT F01: the approved digest covers every binding fact (nonce, hero, companion titles and rigs, piece boxes,
    # picture and source hashes); a fresh random nonce per build by default.
    wm = w["companion"][1]
    dg = approved_digest(wm)
    for edit in (lambda m: m["companions"]["c2"].update(item=99), lambda m: m["companions"]["c3"].update(plan="QUAD"),
                 lambda m: m["pictures"][1]["pieces"][0].__setitem__(0, 1), lambda m: m.update(nonce="f" * 64),
                 lambda m: m["pictures"][0]["source"].update(sha256="e" * 64)):
        m2 = json.loads(json.dumps(wm)); edit(m2)
        assert approved_digest(m2) != dg, "a binding fact is outside the digest"
    hm = json.loads(json.dumps(w["wardrobe"][1])); hm["hero"] = "6" * 64
    assert approved_digest(hm) != approved_digest(w["wardrobe"][1])
    r1 = build([raw], pl, ["boss"], os.path.join(d, "r1"), HERO, CMAP)[ "boss"][1]["nonce"]
    r2 = build([raw], pl, ["boss"], os.path.join(d, "r2"), HERO, CMAP)["boss"][1]["nonce"]
    assert r1 != r2 and HEX.fullmatch(r1), "the default nonce must be random"
    # The hero binding: the hero pack's look picture, only when its reference is the wardrobe run's reference.
    hp = os.path.join(d, "hero.zip")
    with zipfile.ZipFile(hp, "w") as z:
        z.writestr("manifest.json", json.dumps({"kind": "hobbies-hero-pack", "pictures": [{"slot": "c1", "sha256": "a" * 64}], "provenance": {"pickSha256": "b" * 64}}))
    wp = [dict(provs["p5-05b-r1"], pickSha256="b" * 64)]
    assert hero_of(hp, wp) == "a" * 64
    try:
        hero_of(hp, [dict(provs["p5-05b-r1"], pickSha256="c" * 64)]); raise AssertionError("accepted another reference")
    except ValueError:
        pass

    def refuses(why, fn):
        try:
            fn()
        except ValueError as e:
            return str(e)
        raise AssertionError("accepted: " + why)

    # 1. A raw file that is not the paid bytes (edited, re-saved) is refused; so is a missing provenance record.
    key = "b-page-revenant-st1"
    good = open(os.path.join(raw, f"{key}.png"), "rb").read()
    figure((200, 200, 200), (64, 96), "edited").save(os.path.join(raw, f"{key}.png"), "PNG")
    refuses("edited raw file", lambda: build([raw], pl, ["boss"], out, HERO, CMAP))
    open(os.path.join(raw, f"{key}.png"), "wb").write(good)
    refuses("no provenance for the D332 stage 2", lambda: build([raw], [p for p in pl if p["variant"] != "p5-07b-r2"], ["boss"], out, HERO, CMAP))
    # 2. A journal hash that differs from the file hash; a key recorded twice with different bytes.
    bad = json.loads(json.dumps(provs["p5-05b-r1"])); bad["outputs"][0]["journalSha256"] = "3" * 64
    refuses("journal differs", lambda: build([raw], [bad], ["wardrobe"], out, HERO, CMAP))
    twice = json.loads(json.dumps(provs["p5-05b-r1"])); twice["outputs"][0]["fileSha256"] = twice["outputs"][0]["journalSha256"] = "4" * 64
    refuses("key twice", lambda: build([raw], [provs["p5-05b-r1"], twice], ["wardrobe"], out, HERO, CMAP))
    # 3. The wrong key colour for the set table (a grey-keyed picture where green is expected).
    key = "c3-form2"
    good = open(os.path.join(raw, f"{key}.png"), "rb").read()
    figure((200, 200, 200), (96, 64), "companion-c3-form2").save(os.path.join(raw, f"{key}.png"), "PNG")
    swapped = json.loads(json.dumps(pl))
    for p in swapped:
        for o in p["outputs"]:
            if o["key"] == key:
                o["fileSha256"] = o["journalSha256"] = sha(open(os.path.join(raw, f"{key}.png"), "rb").read())
    e = refuses("wrong key colour", lambda: build([raw], swapped, ["companion"], out, HERO, CMAP))
    assert "set table" in e, e
    open(os.path.join(raw, f"{key}.png"), "wb").write(good)
    # 4. A cut-off file, a figure touching the edge, a gradient background, a figure in the key colour.
    key = "w-a2-r1"
    good = open(os.path.join(raw, f"{key}.png"), "rb").read()

    def with_raw(b, why, expect=None):
        open(os.path.join(raw, f"{key}.png"), "wb").write(b)
        pp = json.loads(json.dumps(provs["p5-05b-r1"]))
        for o in pp["outputs"]:
            if o["key"] == key:
                o["fileSha256"] = o["journalSha256"] = sha(b)
        e = refuses(why, lambda: build([raw], [pp], ["wardrobe"], out, HERO, CMAP))
        if expect:
            assert expect in e, (why, e)

    with_raw(good[:-40], "cut-off file", "decode")
    for why, im in [("touches the edge", Image.new("RGB", (64, 96), (200, 200, 200))),
                    ("gradient background", Image.new("RGB", (64, 96))),
                    ("figure in the key colour", Image.new("RGB", (64, 96), (200, 200, 200)))]:
        if why == "touches the edge":
            ImageDraw.Draw(im).rectangle((0, 20, 63, 60), fill=(150, 60, 70))
        if why == "gradient background":
            im.putdata([(x * 3, y * 2, 100) for y in range(96) for x in range(64)])
        if why == "figure in the key colour":
            ImageDraw.Draw(im).rectangle((12, 15, 50, 85), fill=(201, 200, 200))
        b = io.BytesIO(); im.save(b, "PNG")
        with_raw(b.getvalue(), why)
    open(os.path.join(raw, f"{key}.png"), "wb").write(good)
    # 5. Provenance records of the wrong kind.
    nohash = json.loads(json.dumps(provs["p5-05b-r1"])); del nohash["outputs"][0]["fileSha256"]; del nohash["outputs"][0]["journalSha256"]
    assert "proper SHA-256" in refuses("no hashes", lambda: build([raw], [nohash], ["wardrobe"], out, HERO, CMAP))
    refuses("other provenance kind", lambda: build([raw], [dict(provs["p5-05b-r1"], kind="p5-04b-provenance")], ["wardrobe"], out, HERO, CMAP))
    # 6. Only approved slots exist: 3 wardrobe, 12 bosses (6 x 2 stages), 6 companions x (look + 4 forms).
    # D801: plus 6 title bosses x 4 stages and 6 title pets x (look + 4 forms).
    assert len(APPROVED) == 99 and len(GREEN_KEYED) == 31
    print("paid-pack self-test: ok")
    return w


def fixture(path):
    """A tiny synthetic pack (2 bosses x 2 stages, 1 companion look + 4 forms) for the app's unit tests and the
    Hobbies Test preview's built-in sample. Made with the same cut-out code; no lab picture in it."""
    import numpy as np
    from PIL import Image, ImageDraw
    pictures, files = [], {}
    def add(slot, size, prof, sheet, hue):
        key = PROFILES[prof]["key"]
        im = Image.new("RGB", size, key); dr = ImageDraw.Draw(im); W, H = size
        if sheet:
            for i, (x, y) in enumerate([(0.08, 0.1), (0.4, 0.1), (0.7, 0.1), (0.25, 0.55), (0.6, 0.55)]):
                dr.ellipse((x * W, y * H, x * W + 0.2 * W, y * H + 0.3 * H), fill=(hue, 80 + i * 20, 150))
        else:
            dr.ellipse((W * 0.2, H * 0.15, W * 0.8, H * 0.85), fill=(hue, 70, 90)); dr.ellipse((W * 0.35, H * 0.3, W * 0.45, H * 0.4), fill=(250, 230, 120))
        b = io.BytesIO(); im.save(b, "PNG"); raw = b.getvalue()
        cut = cutout(raw, prof); check_cut(cut, slot)
        w, h = png_size(cut)
        p = {"slot": slot, "file": f"{slot}.png", "sha256": sha(cut), "bytes": len(cut), "width": w, "height": h, "mime": "image/png",
             "source": {"variant": "synthetic", "run": "0", "key": slot, "logicalKey": "", "sha256": sha(raw), "profile": prof}}
        if sheet:
            p["pieces"] = pieces(cut)
        pictures.append(p); files[p["file"]] = cut
    for i, b in enumerate(["pixel-behemoth", "save-point-warden"]):
        prof = "green" if b == "save-point-warden" else "grey"
        add(f"boss-{b}-1", (96, 144), prof, False, 150 + i * 40)
        add(f"boss-{b}-2", (96, 144), prof, False, 200 + i * 20)
    add("wardrobe-base", (96, 144), "grey", False, 90)
    add("companion-c1-look", (192, 128), "grey", False, 120)
    for f in range(1, 5):
        add(f"companion-c1-form{f}", (192, 128), "grey", True, 100 + f * 30)
    pictures.sort(key=lambda p: p["slot"])
    manifest = {"format": FORMAT, "kind": KIND, "route": "synthetic", "set": "sample", "tool": TOOL_VERSION, "pictures": pictures,
                "companions": {"c1": {"item": 1, "plan": "QUAD"}}, "nonce": "0" * 64}
    write_zip(path, manifest, files)
    return manifest


if __name__ == "__main__":
    a = argparse.ArgumentParser()
    a.add_argument("--raw", action="append", default=[])
    a.add_argument("--provenance", action="append", default=[])
    a.add_argument("--set", default="all", choices=SETS + ["all"])
    a.add_argument("--hero-pack", help="the hero pack the wardrobe looks were painted from (only its look picture's hash is used)")
    a.add_argument("--companion-map", help="PRIVATE json {c1: item id, ...}: which title each companion is for")
    a.add_argument("--title-map", help="PRIVATE json {bosses: {t1: {item, name}}, pets: {p1: item}}: which title each title boss/pet is for")
    a.add_argument("--out")
    a.add_argument("--cut"); a.add_argument("--profile", choices=list(PROFILES)); a.add_argument("--v2", action="store_true", help="the D801 cut-out")
    a.add_argument("--titleboss-side", type=int, choices=[640, 1024], help="D823: longest side of the title boss pictures (default 640, D801)")
    a.add_argument("--palette", action="store_true", help="D823: store title boss pictures as 8-bit palette PNGs (smaller download)")
    a.add_argument("--self-test", action="store_true")
    a.add_argument("--fixture", help="write the synthetic sample pack (app tests + Hobbies Test preview) to this path")
    x = a.parse_args()
    if x.titleboss_side:
        MAX_SIDE["titleboss"] = x.titleboss_side
    if x.palette:
        PALETTE.add("titleboss")
    if x.self_test:
        self_test()
    if x.fixture:
        fm = fixture(x.fixture); print("fixture written:", x.fixture)
        # The cross-language check: the app's PaidPack.canonical must give this same digest for the fixture.
        open(os.path.splitext(x.fixture)[0] + ".digest", "w").write(approved_digest(fm) + "\n")
    if x.self_test or x.fixture:
        sys.exit(0)
    if x.cut:
        b = (cutout2 if x.v2 else cutout)(open(x.cut, "rb").read(), x.profile or "grey"); check_cut(b, x.cut)
        open(x.out, "wb").write(b); print("cut-out written:", x.out); sys.exit(0)
    if not x.raw or not x.provenance or not x.out:
        sys.exit("--raw, --provenance and --out are required (see --help)")
    sets = SETS if x.set == "all" else [x.set]
    w = build(x.raw, [json.load(open(f)) for f in x.provenance], sets, x.out,
              hero_of(x.hero_pack, [json.load(open(f)) for f in x.provenance]) if x.hero_pack else None, companion_map(x.companion_map) if x.companion_map else None,
              titles=title_map(x.title_map) if x.title_map else None)
    for s, (p, m) in w.items():
        print(f"pack written: {p} ({len(m['pictures'])} pictures)")
