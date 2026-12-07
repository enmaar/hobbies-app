# Bxx implementation report
- Batch ID/title; current commit, branch, version/build, dependency acceptance.
- Scope and requirement IDs; baseline evidence (file/line), assumptions, and approved deviations.
- Preflight checkpoint, sanitized backup/restore verification, migration and rollback plan.
- Changes by file, decisions, new/changed data formats, backward compatibility, integration impacts.
- Tests: exact command, environment, actual result (PASS/FAIL/SKIPPED/NOT RUN), evidence; baseline vs new results; known failures.
- Test APK: exact path, SHA-256, version/build, signing/variant and safe install instructions, or explicit blocker.
- Manual checklist and screenshots (redact credentials); actual owner results when available.
- Requirement evidence links/status, open issues with severity, corrective work, recommendation (ready for review / blocked).
- Owner approval and independent reviewer findings (pending until actually given).

## v1.1 additions (2026-12-07)
- P-ID, authorization record from EXECUTION_ORDER.md, gates touched (state stays OPEN unless the owner approves), contracts and integration rows, original acceptance cases, applicable amendments.
- Static counts vs executed results (run ids); unavailable checks listed as unavailable.
- For AI/generation work: role per AM-02, gateway use, journal entries, spend (expected €0 unless a G07 envelope is approved).
- Privacy check of the diff (no questionnaire content, routines, saves, credentials, screenshots).
