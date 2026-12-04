# B19 final closeout report: C01, C02, B04b read-back (review 9.3/10)

## 1. Scope, commit, build
- Fixes only B19-C01, B19-C02 and the B04b read-back investigation. F02 and F03 untouched. Still **RISKY** (D32). Room **v5**, backup format **8**, D60, D62 and all reward formulas unchanged. No new saved field, no server or connector change.
- Branch `claude/project-thread-2u5nsl`: `0f092ff` (closeout, build 185) → **`63e3c18`** (C01, C02, diagnostics) → **`eb26f4b`** (diagnostics show values as sent).
- **Hobbies Test build 187** (`eb26f4b`): https://github.com/enmaar/Hobby-Tracker/releases/tag/hobbies-test-187 · `Hobbies-Test.apk` · SHA-256 `59f347191193381c40f05deec912a1419c72f4338b7ee7dd14c33312fb14b873` · package `com.hobbies.tracker.test` · test key only.
- Build 186 (`63e3c18`) failed one new unit test: the field report printed `gold: 1E+1 vs 12` instead of `gold: 10 vs 12` (it showed the normalised number). Fixed in `eb26f4b` by reporting the values as sent; the comparison itself was never changed.
- Files: `data/QuickAdd.kt` (`replaceLink`, `afterFailedSave`, `SaveOutcome`), `ui/screens/QuickAddScreen.kt` (session `replaceLink`, `finishSave`, `notice`, `libraryRev`, `find`), `cloud/CloudRows.kt` (`diffPaths`), `cloud/SyncEngine.kt` (`compareRows` message, kept mismatch copy), debug `TestHooks.kt`; tests `QuickAddFinalCloseoutTest.kt` (5 new), `SyncEngineDbTest.kt` (2 new).

## 2. Fixes
**C01 Look-up identity when replacing a link** (`QuickAddRules.replaceLink`, `Session.replaceLink`)
- Pasting a different link builds the new draft but keeps the draft's key, destination and its current `lookId`; the next look-up takes `lookId + 1`. Ids never go back or repeat, so an answer for the old link can never be taken for the new one, in either order. A paste is refused while saving.

**C02 Failed save lifecycle** (`QuickAddRules.afterFailedSave`, `Session.finishSave(SaveOutcome)`)
- A look-up whose answer was refused during SAVING no longer leaves the draft LOADING: when the save does not go through (duplicates changed, restore running, error), every LOADING draft goes back to NONE with a note ("tap Find cover & info to try again") and its id moves on, so the late answer is still dropped. Drafts, titles and choices are kept; Add can be tried again.
- The outcome is stored in the session, not in the screen: `notice` (message), `libraryRev` (duplicates changed → the screen reads the library again) and `phase` / `doneMessage`. A screen recreated while saving (phone turned) finds the same session by its token (`QuickAddSession.find`, also when DONE) and shows the message, reloads the duplicates, or closes with "Added …" exactly once.

## 3. B04b hero read-back mismatch (run 47154917261)
- **What the log shows:** after "Replace my online profile" the read-back check reported `rpg:hero` different, then the remaining B04b sync checks of that step failed. The run printed only the row name, not the fields. The hero before: 64-bit seed 9007199254740993, 273 claimed ids, gold 4518, with a +1 made while sync was paused just before the replace.
- **What was checked:** the server keeps the staged JSON text as is (no float or 64-bit rounding); the comparison is canonical (`CloudRows.same`: key order and `12.50` vs `12.5` ignored); sync and replace are serialised by the same lock and sync is held while a replace is pending. None explains a difference. The closeout changes no sync, hero or server code.
- **New diagnostics (the integrity check is unchanged and stays strict):**
  - The mismatch message now names the differing fields and sizes, without values: e.g. `rpg:hero: claimed (273 vs 274 entries), gold (number vs number)`.
  - On a mismatch the phone keeps a recovery copy `replace-check-<time>.json` with the sent and the read-back rows, so the difference can be inspected afterwards. Test builds (smoke) print it as `MISMATCH=` lines with values.
- **Deterministic coverage (real Postgres on CI):** `b19_heroWithEveryKindOfValueReadsBackIdentical` replaces the online profile with a hero holding a 64-bit seed, 300 claimed ids, extreme doubles (0.30000000000000004, 1.0E-7, 1.7976931348623157E308), -0.0, 12.50, unicode, an emoji, control characters, empty lists / objects and null: read-back identical, no mismatch copy, and a second phone recovers it. `b19_readBackMismatchNamesTheFields` checks the field names and values reported.
- **Result:** not reproduced (gate run below passed the same B04b step with the same hero). Per the owner's rule it is recorded in `RELEASE_GATE.md` as an **unresolved production release blocker** until it is explained or a release gate run on the isolated copy of the real save passes with the new diagnostics.

## 4. Tests and D32 gate
- **Unit tests:** 480, all PASS (Build APK run 47179366704, `eb26f4b`); 7 new. The 46 Quick add tests also passed on a plain JVM first.
  - C01: different links answering in both orders, twice in a row back to the first link, the rule keeps `lookId` (never 0).
  - C02: an answer refused while saving, then a failed save → draft NONE with a note, late answer dropped, new search lands, Add again; outcomes (duplicates changed with reload, restore running, added) reach the session found again after recreation; no edits, look-ups or paste while saving. Tested through `QuickAddSession` (the calls the screen makes), not only the gate.
- **Targeted emulator run:** smoke run **47179366565** on build 187: **PASS** (288 OK, 0 failed, `Crashes: 0`, every section B02b–B19 0 failed). Core set: install, **update from the accepted build 180**, startup, +1, backup and restore (format 8). B19 checks incl. F01 "tap a match", F02 device checks and late look-up after Cancel; B04b "replace online: done", titles and sessions identical online.

## 5. Risks and limits
- The B04b mismatch cause is still unknown (see §3): release blocker until explained.
- Rollback: revert `63e3c18` and `eb26f4b`; no data format change.
