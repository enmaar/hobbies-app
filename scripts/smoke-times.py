#!/usr/bin/env python3
"""Measure each smoke section's time from recent green CI emulator runs and show the shard loads (D435).

Usage (from the repo root only, with `gh` signed in): python3 -I scripts/smoke-times.py [RUNS]   # default: newest 250 green runs
Reads job logs through `gh api` (no artifact download), takes each section's newest measurement (its "===== [time]"
header to the next header or the end of the script), and prints the minutes per shard of scripts/smoke-select.sh.
A section with no measurement is counted as 1.5 minutes and marked "?". Paper only: changes nothing.
"""
import datetime, json, re, subprocess, sys

REPO = "enmaar/hobbies-app"
RUNS = int(sys.argv[1]) if len(sys.argv) > 1 else 250
CORE = {"Hero", "No", "First", "B02b", "Core", "Threads"}
# Section titles whose first word differs from the section id in smoke.sh.
ALIAS = {"P4-12a": "P4-12", "P4-13a": "P4-13", "P4": "P4-SAFE", "P4-17a": "P4-17", "P5-12/13": "P5-12",
         "P5-PICa": "P5-PIC", "P6-01": "P6-01p", "P6-02/03": "P6-02p", "P6-04": "P6-04p", "P6-06": "P6-06p",
         "P6-06+07": "P6-06", "P6-08+09": "P6-09"}
# Step titles whose first word is another section's name (P6-12b review): matched on the prefix.
PREFIX = [("P6-01a turn 2", "P6-01a2"), ("P6-04a save part", "P6-04a2"), ("P6-01b safety", "P6-01bs")]


def gh(path):
    r = subprocess.run(["gh", "api", path], capture_output=True, text=True)
    if r.returncode != 0:
        sys.exit(f"gh api {path} failed (signed in? network?): {r.stderr.strip()[:200]}")
    return r.stdout


def sh(cmd):
    return subprocess.run(["bash", "-c", cmd], capture_output=True, text=True).stdout


def main():
    runs, page = [], 1
    while len(runs) < RUNS and page <= 10:
        got = json.loads(gh(f"repos/{REPO}/actions/workflows/smoke.yml/runs?per_page=100&page={page}&status=success") or "{}")
        runs += [r["id"] for r in got.get("workflow_runs", [])]
        page += 1
        if not got.get("workflow_runs"):
            break
    best = {}
    for rid in runs[:RUNS]:
        jobs = json.loads(gh(f"repos/{REPO}/actions/runs/{rid}/jobs") or "{}").get("jobs", [])
        for j in jobs:
            if not j["name"].startswith("smoke"):
                continue
            hdr, started = [], False
            for line in gh(f"repos/{REPO}/actions/jobs/{j['id']}/logs").splitlines():
                try:
                    ts = datetime.datetime.fromisoformat(line[:26])
                except ValueError:
                    continue
                if "SMOKE MODE" in line:
                    started = True
                    continue
                if not started:
                    continue
                m = re.search(r"===== \[[0-9:]+\] (.*)", line)
                if m:
                    hdr.append((ts, m.group(1)))
                elif "##[group]" in line and hdr:
                    hdr.append((ts, "__END__"))
                    break
            for (t1, a), (t2, _) in zip(hdr, hdr[1:]):
                key = a.split()[0].rstrip(":")  # P6-12b: titles like "P6-03: ..." count too
                key = ALIAS.get(key, key)
                if a.startswith("P5-02b numbers"):   # section P5-02n's step title starts with "P5-02b"
                    key = "P5-02n"
                for pre, sec in PREFIX:              # P6-12b: titles whose first word names another section
                    if a.startswith(pre):
                        key = sec
                if key not in CORE and key not in best:
                    best[key] = (t2 - t1).total_seconds() / 60
    sections = sh("source scripts/smoke-select.sh; smoke_sections").split()
    shards = int(sh("source scripts/smoke-select.sh; echo $SMOKE_SHARDS"))
    load = {}
    for s in sections:
        n = int(sh(f"source scripts/smoke-select.sh; smoke_shard_of {s}"))
        load.setdefault(n, []).append(s)
    total = 0.0
    for n in range(1, shards + 1):
        mins = sum(best.get(s, 1.5) for s in load.get(n, []))
        total += mins
        names = " ".join(f"{s}({best[s]:.1f})" if s in best else f"{s}(?)" for s in load.get(n, []))
        print(f"shard {n}: {mins:5.1f} min sections (+ about 7.5 min core set): {names}")
    unmeasured = [s for s in sections if s not in best]
    if unmeasured:
        print(f"WARNING: {len(unmeasured)} sections have no measurement (counted as 1.5 min): {' '.join(unmeasured)}")
    print(f"total {total:.1f} min of sections over {shards} shards; the script limit is 33 min per shard")


main()
