# P4-06 closeout: external review 7.8 (Hobbies Test 266), six corrections

**Status:** CLOSEOUT READY FOR OWNER PHONE TEST. Final code `210f3b5` = Hobbies Test 272
(https://github.com/enmaar/hobbies-app/releases/tag/hobbies-test-272). CI and emulator results: §4.
**Review path (D110):** the external ChatGPT review of 266 scored 7.8 (CLOSEOUT REQUIRED). External rounds are used up, so
the corrections were verified internally:
- round 1: 8.1 / 8.6;
- round 2: 8.3 / 8.4;
- owner-chosen extra check (card 12:34 UTC): 9.2 / 8.6;
- focused check of its fix: both findings resolved; one condition removed as the reviewer executed it (§3).
Every round's findings were fixed failing-first.
**Classification:** RISKY (sync, save data, server contract).
- No Room schema change, no backup-format change, no re-key (rule 4).
- The server migration stays **NOT DEPLOYED** (D85, rule 8).
- No spending.

## 1. The six corrections
| # | Correction (external review) | What was done | Main tests |
|---|---|---|---|
| 1 | A new web title always uses create, even when its number was read before | The web code moved unchanged into `web/profile.js` (`69d4e0e`) so the real `createTitle` runs against PostgreSQL. `save(..., {creates})` sends the new title as `create` whatever `seen` holds, and it is shown only once saved. The connector's operation_id behaviour is unchanged (D127 note). | `p406-closeout-db` C1 ×4: cached live title, cached tombstone, 3 forced clashes (nothing written), 2 clashes then exactly one row |
| 2 | An unfamiliar tombstone vs an unsent local title pauses (D44); the floor is set up with the allocation; a real cold start | `collisionIn` and `settle` pause, keeping title, sessions and outbox. `Repository.phoneFloor` sets the floor up inside the same transaction as the first new number, from the table, its sequence and the saved sync state (its temporary copy when the main file is missing; a file that is there but unreadable means "unknown" and starts a fresh D43 block). Emulator steps `cold_prep` → force-stop → `cold_insert`. | `P406CloseoutTest` c2 ×2, `IdsTest` floor cases, smoke "P4-06 closeout" cold-start lines |
| 3 | Set-aside protection in pull, outbox, send, settle, recovery/adoption, demotion/cascade and profile replacement | Set-aside rows **and the sessions of a set-aside title** are never changed online. Server: `hobbies_row_ok`, an `aside` per-row answer, a refused replacement. Phone: `withSessions`, per-row handling of `aside`, no promotion onto a set-aside title. A never-sent title or session meeting a set-aside row pauses (D44) instead of stalling. | `P406CloseoutTest` c3 ×6, `P406Round2Test` ×8, `P406Round3Test` ×10, `p406-closeout-db` server C3 |
| 4 | ID reading aligned before JavaScript rounds; raw-wire fixtures; the validated row key; key and kind protected by the trigger | Web and connector select `data->>'id'` / `data->>'itemId'` texts. The live channel re-reads before showing a row. The fixtures cover near-integer decimals, spellings (`7e0`, `70e-1`, `""`, `" 7"`), and absent or null ids. The trigger refuses kind and key changes; old rows stay editable. | `ids-check` 274 cases, `IdsTest` rawRow, server C4 ×4 |
| 5 | Web writes blocked until a good head answer | `wireOk()` before every write. `NOT_CHECKED` from the start; a failed head blocks; a rising `wireMin` blocks. An old server counts as version 1. The phone's once-only outbox replay is unchanged. | `p406-closeout-db` C5 ×4 |
| 6 | Reconcile 7/8 vs 8/8; evidence | §2 and §4 | |

## 2. Failing-first (executed; each on the code before its fix)
- **7/8 vs 8/8 reconciled:**
  - (A) `a494bc8` as committed: 8 of 8 failed.
  - (B) the old sync code with the `3328214` tests and the P4-06 migration: 9 run, 8 failed. The one that passed, "a server without wire fields is version 1", must pass. Of the original 8, 7 failed: that is the earlier report's "7 of 8".
- **Corrections 1-5** (`e86e6a8` on `69d4e0e`):
  - phone 8 of 8 failed;
  - web/server 14 of 15 failed (the old-server case passes by design);
  - ids-check 16 failures; connector-db 2 failures.
- **Round 2** (`32d79b1` on `3099b6a`): `P406Round2Test` 7 of 8 failed. The passing one guards the fix: a session made while its title is set aside is sent once the title reads again. `IdsTest` did not compile.
- **Round 3** (`de3c007` on `b29a2da`): `P406Round3Test` 6 of 6 failed; `IdsTest` did not compile.
- **Extra check** (`b7cc58e` on `c2d6cc7`): 2 of 2 failed.
- **Focused check** (`8f74f11` on `2e0f96b`): 2 of 2 failed.

## 3. Internal verification (fresh-context reviewers, D110)
| Round | Scores | Blocking findings, all fixed failing-first |
|---|---|---|
| 1 (`3099b6a`) | 8.1 / 8.6 | Sessions of a known title that became set aside could be deleted online (Undo, deleting the title here). A replacement could overwrite a set-aside row and re-parent a foreign session. No server guard on writes. |
| 2 (`b29a2da`) | 8.3 / 8.4 | No online damage left, but some cases stalled silently: an `aside` answer set aside the readable title; a promotion was planned onto a set-aside title; a never-sent record on a set-aside number never paused; the replacement pre-check was stricter than the server. |
| extra (`c2d6cc7`) | 9.2 / 8.6 | A false pause without a way forward on the update path from before B04b (the owner's real phone takes that path at release). Two picks on the phone after a finish whose next title is set aside. |
| focused (`2e0f96b`) | both resolved | A "set aside here" term hid real D44 collisions. Removed exactly as the reviewer executed it (their variant 115/115); 2 regressions added. |
| emulator (`8cbde9d`) | 2 checks | The restore check refused a replacement keeping an old-spelling row (§4). Fixed in `210f3b5`. |

Non-blocking findings are in `DEFERRED.md` (rows "P4-06 closeout"). One of them is a **precondition for deploying the
B04b strict step**: `records_one_pick` must exempt set-aside rows.

## 4. Executed evidence on the final code
- **Local bench (PostgreSQL 16), `210f3b5`:**
  - JVM: every `cloud.*Test` + `IdsTest`, 115 run, 0 failed;
  - `sync-db` 56/0, `p406-ids-db` 17/0, `p406-closeout-db` 16/0;
  - `connector-db` PASS (126 calls); `ids-check` 274 PASS; `http-body` PASS.
- **CI on the final `210f3b5`:**
  - Build APK (all unit tests and the DB suites): green, run 48308871792.
  - Targeted emulator run 48308871937: green. 808 OK lines, every batch group "device checks failed: 0", no crash and no ANR. It includes:
    - the core set (install, update over the previous test build, startup, +1, backup/restore);
    - the 9 "P4-06 closeout" cold-start lines (high SQLite sequence, saved sync keys, force-stop, immediate title and +1);
    - all P4-06 checks.
- **The emulator caught one case** (runs on `b29a2da`, `c2d6cc7`, `2e0f96b`, `8cbde9d`: 2 B04b checks failed). The test server's "another phone replaces the profile" copies the old alias row `066`, and the round-2 restore check refused that replacement. Fixed in `210f3b5`: only safe-number rows can be set aside in a replacement too, so old spellings keep working (D126). Failing-first: `P406Round3Test.r3_aReplacementThatKeepsAnOldSpellingRowStillWorks` failed on `8cbde9d`, passes now.

## 5. Residual risks
- The migration is undeployed; live behaviour depends on deploying it with the release work (D85).
- Set-aside rows exist only where an old client wrote a disagreeing row. After this migration no row can become set aside.
- Two active phones can still pick the same new number. D44 pauses then (DEFERRED, P7-04).
- G04 stays OPEN until owner acceptance.
