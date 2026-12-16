#!/usr/bin/env python3
"""Builds the private sticker card pack (D565-D567) from the D511/D512 lab pictures.

Runs on a private machine: the pictures and the pack never enter this public repository. Inputs:
  --raw DIR        the decrypted lab pictures (k-<set>-<name>[-r2].png) and their provenance-*.json records
  --jobs DIR       the lab job lists (lab branch: lab/p5-12c/*.json), which name each card's sticker picture
  --stickers DIR   the app's sticker folders (app/src/main/assets/stickers)
  --out FILE       the pack (.zip)
For every built-in sticker it takes the newest approved picture (a D512 redo `-r2` wins over the first picture), checks the
picture against its paid provenance record (file and journal SHA-256 must match), scales it to 768x1152 and stores it as
WebP. It prints the approved digest that `CardArt.APPROVED` must pin. Deterministic apart from the random nonce.
"""
import argparse, glob, hashlib, io, json, os, re, secrets, sys, zipfile

from PIL import Image

KIND = "hobbies-card-pack"
ROUTE = "lab-p5-12c"
SIZE = (768, 1152)
QUALITY = 90


def sha(b):
    return hashlib.sha256(b).hexdigest()


def canonical(m):
    out = ["hobbies-card-pack-approved-v1", "nonce=" + m["nonce"], "route=" + m["route"]]
    for c in sorted(m["cards"], key=lambda c: c["card"]):
        out.append("card=" + "|".join([c["card"], c["asset"], c["rarity"], c["sha256"], str(c["bytes"]), str(c["width"]),
                                       str(c["height"]), c["mime"], c["source"]["sha256"], c["source"]["key"]]))
    return "\n".join(out) + "\n"


def sticker_id(set_name, entry):
    if entry.get("id"):
        return entry["id"].strip()
    return set_name + ":" + re.sub(r"[^a-z0-9]+", "_", entry["name"].strip().lower())


# A fixed made-up manifest and its digest: the app's CardArtTest asserts the same value, so the two canonical texts can't drift.
GOLDEN = {"format": 1, "kind": KIND, "route": ROUTE, "nonce": "%064x" % 7, "cards": [
    {"card": "FFX:b", "asset": "stickers/ffx/b.webp", "rarity": "RARE", "file": "c001.webp", "sha256": "%064x" % 2, "bytes": 22,
     "width": 768, "height": 1152, "mime": "image/webp", "source": {"variant": "v", "run": "1", "key": "k-b-r2", "logicalKey": "", "sha256": "%064x" % 4}},
    {"card": "FF9:a", "asset": "stickers/ff9/a.webp", "rarity": "COMMON", "file": "c000.webp", "sha256": "%064x" % 1, "bytes": 11,
     "width": 768, "height": 1152, "mime": "image/webp", "source": {"variant": "v", "run": "1", "key": "k-a", "logicalKey": "", "sha256": "%064x" % 3}},
]}

GOLDEN_DIGEST = "cad47743642c802e47950f0529df40d415fb3f08ecca48924f4aea0d08e76712"


def main():
    if sys.argv[1:] == ["--self-test"]:
        got = sha(canonical(GOLDEN).encode("utf-8"))
        print(got)
        sys.exit(0 if got == GOLDEN_DIGEST else "canonical text changed: the app's CardArtTest expects " + GOLDEN_DIGEST)
    ap = argparse.ArgumentParser()
    ap.add_argument("--raw", required=True)
    ap.add_argument("--jobs", required=True)
    ap.add_argument("--stickers", required=True)
    ap.add_argument("--out", required=True)
    a = ap.parse_args()

    # The app's built-in stickers: asset path -> (id, asset, rarity).
    stickers = {}
    for f in sorted(glob.glob(os.path.join(a.stickers, "*", "stickers.json"))):
        folder = os.path.basename(os.path.dirname(f))
        d = json.load(open(f, encoding="utf-8"))
        set_name = d["set"].strip().upper()
        for e in d.get("stickers", []):
            if not e.get("file"):
                continue
            asset = "stickers/%s/%s" % (folder, e["file"].strip())
            stickers[asset] = (sticker_id(set_name, e), asset, e.get("rarity", "COMMON").strip().upper())

    # Lab jobs: key -> sticker asset.
    key_asset = {}
    for f in sorted(glob.glob(os.path.join(a.jobs, "*.json"))):
        for j in json.load(open(f, encoding="utf-8"))["jobs"]:
            refs = j["refs"]
            if len(refs) != 1 or not refs[0].startswith("app/src/main/assets/"):
                sys.exit("job %s: not exactly one sticker reference" % j["key"])
            key_asset[j["key"]] = refs[0][len("app/src/main/assets/"):]

    # Paid provenance: key -> record (only settled pictures are in it).
    prov = {}
    for f in sorted(glob.glob(os.path.join(a.raw, "provenance-*.json"))):
        p = json.load(open(f, encoding="utf-8"))
        for o in p["outputs"]:
            prov[o["key"]] = dict(o, variant=p["variant"], run=p["run"])

    # Newest approved picture per sticker: the -r2 redo wins.
    chosen = {}
    for key, asset in key_asset.items():
        if key not in prov or not os.path.isfile(os.path.join(a.raw, key + ".png")):
            continue
        if asset not in stickers:
            sys.exit("job %s names %s, which isn't a built-in sticker" % (key, asset))
        # Only the first picture and one D512 redo (-r2) are known; anything else, or two of a kind, stops the build.
        if re.search(r"-r[0-9]+$", key) and not key.endswith("-r2"):
            sys.exit("job %s: unknown redo suffix" % key)
        old = chosen.get(asset)
        if old is not None and old.endswith("-r2") == key.endswith("-r2"):
            sys.exit("two pictures of the same kind for %s: %s and %s" % (asset, old, key))
        if old is None or key.endswith("-r2"):
            chosen[asset] = key
    missing = sorted(set(stickers) - set(chosen))
    if missing:
        sys.exit("no approved picture for: " + ", ".join(missing))

    cards, files = [], {}
    for n, asset in enumerate(sorted(chosen, key=lambda s: stickers[s][0])):
        key = chosen[asset]
        raw = open(os.path.join(a.raw, key + ".png"), "rb").read()
        rec = prov[key]
        if sha(raw) != rec["fileSha256"] or sha(raw) != rec["journalSha256"]:
            sys.exit("picture %s doesn't match its paid record" % key)
        img = Image.open(io.BytesIO(raw)).convert("RGB")
        if img.size[0] * 3 != img.size[1] * 2:
            sys.exit("picture %s isn't 2:3" % key)
        buf = io.BytesIO()
        img.resize(SIZE, Image.LANCZOS).save(buf, "WEBP", quality=QUALITY, method=6)
        b = buf.getvalue()
        name = "c%03d.webp" % n
        files[name] = b
        sid, asset_path, rarity = stickers[asset]
        cards.append({
            "card": sid, "asset": asset_path, "rarity": rarity, "file": name, "sha256": sha(b), "bytes": len(b),
            "width": SIZE[0], "height": SIZE[1], "mime": "image/webp",
            "source": {"variant": rec["variant"], "run": str(rec["run"]), "key": key, "logicalKey": rec.get("logicalKey", ""), "sha256": rec["fileSha256"]},
        })

    m = {"format": 1, "kind": KIND, "route": ROUTE, "nonce": secrets.token_hex(32), "cards": cards}
    with zipfile.ZipFile(a.out, "w", zipfile.ZIP_STORED) as z:
        z.writestr("manifest.json", json.dumps(m, indent=1))
        for name in sorted(files):
            z.writestr(name, files[name])
    for c in cards:
        print("%s <- %s" % (c["card"], c["source"]["key"]))
    print("cards: %d, pack bytes: %d" % (len(cards), os.path.getsize(a.out)))
    print("APPROVED digest: " + sha(canonical(m).encode("utf-8")))


if __name__ == "__main__":
    main()
