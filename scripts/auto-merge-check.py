#!/usr/bin/env python3
"""D198/D290/D310 (owner 2026-12-14/15): hands-off merges into `integration`.

Runs in .github/workflows/auto-merge.yml, never in a Claude session (sessions still can't merge: guard.py).
It merges a pull request ONLY when every check below passes; anything else stays for the owner to merge.

  * Never auto-merged (ALWAYS_OWNER): release/main, signing, secrets, money limits and servers, the merge rules.
  * DOCS: every changed file is a .md file.
  * CODE (LOW-RISK or RISKY): "Risk: LOW-RISK|RISKY" and "Reviewers: <a> / <b>" (both >= 9.0); RISKY work, anything
    touching save format / sync / IDs / migrations, or a PR without "Sync/IDs/save format: no" also needs a
    "ChatGPT: ..." line (the ChatGPT review is done; after a fix round the internal reviewers >= 9.0 suffice);
    "Build APK" AND a real (not skipped) emulator run green on the exact head commit; branch contains the latest
    `integration`, or (D312) is behind only by commits that change none of its files and, when it touches save format /
    sync / IDs, none of those either. No owner phone OK is needed any more (D310).
Always: label `auto-merge` present, no `hold` label, base `integration`, head branch `claude/**` in this
repository (never a fork), not a draft, and GitHub says it can merge cleanly.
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

# D310 (owner 2026-12-15): only these stay owner-merged: release/main (this script only merges into integration),
# signing, secrets, money limits and servers, and the merge rules themselves (plus the frozen kit files).
ALWAYS_OWNER = [
    "CLAUDE.md", "*/CLAUDE.md", ".claude/*", ".github/*",            # rules, safety locks, CI, release, signing checks
    "scripts/auto-merge-check.py", "scripts/lab-workflow-check*",     # these merge rules themselves
    "master-kit/prompts/B2[6-9].md", "master-kit/prompts/B[34]?.md",  # frozen (D94/D95)
    "master-kit/v1.1/MANIFEST.tsv", "*.pdf",
    "*.keystore", "*.jks", "app/build.gradle.kts", "app/build.gradle",  # signing (signingConfigs live in app/build.gradle.kts)
    "*Secret*", "*secrets*", ".env*", "*google-services.json",        # secrets
    "supabase/*", "*/generation/GenGateway.kt", "*Budget*", "*Spend*", "*Journal*",  # money limits and servers
]
# Save format, sync, IDs and migrations: code PRs touching these also need the ChatGPT review done ("ChatGPT:" line).
CHATGPT_PATHS = [
    "app/schemas/*", "*Migration*", "*Database*.kt",                 # Room schema / data migrations (rule 7)
    "*/backup/*", "*/sync/*", "*/cloud/*",                            # backup format, sync (rule 19)
    "*/rpg/*Ledger*", "*Ids*.kt", "*Id.kt", "scripts/ids-check*",       # stable IDs and the reward ledger (rules 4, 5)
]
MIN_SCORE = 9.0
CONFLICT = "merge conflict with integration: the PR's thread merges integration in, resolves it, and posts /auto-merge"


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
    owner = [f for f in files if matches(f, ALWAYS_OWNER)]
    if owner:
        return None, "touches owner-merge files (release, signing, secrets, money limits/servers, merge rules): " + ", ".join(owner[:5])
    if all(f.endswith(".md") for f in files):
        return "docs", None
    risk = re.search(r"^\s*Risk:\s*(LOW-RISK|RISKY)\b", body, re.M | re.I)
    if not risk:
        return None, "PR body has no 'Risk: LOW-RISK' or 'Risk: RISKY' line"
    if not scores_ok(body, "Reviewers", 2):
        return None, "needs 'Reviewers: a / b' with both >= 9.0"
    # Hobbies Test-only hooks (app/src/debug) and unit tests never reach the real app's saved data.
    sensitive = [f for f in files if matches(f, CHATGPT_PATHS) and not matches(f, ["app/src/debug/*", "app/src/test/*"])]
    says_no = re.search(r"^\s*Sync/IDs/save format:\s*no\b", body, re.M | re.I)
    needs_chatgpt = risk.group(1).upper() == "RISKY" or sensitive or not says_no
    if needs_chatgpt and not re.search(r"^\s*ChatGPT:\s*\S", body, re.M | re.I):
        return None, "save format / sync / IDs / RISKY work needs the ChatGPT review first (a 'ChatGPT: ...' line)"
    return ("risky" if risk.group(1).upper() == "RISKY" else "low-risk"), None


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


def behind_is_safe(repo, head_sha, pr_files):
    """D312: a code PR that is behind integration may still merge when what landed on integration since the PR's
    base cannot interact with it: no file changed on both sides, and if either side touches save format / sync /
    IDs / migrations, the other side doesn't. GitHub's own `mergeable` check still guards against conflicts.
    Returns None when safe, else the reason."""
    newer = gh(f"repos/{repo}/compare/{head_sha}...integration")  # commits on integration the PR doesn't have
    if len(newer.get("files", [])) >= 300:
        return "integration moved a lot since this branch: bring it up to date and let the checks run again"
    theirs = {f["filename"] for f in newer["files"]} | {f.get("previous_filename") for f in newer["files"] if f.get("previous_filename")}
    both = sorted(f for f in set(pr_files) & theirs if not f.endswith(".md"))  # shared registers: text only, `mergeable` guards
    if both:
        return "behind integration and the newer commits change the same files (" + ", ".join(both[:3]) + "): update the branch"
    def sensitive(fs):
        return any(matches(f, CHATGPT_PATHS) and not matches(f, ["app/src/debug/*", "app/src/test/*"]) for f in fs)
    if sensitive(pr_files) and sensitive(theirs):
        return "behind integration and both sides touch save format / sync / IDs: update the branch and rerun the checks"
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
    if kind in ("low-risk", "risky"):
        # Code must be tested on exactly what lands. Docs PRs run no tests; a conflict shows up in `mergeable` below.
        cmp = gh(f"repos/{repo}/compare/integration...{pr['head']['sha']}")
        if cmp["behind_by"] != 0:
            why = behind_is_safe(repo, pr["head"]["sha"], files)
            if why:
                return None, why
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
    if pr.get("mergeable") is False and pr.get("mergeable_state") == "dirty":
        return None, CONFLICT
    if pr.get("mergeable") is not True:
        return None, "GitHub can't merge it cleanly (yet)"
    return kind, pr["head"]["sha"]


def self_test():
    risky = "Risk: RISKY\nReviewers: 9.1 / 9.3\nChatGPT: 9.2\n"
    ok_body = "Risk: LOW-RISK\nSync/IDs/save format: no\nReviewers: 9.3 / 9.1\n"
    cases = [
        (["master-kit/reports/P5-03_design.md", "master-kit/DECISIONS.md"], "", "docs"),
        (["CLAUDE.md"], "", None),
        (["master-kit/CLAUDE.md"], "", None),
        (["master-kit/prompts/B30.md"], "", None),
        (["scripts/auto-merge-check.py"], ok_body, None),
        ([".github/workflows/build.yml"], ok_body, None),
        ([".claude/hooks/guard.py"], ok_body, None),
        (["app/build.gradle.kts"], ok_body, None),
        (["app/hobbies-test.keystore"], ok_body, None),
        (["app/src/main/java/com/hobbies/tracker/system/SecretStore.kt"], ok_body, None),
        (["supabase/migrations/1.sql"], risky, None),
        (["app/src/main/java/com/hobbies/tracker/generation/GenGateway.kt"], risky, None),
        (["docs.md", "app/src/main/java/com/hobbies/tracker/ui/X.kt"], "", None),
        ([], ok_body, None),
        # LOW-RISK
        (["app/src/main/java/com/hobbies/tracker/ui/HomeScreen.kt"], ok_body, "low-risk"),
        (["app/src/main/java/com/hobbies/tracker/ui/HomeScreen.kt"], ok_body.replace("9.1", "8.9"), None),
        (["app/src/main/java/com/hobbies/tracker/ui/HomeScreen.kt"], "Reviewers: 9.5 / 9.5", None),
        (["app/src/main/java/com/hobbies/tracker/ui/HomeScreen.kt"], ok_body.replace(": no", ": yes"), None),
        (["app/src/main/java/com/hobbies/tracker/ui/HomeScreen.kt"], ok_body.replace(": no", ": yes") + "ChatGPT: 9.1\n", "low-risk"),
        (["app/src/main/java/com/hobbies/tracker/sync/Sync.kt"], ok_body, None),
        (["app/src/main/java/com/hobbies/tracker/sync/Sync.kt"], ok_body + "ChatGPT: fixes verified\n", "low-risk"),
        (["app/src/main/java/com/hobbies/tracker/prayer/P.kt", "app/src/main/AndroidManifest.xml", "app/settings.gradle.kts"], ok_body, "low-risk"),
        (["app/src/main/java/com/hobbies/tracker/generation/Workshop.kt"], ok_body, "low-risk"),
        (["app/src/debug/java/com/hobbies/tracker/backup/TestHooks.kt"], ok_body, "low-risk"),
        # RISKY (D310: no phone gate; ChatGPT done + reviewers >= 9)
        (["app/src/main/java/com/hobbies/tracker/backup/BackupFormat.kt", "app/schemas/x/31.json"], risky, "risky"),
        (["app/src/main/java/com/hobbies/tracker/data/AppDatabase.kt"], risky, "risky"),
        (["app/src/main/java/com/hobbies/tracker/backup/BackupFormat.kt"], risky.replace("ChatGPT: 9.2\n", ""), None),
        (["app/src/main/java/com/hobbies/tracker/backup/BackupFormat.kt"], risky.replace("9.1 / 9.3", "9.1 / 8.9"), None),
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


def flag_conflict(repo, n):
    """D311: one visible comment per head commit when a labeled PR has a merge conflict (wakes the PR's thread)."""
    sha = gh(f"repos/{repo}/pulls/{n}")["head"]["sha"]
    marker = f"<!-- auto-merge-conflict:{sha} -->"
    comments = gh(f"repos/{repo}/issues/{n}/comments?per_page=100")
    if any(marker in c["body"] for c in comments):
        return
    gh("-X", "POST", f"repos/{repo}/issues/{n}/comments", "-f",
       f"body={marker}\nAuto-merge (D311): this PR now has a **merge conflict** with `integration` on {sha[:7]}. "
       "The PR's thread merges `integration` into the branch, resolves the conflict, lets the checks run again and "
       "posts `/auto-merge`. No owner action needed.")


def merge_if_ready(repo, n):
        kind, info = check_pr(repo, n)
        if not kind:
            print(f"PR #{n}: not merged: {info}")
            if info == CONFLICT:
                flag_conflict(repo, n)
            return
        gh("-X", "PUT", f"repos/{repo}/pulls/{n}/merge", "-f", "merge_method=merge", "-f", f"sha={info}")
        gh("-X", "POST", f"repos/{repo}/issues/{n}/comments", "-f",
           f"body=Merged automatically under D198/D290 ({kind}): every auto-merge check passed on commit {info[:7]}. "
           "The owner can stop this any time: remove the `auto-merge` label, add `hold`, or disable the Auto-merge workflow.")
        print(f"PR #{n}: merged ({kind})")


if __name__ == "__main__":
    main()
