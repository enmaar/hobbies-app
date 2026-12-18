#!/usr/bin/env python3
"""P6-02a same-scene reader prototype (D516): the manga sample file for Hobbies Test (`story/SameScene.kt`).

Runs only on a private machine: the paid pictures and the pack never enter this public repository.
Input: the decrypted lab pictures of run 49821761652 (variant p6-02a-1, `m-manhwa-p1.png` .. `m-manhwa-p6.png`, exactly
as the lab run wrote them) and that run's decrypted `paid-provenance.json`. Each panel's SHA-256 must equal the
provenance record's file hash AND its journal hash (the exact paid output); the app then checks the same hashes again
against its pinned list. Panels are full scenes, so they are not cut out (D318 exempts scene and card art).
Output: one deterministic zip (`manifest.json` + `p1.png` .. `p6.png`, fixed zip dates).

  python3 scripts/story-sample-pack.py --raw <dir> --provenance <json> --out <file.zip>
  python3 scripts/story-sample-pack.py --fixture --out <file.zip>     (the tiny made-up pack of the smoke run)
  python3 scripts/story-sample-pack.py --self-test
"""
import argparse, hashlib, json, os, re, struct, sys, tempfile, zipfile, zlib

FORMAT = 1
KIND = "hobbies-story-sample"
ROUTE = "lab-p6-02a"
SYNTHETIC = "synthetic"
SCENE = "M1"
STYLE = "manhwa"
PANELS = 6
VARIANT = "p6-02a-1"
DATE = (2026, 12, 16, 0, 0, 0)
HEX = re.compile(r"^[0-9a-f]{64}$")
# The app's pinned list (story/SameScene.kt APPROVED): a wrong run's file is refused here, not first on the phone.
APPROVED = [
    "021b2363211d1aa29bd657b50c09f4e511bcf0ed6a2e2969d49caf70207e1b50",
    "f6cc51baa2efa08be7bd8d85b6bc3513cd13b1b1e366700487cd873e54a75ae8",
    "8ac6dc689417270f577dc7c2869629d597c226651868aff52aa1d98c2b031e77",
    "4f5453abd8e729553019fa8ba77951c2c8a6829a9b6e0a9cc54bbabfaf98afbe",
    "d54d0e01d42ddeb3913d93b212bdc56ec5c625a387d1ce42495a4aa6d871c3f1",
    "e2da0a71a04a157000451b027e318362e462cda2edb26e370fecfcd0b1d1d869",
]
REPO = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))


def sha(b):
    return hashlib.sha256(b).hexdigest()


def png_size(b):
    if b[:8] != b"\x89PNG\r\n\x1a\n" or b[12:16] != b"IHDR":
        raise SystemExit("not a PNG")
    return struct.unpack(">II", b[16:24])


def tiny_png(w, h, rgb):
    """A deterministic solid-colour PNG (no library, so the fixture's bytes and hashes never drift)."""
    def chunk(t, d):
        return struct.pack(">I", len(d)) + t + d + struct.pack(">I", zlib.crc32(t + d) & 0xFFFFFFFF)
    row = b"\x00" + bytes(rgb) * w
    return (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", w, h, 8, 2, 0, 0, 0))
            + chunk(b"IDAT", zlib.compress(row * h, 9)) + chunk(b"IEND", b""))


def write_pack(out, route, panels):
    """panels: list of 6 PNG byte strings, panel 1 first. Never written inside this public repository's checkout,
    except the made-up fixture."""
    if route != SYNTHETIC and os.path.abspath(out).startswith(REPO + os.sep):
        raise SystemExit("the real sample file must not be written inside the repository")
    entries = []
    for i, b in enumerate(panels, 1):
        w, h = png_size(b)
        entries.append({"n": i, "file": f"p{i}.png", "sha256": sha(b), "bytes": len(b), "width": w, "height": h})
    manifest = {"format": FORMAT, "kind": KIND, "route": route, "scene": SCENE, "style": STYLE, "panels": entries}
    tmp = out + ".part"
    with zipfile.ZipFile(tmp, "w", zipfile.ZIP_STORED) as z:
        def put(name, data):
            zi = zipfile.ZipInfo(name, DATE)
            zi.external_attr = 0o644 << 16
            z.writestr(zi, data)
        put("manifest.json", json.dumps(manifest, indent=1, sort_keys=True).encode())
        for i, b in enumerate(panels, 1):
            put(f"p{i}.png", b)
    os.replace(tmp, out)
    return entries


def real(raw, provenance, out, pinned=None):
    pinned = APPROVED if pinned is None else pinned
    prov = json.load(open(provenance))
    if prov.get("kind") != "p5-paid-provenance" or prov.get("format") != 1:
        raise SystemExit("not a lab provenance record (kind p5-paid-provenance, format 1)")
    if prov.get("variant") != VARIANT:
        raise SystemExit(f"provenance is for {prov.get('variant')!r}, expected {VARIANT}")
    by_key = {o.get("key"): o for o in prov.get("outputs", []) if isinstance(o, dict)}
    panels = []
    for n in range(1, PANELS + 1):
        key = f"m-{STYLE}-p{n}"
        o = by_key.get(key)
        if o is None:
            raise SystemExit(f"{key}: not in the provenance record")
        fs, js = o.get("fileSha256", ""), o.get("journalSha256", "")
        if not (isinstance(fs, str) and isinstance(js, str) and HEX.match(fs) and HEX.match(js)):
            raise SystemExit(f"{key}: the provenance hashes are missing or malformed")
        b = open(os.path.join(raw, key + ".png"), "rb").read()
        h = sha(b)
        if not (h == fs == js):
            raise SystemExit(f"{key}: the file is not the exact paid output")
        if h != pinned[n - 1]:
            raise SystemExit(f"{key}: not the approved panel the app expects")
        png_size(b)
        panels.append(b)
    for e in write_pack(out, ROUTE, panels):
        print(f"p{e['n']} {e['width']}x{e['height']} {e['sha256']}")
    print("pack", sha(open(out, "rb").read()), out)


def fixture_panels():
    sizes = [(24, 36), (24, 24), (36, 24), (24, 24), (24, 24), (24, 36)]
    colours = [(40, 30, 70), (70, 90, 120), (120, 60, 30), (90, 40, 40), (150, 90, 50), (30, 60, 90)]
    return [tiny_png(w, h, c) for (w, h), c in zip(sizes, colours)]


def self_test():
    with tempfile.TemporaryDirectory() as d:
        a, b = os.path.join(d, "a.zip"), os.path.join(d, "b.zip")
        write_pack(a, SYNTHETIC, fixture_panels())
        write_pack(b, SYNTHETIC, fixture_panels())
        assert open(a, "rb").read() == open(b, "rb").read(), "not deterministic"
        with zipfile.ZipFile(a) as z:
            assert sorted(z.namelist()) == ["manifest.json"] + [f"p{i}.png" for i in range(1, 7)]
            m = json.loads(z.read("manifest.json"))
            assert m["route"] == SYNTHETIC and len(m["panels"]) == 6
            for e in m["panels"]:
                assert sha(z.read(e["file"])) == e["sha256"]
        # A wrong provenance (file hash differs) is refused.
        raw = os.path.join(d, "raw"); os.makedirs(raw)
        outs = []
        for i, p in enumerate(fixture_panels(), 1):
            open(os.path.join(raw, f"m-{STYLE}-p{i}.png"), "wb").write(p)
            outs.append({"key": f"m-{STYLE}-p{i}", "fileSha256": sha(p), "journalSha256": sha(p)})
        outs[2]["journalSha256"] = "0" * 64
        pj = os.path.join(d, "prov.json")
        good = [o["fileSha256"] for o in outs]
        def prov(o):
            json.dump({"kind": "p5-paid-provenance", "format": 1, "variant": VARIANT, "outputs": o}, open(pj, "w"))
        prov(outs)
        try:
            real(raw, pj, os.path.join(d, "c.zip"), pinned=good); raise AssertionError("a wrong journal hash was accepted")
        except SystemExit:
            pass
        outs[2]["journalSha256"] = good[2]
        prov(outs)
        real(raw, pj, os.path.join(d, "ok.zip"), pinned=good)  # all right: accepted
        try:
            real(raw, pj, os.path.join(d, "c.zip")); raise AssertionError("a file outside the app's pinned list was accepted")
        except SystemExit:
            pass
        del outs[4]["fileSha256"]
        prov(outs)
        try:
            real(raw, pj, os.path.join(d, "c.zip"), pinned=good); raise AssertionError("a missing hash was accepted")
        except SystemExit:
            pass
    print("self-test ok")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--raw"); ap.add_argument("--provenance"); ap.add_argument("--out")
    ap.add_argument("--fixture", action="store_true"); ap.add_argument("--self-test", action="store_true")
    a = ap.parse_args()
    if a.self_test:
        return self_test()
    if a.fixture:
        for e in write_pack(a.out, SYNTHETIC, fixture_panels()):
            print(e["sha256"])
        return
    if not (a.raw and a.provenance and a.out):
        ap.error("--raw, --provenance and --out are needed")
    real(a.raw, a.provenance, a.out)


if __name__ == "__main__":
    main()
