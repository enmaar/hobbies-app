# ChatGPT review prompt: B21 (Phase 3, RISKY)

Please review B21 "Ongoing titles, replay and personal history" as the independent reviewer. It is RISKY (D32): hero state (runs, completion records), backup format 9 → 10, new-run reward ids and linked-app sync. The owner approved D66–D70 (`reports/B21_design.md`, repeat loot option A) before any persistent change.

Read: `master-kit/reports/B21.md` on branch `claude/project-thread-a4qk4t` in the public repository `enmaar/hobbies-app` (D71; diff from the B20 snapshot there; Hobbies Test build 205, `95724ce`), `reports/B21_design.md`, `reports/B21_phone_steps.md` and any phone screenshots the owner attaches.

Please check especially:
1. **Caught up (D66):** `data/CaughtUp.kt`, `Repository.addProgress/recordSync`, `PlaceRules.move`. Reaching the newest chapter/episode of a running title never logs a FINISH, kill, loot or recap; nothing promotes or changes the current pick by itself (D60, D62); "new chapters out" is derived, so repeated or stale reports cannot duplicate anything.
2. **Runs and records (D67):** `rpg/Runs.kt` `reconcile/open/reset/gate`, `RpgStore.openReplay`, `ProgressOps.replay`, `Repository.replay`. Records immutable once final; corrections withdraw instead of delete; Undo, reopen, sync retries, the same operation id, same-day and pending replays never open a run; an interrupted replay changes nothing.
3. **Rewards (D68 A):** `Runs.dropId/killId`, `RpgEngine.replayBoss`, `StableRewards.credited/legacyOf`, `RecapRewards`. Run 1 ids unchanged; run n ids new; loot only from logged progress; kill needs ≥ 90 % logged; XP never lower after a replay; no id paid twice or removed.
4. **Retention (D69):** delete keeps history unless "Also erase" is ticked.
5. **Format (D70):** `BackupFormat.CURRENT = 10`, older formats restore, older apps refuse v10, seals stable; no Room or Supabase change.
6. **Sync gate:** stale linked-app reports cannot re-finish a reread; games not gated.
7. Tests: unit tests incl. 16 new in `RunsTest`; 551 unit tests; targeted emulator run 47518362659 (370 OK, 0 failed) with the update from Hobbies Test 201 (= B20 baseline); emulator finding F1 (repeated replay request) fixed, the core set and the B21 device checks (report §5).
8. B04b hero read-back production release blocker stays open.

Return: score, defects (if any), short fix list / carry-forwards, and accept or closeout.
