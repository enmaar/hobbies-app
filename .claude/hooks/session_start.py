#!/usr/bin/env python3
"""Printed at the start of every Claude Code session in this repository; Claude reads it as context."""
import subprocess

def git(*a):
    try:
        return subprocess.run(["git"] + list(a), capture_output=True, text=True, timeout=5).stdout.strip()
    except Exception:
        return "?"

print("""Hobbies repository reminder (from .claude/hooks/session_start.py):
- Current branch: %s. PUBLIC repository: privacy-check every commit (rule 16; .claude/hooks/privacy_scan.py runs on git commit).
- What is authorized lives ONLY in master-kit/EXECUTION_ORDER.md (rule 13). No batch, spending, gate closure or release without the owner.
- main = production release, untouched until the final release; integration changes only through an owner-merged PR (rules 1, 12).
- Review procedure: D110 Fast plan 2.0 (rule 19). Use the hobbies-batch-runner skill for roadmap batches and hobbies-privacy-guard before anything is committed or published.
- Safety locks in .claude/hooks/guard.py block pushes to main/integration, merges, workflow dispatches, frozen-file edits and secret commits.""" % git("rev-parse", "--abbrev-ref", "HEAD"))
