#!/usr/bin/env python3
"""Private Blender pack (D896, D934, D938): makes the part files that Hobbies Test loads (`ui/blender/BlenderPackFiles.kt`).

Runs only on a private machine: the pictures and the packs never enter this public repository.
Each --part is one unpacked phone pack folder (its SHA256SUMS is checked first). Only pictures and data go in
(.webp, .json, .rig, .bin); program code, notes and texts are left out, because the phone never runs package code.

  python3 -I scripts/blender-pack.py --name R --part <dir A> --part <dir B> [--extra blenderprobe=<dir>] --out <dir>
  python3 -I scripts/blender-pack.py --self-test
"""
import argparse, hashlib, json, os, re, sys, tempfile, zipfile

KIND, FORMAT = "hobbies-blender-pack", 1
MAX_ZIP, MAX_FILE, MAX_PART, MAX_FILES = 28 * 1024 * 1024, 8 * 1024 * 1024, 48 * 1024 * 1024, 1500
SEG = r"[A-Za-z0-9][A-Za-z0-9_-]{0,63}"
PATH = re.compile(rf"^{SEG}(/{SEG}){{0,6}}\.(webp|json|rig|bin)$")
SKIP = {".js", ".md", ".txt", ""}
DATE = (2026, 12, 26, 0, 0, 0)


def sha(b):
    return hashlib.sha256(b).hexdigest()


def collect(root, prefix="", need_sums=False):
    """{path: bytes} of a folder, refusing links, unknown file kinds and a wrong SHA256SUMS."""
    sums = {}
    if os.path.exists(os.path.join(root, "SHA256SUMS")):
        for line in open(os.path.join(root, "SHA256SUMS")):
            h, p = line.rstrip("\n").split(None, 1)
            sums[p.lstrip("*").removeprefix("./")] = h
    elif need_sums:
        sys.exit(f"refused: {root} has no SHA256SUMS")
    if need_sums and not sums:
        sys.exit(f"refused: {root} has an empty SHA256SUMS")
    out, seen = {}, set()
    for d, _, names in os.walk(root):
        for n in names:
            full = os.path.join(d, n)
            rel = os.path.relpath(full, root)
            if os.path.islink(full):
                sys.exit(f"refused: {rel} is a link")
            b = open(full, "rb").read()
            if rel != "SHA256SUMS" and sums:
                if sums.get(rel) != sha(b):
                    sys.exit(f"refused: {rel} doesn't match SHA256SUMS")
                seen.add(rel)
            if os.path.splitext(n)[1] in SKIP:
                continue
            p = prefix + rel
            if not PATH.match(p) or p == "manifest.json" or not 1 <= len(b) <= MAX_FILE:
                sys.exit(f"refused: {p}")
            out[p] = b
    if set(sums) - seen:
        sys.exit(f"refused: missing files, for example {sorted(set(sums) - seen)[0]}")
    return out


def build(name, parts, out):
    low = [p.lower() for f in parts for p in f]
    if len(set(low)) != len(low):
        sys.exit("refused: the same file is in it twice")
    lists = [[{"p": p, "b": len(b), "s": sha(b)} for p, b in sorted(f.items())] for f in parts]
    ident = sha(json.dumps([KIND, FORMAT, name, lists], separators=(",", ":")).encode())[:16]
    os.makedirs(out, exist_ok=True)
    made = []
    for i, (f, files) in enumerate(zip(parts, lists), 1):
        if len(files) > MAX_FILES or sum(e["b"] for e in files) > MAX_PART:
            sys.exit(f"refused: part {i} is too large")
        man = {"kind": KIND, "format": FORMAT, "set": ident, "name": name, "part": i, "parts": len(parts), "files": files}
        path = os.path.join(out, f"Hobbies_Blender_{name}_part{i}of{len(parts)}.zip")
        with zipfile.ZipFile(path, "w", zipfile.ZIP_DEFLATED, compresslevel=9) as z:
            for p, b in [("manifest.json", json.dumps(man, separators=(",", ":")).encode())] + sorted(f.items()):
                z.writestr(zipfile.ZipInfo(p, DATE), b, zipfile.ZIP_STORED if p.endswith(".webp") else zipfile.ZIP_DEFLATED)
        if os.path.getsize(path) > MAX_ZIP:
            sys.exit(f"refused: part {i} is larger than 28 MB as a file")
        made.append(path)
        print(f"{os.path.basename(path)}  {len(files)} files  {os.path.getsize(path) / 1e6:.1f} MB  set {ident}")
    return made


def self_test():
    def refused(fn):
        try:
            fn()
        except SystemExit:
            return True
        return False
    with tempfile.TemporaryDirectory() as t:
        a, b = os.path.join(t, "a"), os.path.join(t, "b")
        os.makedirs(a + "/app"); os.makedirs(b + "/app/world")
        open(a + "/app/x.json", "w").write("{}"); open(a + "/app/run.js", "w").write("no")
        open(b + "/app/world/arena-paint.webp", "wb").write(b"RIFFxxxxWEBP")
        lines = [f"{sha(open(os.path.join(a, p), 'rb').read())}  {p}\n" for p in ("app/x.json", "app/run.js")]
        open(a + "/SHA256SUMS", "w").writelines(lines)
        one = build("T", [collect(a), collect(b)], t + "/o1"); two = build("T", [collect(a), collect(b)], t + "/o2")
        assert [open(p, "rb").read() for p in one] == [open(p, "rb").read() for p in two], "not repeatable"
        assert zipfile.ZipFile(one[0]).namelist() == ["manifest.json", "app/x.json"], "code or notes got in"
        assert refused(lambda: build("T", [collect(b), collect(b)], t + "/o3")), "twice"
        open(a + "/app/x.json", "w").write("[]"); assert refused(lambda: collect(a)), "changed file"
        open(b + "/app/tool.exe", "w").write("x"); assert refused(lambda: collect(b)), "unknown kind"
    print("self-test ok")


if __name__ == "__main__":
    ap = argparse.ArgumentParser()
    ap.add_argument("--name"); ap.add_argument("--part", action="append", default=[]); ap.add_argument("--out")
    ap.add_argument("--extra", action="append", default=[], help="folder=<dir>, added to part 1")
    ap.add_argument("--self-test", action="store_true")
    a = ap.parse_args()
    if a.self_test:
        self_test()
    else:
        if not a.name or not re.fullmatch(r"[A-Za-z0-9_-]{1,40}", a.name) or not 1 <= len(a.part) <= 4 or not a.out:
            ap.error("--name, 1 to 4 --part folders and --out are needed")
        got = [collect(p, need_sums=True) for p in a.part]
        for x in a.extra:
            pre, d = x.split("=", 1)
            more = collect(d, pre + "/")
            if set(more) & set(got[0]):
                sys.exit(f"refused: {x} would replace a file of the pack")
            got[0].update(more)
        build(a.name, got, a.out)
