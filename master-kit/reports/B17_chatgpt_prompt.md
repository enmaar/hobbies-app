# ChatGPT review prompt: B17 (first batch of Phase 3, RISKY)

Please review B17 "Consolidated completion and queue flow" as the independent reviewer. It is RISKY (D32): it changes save data (Room v3 → v4, new `quote` field), the reward round, sync rows and backups.

Read: `master-kit/reports/B17.md` on branch `claude/project-thread-rtqoeg` (diff from the Phase 2 final `376e11f`; code commit `4672447`, Hobbies Test build 163), the owner's phone check (steps in `reports/B17_phone_steps.md`). **No screenshots are attached this time: the owner could not take them right now and confirms the screens are OK (owner, 2026-12-02 16:54 Brussels).** Please treat the visual check as confirmed by the owner rather than asking for screenshots, `master-kit/DECISIONS.md` (D34, D60 approved by the owner, D61 proposed).

Please check especially:
1. **One transaction:** `ProgressOps.finish`, `ProgressRules` (`PHONE_PROMOTES`, `nextAfterFinish`), `Repository.finish/promoteNext/rate/recordSync`. Is finish + promotion atomic? Duplicates, retries, crashes, Undo after finish, exact timestamps (title, log, outbox → `OpReplay`)?
2. **One recap per completion:** `Completions.kt` + `CompletionInbox.kt` (key `itemId:finishedAt`, first-run baseline, 3-day window, silent after a restore via `RestoreGuard.generation`, dropped when un-finished). Any path that celebrates twice or never?
3. **Rewards:** `RecapRewards.kt`, `RpgStore.process/takePending/takeRecapReward`. Claim IDs unchanged, paid once, shown once, never hidden if no recap shows?
4. **UI:** `BossDefeated.kt` (marked shown before display, WAIT at night/driving per D54, D59 sound/buzz, no external launch), `Detail.kt` memories card, `AppState.finish` toasts.
5. **Bedtime:** no promotion, no launch, "Saved. Goodnight.", recap due at the 04:00 reset, survives restart, promotion on the next-day recap.
6. **Web/Claude:** `web/app.js` finish/edit paths; connector `finish_item` quote, `update_item` and `set_current_pick` refusing FINISHED (not deployed).
7. **Data safety:** `MIGRATION_3_4` + `4.json`, `@EncodeDefault(NEVER)` on `quote` (old backup seals unchanged), `CloudRows.itemKeys`, cleared quote stored as "".
8. **D60 (approved by the owner, D34 revised):** the phone promotes the first Up next title on finish like the web and Claude, Bedtime excluded, never autoplay.
9. Tests: 374 unit tests (19 new), Node DB suites, the targeted emulator run (report §5 and §10).

Return: score, defects (if any), short fix list / carry-forwards, and accept or closeout.
