#!/usr/bin/env python3
"""Boss Motion 03 (D880): builds the PRIVATE Hobbies Test template pack from an unpacked motion kit.

Writes <out>/bossmotion/: templates.json (the template registry: rigs, paintings, digests, scale, contact point,
signature ending), bind.json (art bindings: boss art key -> template, optional ending override; version 1 visual
metadata), rig/*.rig and art/*.webp (copied byte for byte, digests checked against the kit's bosses.json).

The output contains private study art: keep it out of this public repository and of CI; build a Hobbies Test with
-Phobbies.privateArt=<out>. The boss names in --bind stay private too; only their hashed art keys reach the pack.

  python3 scripts/boss-motion-pack.py --kit /tmp/kit --bind private-bind.json --out /tmp/private-art

--bind JSON: {"bindings": [{"name": "<boss name as shown>", "template": 2, "ending": null}]}
             a binding may list "poses": [{"pose": 3, "art": "<file under --art-dir>", "status": "validated"}]
             to put new art on a template pose (status "candidate" = review still required: the app keeps it still).
"""
import argparse, hashlib, json, re, shutil, sys
from pathlib import Path


def sha(p: Path) -> str:
    return hashlib.sha256(p.read_bytes()).hexdigest()


def key(name: str) -> str:
    # The app's SkinPlusRules.key: trimmed, lower case, single spaces, SHA-256, first 16 hex digits.
    return hashlib.sha256(" ".join(name.strip().lower().split()).encode()).hexdigest()[:16]


def contacts(timeline: str):
    t = re.search(r"const \[tx,ty\]=(\[\[[0-9,\[\]]+\]\])\[k-1\]", timeline)
    h = re.search(r"s===4\?(\[[0-9,]+\])\[k-1\]", timeline)
    if not t or not h:
        sys.exit("timeline.js: contact table not found")
    return json.loads(t.group(1)), json.loads(h.group(1))


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--kit", type=Path, required=True)
    ap.add_argument("--bind", type=Path, required=True)
    ap.add_argument("--art-dir", type=Path)
    ap.add_argument("--out", type=Path, required=True)
    o = ap.parse_args()
    cat = json.loads((o.kit / "bosses.json").read_text())
    tgt, h4 = contacts((o.kit / "playback" / "timeline.js").read_text())
    dst = o.out / "bossmotion"
    (dst / "rig").mkdir(parents=True, exist_ok=True)
    (dst / "art").mkdir(parents=True, exist_ok=True)
    templates, by_id = [], {}
    for s in cat["styles"]:
        k = s["style"]
        poses = []
        for p in s["poses"]:
            rig, art = o.kit / "playback" / "bind" / p["rig"], o.kit / "playback" / "art" / p["art"]
            if sha(rig) != p["sha256"] or sha(art) != p["art_sha256"]:
                sys.exit(f"digest mismatch in the kit: {p['rig']} / {p['art']}")
            name = f"{k}_{p['stage']}"
            shutil.copyfile(rig, dst / "rig" / f"{name}.rig")
            shutil.copyfile(art, dst / "art" / f"{name}.webp")
            poses.append({
                "pose": p["stage"], "rig": f"{name}.rig", "rig_sha256": p["sha256"], "art": f"{name}.webp", "art_sha256": p["art_sha256"],
                "scale": p["previewScale"], "contact": [tgt[k - 1][0], h4[k - 1] if p["stage"] == 4 else tgt[k - 1][1]],
                "fitted_only": p["fitted_only"],
            })
        t = {"template": k, "name": s["name"], "ending": s["defaultEnding"], "poses": poses}
        templates.append(t)
        by_id[k] = t
    (dst / "templates.json").write_text(json.dumps({"version": 1, "revision": cat["templateRevision"], "templates": templates}, indent=1))
    bindings = []
    for b in json.loads(o.bind.read_text())["bindings"]:
        t = by_id[b["template"]]
        ending = b.get("ending")
        if ending is not None and ending not in (0, 1, 2, 3):
            sys.exit("ending override must be 0-3")
        over = {p["pose"]: p for p in b.get("poses", [])}
        poses = []
        for p in t["poses"]:
            q = over.get(p["pose"])
            if q is None:
                poses.append({"pose": p["pose"], "art_sha256": p["art_sha256"], "rig_sha256": p["rig_sha256"], "status": "registered"})
                continue
            if q["status"] not in ("validated", "candidate"):
                sys.exit("new art status must be validated or candidate")
            src = o.art_dir / q["art"]
            name = f"new/{sha(src)[:16]}.webp"
            (dst / "art" / "new").mkdir(exist_ok=True)
            shutil.copyfile(src, dst / "art" / name)
            poses.append({"pose": p["pose"], "art": name, "art_sha256": sha(src), "rig_sha256": p["rig_sha256"], "status": q["status"]})
        bindings.append({"art_key": key(b["name"]), "template": b["template"], "ending": ending, "poses": poses})
    (dst / "bind.json").write_text(json.dumps({"version": 1, "bindings": bindings}, indent=1))
    print(f"{len(templates)} templates, {sum(len(t['poses']) for t in templates)} poses, {len(bindings)} bindings -> {dst}")


if __name__ == "__main__":
    main()
