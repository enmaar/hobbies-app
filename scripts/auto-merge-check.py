#!/usr/bin/env python3
"""D198 (owner 2026-12-14): hands-off merges into `integration` for two safe kinds of pull request.

Runs in .github/workflows/auto-merge.yml, never in a Claude session (sessions still can't merge: guard.py).
It merges a pull request ONLY when every check below passes; anything else stays for the owner to merge.

  * DOCS: every changed file is a .md file outside the never-auto list (rules, hooks, workflows, frozen files).
  * LOW-RISK: no changed file is on the never-auto list (save data, backups, sync, IDs, money, privacy, signing,
    build setup, rules); the PR body says "Risk: LOW-RISK", "Sync/IDs/save format: no" and
    "Reviewers: <a> / <b>" with both scores >= 9.0; the "Build APK" run AND a real (not skipped) emulator run
    of "Smoke test on an emulator" are green on the exact head commit.
Always: label `auto-merge` present, no `hold` label, base `integration`, head branch `claude/**` in this
repository (never a fork), not a draft, the branch already contains the latest `integration` (so the tests ran
on what gets merged), and GitHub says it can merge cleanly.
Owner switches: remove the label, add `hold`, or disable the "Auto-merge" workflow in the Actions tab.

`python3 scripts/auto-merge-check.py --self-test` checks the rules without GitHub.
"""
import fnmatch
import json
import os
import re
import subprocess
import sys

# Never merged automatically, whatever the label says (owner merges these).
NEVER_AUTO = [
    "CLAUDE.md", "*/CLAUDE.md", ".claude/*", ".github/*",            # rules, safety locks, CI, signing checks
    "master-kit/prompts/B2[6-9].md", "master-kit/prompts/B[34]?.md",  # frozen (D94/D95)
    "master-kit/v1.1/MANIFEST.tsv", "*.pdf",
    "app/schemas/*", "*Migration*", "*Database*.kt",                 # Room schema / data migrations (rule 7)
    "*/backup/*", "*/sync/*", "*/cloud/*", "supabase/*",              # backup format, sync, online data (rules 8, 19)
    "*/rpg/*Ledger*", "*Ids*.kt", "*Id.kt", "scripts/ids-check*",       # stable IDs and the reward ledger (rules 4, 5)
    "*/generation/*", "*/privatebox/*", "*/prayer/*",                 # money gateway, encryption, private data (14, 16)
    "*.keystore", "*.jks", "*.gradle", "*.gradle.kts", "gradle/*", "gradle.properties",  # signing, build, libraries
    "*AndroidManifest.xml",                                           # permissions
]
MIN_SCORE = 9.0


def matches(path, patterns):
    return any(fnmatch.fnmatch(path, p) for p in patterns)


def classify(files, body):
    """Returns ("docs" | "low-risk", None) or (None, reason it stays with the owner)."""
    if not files:
        return None, "no changed files"
    blocked = [f for f in files if matches(f, NEVER_AUTO)]
    if all(f.endswith(".md") for f in files) and not blocked:
        return "docs", None
    if blocked:
        return None, "touches owner-merge files: " + ", ".join(blocked[:5])
    body = body or ""
    if not re.search(r"^\s*Risk:\s*LOW-RISK\b", body, re.M | re.I):
        return None, "PR body has no 'Risk: LOW-RISK' line"
    if not re.search(r"^\s*Sync/IDs/save format:\s*no\b", body, re.M | re.I):
        return None, "PR body has no 'Sync/IDs/save format: no' line (those batches need the ChatGPT review first)"
    m = re.search(r"^\s*Reviewers:\s*(\d+(?:\.\d+)?)\s*/\s*(\d+(?:\.\d+)?)", body, re.M | re.I)
    if not m:
        return None, "PR body has no 'Reviewers: a / b' line"
    if min(float(m.group(1)), float(m.group(2))) < MIN_SCORE:
        return None, "a reviewer score is below 9.0"
    return "low-risk", None


def gh(*args):
    out = subprocess.run(["gh", "api", *args], check=True, capture_output=True, text=True).stdout
    return json.loads(out) if out.strip() else None


def green_on(repo, sha, workflow_name, need_job=None):
    runs = gh(f"repos/{repo}/actions/runs?head_sha={sha}&per_page=50")["workflow_runs"]
    runs = [r for r in runs if r["name"] == workflow_name]
    if not runs or runs[0]["status"] != "completed" or runs[0]["conclusion"] != "success":
        return False
    if need_job:  # the smoke workflow is "success" even when its emulator job was skipped
        jobs = gh(f"repos/{repo}/actions/runs/{runs[0]['id']}/jobs")["jobs"]
        real = [j for j in jobs if j["name"].startswith(need_job)]
        return bool(real) and all(j["conclusion"] == "success" for j in real)
    return True


def check_pr(repo, number):
    pr = gh(f"repos/{repo}/pulls/{number}")
    labels = {l["name"] for l in pr["labels"]}
    if "auto-merge" not in labels or "hold" in labels:
        return None, "no auto-merge label (or on hold)"
    if pr["state"] != "open" or pr["draft"]:
        return None, "not an open, ready pull request"
    if pr["base"]["ref"] != "integration" or not pr["head"]["ref"].startswith("claude/"):
        return None, "only claude/** -> integration"
    if pr["head"]["repo"] is None or pr["head"]["repo"]["full_name"] != repo:
        return None, "pull requests from forks are never auto-merged"
    cmp = gh(f"repos/{repo}/compare/integration...{pr['head']['sha']}")
    if cmp["behind_by"] != 0:
        return None, "branch is behind integration: bring it up to date and let the checks run again"
    files, page = [], 1
    while True:
        batch = gh(f"repos/{repo}/pulls/{number}/files?per_page=100&page={page}")
        files += [f["filename"] for f in batch] + [f.get("previous_filename") for f in batch if f.get("previous_filename")]
        if len(batch) < 100:
            break
        page += 1
    kind, reason = classify(files, pr["body"])
    if not kind:
        return None, reason
    if kind == "low-risk":
        sha = pr["head"]["sha"]
        if not green_on(repo, sha, "Build APK"):
            return None, "Build APK (unit tests) is not green on the head commit yet"
        if not green_on(repo, sha, "Smoke test on an emulator", need_job="smoke"):
            return None, "no green emulator run on the head commit yet"
    if pr.get("mergeable") is not True:
        return None, "GitHub can't merge it cleanly (yet)"
    return kind, pr["head"]["sha"]


def self_test():
    ok_body = "Risk: LOW-RISK\nSync/IDs/save format: no\nReviewers: 9.3 / 9.1\n"
    cases = [
        (["master-kit/reports/P5-03_design.md", "master-kit/DECISIONS.md"], "", "docs"),
        (["CLAUDE.md"], "", None),
        (["master-kit/CLAUDE.md"], "", None),
        (["master-kit/prompts/B30.md"], "", None),
        (["app/src/main/java/com/hobbies/tracker/ui/HomeScreen.kt"], ok_body, "low-risk"),
        (["app/src/main/java/com/hobbies/tracker/ui/HomeScreen.kt"], ok_body.replace("9.1", "8.9"), None),
        (["app/src/main/java/com/hobbies/tracker/ui/HomeScreen.kt"], ok_body.replace(": no", ": yes"), None),
        (["app/src/main/java/com/hobbies/tracker/ui/HomeScreen.kt"], "Reviewers: 9.5 / 9.5", None),
        (["app/src/main/java/com/hobbies/tracker/backup/BackupFormat.kt"], ok_body, None),
        (["app/src/main/java/com/hobbies/tracker/sync/Sync.kt"], ok_body, None),
        (["app/src/main/java/com/hobbies/tracker/data/AppDatabase.kt"], ok_body, None),
        (["app/schemas/com.hobbies.tracker.data.AppDatabase/30.json"], ok_body, None),
        (["app/build.gradle.kts"], ok_body, None),
        (["app/src/main/AndroidManifest.xml"], ok_body, None),
        ([".github/workflows/build.yml"], ok_body, None),
        ([".claude/hooks/guard.py"], ok_body, None),
        (["app/src/main/java/com/hobbies/tracker/generation/Gateway.kt"], ok_body, None),
        (["app/src/main/java/com/hobbies/tracker/privatebox/Box.kt"], ok_body, None),
        (["supabase/migrations/1.sql"], ok_body, None),
        (["docs.md", "app/src/main/java/com/hobbies/tracker/ui/X.kt"], "", None),
        ([], ok_body, None),
    ]
    bad = 0
    for files, body, want in cases:
        got, why = classify(files, body)
        if got != want:
            bad += 1
            print("FAIL", files, "want", want, "got", got, why)
    print("auto-merge-check self-test:", "OK" if not bad else f"{bad} FAILED", f"({len(cases)} cases)")
    return 1 if bad else 0


def main():
    if "--self-test" in sys.argv:
        sys.exit(self_test())
    repo = os.environ["GITHUB_REPOSITORY"]
    numbers = [n for n in os.environ.get("PR_NUMBERS", "").split() if n.isdigit()]
    for n in numbers:
        kind, info = check_pr(repo, n)
        if not kind:
            print(f"PR #{n}: stays with the owner: {info}")
            continue
        gh("-X", "PUT", f"repos/{repo}/pulls/{n}/merge", "-f", "merge_method=merge", "-f", f"sha={info}")
        gh("-X", "POST", f"repos/{repo}/issues/{n}/comments", "-f",
           f"body=Merged automatically under D198 ({kind}): every auto-merge check passed on commit {info[:7]}. "
           "The owner can stop this any time: remove the `auto-merge` label, add `hold`, or disable the Auto-merge workflow.")
        print(f"PR #{n}: merged ({kind})")


if __name__ == "__main__":
    main()
