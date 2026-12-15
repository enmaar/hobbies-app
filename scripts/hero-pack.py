#!/usr/bin/env python3
"""P5-04b (D192 route A, D317): builds a hero pack from the owner's decrypted lab pictures.

Runs only on a private machine (the pictures and the pack never enter this public repository, D194). Input: a folder with
`hero-<pick>.png` (the picked look, e.g. hero-c2-r1.png) and the sheet round's `hero-s-<slot>-r<n>.png` for portrait,
front, side, back, scene and (optional) pieces. The `card` picture is cut from the portrait (3:4, centre), for free.
Output: a zip the app's "Import hero pictures" reads (app/.../generation/HeroPack.kt): manifest.json + flat PNG files,
each with its exact length, SHA-256, type and pixel size. Figure slots are always cut out (D318). Needs Pillow and numpy.

  python3 scripts/hero-pack.py --dir <pictures> --pick c2-r1 --sheet 1 --words <file with the description> \
      --provenance <the sheet run's hero-provenance.json> [--provenance <a resumed run's>] [--look-provenance <the look run's>] --out hero-pack.zip

External review closeout F05: a pack is built only when the sheet run's provenance record (written by the lab run, in the
same encrypted log) says that run drew on exactly this look (same pick name AND the same bytes: SHA-256), and every sheet
picture is exactly the file that run made from that pick (its journal key names the pick). With --look-provenance the look
must also be exactly a picture of that look run. F04: every picture must decode whole (Pillow loads every pixel).
      (D318: the character pictures are always cut out of the plain lab background: transparent, soft edges)
  python3 scripts/hero-pack.py --self-test
"""
import argparse, hashlib, io, json, os, struct, sys, tempfile, zipfile

SHEET = ["portrait", "front", "side", "back", "scene", "card"]
ROUTE = "lab-p5-04b"


def png_size(b):
    if b[:8] != b"\x89PNG\r\n\x1a\n" or b[12:16] != b"IHDR":
        raise ValueError("not a PNG")
    return struct.unpack(">II", b[16:24])


def sha(b):
    return hashlib.sha256(b).hexdigest()


def decodes(b, what):
    """Closeout F04: the whole picture decodes (not only its header)."""
    from PIL import Image
    try:
        with Image.open(io.BytesIO(b)) as im:
            im.load()
    except Exception as e:
        raise ValueError(f"{what} doesn't decode whole: {e}")


def check_provenance(provs, look_prov, pick, sheet_round, files):
    """Closeout F05: the sheet run(s) drew on exactly this look, and these are exactly the pictures made from it.

    Review N1/N2: a sheet round finished over several runs (one stopped at an unclear answer, then resumed) gives one
    record per run; all must name the same pick and the same look bytes, and their pictures are united (a key recorded
    twice with different bytes is refused). Each picture's file hash must equal the journal's output hash (N3/N7)."""
    if isinstance(provs, dict):
        provs = [provs]
    if not provs:
        raise ValueError("no provenance record")
    made = {}
    for prov in provs:
        if prov.get("kind") != "p5-04b-provenance" or prov.get("format") != 1:
            raise ValueError("not a P5-04b provenance record")
        if prov.get("pick") != pick:
            raise ValueError(f"the sheet run drew on the look {prov.get('pick')}, not {pick}")
        if prov.get("pickSha256") != sha(files["c1"]):
            raise ValueError("the look file is not the exact picture the sheet run drew on")
        for o in prov.get("outputs", []):
            if not isinstance(o, dict) or not o.get("key"):
                raise ValueError("a provenance output without a key")
            if o.get("journalSha256") != o.get("fileSha256"):
                raise ValueError(f"{o.get('key')}: the file is not what the journal recorded")
            if o["key"] in made and made[o["key"]].get("fileSha256") != o.get("fileSha256"):
                raise ValueError(f"{o['key']} is recorded twice with different pictures")
            made[o["key"]] = o
    for slot, b in files.items():
        if slot in ("c1", "card"):
            continue
        key = f"hero-s-{slot}-r{sheet_round}"
        o = made.get(key)
        if o is None:
            raise ValueError(f"{key} was not made by this sheet run")
        if o.get("fileSha256") != sha(b):
            raise ValueError(f"{key} is not the exact file the sheet run made")
        if not str(o.get("logicalKey", "")).endswith(f"-from-{pick}:s1#1"):
            raise ValueError(f"{key}'s journal key doesn't name the pick {pick}")
    if look_prov is not None:
        o = {x["key"]: x for x in look_prov.get("outputs", [])}.get(f"hero-{pick}")
        if look_prov.get("kind") != "p5-04b-provenance" or o is None or o.get("fileSha256") != sha(files["c1"]) \
                or o.get("journalSha256") != o.get("fileSha256"):
            raise ValueError("the look file is not exactly the picture its look run made")


CUTOUT = ["c1", "front", "side", "back", "scene", "pieces"]


def cutout(png_bytes, lo=12.0, hi=26.0):
    """The figure on a transparent background (soft edges), cut from the lab's plain grey background.

    Free and offline: the background is one flat colour (the jobs ask for #C8C8C8), so every pixel close to it that is
    connected to the picture's border becomes transparent, with a soft ramp for glow and edges; enclosed pockets of exact
    background colour too. The grey mixed into soft edges is removed again. Applied only AFTER the provenance check."""
    import numpy as np
    from PIL import Image, ImageDraw, ImageFilter
    a = np.asarray(Image.open(io.BytesIO(png_bytes)).convert("RGB")).astype(np.float32)
    border = np.concatenate([a[0], a[-1], a[:, 0], a[:, -1]])
    bg = np.median(border, axis=0)
    d = np.sqrt(((a - bg) ** 2).sum(-1))
    cand = Image.fromarray(((d < hi) * 255).astype(np.uint8)).copy()  # writable: floodfill edits it in place
    h, w = d.shape
    for x, y in [(x, 0) for x in range(w)] + [(x, h - 1) for x in range(w)] + [(0, y) for y in range(h)] + [(w - 1, y) for y in range(h)]:
        if cand.getpixel((x, y)) == 255:
            ImageDraw.floodfill(cand, (x, y), 128)
    region = np.asarray(cand) == 128
    alpha = np.ones(d.shape, np.float32)
    alpha[region] = np.clip((d[region] - lo) / (hi - lo), 0, 1)
    alpha[d < 4] = 0
    alpha = np.asarray(Image.fromarray((alpha * 255).astype(np.uint8)).filter(ImageFilter.GaussianBlur(0.8))).astype(np.float32) / 255
    k = alpha[..., None]
    col = np.where(k > 0.02, (a - (1 - k) * bg) / np.maximum(k, 0.02), a)
    out = io.BytesIO()
    Image.fromarray(np.dstack([np.clip(col, 0, 255), alpha * 255]).astype(np.uint8), "RGBA").save(out, "PNG", optimize=True)
    return out.getvalue()


def card_from(portrait_bytes):
    from PIL import Image
    im = Image.open(io.BytesIO(portrait_bytes)).convert("RGB")
    w, h = im.size
    cw = min(w, h * 3 // 4)
    ch = cw * 4 // 3
    left, top = (w - cw) // 2, max(0, (h - ch) // 2)
    out = io.BytesIO()
    im.crop((left, top, left + cw, top + ch)).save(out, "PNG", optimize=True)
    return out.getvalue()


def build(folder, pick, sheet_round, words, out_path, prov, look_prov=None, cut=True):
    words = " ".join(words.split())
    if not words or len(words) > 600:
        raise ValueError("the description must be 1-600 characters")
    if not words.isascii():
        raise ValueError("plain ASCII words only")
    files = {"c1": open(os.path.join(folder, f"hero-{pick}.png"), "rb").read()}
    for slot in ["portrait", "front", "side", "back", "scene", "pieces"]:
        p = os.path.join(folder, f"hero-s-{slot}-r{sheet_round}.png")
        if os.path.exists(p):
            files[slot] = open(p, "rb").read()
        elif slot != "pieces":
            raise FileNotFoundError(p)
    for slot, b in files.items():
        decodes(b, slot)
    check_provenance(prov, look_prov, pick, sheet_round, files)
    prov = prov if isinstance(prov, dict) else prov[0]
    files["card"] = card_from(files["portrait"])
    if cut:  # D318: figure slots are always cut out
        for slot in CUTOUT:
            if slot in files:
                files[slot] = cutout(files[slot])
                from PIL import Image
                im = Image.open(io.BytesIO(files[slot]))
                w, h = im.size
                if im.mode != "RGBA" or any(im.getpixel(p)[3] > 8 for p in [(0, 0), (w - 1, 0), (0, h - 1), (w - 1, h - 1)]):
                    raise ValueError(f"{slot} could not be cut out cleanly (is its background one flat colour?)")
                import numpy as np
                kept = int((np.asarray(im.getchannel("A")) > 128).sum())
                if kept < 0.02 * w * h:
                    raise ValueError(f"{slot}: the cut-out removed (almost) the whole figure")
    pictures = []
    for slot, b in files.items():
        w, h = png_size(b)
        if max(w, h) > 4096:
            raise ValueError(f"{slot} is larger than 4096 px")
        pictures.append({"slot": slot, "file": f"{slot}.png", "sha256": hashlib.sha256(b).hexdigest(), "bytes": len(b),
                         "width": w, "height": h, "mime": "image/png"})
    manifest = {"format": 1, "kind": "hobbies-hero-pack", "route": ROUTE, "description": words, "pictures": pictures,
                "provenance": {"pick": pick, "pickSha256": prov["pickSha256"], "sheetRun": prov.get("run"), "cutout": cut}}
    with zipfile.ZipFile(out_path, "w", zipfile.ZIP_DEFLATED) as z:
        z.writestr("manifest.json", json.dumps(manifest, indent=1))
        for p in pictures:
            z.writestr(p["file"], files[p["slot"]])
    return manifest


def self_test():
    from PIL import Image
    d = tempfile.mkdtemp()
    from PIL import ImageDraw
    def img(name, size, colour):  # a figure on the lab's flat grey background
        t = Image.new("RGB", size, (200, 200, 200)); ImageDraw.Draw(t).rectangle((12, 15, size[0] - 13, size[1] - 10), fill=colour)
        t.save(os.path.join(d, name), "PNG")
    img("hero-c2-r1.png", (64, 96), (40, 90, 160))
    img("hero-c1-r1.png", (64, 96), (41, 90, 160))
    slots = ["portrait", "front", "side", "back", "scene", "pieces"]
    for i, s in enumerate(slots):
        img(f"hero-s-{s}-r1.png", (64, 64) if s == "portrait" else (64, 96), (60 + i * 20, 90, 120))
    rd = lambda n: open(os.path.join(d, n), "rb").read()
    def prov(pick="c2-r1", look="hero-c2-r1.png", tweak=None):
        p = {"kind": "p5-04b-provenance", "format": 1, "run": "1", "variant": "p5-04b-s1", "pick": pick, "pickSha256": sha(rd(look)),
             "outputs": [{"key": f"hero-s-{s}-r1", "logicalKey": f"lab_hero:p5-04b/hero-s-{s}-r1-from-{pick}:s1#1", "journalSha256": sha(rd(f"hero-s-{s}-r1.png")),
                          "fileSha256": sha(rd(f"hero-s-{s}-r1.png"))} for s in slots]}
        if tweak:
            tweak(p)
        return p
    looks = {"kind": "p5-04b-provenance", "format": 1, "outputs": [{"key": "hero-c2-r1", "fileSha256": sha(rd("hero-c2-r1.png")),
                                                                    "journalSha256": sha(rd("hero-c2-r1.png"))}]}
    out = os.path.join(d, "pack.zip")
    words = "A broad-shouldered wanderer in a blue coat with a silver clasp."
    m = build(d, "c2-r1", 1, words, out, prov(), looks)
    got = sorted(p["slot"] for p in m["pictures"])
    assert got == sorted(["c1", "pieces"] + SHEET), got
    card = next(p for p in m["pictures"] if p["slot"] == "card")
    assert (card["width"], card["height"]) == (48, 64), card
    with zipfile.ZipFile(out) as z:
        for p in m["pictures"]:
            assert hashlib.sha256(z.read(p["file"])).hexdigest() == p["sha256"]
    for bad in ["", "x" * 601, "café"]:
        try:
            build(d, "c2-r1", 1, bad, out + ".bad", prov())
            raise AssertionError("accepted bad words")
        except ValueError:
            pass
    # Review N1: a sheet round finished over two runs: two records, united.
    whole = prov()
    first = dict(whole, outputs=whole["outputs"][:2]); second = dict(whole, outputs=whole["outputs"][2:])
    build(d, "c2-r1", 1, words, out + ".split", [first, second], looks)
    try:
        build(d, "c2-r1", 1, words, out + ".bad", [first], looks)
        raise AssertionError("accepted a sheet with pictures no record names")
    except ValueError:
        pass
    clash = dict(whole, outputs=[dict(whole["outputs"][0], fileSha256="2" * 64, journalSha256="2" * 64)])
    try:
        build(d, "c2-r1", 1, words, out + ".bad", [whole, clash], looks)
        raise AssertionError("accepted a key recorded with two pictures")
    except ValueError:
        pass
    def journal_differs(p):
        p["outputs"][1]["journalSha256"] = "3" * 64
    # F05: a sheet that drew on another look, another look's bytes, a sheet file not from that run, a key without the pick.
    def other_output(p):
        p["outputs"][2]["fileSha256"] = "0" * 64
    def other_key(p):
        p["outputs"][0]["logicalKey"] = "lab_hero:p5-04b/hero-s-portrait-r1-from-c1-r1:s1#1"
    for why, pr, lp in [("other pick", prov(pick="c1-r1", look="hero-c1-r1.png"), None),
                        ("same name, other bytes", prov(look="hero-c1-r1.png"), None),
                        ("sheet file not from that run", prov(tweak=other_output), None),
                        ("journal key of another pick", prov(tweak=other_key), None),
                        ("file differs from the journal's hash", prov(tweak=journal_differs), None),
                        ("look not from its look run", prov(), {"kind": "p5-04b-provenance", "format": 1, "outputs": [{"key": "hero-c2-r1", "fileSha256": "1" * 64}]})]:
        try:
            build(d, "c2-r1", 1, words, out + ".bad", pr, lp)
            raise AssertionError("accepted: " + why)
        except ValueError:
            pass
    # F04: a picture that doesn't decode whole (cut off) is refused.
    b = rd("hero-s-side-r1.png")
    open(os.path.join(d, "hero-s-side-r1.png"), "wb").write(b[: len(b) - 30])
    try:
        build(d, "c2-r1", 1, words, out + ".bad", prov())
        raise AssertionError("accepted a cut-off picture")
    except ValueError:
        pass
    open(os.path.join(d, "hero-s-side-r1.png"), "wb").write(b)
    # The cut-out: background transparent, the figure kept.
    with zipfile.ZipFile(out) as z:
        im = Image.open(io.BytesIO(z.read("front.png")))
        assert im.mode == "RGBA" and im.getpixel((0, 0))[3] == 0 and im.getpixel((32, 50))[3] == 255, im.mode
        assert Image.open(io.BytesIO(z.read("portrait.png"))).mode == "RGB"
    # D318 refusals: a figure touching a corner, a background that isn't one flat colour, a figure the cut would erase.
    b = rd("hero-s-front-r1.png")
    def gradient():
        g = Image.new("RGB", (64, 96)); g.putdata([(x * 3, y * 2, 100) for y in range(96) for x in range(64)]); return g
    for why, im in [("figure in a corner", Image.new("RGB", (64, 96), (200, 200, 200))),
                    ("gradient background", gradient()),
                    ("figure the colour of the background", Image.new("RGB", (64, 96), (200, 200, 200)))]:
        if why == "figure in a corner":
            ImageDraw.Draw(im).rectangle((0, 0, 30, 40), fill=(150, 60, 70))
        if why == "figure the colour of the background":
            ImageDraw.Draw(im).rectangle((12, 15, 50, 85), fill=(201, 200, 200))
        im.save(os.path.join(d, "hero-s-front-r1.png"), "PNG")
        try:
            build(d, "c2-r1", 1, words, out + ".bad", prov())
            raise AssertionError("accepted: " + why)
        except ValueError as e:
            assert "cut" in str(e) or "removed" in str(e), (why, e)
    open(os.path.join(d, "hero-s-front-r1.png"), "wb").write(b)
    # JPEG-like noise on the background still cuts clean (border-connected soft ramp).
    import random
    rnd = random.Random(4)
    n = Image.new("RGB", (64, 96)); n.putdata([tuple(max(0, min(255, 200 + int(rnd.gauss(0, 3)))) for _ in range(3)) for _ in range(64 * 96)])
    ImageDraw.Draw(n).rectangle((12, 15, 51, 85), fill=(150, 60, 70))
    nb = io.BytesIO(); n.save(nb, "PNG"); nc = Image.open(io.BytesIO(cutout(nb.getvalue())))
    bgs = [nc.getpixel((x, y))[3] for x in range(64) for y in range(96) if not (10 <= x <= 53 and 13 <= y <= 87)]
    assert sum(v > 8 for v in bgs) < 0.01 * len(bgs) and nc.getpixel((30, 50))[3] == 255, sum(v > 8 for v in bgs)
    t = Image.new("RGB", (40, 60), (200, 200, 200)); ImageDraw.Draw(t).rectangle((12, 15, 27, 50), fill=(150, 60, 70))
    b = io.BytesIO(); t.save(b, "PNG"); c = Image.open(io.BytesIO(cutout(b.getvalue())))
    assert c.getpixel((2, 2))[3] == 0 and c.getpixel((20, 30))[3] == 255, (c.getpixel((2, 2)), c.getpixel((20, 30)))
    print("hero-pack self-test: ok")
    return out


if __name__ == "__main__":
    a = argparse.ArgumentParser()
    a.add_argument("--dir"); a.add_argument("--pick"); a.add_argument("--sheet", type=int, default=1)
    a.add_argument("--words"); a.add_argument("--out"); a.add_argument("--self-test", action="store_true")
    a.add_argument("--fixture", help="with --self-test: also copy the synthetic pack here")
    a.add_argument("--provenance", action="append", help="the sheet run's hero-provenance.json (required; repeat for a round finished over several runs)")
    a.add_argument("--look-provenance", help="the look run's hero-provenance.json (recommended)")
    a.add_argument("--cutout", action="store_true", help="(default, D318) the figures are always cut out of the plain background")
    x = a.parse_args()
    if x.self_test:
        p = self_test()
        if x.fixture:
            import shutil; shutil.copyfile(p, x.fixture)
        sys.exit(0)
    if not x.provenance:
        sys.exit("--provenance (the sheet run's hero-provenance.json) is required")
    lp = json.load(open(x.look_provenance)) if x.look_provenance else None
    m = build(x.dir, x.pick, x.sheet, open(x.words).read(), x.out, [json.load(open(f)) for f in x.provenance], lp)
    print("pack written:", x.out, "pictures:", len(m["pictures"]))
