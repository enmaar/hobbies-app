# P4 safety closeout (ChatGPT Phase 4 audit items 2–6)

**Risk:** LOW-RISK (no backup format, migration, signing or release). **Touches sync and IDs**, so rule 19 asks for one external ChatGPT implementation review (prompt: `P4-SAFE_chatgpt_prompt.md`).
**Authorized:** owner card in the Phase 4 thread, 2026-12-14 16:14 UTC. Item 1 (OpenAI limit) answered by the owner at 16:17 UTC. Item 7 (folded-ledger hash set) goes to P5-02b.
**Branch:** `claude/project-thread-g46j4h` from `integration` `3e9907f`. Code `a6b20c3` + fix list `02273de`.

## What changed
| Item | DEFERRED row | Change |
|---|---|---|
| 2 | closeout B-7 (+ P4-07 B-F2/A-F3 backup half) | `AndroidLocalSave.exclusive` takes `Backups.saveGate` after the progress lock, the same order a restore uses. Every sync write runs inside it, including the whole-profile replace and recovery. A backup snapshot now waits for the write to finish. |
| 3 | P4-06 extra check (2nd row) | `Ids.claimedFloors` reads title numbers (`kill:`, `drop:`) and session numbers (`chest:`, `crit:`, `lucky:`) from `RpgState.claimed`. After a Restored result, `Backups.raiseFloorsFromClaims` raises the phone floors past them while the restore guard still holds; start-up recovery does the same. Floors only rise, stay in the phone band and never fail the restore. No IDs are re-keyed. |
| 4 | P4-12b final check B L2, A L3, B N2 | New **BOX-E47**: a code that opens a box other than this phone's own, and other than the one the newest game backup points to, changes nothing. "Restore the older copy" is the owner's explicit override, on both screens. The E30/E31/E33 texts now name the other possible causes. A wrong code with newer-format copies present still gives E36, and the message now also says to update the app. |
| 5 | P4-15a A F2 / B F2; ChatGPT F06 | Device check (smoke **P4-SAFE**) hashes four channels before and after prayer marks: the sync's outgoing rows (with the outbox), the status row, the widget data and the queued AI jobs. **Negative control:** a planted needle in a synced setting must change the sync rows, status row and widget, then it is put back. The habit and gym stores pass `HabitIds.isValid` to every box change, so a claim outside the grammar gives BOX-E43 and nothing is written. Gym spot ids are drawn against the saved spots. |
| 6 | records | Handover lines added for P4-10, P4-11, P4-12a, P4-13a and P4-13b. P4-09b, P4-15a and P4-16 are no longer shown as "ready for review". DEFERRED changes: rows fixed here are marked Done, and 45 Open rows aimed at P4-17 are carried forward to P7-09. The OpenAI $100/month enforced hard limit is recorded (GitHub reviewer / non-admin token still open). `v1.1/GATES.md` gets a Phase 4 stage record; it closes no gate. |

## Evidence (executed)
- Local `./gradlew testDebugUnitTest` on `02273de`: **1359 tests, 0 failures, 0 skipped**. New tests: `IdsTest.claimedFloorsReadOnlyTitleAndSessionNumbers`, `PrivateBoxTest.aCodeForAnotherBoxThanTheBackupsPointToWarnsFirst`, the newer-format + wrong code message test, and `HabitIdGrammarTest.theBoxRefusesAClaimOutsideTheGrammarAtWriteTime`.
- `check-private-boundary.sh` ok, `check-test-hooks.sh` ok, `ids-check.mjs` 288 PASS, `test_hooks.py` 97/97.
- Emulator: a targeted run `[smoke-only:P4-SAFE,B04a,B19,B20,B21,B04b,P4-02,P4-12b,P4-15]` (run 49341275232) was **not valid**: B19–B21 and B04b need the hero and titles that B17/B18 set up earlier in shard 1, so they failed on "no hero", and the job hit its 45-minute limit before P4-12b, P4-15 and P4-SAFE. Because the sync sections only run inside shard 1, the evidence of record is the **full sharded run** (`[smoke]`, D164) on the final code: **run 49350149259 on `b6bd9f7`, all 3 shards green** (P4-SAFE 11 ok / 0 failed, shard 3). Build = **Hobbies Test 436**.

## Reviews (D110)
- Round 1: A **8.8**, B **8.8**. No data-loss, restore, signing or privacy risk. Fix list: a smoke floor check that failed when a hero had no claims of one kind; floors raised inside the restore guard and after start-up recovery; the outbox added to the sync channel; the AI channel recorded honestly.
- Verification on `02273de`: A **9.2**, B **9.3**. Accepted internally. The remaining findings are in DEFERRED "P4 safety closeout follow-ups".

## Residual risks
- The AI channel has no runtime negative control (the Hobbies Test queue is empty); its separation stays structural.
- E47 only knows the boxes named by game backups on this phone.
- Record keys are not grammar-checked at write time; claims are.

## Owner phone test
None needed (D165). Nothing here depends on real-world values, look and feel, Drive or permissions, and the emulator run covers it.


## ChatGPT implementation review → closeout (2026-12-14)
ChatGPT **8.0, closeout required** on `02273de`. Fixed in `53f4eab`:
- **F01:** the number floors are now raised inside `RestoreEngine`, after the restored save is checked and **before** the journal is marked committed (`SaveStores.raiseIdFloors`). A failing floor write rolls the restore back. `BackupRestoreTest.p4safe_floorsAreRaisedBeforeTheCommitAndAFailureRollsBack` covers four cases: the journal is still open at the raise, an injected failure, a kill before the commit, and a kill after the commit.
- **F02:** both remaining hero replacements now run inside `LocalSave.exclusive`, so under the save gate: the page apply when another phone writes the hero, and `heroLost()`. The page's hero sits in the same hold as its titles and sessions. Regression: the test fake counts hero replacements made outside the hold, and `SyncEngineDbTest` b04b_30_32_33 and closeout6 assert 0. These run with Postgres in CI; locally they skip without `HOBBIES_TEST_PG`. A verifier ran them on Postgres: they fail when either fix is reverted.
- **F03:** the expected box for BOX-E47 is now `BoxRestore.newestBackupBox`: the box that the newest checked game backup points to, by the backups' own creation time. Runs of different boxes are never compared. When it is unknown or a tie, there is no warning. The test gives the old box more runs.
- **F04:** `IdsTest` checks each spelling on its own, including through `Runs.killId`/`dropId`. The device fixture (`claimfloors`) restores the save with reward ids for a title and a session that don't exist. It then checks that the floors are set at the restore and that a new title and a new session get numbers above them, and puts the original save back.

Verifiers on `53f4eab`: **9.2 / 9.1**, accepted once the emulator run is green. Unit tests: 1360, 0 failures. Mutation checks by a verifier: reverting each fix makes its test fail.
Minor leftovers are in DEFERRED "P4 safety closeout follow-ups". No more ChatGPT round is planned unless the owner wants one.
