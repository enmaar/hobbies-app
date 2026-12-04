# ChatGPT review prompt: B20 final closeout (C01–C03, RISKY)

Please do the final review of B20. It fixes only C01–C03 from your 9.2/10 review of build 194. Room v6, backup format 9, D57, D60, D62, D63–D65, rates, tiers, max HP, claims and reward ids are unchanged; no provider or economy change. The B04b blocker stays open.

Read: `master-kit/reports/B20-final-closeout.md` on branch `claude/project-thread-rto7xi` (diff `20cf230..05d8fbf`; Hobbies Test build 196), `reports/B20-final-closeout_phone_steps.md`, `test-fixtures/b20/` and any phone screenshots the owner attaches.

Please check:
1. **C01:** the count fields and `found` are `@EncodeDefault(NEVER)`. The fixture `build192-backup.json`, sealed by build 192's own `BackupFormat` code, passes `BackupCheck.inspect` without resealing and restores with the same fingerprint (`BackupRestoreTest.c01_*`). The device step that restores a backup made on the installed build 192 app is written but did NOT run (cold-start hook timeout, then GitHub refused the rerun); is the build-192-code fixture sufficient? Is the documented test-build downgrade limit acceptable?
2. **C02:** `advanceRuns` uses the remaining anchored work (`rest − (p − p0)`), not the raw old denominator. Audiobook progress under the old run is `old total − time left`. Tests `StableRewardsTest.c02_*` cover 35 h → 2 h → 1 h, together vs apart, undo/redo, a later correction, completion and an audiobook total correction. Is any economy rule introduced?
3. **C03:** `manual(…, prev)` keeps aired/planned/minutes per episode/chapters/ongoing and the overridden look-up (`found`). `clearManual` restores it. "Aired so far" is shown when the plan is unknown, and the Library treats it as unknown. Your length on an open-ended show doesn't invent minutes per episode. Tests `DurationsTest.c03_*`.
4. Evidence: 535 unit tests (run 47286633513); emulator run 47286633577 PASS (update from 192, core set, 0 failures, incl. the C02 device checks).

Return: score, defects (if any), carry-forwards, and accept or closeout.
