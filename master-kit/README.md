# Hobbies Ultimate — Master Development Kit

> **2026-12-07: superseded for future work by Master Kit v1.1** (Phases 4–7, batches P4-01 … P7-13). Start at [EXECUTION_ORDER.md](EXECUTION_ORDER.md) (the only live status and authorization register) and [v1.1/README.md](v1.1/README.md) (authority model, index, hash manifest). B26–B49 below are historical. The v1.0 text is kept unchanged.
Version 1.0 | Baseline: supplied source export and Android build 77 screenshots (29 November 2026).

## Start here
1. Extract this ZIP into a separate folder. Make a Git checkpoint of the current Hobbies project. Do not replace source or existing `CLAUDE.md` wholesale. Copy/merge kit Markdown files into the repo root and `prompts/` (or tell Claude where they live). Keep the PDF as your human reference.
2. In Claude Code, open the repository. Provide B01 from `prompts/B01.md` and the audit context in this kit. B01 is read-only. Ask Claude to verify the current source, not assume the November export is latest.
3. Review its baseline report. Resolve conflicts in `DECISIONS.md` and approve a revised plan if needed. Then give Claude B02. Each batch requires an accepted dependency, test evidence, a recoverable backup, and owner approval before continuing.
4. For risky updates (backup, sync, IDs, ledger, migrations, balance, web, final), share Claude's sanitized report/diff and screenshots with ChatGPT using `INDEPENDENT_REVIEW.md`. Correct findings before approval.
5. Keep `ROADMAP.md`, `REQUIREMENTS.md` and `DEVELOPMENT_LOG.md` current. All tasks start NOT STARTED; no implementation or tests were performed as part of this kit. Do not ask Claude to execute all 49 in one run.

## Minimal launch message
Read CLAUDE.md (merge with any existing instructions), ROADMAP.md, REQUIREMENTS.md, UI_UX_SPEC.md, TESTING.md and DECISIONS.md. Execute ONLY prompts/B01.md. Do not edit application code or production data. Return the independent baseline report and wait for approval.

## Package
- Master PDF: human-readable handbook with all 49 prompts, original ideas, requirements register and visual wireframes.
- CLAUDE.md: project-wide execution contract.
- ROADMAP.md: living dependency/status register, 49 batches.
- REQUIREMENTS.md and REQUIREMENTS.csv (the CSV files `ROADMAP.csv` and `REQUIREMENTS.csv` are historical v1.0 exports since v1.1, see [v1.1/README.md](v1.1/README.md#historical-exports)): all 28 original ideas verbatim and 45 grouped audit requirement IDs; traceable batch mapping and acceptance status.
- UI_UX_SPEC.md: design tokens, wireframes, interaction principles and visual checks.
- TESTING.md, DECISIONS.md, DEVELOPMENT_LOG.md, REPORT_TEMPLATE.md: operational documents.
- prompts/B01.md–B49.md: individually scoped implementation specifications.
- INDEPENDENT_REVIEW.md and FINAL_AUDIT.md: reusable independent verification instructions.

The kit is a plan, not a changed app, verified APK or live deployment. Prior audit findings are hypotheses until checked against the current branch; selected claims were reconfirmed in the supplied export. No production secrets or original screenshots are distributed in this package. The optional design alternatives and reward costs require owner approval; all original proposals are retained in the register even when the safe recommended implementation differs.
