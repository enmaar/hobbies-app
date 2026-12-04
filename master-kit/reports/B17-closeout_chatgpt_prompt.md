# ChatGPT review prompt: B17 closeout (RISKY)

Please review the **B17 closeout** as the independent reviewer. Your B17 review (build 163) scored 8.0/10 and asked for a closeout of six findings, B17-F01 … F06.

Read: `master-kit/reports/B17-closeout.md` on branch `claude/project-thread-rtqoeg` (diff from `4672447` = build 163; closeout code `9bc48de` + compile/test fixes + `1f1d1d5`, a restore gap the emulator gate found, Hobbies Test build 168), and `master-kit/DECISIONS.md` (D60 approved, D61 still pending final acceptance).

**Owner phone check on build 168: OK** (2026-12-02 22:08 Brussels, steps in `reports/B17-closeout_phone_steps.md`).

**Screenshots:** none are attached. The owner confirmed the visual review passed (2026-12-02); please do not ask for screenshots again.

Please check that each finding is really fixed, and nothing else was redesigned:
1. **F01 atomic online finish + promotion:** `OpParam.promote/promoted` (`ProgressOps.kt`), `OpReplay.planFinish`, `SyncEngine.pushOutbox` (one atomic `hobbies_write` with CAS on every row; applied / duplicate / conflict / deleted paths; `settlePromotion`). Tests `SyncEngineDbTest.b17_f01_*` (real Postgres): interrupted upload, duplicate retry, queue changed on the web, pick chosen on the web, promoted title deleted online.
2. **F02 recoverable recap lifecycle:** `ui/RecapFlow.kt` (opened before display, acknowledged only after rating + Bedtime promotion + reward removal), `Recap.opened` (quiet replay, no second celebration), `ProgressRules.promoteAfterRecap` (idempotent), silent reconcile after a restore. Tests in `CompletionCloseoutTest` incl. the **next-day Bedtime promotion on a controlled clock**.
3. **F03 reward coordination:** no timeout; `RpgStore.canEarn`, `takeRecapReward(itemId, restoreGen)` (restore generation + read-only hero), `RecapRewards.settle` (no stranded tagged reward, no second boss moment), night/driving re-checked right before display.
4. **F04 D60 on every client:** connector `finish_item` (no `start_next`, description, `promotesOnFinish`; **not deployed**), web `save()` failure blocks the finish. Tests in `connector-db.test.mjs`.
5. **F05 memories and questions:** app scope for saves, "Yes" keeps the question until the finish is saved, "Not yet" remembered (`InboxState.declined`), question recorded before the linked-app report with a 10-minute grace.
6. **F06 backup compatibility:** format 7, older formats restore exactly, a newer format is refused before anything changes (both directions tested). Five older tests that pinned "format 6" now expect 7; their guarantees are unchanged.
7. The D32 targeted emulator run (report §3) and the remaining risks (§4).

Return: score, any real defects, short carry-forward list, and accept or not.
