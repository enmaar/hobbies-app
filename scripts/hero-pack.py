#!/usr/bin/env python3
"""P5-04b (D192 route A, D317): builds a hero pack from the owner's decrypted lab pictures.

Runs only on a private machine (the pictures and the pack never enter this public repository, D194). Input: a folder with
`hero-<pick>.png` (the picked look, e.g. hero-c2-r1.png) and the sheet round's `hero-s-<slot>-r<n>.png` for portrait,
front, side, back, scene and (optional) pieces. The `card` picture is cut from the portrait (3:4, centre), for free.
Output: a zip the app's "Import hero pictures" reads (app/.../generation/HeroPack.kt): manifest.json + flat PNG files,
each with its exact length, SHA-256, type and pixel size.

  python3 scripts/hero-pack.py --dir <pictures> --pick c2-r1 --sheet 1 --words <file with the description> --out hero-pack.zip
  python3 scripts/hero-pack.py --self-test
"""
import argparse, hashlib, io, json, os, struct, sys, tempfile, zipfile

SHEET = ["portrait", "front", "side", "back", "scene", "card"]
ROUTE = "lab-p5-04b"


def png_size(b):
    if b[:8] != b"\x89PNG\r\n\x1a\n" or b[12:16] != b"IHDR":
        raise ValueError("not a PNG")
    return struct.unpack(">II", b[16:24])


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


def build(folder, pick, sheet_round, words, out_path):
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
    files["card"] = card_from(files["portrait"])
    pictures = []
    for slot, b in files.items():
        w, h = png_size(b)
        if max(w, h) > 4096:
            raise ValueError(f"{slot} is larger than 4096 px")
        pictures.append({"slot": slot, "file": f"{slot}.png", "sha256": hashlib.sha256(b).hexdigest(), "bytes": len(b),
                         "width": w, "height": h, "mime": "image/png"})
    manifest = {"format": 1, "kind": "hobbies-hero-pack", "route": ROUTE, "description": words, "pictures": pictures}
    with zipfile.ZipFile(out_path, "w", zipfile.ZIP_DEFLATED) as z:
        z.writestr("manifest.json", json.dumps(manifest, indent=1))
        for p in pictures:
            z.writestr(p["file"], files[p["slot"]])
    return manifest


def self_test():
    from PIL import Image
    d = tempfile.mkdtemp()
    def img(name, size, colour):
        Image.new("RGB", size, colour).save(os.path.join(d, name), "PNG")
    img("hero-c2-r1.png", (64, 96), (40, 90, 160))
    for i, s in enumerate(["portrait", "front", "side", "back", "scene", "pieces"]):
        img(f"hero-s-{s}-r1.png", (64, 64) if s == "portrait" else (64, 96), (60 + i * 20, 90, 120))
    out = os.path.join(d, "pack.zip")
    m = build(d, "c2-r1", 1, "A broad-shouldered wanderer in a blue coat with a silver clasp.", out)
    slots = sorted(p["slot"] for p in m["pictures"])
    assert slots == sorted(["c1", "pieces"] + SHEET), slots
    card = next(p for p in m["pictures"] if p["slot"] == "card")
    assert (card["width"], card["height"]) == (48, 64), card
    with zipfile.ZipFile(out) as z:
        for p in m["pictures"]:
            assert hashlib.sha256(z.read(p["file"])).hexdigest() == p["sha256"]
    for bad in ["", "x" * 601, "café"]:
        try:
            build(d, "c2-r1", 1, bad, out + ".bad")
            raise AssertionError("accepted bad words")
        except ValueError:
            pass
    print("hero-pack self-test: ok")
    return out


if __name__ == "__main__":
    a = argparse.ArgumentParser()
    a.add_argument("--dir"); a.add_argument("--pick"); a.add_argument("--sheet", type=int, default=1)
    a.add_argument("--words"); a.add_argument("--out"); a.add_argument("--self-test", action="store_true")
    a.add_argument("--fixture", help="with --self-test: also copy the synthetic pack here")
    x = a.parse_args()
    if x.self_test:
        p = self_test()
        if x.fixture:
            import shutil; shutil.copyfile(p, x.fixture)
        sys.exit(0)
    m = build(x.dir, x.pick, x.sheet, open(x.words).read(), x.out)
    print("pack written:", x.out, "pictures:", len(m["pictures"]))
