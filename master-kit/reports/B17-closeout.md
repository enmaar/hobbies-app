# B17 closeout report: six review findings (RISKY)

## 1. Summary
- Review of build 163: 8.0/10, closeout requested for B17-F01 … F06. The owner confirmed the visual review passed; no screenshots are requested or attached.
- All six findings fixed; the accepted implementation and **D60** are kept unchanged (phone, web and Claude promote the first Up next title on finish, never at Bedtime, never autoplay).
- Branch `claude/project-thread-rtqoeg`, closeout code commits `9bc48de` (fixes), `da39129` (compile fix: `RecapFlow.Ports.style` is suspend), `f8f40fa` (five older tests that pinned backup format 6 now expect 7; three new test setups corrected), `1f1d1d5` (F02 gap found by the emulator gate, see §2 F02). On top of `4672447` = build 163.
- **Hobbies Test build 168** (version 1.0.168-test, commit `1f1d1d5`): https://github.com/enmaar/Hobby-Tracker/releases/tag/hobbies-test-168 · `Hobbies-Test.apk` · SHA-256 `53077537e71219b96680a7816a78183bbb0e3ac0d8b5d08f0acb86813e99f12b` · package `com.hobbies.tracker.test` · test key only.
- Classification stays **RISKY** (sync, save data, backups). The live Supabase project is **not changed**; the connector (`hobbies-mcp`) changes are **not deployed** (need the owner's OK). Nothing is merged.
- **D61** (recaps derived from the library, phone-only `completions.json`) stays *recommended in principle, pending final acceptance*.
- One new phone-only fact for save data: backups are now **format 7** (F06). Room stays v4; no ID is re-keyed.

## 2. Findings and fixes (file:line on commit `9bc48de`; `HobbiesApp.kt` on `1f1d1d5`)

### B17-F01 Atomic online finish + promotion
**Finding:** the outbox sent only the finished title and its FINISH log; the promotion went separately through `pushEdits`, so an interrupted upload or a queue change on the web could leave a finished title online with no new pick, or two picks.
**Fix:**
- `data/ProgressOps.kt:65` `OpParam` now records `promote` and `promoted` (the local pick) with the FINISH operation; written in the same Room transaction as the finish (`ProgressOps.kt:183`).
- `cloud/OpReplay.kt:44` `planFinish`: the promotion is planned again on the **online** titles of that moment (D60 rule `nextAfterFinish`), not copied from the phone.
- `cloud/SyncEngine.kt:444–500` `pushOutbox`: the finished title, its FINISH log and the promoted title go in **one atomic `hobbies_write` call**, every row with its `base_rev` (compare-and-set). Results:
  - *applied*: all rows at once; the phone then follows the online pick (`settlePromotion`, `SyncEngine.kt:587`, inside the exclusive section).
  - *duplicate* (a retry of an answered call, same opId/hash): nothing is written twice; the touched rows are read back and settled (`:496–500`).
  - *conflict* (the queue or the pick changed online meanwhile): fresh rows are taken from the result and the plan is made again on them; a pick chosen on the web meanwhile is kept and nothing is promoted.
  - *deleted*: if only the title to promote was deleted online, the finish still arrives (`gone`, `onlineMoment` `:576`).
- Server: no change. `hobbies_write` already applies all rows of one call or none, with per-row CAS and opId idempotency.
- Also fixed while testing: a FINISH whose answer was lost no longer deletes the local log on the retry (`already`, `SyncEngine.kt:452`).

### B17-F02 Recoverable recap lifecycle
**Finding:** `BossDefeated.kt` removed the recap before it was shown; a crash could lose the recap and the next-day Bedtime promotion.
**Fix:**
- `ui/RecapFlow.kt` (new, Android-free, unit-tested): `prepare` marks the recap **opened** (saved, `Completions.kt:111`) right before it shows; it is **acknowledged** (`shown`, `Completions.kt:119`) only in `close`, after the rating, the Bedtime promotion and the reward removal (`RecapFlow.kt:68–75`).
- `data/Completions.kt:32` `Recap.opened`: a recap that was on screen when the app stopped comes back **once more as a quiet card** (no second confetti/fanfare), with the same rewards (`RecapFlow.kt:62–64`); `next` shows it first (`Completions.kt:108`).
- Bedtime promotion: `ProgressRules.promoteAfterRecap` (`ProgressRules.kt:161`) is idempotent (a stop between the promotion and the acknowledgement promotes once); the recap is due only after the 04:00 reset of the next game day (`Completions.kt:105`).
- Closing runs on the app scope (`BossDefeated.kt:98,119–134`), so leaving the screen can't cancel it; the screen retries each minute.
- Restore: `reconcile(silent = true)` now also drops every waiting recap (`Completions.kt:87`); tagged recap rewards that came back with a restore are dropped quietly (F03 `settle`).
- Found by the emulator gate: reads of the library are skipped while a restore runs, and a restored library equal to the old one emits nothing new, so the silent read never happened and a recap from before the restore survived. `HobbiesApp.kt:53–56` now also reads the library again the moment a restore ends (`combine(allItems, RestoreGuard.running)`); test `f02_theInboxReadsTheLibraryAgainWhenARestoreEnds` + smoke check.

### B17-F03 Reward coordination
**Finding:** a 3-second timeout around the reward round; possible separate boss celebration or stranded tagged rewards; restore/read-only safeguards; night/driving not re-checked.
**Fix:**
- No timeout: `RecapFlow.prepare` runs the reward round to its end (`RecapFlow.kt:57`), only when `RpgStore.canEarn()` (`RpgStore.kt:232`: a hero, not read-only, no restore running).
- Night/driving and the restore generation are checked **again right before display** (`RecapFlow.kt:60–61`).
- `RecapRewards.settle` (`RecapRewards.kt:19`), used by `RpgStore.takePending` (`RpgStore.kt:205`): a tagged boss reward stays while its recap waits, and is otherwise dropped quietly (its gold/loot is already in the hero), so there is never a second boss moment and never a stranded reward. A level-up folded into a dropped recap still gets its own small moment.
- `RpgStore.takeRecapReward(itemId, restoreGen)` (`RpgStore.kt:223`) does nothing when a restore runs, the generation changed since the recap was prepared, or the hero is read-only.

### B17-F04 D60 on every client
- Connector `supabase/functions/hobbies-mcp/index.ts:459–480`: `start_next` removed from the `finish_item` schema; the description states D60; promotion is always `promotesOnFinish(moment)` (no promotion at Bedtime, no way to force or skip it). **Not deployed.**
- Web `web/app.js:522`: `save()` now reports failure (write error or refused rows); the edit dialog does **not** mark a title finished after a failed metadata save and tells the user so.

### B17-F05 Memories and linked-app questions
- `MemoriesDialog` and the question answers save on the app scope (`BossDefeated.kt:310`), not a scope that is cancelled when the dialog closes.
- "Yes" finishes through the normal finish transaction (`AppState.finishNow`, `BossDefeated.kt:163`) at the report's own time, and the question is removed only once the title is finished (or gone); dismissing keeps it.
- "Not yet" is remembered (`InboxState.declined`, `Completions.kt:57,130`) and never asked again until the title is finished; `ask` refuses declined titles (`Completions.kt:123`).
- The question is recorded **before** the linked-app report is saved (`Repository.kt:193–194`); if the report never lands, `reconcile` drops it after `ASK_GRACE_MS` = 10 min (`Completions.kt:66,95–98`); it is only shown when the title is really at its end (`BossDefeated.kt:149`).

### B17-F06 Backup compatibility
- `backup/BackupFormat.kt:46` format **7** (history entry: build 163 v6 files may already carry `quote`). Old valid backups (v3–v6, with or without a quote) restore exactly; `inspect` refuses a newer format with "This backup was made by a newer version of Hobbies. Update the app first." **before anything is changed** (`BackupFormat.kt:280–287`).
- Tests both directions (§3) plus smoke expectations updated to 7.

## 3. Tests (exact results)
- **Unit tests (CI "Build APK", run 46948152227):** 395 tests, 0 failures. New in this closeout: `CompletionCloseoutTest` (17), `SyncEngineDbTest` 4 `b17_f01_*` (real Postgres), updated `CompletionFlowTest`, `StableRewardsBackupTest`.
  - F02: stop before display; stop during display (quiet replay, same loot); **next-day Bedtime promotion on a controlled clock** (nothing due before 04:00, promoted after, a stop before it loses nothing); stop between promotion and acknowledgement (promotes once); restore drops recaps.
  - F03: slow reward round (4 s, no timeout); night starting during the round; restore during the recap and read-only hero (nothing taken); abandoned recap (no stranded reward, no second boss moment).
  - F01: interrupted upload changes nothing online; duplicate retry; queue changed on the web (online first is promoted, phone follows); pick chosen on the web (kept, nothing promoted); promoted title deleted online (finish still arrives).
  - F05: grace period; Not yet remembered; Yes kept until the finish is saved; app scope used.
  - F06: format 7 refused by an older app (current = 6) with no change; v3–v6 files (with a quote) restore exactly; v6 without a quote has no quote key.
- **Node DB suites (local Postgres, also in CI):** `sync-db.test.mjs` 53 passed, 0 failed; `connector-db.test.mjs` all passed, including 3 new F04 checks (`start_next` gone from the schema, Bedtime never promotes, ordinary moments always promote).
- **D32 targeted emulator gate (smoke run 46948152208 on `1f1d1d5`):** **PASS, 191 checks OK, 0 failed** (every batch section: B02b, B03a, B03b, B04a, B04b, B05a, B12–B14, B15–B16, B17 "device checks failed: 0"). The first gate run (46939206057 on build 166) failed one check, "a restore drops recaps waiting from before it" (got 1, expected 0); fixed in `1f1d1d5` and the whole gate re-run. Core set: install, update over the previous test build, startup, +1, backup/restore round trip (format 7). B17 checks incl. new: recap life cycle (`LIFE_*`: opened → stop → quiet replay → close → acknowledged, rewards once), next-day Bedtime promotion (`BED_*`), "Not yet is remembered", "a restore drops recaps waiting from before it", plus every earlier batch's smoke checks.

- **Owner phone check on build 168: OK** (owner, 2026-12-02 22:08 Brussels; steps in `reports/B17-closeout_phone_steps.md`).

## 4. Remaining risks and carry-forwards
- Connector changes (F04, and B17's) are **not deployed**; until then Claude still runs the build-162 connector. Needs the owner's OK.
- The web still has no Boss defeated screen (carry-forward B45).
- F01 CAS covers changed rows; a brand-new title inserted at the top of the queue on the web in the same seconds is not detected (it isn't a changed row). The result is still valid (the old first title becomes the pick, D60-consistent); low impact.
- Restored *untagged* pending moments (e.g. a level-up) can still show after a restore (pre-existing, unchanged).
- Sticker refund not in the recap gold; backfilled Claude finishes may get a recap (carry-forwards from B17).
- D61 pending final acceptance.

## 5. Rollback
Revert `9bc48de` (back to build 163). Backup format 7 files would then be refused by build 163 with the clear "newer version" message (no change to the save). Nothing merged, real app untouched.
