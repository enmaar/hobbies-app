# B17 final closeout report: C01–C04 (RISKY)

## 1. Summary
- Closeout review of build 168: **9.0/10**. F04 and F06 confirmed fixed, owner phone and visual checks passed (no screenshots needed). Four remaining integration defects requested: C01–C04. All four are fixed; nothing else changed.
- Kept unchanged: **D60**, backup **format 7**, reward formulas and claimed IDs, Room v4, every accepted behaviour. No redesign, no new feature.
- Branch `claude/project-thread-rtqoeg`, code commit **`e59e642`** (on top of `1f1d1d5` = build 168).
- **Hobbies Test build 169** (version 1.0.169-test, commit `e59e642`): https://github.com/enmaar/Hobby-Tracker/releases/tag/hobbies-test-169 · `Hobbies-Test.apk` · SHA-256 `b3a80bcd0501f28c103d1725ce9f7a6e43c72478803ccd62c188dbd4844198ae` · package `com.hobbies.tracker.test` · test key only.
- Live Supabase project unchanged; connector (`hobbies-mcp`) still **not deployed**; nothing merged. D61 still pending final acceptance.

## 2. Defects and fixes (file:line on `e59e642`)

### B17-C01 Preserve newer local decisions
**Defect:** `SyncEngine.settlePromotion()` could overwrite a newer local status when the phone and the online profile promoted the same title (localPick == onlinePick), e.g. the promoted title was put on hold or finished offline before the sync.
**Fix:** `cloud/SyncEngine.kt:590`: when online promoted the same title as the phone, there is nothing to follow, so the phone's title is not touched. Any newer local change (On hold, Finished, ...) then goes online through the normal CAS edit/outbox path. The other case (online chose a different title) keeps its existing guards (the local pick follows only while still ACTIVE; the online pick only while still Up next).
**Tests (real Postgres, `SyncEngineDbTest`):**
- `b17_c01_thePromotedTitlePutOnHoldBeforeTheSync_staysOnHold_hereAndOnline`: offline finish → title 2 promoted → put on hold → sync ×2: On hold here **and** online, title 1 finished, one FINISH log, local = online for all titles, outbox empty.
- `b17_c01_thePromotedTitleFinishedBeforeTheSync_staysFinished_andItsOwnPromotionFollows`: offline finish 1 → 2 promoted → finish 2 → sync ×2: 2 finished here and online at its own time, two FINISH logs, one current pick, local = online.

### B17-C02 Protect restored saves from stale recaps
**Defect:** `RecapFlow.close()` saved the rating and the Bedtime promotion before checking the restore generation.
**Fix:**
- `ui/RecapFlow.kt:70–86`: before any change, `close` checks that the save is still the one the recap was shown on (restore generation) **and** that the title is still that same completion (FINISHED at the recap's `finishedAt`). If not, it changes nothing (no rating, promotion, reward removal or acknowledgement) and lets the library check drop the recap. After the rating/promotion and after the reward removal, it checks the generation again, so a restore that starts during the close stops the remaining steps.
- Each mutation checks again itself, inside the restore edit gate: `Repository.promoteNext(moment, restoreGen)` (`Repository.kt:435`) and `Repository.rate(…, finishedAt, restoreGen)` (`Repository.kt:458–460`) do nothing on another save or another completion. (`takeRecapReward` already checked the generation and read-only hero.) Other callers keep the old behaviour (parameters default to null).
**Tests (`CompletionCloseoutTest`):** `c02_closingARecapOpenedBeforeARestore_changesNothingInTheRestoredSave`, `c02_aRestoreDuringTheClose_stopsEverythingAfterIt` (restore right after the rating: no promotion, no reward removal, no acknowledgement), `c02_aRecapWhoseCompletionIsGone_changesNothingWhenClosed`. The test phone's library check is now silent on a new generation, like the real `CompletionInbox`.

### B17-C03 Reactive abandoned reward cleanup
**Defect:** `MainActivity` re-checked rewards only when the hero's pending list changed, not when a waiting recap disappeared.
**Fix:** `MainActivity.kt:171–177` observes the recap inbox too; the effect is keyed on `(rpgState.pending, held)`, so dropping a recap alone triggers the cleanup. `RecapRewards.needsSettle` (`RecapRewards.kt:28`) decides whether `settle` has anything to do (something to play, or a tagged reward whose recap is gone).
**Test:** `c03_aWaitingRecapThatDisappears_cleansUpItsRewardWithoutAnyHeroChange` (same pending list; only the held set changes → cleanup, dropped quietly, no second boss moment; plus a source check of the effect keys).

### B17-C04 Reactive linked-app confirmation
**Defect:** the question could be checked before the linked-app report was saved, return, and not retry.
**Fix:** `BossDefeated.kt:143–158` watches the asked title (`repo.item(id)`) and re-evaluates whenever it changes; `CompletionRules.askNow` (`Completions.kt:129`) returns WAIT (report not saved yet: not at its end), ASK, or DROP (finished or deleted). A dismissed question isn't shown again in the same session (it stays recorded, as before).
**Test:** `c04_aQuestionRecordedBeforeTheReportIsSaved_isAskedOnceTheReportLands` (question recorded first → WAIT and kept; report lands → ASK; finished/deleted → DROP; source check that the screen watches the title).

## 3. Test results (exact)
- **Unit tests** (CI "Build APK" run 46973041583 on `e59e642`): **402 tests, 0 failures** (7 new: 2 C01 on real Postgres, 3 C02, 1 C03, 1 C04). Gradle `testDebugUnitTest` must pass before the APK is built; it did.
- **Node DB suites** (same run, Postgres service): `sync-db.test.mjs` 53 passed, 0 failed; `connector-db.test.mjs` all passed incl. the B17 F04 checks.
- **D32 targeted emulator gate** (smoke run 46973041778 on `e59e642`): **PASS, 191 checks OK, 0 FAILED**; every section "device checks failed: 0" (B02b, B03a, B03b, B04a, B04b, B05a, B12–B14, B15–B16, B17). Core set: install, update over the previous test build, startup, +1, backup/restore round trip (format 7). B17: recap life cycle, next-day Bedtime promotion, "Not yet" remembered, a restore drops recaps waiting from before it.

## 4. Carry-forwards (unchanged, non-blocking)
- Connector changes not deployed (needs the owner's OK).
- Web has no Boss defeated screen (B45).
- A brand-new title inserted at the top of Up next on the web in the same seconds isn't CAS-detected (result still D60-consistent).
- Restored untagged pending moments can still show after a restore (pre-existing).
- Sticker refund not in recap gold; backfilled Claude finishes may get a recap.
- D61 pending final acceptance.

## 5. Rollback
Revert `e59e642` (back to build 168). No save-format, schema or server change in this round.
