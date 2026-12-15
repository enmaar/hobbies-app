#!/usr/bin/env python3
"""D198 (owner 2026-12-14): hands-off merges into `integration` for two safe kinds of pull request.

Runs in .github/workflows/auto-merge.yml, never in a Claude session (sessions still can't merge: guard.py).
It merges a pull request ONLY when every check below passes; anything else stays for the owner to merge.

  * DOCS: every changed file is a .md file outside the never-auto list (rules, hooks, workflows, frozen files).
  * RISKY (D290): only save-format or migration PRs ("Kind: save format|migration"), none of the always-owner files
    (rules, CI, signing, build, release, online database, money, privacy); "Reviewers: a / b" and "ChatGPT: x" all
    >= 9.0; the `phone-ok` label AND a "Phone OK:" comment quoting the owner, both added after the last commit; the
    same green build + emulator run and up-to-date checks as LOW-RISK.
  * LOW-RISK: no changed file is on the never-auto list (save data, backups, sync, IDs, money, privacy, signing,
    build setup, rules); the PR body says "Risk: LOW-RISK", "Sync/IDs/save format: no" and
    "Reviewers: <a> / <b>" with both scores >= 9.0; the "Build APK" run AND a real (not skipped) emulator run
    of "Smoke test on an emulator" are green on the exact head commit.
Always: label `auto-merge` present, no `hold` label, base `integration`, head branch `claude/**` in this
repository (never a fork), not a draft, GitHub says it can merge cleanly, and for code (LOW-RISK, RISKY) the branch
already contains the latest `integration`, so the tests ran on what gets merged.
Owner switches: remove the label, add `hold`, or disable the "Auto-merge" workflow in the Actions tab.

`python3 scripts/auto-merge-check.py --self-test` checks the rules without GitHub.
"""
import fnmatch
import json
import os
import re
import subprocess
import sys
import time

# Never merged automatically, whatever the label or class (owner merges these): rules, CI, signing, build setup,
# release, online database, permissions, money and private data.
ALWAYS_OWNER = [
    "CLAUDE.md", "*/CLAUDE.md", ".claude/*", ".github/*",            # rules, safety locks, CI, signing checks
    "scripts/auto-merge-check.py", "scripts/lab-workflow-check*",     # these merge rules themselves
    "master-kit/prompts/B2[6-9].md", "master-kit/prompts/B[34]?.md",  # frozen (D94/D95)
    "master-kit/v1.1/MANIFEST.tsv", "*.pdf",
    "supabase/*",                                                     # online data (rule 8)
    "*/generation/*", "*/privatebox/*", "*/prayer/*",                 # money gateway, encryption, private data (14, 16)
    "*.keystore", "*.jks", "*.gradle", "*.gradle.kts", "gradle/*", "gradle.properties",  # signing, build, libraries
    "*AndroidManifest.xml",                                           # permissions
]
# Save format and migrations: never in the docs or LOW-RISK class; allowed only in the RISKY class (D290), which
# also needs ChatGPT >= 9.0, both reviewers >= 9.0 and the owner's phone OK given after the last commit.
RISKY_ONLY = [
    "app/schemas/*", "*Migration*", "*Database*.kt",                 # Room schema / data migrations (rule 7)
    "*/backup/*", "*/sync/*", "*/cloud/*",                            # backup format, sync (rule 19)
    "*/rpg/*Ledger*", "*Ids*.kt", "*Id.kt", "scripts/ids-check*",       # stable IDs and the reward ledger (rules 4, 5)
]
NEVER_AUTO = ALWAYS_OWNER + RISKY_ONLY
MIN_SCORE = 9.0


def matches(path, patterns):
    return any(fnmatch.fnmatch(path, p) for p in patterns)


def scores_ok(body, name, count):
    m = re.search(r"^\s*" + name + r":\s*(\d+(?:\.\d+)?)" + (r"\s*/\s*(\d+(?:\.\d+)?)" if count == 2 else ""),
                  body, re.M | re.I)
    return bool(m) and min(float(g) for g in m.groups()) >= MIN_SCORE


def classify(files, body):
    """Returns ("docs" | "low-risk" | "risky", None) or (None, reason it stays with the owner)."""
    if not files:
        return None, "no changed files"
    body = body or ""
    if re.search(r"^\s*Risk:\s*RISKY\b", body, re.M | re.I):
        owner = [f for f in files if matches(f, ALWAYS_OWNER)]
        if owner:
            return None, "RISKY PR touches owner-merge files (signing, build, release, rules, money, privacy): " + ", ".join(owner[:5])
        if not re.search(r"^\s*Kind:\s*(save format|migration)\b", body, re.M | re.I):
            return None, "RISKY auto-merge covers only save-format and migration PRs ('Kind: save format' or 'Kind: migration')"
        if not scores_ok(body, "Reviewers", 2):
            return None, "RISKY needs 'Reviewers: a / b' with both >= 9.0"
        if not scores_ok(body, "ChatGPT", 1):
            return None, "RISKY needs 'ChatGPT: x' >= 9.0"
        return "risky", None
    blocked = [f for f in files if matches(f, NEVER_AUTO)]
    if all(f.endswith(".md") for f in files) and not blocked:
        return "docs", None
    if blocked:
        return None, "touches owner-merge files: " + ", ".join(blocked[:5])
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


def phone_ok_after_head(repo, number, sha, labels):
    """D290: the owner's phone OK must be newer than the last commit. Claude adds the `phone-ok` label and a PR comment
    starting 'Phone OK:' that quotes the owner's message, only after the owner said it; both must postdate the head."""
    if "phone-ok" not in labels:
        return "RISKY needs the `phone-ok` label (added only after the owner says the phone test is OK)"
    head_time = gh(f"repos/{repo}/commits/{sha}")["commit"]["committer"]["date"]
    events = gh(f"repos/{repo}/issues/{number}/events?per_page=100")
    added = [e["created_at"] for e in events if e["event"] == "labeled" and e["label"]["name"] == "phone-ok"]
    if not added or max(added) <= head_time:
        return "`phone-ok` was added before the last commit: the phone test must cover the final code (remove and re-add it after a new OK)"
    comments = gh(f"repos/{repo}/issues/{number}/comments?per_page=100")
    if not any(c["body"].lstrip().lower().startswith("phone ok:") and c["created_at"] > head_time for c in comments):
        return "no 'Phone OK:' comment quoting the owner after the last commit"
    return None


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
    files, page = [], 1
    while True:
        batch = gh(f"repos/{repo}/pulls/{number}/files?per_page=100&page={page}")
        files += [f["filename"] for f in batch] + [f.get("previous_filename") for f in batch if f.get("previous_filename")]
        if len(batch) < 100:
            break
        page += 1
    checked_sha = pr["head"]["sha"]
    kind, reason = classify(files, pr["body"])
    if not kind:
        return None, reason
    if kind == "risky":
        why = phone_ok_after_head(repo, number, pr["head"]["sha"], labels)
        if why:
            return None, why
    if kind in ("low-risk", "risky"):
        # Code must be tested on exactly what lands. Docs PRs run no tests; a conflict shows up in `mergeable` below.
        cmp = gh(f"repos/{repo}/compare/integration...{pr['head']['sha']}")
        if cmp["behind_by"] != 0:
            return None, "branch is behind integration: bring it up to date and let the checks run again"
        sha = pr["head"]["sha"]
        if not green_on(repo, sha, "Build APK"):
            return None, "Build APK (unit tests) is not green on the head commit yet"
        if not green_on(repo, sha, "Smoke test on an emulator", need_job="smoke"):
            return None, "no green emulator run on the head commit yet"
    # GitHub works out `mergeable` in the background after every change to integration (null until then), so right
    # after a merge it is not known yet: ask again for up to ~40 s before giving up for this run.
    for _ in range(8):
        if pr.get("mergeable") is not None:
            break
        time.sleep(5)
        pr = gh(f"repos/{repo}/pulls/{number}")
    if pr["head"]["sha"] != checked_sha:
        return None, "a new commit arrived during the check: it will be checked on the next run"
    if pr.get("mergeable") is not True:
        return None, "GitHub can't merge it cleanly (yet)"
    return kind, pr["head"]["sha"]


def self_test():
    risky = "Risk: RISKY\nKind: save format\nReviewers: 9.1 / 9.3\nChatGPT: 9.2\n"
    ok_body = "Risk: LOW-RISK\nSync/IDs/save format: no\nReviewers: 9.3 / 9.1\n"
    cases = [
        (["master-kit/reports/P5-03_design.md", "master-kit/DECISIONS.md"], "", "docs"),
        (["CLAUDE.md"], "", None),
        (["scripts/auto-merge-check.py"], ok_body, None),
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
        # D290 RISKY class
        (["app/src/main/java/com/hobbies/tracker/backup/BackupFormat.kt", "app/schemas/x/31.json"], risky, "risky"),
        (["app/src/main/java/com/hobbies/tracker/data/AppDatabase.kt"], risky.replace("save format", "migration"), "risky"),
        (["app/src/main/java/com/hobbies/tracker/backup/BackupFormat.kt"], risky.replace("Kind: save format", "Kind: signing"), None),
        (["app/src/main/java/com/hobbies/tracker/backup/BackupFormat.kt"], risky.replace("ChatGPT: 9.2", "ChatGPT: 8.8"), None),
        (["app/src/main/java/com/hobbies/tracker/backup/BackupFormat.kt"], risky.replace("ChatGPT: 9.2\n", ""), None),
        (["app/src/main/java/com/hobbies/tracker/backup/BackupFormat.kt"], risky.replace("9.1 / 9.3", "9.1 / 8.9"), None),
        (["app/build.gradle.kts", "app/src/main/java/com/hobbies/tracker/backup/B.kt"], risky, None),
        ([".github/workflows/build.yml"], risky, None),
        (["app/src/main/java/com/hobbies/tracker/generation/Gateway.kt"], risky, None),
        (["supabase/migrations/2.sql"], risky, None),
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
        try:
            merge_if_ready(repo, n)
        except subprocess.CalledProcessError as e:  # one bad PR never stops the others; it simply stays unmerged
            print(f"PR #{n}: stays with the owner: GitHub call failed ({(e.stderr or '').strip()[:200]})")


def merge_if_ready(repo, n):
        kind, info = check_pr(repo, n)
        if not kind:
            print(f"PR #{n}: stays with the owner: {info}")
            return
        gh("-X", "PUT", f"repos/{repo}/pulls/{n}/merge", "-f", "merge_method=merge", "-f", f"sha={info}")
        gh("-X", "POST", f"repos/{repo}/issues/{n}/comments", "-f",
           f"body=Merged automatically under D198/D290 ({kind}): every auto-merge check passed on commit {info[:7]}. "
           "The owner can stop this any time: remove the `auto-merge` label, add `hold`, or disable the Auto-merge workflow.")
        print(f"PR #{n}: merged ({kind})")


if __name__ == "__main__":
    main()
