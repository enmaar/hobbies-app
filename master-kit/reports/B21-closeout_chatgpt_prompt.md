# ChatGPT review prompt: B21 closeout (Phase 3, RISKY)

Please review the B21 closeout as the independent reviewer. Your previous review of build 205 (`95724ce`) scored 8.3/10 and asked for fixes F01–F05 only.

Read: `master-kit/reports/B21-closeout.md` on branch `claude/project-thread-a4qk4t` of the public repository `enmaar/hobbies-app` (closeout commits `845ed4b`, `5123d1b`, `bd12ffb` on top of `e1ca1df`; Hobbies Test build 209), plus `reports/B21-closeout_phone_steps.md` and any phone screenshots the owner attaches.

Please check:
1. **F01:** `ProgressOps.replay` writes the REPLAY operation record in the reset transaction; `Runs.reconcile` commits a pending replay only with that record (`Snapshot.replays`) or the title's matching start time; unrelated corrections, reopen and delete never commit; failed requests cancelled at once; `replayOps` no longer trimmed. Tests `f01_*`.
2. **F02:** `RpgEngine.replayBoss(b, logged, goal, run)` with the D64 run boss, `Runs.goalOf` fixed at replay start, `Runs.recorded` (progress contract: units vs time-only timers, audiobook minutes, game hours). Duration or count changes alone unlock nothing; D68 option A rates, threshold and ids unchanged. Tests `f02_*`.
3. **F03:** `RewardRound.prepare/pay` list rewards every round (store early-return path); `Runs.noteRewards` per run; `Repository.delete` erases history only after the delete; `Runs.notReady` refuses a replay without a hero. Tests `f03_*`.
4. **F04:** Caught up set aside on phone (`Item.setAside`), web (`places.js`) and connector (`setAside`, shelf list); corrections, finish and Resume kept; `recordSync` records a "Caught up?" question (`FinishAsk.caughtUp`, `CompletionRules.askCaughtUp/askNow`) shown in `BossDefeated.kt`. Tests `f04_*`, web and connector checks, device checks. Connector change not deployed (needs owner approval).
5. **F05:** gate opened only after a saved lower report, bound to run and value (`Runs.opened`, `RpgStore.openGate`). Tests `f05_*`.
6. Evidence: unit tests and targeted emulator run (report §3). B20 previous-build restore recorded as passed. B04b release blocker and D71 safeguards remain.

Return: score, defects (if any), short fix list / carry-forwards, and accept or another closeout.
