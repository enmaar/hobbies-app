---
name: hobbies-batch-runner
description: Use when starting, running, reviewing or closing a Hobbies Master Kit v1.1 batch (P4-xx to P7-xx) or a fix round, so every thread follows the same authorization, review (D110) and reporting steps.
---

# Hobbies batch runner

A checklist, not a second rulebook. The binding rules are root `CLAUDE.md` (rules 0–26), `master-kit/CLAUDE.md`
and the decisions in `master-kit/DECISIONS.md`. If anything here disagrees with them, they win; tell the owner.

## 1. Before any work
- Read `master-kit/EXECUTION_ORDER.md`. Work only on a batch the owner authorized there (or a bounded,
  owner-preauthorized sequence under D110). No row = no work: ask the owner.
- Branch `claude/**` from the latest `integration`; never work on `main` or `integration` directly.
- Read the batch's just-in-time prompt, its rows in `master-kit/v1.1/` (ROADMAP_INDEX, GATES, CONTRACTS,
  INTEGRATION, ACCEPTANCE_CASES, AMENDMENTS) and the private Drive kit files it names. Check each Drive file against
  `master-kit/v1.1/MANIFEST.tsv`; a missing or different hash means stop and ask (rule 17).
- Check dependencies are accepted (and integrated, for dependent work). Check D99 parallel limits: at most three
  batches, no two RISKY persistence changes at once, shared contracts one at a time.
- Classify **RISKY / LOW-RISK / DESIGN** (D32). DESIGN = read-only: no code, fixtures, builds, tests or spending.

## 2. Design first
- RISKY and new-decision work: write the design (files, data, migrations, risks, acceptance criteria) and get the
  owner's approval on a decision card before building. Visual/taste choices are always the owner's.
- New decision numbers: check the highest D-number in `DECISIONS.md` and in parallel threads first.

## 3. Build and test
- Small, reversible changes; no new dependency, schema change or production/server change without approval.
- Unit tests on every change (never skip/weaken a test). RISKY: one targeted emulator check on the final code with
  the core set (install, update, startup, +1, backup/restore). Static counts are not executed tests.
- Money: nothing paid outside an approved G07 envelope and the single financial gateway (rule 14).
- Run the **hobbies-privacy-guard** skill before every commit that adds reports, fixtures or docs.
- A private test APK for the owner's phone: follow the **hobbies-private-test-app** skill (D1010).

## 4. Review (D110 Fast plan 2.0)
- LOW-RISK / DESIGN: at least **two fresh-context reviewer subagents**, each given only the exact diff/commit,
  binding requirements, acceptance criteria, decisions, raw test evidence and read-only surrounding source (brief:
  `master-kit/INDEPENDENT_REVIEW.md`), never your conclusions or each other's findings.
  Use the fixed reviewers `hobbies-reviewer-a` (code and data safety) and `hobbies-reviewer-b` (requirements,
  tests and the user) from `.claude/agents/` (D1011); pass `effort: high` for sync, IDs, save format, money or
  migrations (rule 26). Both must score >= 9.0; the
  lower governs; max two internal corrective rounds, then stop and tell the owner.
- Batches that touch sync, IDs or the save format (whatever the label): the same internal review, then **one external
  ChatGPT implementation review** (short prompt for the owner). All others are accepted on the two reviewers (D144).
- Never accept with an open data-loss, corruption, update, restore, signing, privacy, security or financial risk,
  or missing mandatory evidence, whatever the score (rule 15).

## 5. Deliver
- Report in `master-kit/reports/` (separate static counts from executed results; honest unavailable checks;
  residual risks), Hobbies Test link `https://github.com/enmaar/hobbies-app/releases/tag/hobbies-test-<N>` when
  there is an APK, owner phone steps when needed.
- Update the registers named in the batch (EXECUTION_ORDER, DECISIONS, DEVELOPMENT_LOG, DEFERRED, handover…).
- Stop at READY FOR REVIEW / accepted. **Owner stops:** gates, spending/provider setup, taste choices, RISKY designs,
  new decisions, risk reclassification, phone tests, integration merges, phase completion, real-save access, any
  release. Open a PR into `integration`; the owner merges. `main` is never touched.
- **D198 hands-off (rule 28):** docs-only PRs and LOW-RISK batches (both reviewers ≥ 9.0, no sync/IDs/save format,
  green build + targeted emulator run on the head commit, branch up to date) get the `auto-merge` label and the body
  lines `Risk: LOW-RISK` / `Sync/IDs/save format: no` / `Reviewers: a / b`; the workflow merges them. **D290:** RISKY
  save-format/migration PRs get `Risk: RISKY`, `Kind: save format|migration`, `Reviewers: a / b`, `ChatGPT: x` and the
  `auto-merge` label; only after the owner says "phone ok" for the final code, post a `Phone OK:` comment quoting
  their message and time, then add `phone-ok` (never before; a new push needs a new OK). Signing/release stay owner-merged.
  **D310 (replaces the phone gate):** every PR into `integration` auto-merges when checks pass: `Risk:` line,
  `Reviewers: a / b` ≥ 9.0, plus `ChatGPT: …` for RISKY or save-format/sync/IDs work; no `phone-ok` needed. Owner-merged
  only: release/main, signing, secrets, money limits/servers, the merge rules/scripts.
  **D311:** watch your PR until merged; on a conflict or when behind `integration`, merge `integration` in (no
  rebase/force-push), resolve, let checks rerun, post `/auto-merge`. Don't ask the owner.
  The robot checks after CI runs, after each merge into `integration` and every 15 min; for a docs PR (no CI) post a
  PR comment `/auto-merge` (with the usual footer) to have it checked right away. Small design cards: pick the recommended option, list it for the morning message;
  money, privacy and taste cards still go to the owner. An approved plan is its own build GO once the batch before it
  is merged. ChatGPT packs: one per 2–3 batches, before merge. Phone steps go into the daily evening test session.
- **D199 (rule 29):** up to 5 builds at once, stacking on unmerged branches allowed (update from `integration` and
  re-check before merge); combine small same-screen LOW-RISK batches (never RISKY ones); LOW-RISK = one internal review round (apply + verify
  fixes, no second round). ChatGPT pack and phone test go in the same evening session.
