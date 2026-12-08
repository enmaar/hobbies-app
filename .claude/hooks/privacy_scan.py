#!/usr/bin/env python3
"""Privacy and secret scan for this PUBLIC repository (owner-approved tooling step 2, 2026-12-08).

  python3 .claude/hooks/privacy_scan.py --staged        scan lines added in the staged changes (used by guard.py on git commit)
  python3 .claude/hooks/privacy_scan.py --range A..B    scan lines added between two commits (e.g. a whole branch)
  python3 .claude/hooks/privacy_scan.py --files F ...   scan whole files (e.g. a report before committing it)

Exit 0 = nothing found, 2 = something found (printed as file:line + rule, never the matched value), 1 = usage error.

Two kinds of checks:
  1. Generic secret patterns (keys, tokens, private keys, signing secrets). They are listed in this file because
     they contain nothing private.
  2. The owner's PRIVATE TERM LIST: names, addresses, real routines, anything identifying. It is NEVER stored in this
     repository. It is read from $HOBBIES_PRIVATE_TERMS, else /mnt/project-files/private/hobbies-private-terms.txt,
     else ~/.config/hobbies/private-terms.txt (one term per line, '#' comments; matched case-insensitively).
     If no list is found the generic checks still run and a note says so.
"""
import base64
import json
import os
import re
import subprocess
import sys

GENERIC = [
    ("private key block", re.compile(r"-----BEGIN (RSA |EC |OPENSSH |DSA |PGP )?PRIVATE KEY")),
    ("GitHub token", re.compile(r"\b(ghp|gho|ghu|ghs|ghr|github_pat)_[A-Za-z0-9_]{20,}")),
    ("OpenAI-style API key", re.compile(r"\bsk-(proj-|svcacct-|admin-)?[A-Za-z0-9_-]{20,}")),
    ("Anthropic API key", re.compile(r"\bsk-ant-[A-Za-z0-9_-]{20,}")),
    ("Google API key", re.compile(r"\bAIza[0-9A-Za-z_-]{35}\b")),
    ("AWS access key", re.compile(r"\b(AKIA|ASIA)[0-9A-Z]{16}\b")),
    ("Slack token", re.compile(r"\bxox[abprs]-[A-Za-z0-9-]{10,}")),
    ("Stripe key", re.compile(r"\b(sk|rk)_live_[A-Za-z0-9]{16,}")),
    ("JWT (e.g. Supabase service key)", re.compile(r"\beyJ[A-Za-z0-9_-]{15,}\.eyJ[A-Za-z0-9_-]{30,}\.[A-Za-z0-9_-]{20,}")),
    ("signing password assignment", re.compile(r"(?i)(storePassword|keyPassword|HOBBIES_SIGNING_PASSWORD)\s*[=:]\s*[\"'][^\"'$]{4,}[\"']")),
    ("long base64 blob (keystore?)", re.compile(r"(?<![A-Za-z0-9+/])(MII|/u3\+7Q)[A-Za-z0-9+/]{200,}")),
]

# Files that legitimately contain look-alike values (test fixtures with made-up data, the pinned public cert hash).
ALLOW_PATHS = re.compile(r"(^|/)(test-fixtures/|app/src/test/|supabase/tests/|\.claude/hooks/privacy_scan\.py$)")

TERM_FILES = [os.environ.get("HOBBIES_PRIVATE_TERMS", ""),
              "/mnt/project-files/private/hobbies-private-terms.txt",
              os.path.expanduser("~/.config/hobbies/private-terms.txt")]


def is_public_anon_jwt(text):
    """Supabase anon keys are public by design (protected by row-level security); service keys are not."""
    m = re.search(r"eyJ[A-Za-z0-9_-]+\.(eyJ[A-Za-z0-9_-]+)\.", text)
    if not m:
        return False
    try:
        seg = m.group(1) + "=" * (-len(m.group(1)) % 4)
        return json.loads(base64.urlsafe_b64decode(seg)).get("role") == "anon"
    except Exception:
        return False


def load_terms():
    for f in TERM_FILES:
        if f and os.path.isfile(f):
            terms = []
            with open(f, encoding="utf-8", errors="replace") as fh:
                for line in fh:
                    t = line.strip()
                    if t and not t.startswith("#") and len(t) >= 3:
                        terms.append(t.lower())
            return terms, f
    return [], None


def git(*args):
    return subprocess.run(["git"] + list(args), capture_output=True, text=True, errors="replace").stdout


def added_lines_from_diff(diff):
    path, lineno = None, 0
    for line in diff.splitlines():
        if line.startswith("+++ "):
            p = line[4:]
            path = p[2:] if p.startswith("b/") else (None if p == "/dev/null" else p)
        elif line.startswith("@@"):
            m = re.search(r"\+(\d+)", line)
            lineno = int(m.group(1)) - 1 if m else 0
        elif line.startswith("+") and not line.startswith("+++"):
            lineno += 1
            if path:
                yield path, lineno, line[1:]
        elif not line.startswith("-"):
            lineno += 1


def file_lines(paths):
    for p in paths:
        try:
            with open(p, encoding="utf-8", errors="replace") as fh:
                for i, line in enumerate(fh, 1):
                    yield p, i, line.rstrip("\n")
        except (IsADirectoryError, FileNotFoundError):
            continue


def main(argv):
    if not argv or argv[0] not in ("--staged", "--range", "--files"):
        print(__doc__)
        return 1
    if argv[0] == "--staged":
        lines = added_lines_from_diff(git("diff", "--cached", "-U0", "--no-color", "--text"))
        names = git("diff", "--cached", "--name-only").split()
    elif argv[0] == "--range":
        lines = added_lines_from_diff(git("diff", "-U0", "--no-color", "--text", argv[1]))
        names = git("diff", "--name-only", argv[1]).split()
    else:
        lines = file_lines(argv[1:])
        names = argv[1:]

    terms, term_file = load_terms()
    findings = []
    for n in names:
        if re.search(r"\.(jks|keystore|p12|pfx)$", n) and not n.endswith("app/hobbies-test.keystore"):
            findings.append("%s: key store file" % n)
        if re.search(r"(^|/)(rpg_state\.json|hobbies-backup[^/]*\.json)$", n) and not ALLOW_PATHS.search(n):
            findings.append("%s: looks like a real save/backup file" % n)
    for path, no, text in lines:
        if ALLOW_PATHS.search(path):
            continue
        for name, rx in GENERIC:
            if rx.search(text):
                if name.startswith("JWT") and is_public_anon_jwt(text):
                    continue
                findings.append("%s:%d: %s" % (path, no, name))
        low = text.lower()
        for t in terms:
            if t in low:
                findings.append("%s:%d: private term #%d from the private list" % (path, no, terms.index(t) + 1))
    if findings:
        print("\n".join(sorted(set(findings))))
        return 2
    if term_file is None:
        print("note: no private term list found; only the generic secret checks ran.")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
