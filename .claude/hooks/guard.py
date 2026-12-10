#!/usr/bin/env python3
"""Safety locks for Claude Code sessions in this repository (owner-approved tooling step 2, 2026-12-08).

Claude Code runs this before every Bash, Edit and Write call (see .claude/settings.json) and passes
the planned call as JSON on stdin. Exit code 2 blocks the call and shows the reason to Claude.
Exit 0 lets it through. Any crash also lets the call through (a hook error never blocks work),
so these locks catch accidents; they are not a security boundary.

What is blocked, and the repository rule behind it:
  * pushing to main, integration or lab, force pushes, deleting remote branches (rules 1, 12; lab: D138, P4-09b)
  * merging a pull request from a session (API merge, auto-merge)             (rules 1, 12, 19: integration merges are owner stops)
  * starting a workflow by hand (workflow_dispatch)                          (rule 12)
  * git commit when the staged changes contain a key/token or a private term (rules 0, 9, 16) via privacy_scan.py
  * editing frozen files: B26-B49 prompts, the v1.0 kit PDF, the v1.1 MANIFEST (D94/D95, kit read-only)
  * writing key/secret files (keystores other than the test key, .env, google-services.json) (rule 9)
  * P4-09b (D138, P4-09a design §13 precondition 1): the owner-only `lab` branch (git and the refs API),
    approving or rejecting deployments (pending_deployments, deployment protection rules), and writes to
    environments, rulesets, branch protection, Actions secrets and variables through the API
"""
import json
import os
import re
import subprocess
import sys

REPO = os.environ.get("CLAUDE_PROJECT_DIR") or os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))


def block(reason):
    sys.stderr.write("BLOCKED by the repository safety lock (.claude/hooks/guard.py): " + reason +
                     "\nIf the owner explicitly asked for exactly this, tell them it was blocked and why; "
                     "only the owner changes these locks.\n")
    sys.exit(2)


# ---------- Bash ----------
PROTECTED_BRANCHES = ("main", "integration", "lab")


def split_commands(cmd):
    # Rough split on shell separators so "cd x && git push origin main" is still seen.
    return [c.strip() for c in re.split(r"&&|\|\||;|\n|\|", cmd) if c.strip()]


def check_git_push(part):
    tokens = part.split()
    if "push" not in tokens:
        return
    i = tokens.index("push")
    args = tokens[i + 1:]
    if any(a in ("--force", "-f", "--force-with-lease", "--mirror", "--delete", "-d", "--all") or a.startswith("--force") for a in args):
        block("force pushes, mirror pushes and remote branch deletes are not allowed from a session.")
    if any(a in ("--tags", "--follow-tags") for a in args):
        block("pushing all tags is not allowed from a session (a tag named 'lab' could slip through, D138); push one named ref.")
    for a in args:
        if a.startswith("-"):
            continue
        if a.startswith("+"):
            block("force-push refspecs (+ref) are not allowed.")
        ref = a
        src, dst = ref.split(":", 1) if ":" in ref else (ref, ref)
        if ":" in ref and src == "":
            block("pushing an empty source (':branch' deletes a remote branch) is not allowed.")
        if dst in ("refs/tags/lab", "tags/lab") or ("refs/tags/" in dst and "*" in dst):
            block("a tag named 'lab' could be mistaken for the owner-only lab branch (D138).")
        dst = re.sub(r"^(refs/)?heads/", "", dst.replace("refs/heads/", ""))
        if dst in PROTECTED_BRANCHES:
            block("pushing to '%s' is not allowed. main is the production release (rule 1); integration only "
                  "changes through an owner-merged pull request (rule 12)." % dst)


def current_branch():
    try:
        return subprocess.run(["git", "-C", REPO, "rev-parse", "--abbrev-ref", "HEAD"],
                              capture_output=True, text=True, timeout=5).stdout.strip()
    except Exception:
        return ""


GIT_GLOBAL_OPTS = re.compile(r"(^|\s|/)git((?:\s+(?:-c\s+\S+|-C\s+\S+|--git-dir(?:=|\s+)\S+|--work-tree(?:=|\s+)\S+|"
                             r"--namespace(?:=|\s+)\S+|--no-pager|--bare|-p|--paginate|--literal-pathspecs|--no-replace-objects|"
                             r"--exec-path(?:=\S+)?|--config-env(?:=|\s+)\S+))*)\s+")


def normalise_git(part):
    # "git -c x=y --git-dir=z push ..." -> "git push ..." so the checks below can't be stepped around (review round 1).
    return GIT_GLOBAL_OPTS.sub(lambda m: m.group(1) + "git ", part)


def check_bash(cmd):
    # Quotes and brackets can't hide a ref name ('HEAD:ma""in', (git push ...)) (fix verification V4).
    cmd = re.sub(r"[()]", " ", re.sub(r"[\"']", "", cmd))
    if re.search(r"remote\.\S*\.push|\bconfig\s+(--\S+\s+)*alias\.", cmd):
        block("changing push defaults or git aliases is not allowed from a session (they can hide a push target).")
    for part in split_commands(cmd):
        part = normalise_git(part)
        tokens = part.split()
        # git push (also bare "git push" while on a protected branch)
        if re.search(r"(^|\s|/)git\s+push\b", part):
            check_git_push(part)
            rest = [t for t in tokens[tokens.index("push") + 1:] if not t.startswith("-")]
            if len(rest) <= 1 and current_branch() in PROTECTED_BRANCHES:
                block("a plain 'git push' while on '%s' is not allowed (rules 1, 12)." % current_branch())
        # merges and workflow dispatches through gh
        if re.search(r"(^|\s|/)gh\s", part):
            if re.search(r"\bgh\s+pr\s+merge\b", part) or re.search(r"\bgh\s+workflow\s+run\b", part):
                block("merging pull requests and starting workflows by hand are owner actions (rules 1, 12, 19).")
            if re.search(r"/pulls/\d+/merge\b", part) or re.search(r"/merges\b", part) or re.search(r"/ccr/auto_merge\b", part):
                block("merging (or enabling auto-merge) from a session is not allowed; integration merges are owner stops (rule 19).")
            if re.search(r"/dispatches\b", part):
                block("workflow_dispatch / repository_dispatch runs are not allowed unless the owner asks (rule 12).")
            if re.search(r"/git/refs/heads/(main|integration)\b", part) and re.search(r"(-X|--method)\s*=?\s*(PATCH|DELETE|POST)", part):
                block("changing the main or integration branch through the API is not allowed.")
            check_lab_api(part)
            if re.search(r"\bgh\s+release\s+create\s+(\S+\s+)*['\"]?lab['\"]?(\s|$)", part):
                block("a release/tag named 'lab' could be mistaken for the owner-only lab branch (D138).")
            if re.search(r"\bgh\s+(secret|variable)\s+(set|delete|remove)\b", part):
                block("Actions secrets and variables (lab environments included) are owner-only (D138).")
            if re.search(r"\bgh\s+ruleset\s+(create|edit|delete)\b", part):
                block("rulesets are owner-only (D138).")
            if re.search(r"\bgh\s+api\s+(\S+\s+)*graphql\b|\bgh\s+api\s+graphql\b", part):
                if re.search(GRAPHQL_WRITES, part):
                    block("this GraphQL mutation (deployments, refs, environments, rulesets, branch protection) is owner-only (D138).")
                if re.search(r"(=|\s)@\S|--input\b", part):
                    block("a GraphQL query read from a file can't be checked; write the query inline (D138 safety lock).")
        # curl/wget straight at the GitHub API with merge/dispatch, or anything lab/deployment/environment related
        if re.search(r"\b(curl|wget)\b", part) and "api.github.com" in part:
            if re.search(r"/merge\b|/dispatches\b|/merges\b", part):
                block("merge or dispatch calls to the GitHub API are not allowed from a session.")
            if "/graphql" in part and re.search(r"(-d|--data(-binary|-raw)?|--json)(\s+|=)@|-T\s", part):
                block("a GraphQL request read from a file can't be checked; not from a session (D138 safety lock).")
            if (re.search(LAB_API_PATHS, part) or "refs/heads/lab" in part or ("/graphql" in part and re.search(GRAPHQL_WRITES, part))
                    or re.search(r"/branches/\S+/rename\b", part)
                    or (re.search(r"/contents/", part) and re.search(r"-X\s*(PUT|POST|DELETE)|--request\s+(PUT|POST|DELETE)|(\s)(-d|--data)", part))
                    or (re.search(r"/git/refs\b", part) and "refs/tags/lab" in part)):
                block("lab branch, deployment approvals, environments, rulesets, branch protection, secrets and variables "
                      "are owner-only (D138); not through curl/wget either.")
        # git commit -> privacy scan of the staged changes
        if re.search(r"(^|\s|/)git\s+commit\b", part):
            scan = os.path.join(REPO, ".claude", "hooks", "privacy_scan.py")
            try:
                r = subprocess.run([sys.executable, scan, "--staged"], capture_output=True, text=True, timeout=60,
                                   cwd=REPO)
            except Exception as e:  # never block on a scanner crash
                sys.stderr.write("privacy scan could not run: %s\n" % e)
                continue
            if r.returncode == 2:
                block("the staged changes look like they contain a secret or private detail:\n" + r.stdout.strip() +
                      "\nRemove it (or unstage the file) and commit again. Rule 0/9/16.")


# P4-09b precondition 1 (D138): Claude can never approve a lab run, open the lab branch or loosen its protection.
LAB_API_PATHS = (r"/pending_deployments\b|/deployment_protection_rules?\b|/environments\b|/rulesets\b|"
                 r"/branches/[^/\s]+/protection\b|/actions/secrets\b|/actions/variables\b|/actions/permissions\b")
GRAPHQL_WRITES = (r"approveDeployments|rejectDeployments|[a-zA-Z]*Environment\b|[a-zA-Z]*BranchProtectionRule|"
                  r"[a-zA-Z]*RepositoryRuleset|createRef|updateRefs?\b|deleteRef|[a-zA-Z]*DeploymentProtection|"
                  r"updateRepository|mergeBranch|mergePullRequest|enablePullRequestAutoMerge|createCommitOnBranch|renameBranch")
WRITE_FLAGS = re.compile(r"(-X|--method)\s*=?\s*(PUT|POST|PATCH|DELETE)\b|(^|\s)(-f|-F|--field|--raw-field|--input)(\s|=)", re.I)


def check_lab_api(part):
    if "refs/heads/lab" in part or re.search(r"/git/refs/heads/lab\b|/branches/lab\b", part):
        if "refs/heads/lab" in part or WRITE_FLAGS.search(part):
            block("the owner-only 'lab' branch can't be created, moved or deleted from a session (D138).")
    if re.search(r"/pending_deployments\b|/deployment_protection_rules?\b", part):
        block("approving, rejecting or changing deployments is the owner's per-run decision (D138); never from a session.")
    if re.search(LAB_API_PATHS, part) and WRITE_FLAGS.search(part):
        block("writing environments, rulesets, branch protection, Actions secrets, variables or permissions is owner-only (D138).")
    if re.search(r"/branches/\S+/rename\b", part):
        block("renaming branches is owner-only (a branch renamed to 'lab' would open the lab, D138).")
    if re.search(r"/contents/", part) and WRITE_FLAGS.search(part):
        # Without branch= the default branch (main = production release) is written: only an explicit, unprotected branch.
        b = re.search(r"branch[=:]\s*['\"]?([A-Za-z0-9._/-]+)", part)
        if not b or b.group(1) in PROTECTED_BRANCHES or re.search(r"--input\b|(=|\s)@\S", part):
            block("writing files through the contents API is only allowed with an explicit branch=<claude/...> inline "
                  "(the default branch is main, rules 1, 12, D138).")
    if re.search(r"/git/refs\b", part) and re.search(r"refs/tags/lab\b", part):
        block("a tag named 'lab' could be mistaken for the owner-only lab branch (D138).")


# ---------- Edit / Write ----------
FROZEN = [
    re.compile(r"(^|/)master-kit/prompts/B(2[6-9]|3\d|4\d)\.md$"),           # B26-B49 historical, byte-identical (D95)
    re.compile(r"(^|/)master-kit/Hobbies_Ultimate_Master_Development_Kit\.pdf$"),  # v1.0 PDF kept (D96)
    re.compile(r"(^|/)master-kit/v1\.1/MANIFEST\.tsv$"),                      # hashes of the read-only Drive kit
]
SECRET_FILES = re.compile(r"(\.(jks|keystore|p12|pfx|pem|key)$)|(^|/)\.env(\.|$)|(^|/)google-services\.json$|(^|/)local\.properties$")
ALLOWED_SECRET_FILES = re.compile(r"(^|/)app/hobbies-test\.keystore$")


def check_path(path):
    if not path:
        return
    p = path.replace("\\", "/")
    rel = os.path.relpath(p, REPO).replace("\\", "/") if os.path.isabs(p) else p
    if rel.startswith(".."):
        return  # outside the repository (scratch files, project files): not our business
    for f in FROZEN:
        if f.search(rel):
            block("'%s' is frozen (B26-B49 prompts stay byte-identical, the v1.0 PDF is kept, MANIFEST.tsv mirrors the "
                  "read-only private kit)." % rel)
    if SECRET_FILES.search(rel) and not ALLOWED_SECRET_FILES.search(rel):
        block("'%s' looks like a key or secrets file; keys live only in GitHub secrets or the phone's secrets store (rule 9)." % rel)


def main():
    try:
        data = json.load(sys.stdin)
    except Exception:
        sys.exit(0)
    tool = data.get("tool_name", "")
    ti = data.get("tool_input") or {}
    if tool == "Bash":
        check_bash(ti.get("command", ""))
    elif tool in ("Edit", "Write", "MultiEdit", "NotebookEdit"):
        check_path(ti.get("file_path") or ti.get("notebook_path") or "")
    sys.exit(0)


if __name__ == "__main__":
    try:
        main()
    except SystemExit:
        raise
    except Exception as e:  # a bug in the lock must never stop normal work
        sys.stderr.write("guard.py error (call allowed): %s\n" % e)
        sys.exit(0)
