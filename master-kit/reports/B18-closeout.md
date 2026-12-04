# B18 closeout report: Library search and Someday backlog

**Date:** 2026-12-03 · **Branch:** `claude/project-thread-hzsijf` · **Review that asked for it:** B18 independent review 8.8/10 (RISKY), findings B18-F01 to B18-F04. D62 kept as reviewed (shelves of ON_HOLD, no new statuses).
**Final commit:** `9237b0f` = **Hobbies Test build 178** (https://github.com/enmaar/Hobby-Tracker/releases/tag/hobbies-test-178, SHA-256 `ed21ea16850bf858e2febe0746452be5a9c3fb76c06dd09f5d892ecf3f7c2eec`). App code is `36ec68c` (build 176); `38dfd62` and `9237b0f` change only `scripts/smoke.sh` and these docs (app, web and connector code identical to `36ec68c`). Reviewed baseline: `b0a7ed2` = build 175.
No Room, backup-format, ID, reward-formula, D60 or B17 change: Room stays **v5**, backups stay **format 8**, no new field, status or dependency. No live Supabase or connector deploy. `main` untouched.

## B18-F01 — moment changes keep Someday, Paused and Abandoned
- **Cause:** `Repository.changeMoment` turned every unfinished title into ACTIVE or UP_NEXT, outside the progress lock.
- **Fix:** a pure rule `PlaceRules.changeMoment(item, moment, targetTitles)` (`data/LibraryQuery.kt`). ON_HOLD titles keep status **and** shelf (Someday, Paused, Abandoned); a finished title stays finished; only a current pick or Up next title joins the new moment as before (its current pick when it has none, else the end of Up next, so never two picks). The type becomes one the new moment allows (as before). Progress, history, rating, favourite, quote and dates are untouched.
- `Repository.changeMoment` now reads the title and the target moment and writes the result inside `ops.exclusive` (the progress lock + one transaction).
- **Evidence:** `LibraryCloseoutTest.f01SetAsideAndPausedTitlesKeepTheirPlaceInTheNewMoment` (Someday, Abandoned, Paused with `""` and with no shelf, each into a moment **with** and **without** a current pick; every other field equal) and `f01ActionableTitlesStillJoinTheNewMomentAsBefore`. Emulator: "a Someday title moved to another moment stays Someday" (QUICK/SOMEDAY), "an Abandoned title ... stays Abandoned, progress kept" (DECK/ABANDONED/7.5), "a Paused title ... stays Paused" (DECK/PAUSED).
- The web edit dialog already kept status and shelf on a moment change; the connector keeps the status it is given (unchanged).

## B18-F02 — atomic favourite updates
- **Cause:** `toggleFavorite` read the whole title and wrote it back without the progress lock, so a +1, finish or move landing in between could be overwritten by the older copy.
- **Fix:** the read and the write run inside `ops.exclusive { }`, the same lock and transaction as +1 (`ops.plus`), finish (`ops.finish`), progress corrections (`ops.set`) and moves (`moveTo`, `reorderQueue`). The title is re-read inside the lock; only `favorite` changes.
- **Evidence:** `LibraryCloseoutTest.f02FavouriteTogglesNeverOverwriteProgressStatusOrHistory`: a store that suspends inside every read (so unlocked read-then-write would interleave), 200 concurrent coroutines: 40 +1s and 40 toggles on one current pick, 40 toggles + 40 Someday ↔ Up next moves on a second title, 40 toggles + a finish on a third. Result: all 40 +1s and 40 PLUS logs kept, favourite back to `false`, status ACTIVE; the moved title ends in Up next with `false`; the finished title stays FINISHED with exactly one FINISH log. Emulator: favourite on/off/on still `true/false/true`, and it survives backup/restore.

## B18-F03 — cross-client shelf normalisation
Rule on every client: **the shelf counts only while a title is ON_HOLD**. Leaving ON_HOLD clears a set shelf to `""` (so the change syncs); coming into ON_HOLD without asking for a shelf is **Paused** (`""`), so an old Someday or Abandoned never comes back by itself.
- **Web:** the place rules moved to `web/places.js` (`placeOf`, `withPlace`, `setAside`, imported by `app.js`). `makeActive` (the ▶ "Play this now" button) now goes through `withPlace(..., "ACTIVE")` and clears the shelf. The edit dialog already used `withPlace` (Paused clears, Up next goes to the end of the queue).
- **Connector** (`supabase/functions/hobbies-mcp/index.ts`, **not deployed**): new `withShelf(item, before, changes)`:
  - `update_item` with a status other than ON_HOLD clears a stale shelf; `status: ON_HOLD` alone gives Paused; giving only `shelf: SOMEDAY|ABANDONED` moves the title there. The caller never has to send `shelf: ""`.
  - `update_item` to UP_NEXT from another status or moment puts the title at the **end** of that queue (unless the caller sets `queueOrder` itself), as on the phone.
  - `set_current_pick` clears the new pick's shelf; an old pick put `previous: ON_HOLD` is Paused.
  - Tool description updated so Claude knows the rule.
- **Evidence:** connector-db (throwaway Postgres, CI): 6 new checks, all PASS (Someday → Up next via Claude clears and goes last; plain On hold = Paused; shelf-only moves; set_current_pick from Abandoned clears; old pick on hold = Paused even with a stale shelf; current pick → Up next goes last). sync-db: 2 new web checks for `places.js`, **55 passed, 0 failed**.
- **Older-client limitations (documented, no new statuses):** apps from before B18 (build ≤ 169) and the currently deployed connector don't know `shelf`. Plain edits merge field by field, so they keep a shelf they don't know. To them a Someday or Abandoned title is plain "On hold": not in Up next, never promoted (D60) and never a second pick, but (a) they may show +1 on it, and (b) if one of them moves such a title out of On hold and later back into it, the old shelf reappears. Remedy: update all clients (the phone app and the web deploy with the next release; the connector with the owner's OK). Added to RELEASE_GATE.

## B18-F04 — Someday and Abandoned are not actionable
- `Item.setAside` (= place SOMEDAY or ABANDONED). A stale shelf on a non-ON_HOLD title does not count.
- **Data guard (every phone +1):** `ProgressOps.plus` refuses a set-aside title with the new reason `SET_ASIDE`, checked on the title read **inside** the lock, so a +1 racing a move can't slip through. This covers the app, Continue bar, Home cards, widgets, notifications, the Quick Settings tile and app shortcuts (they all go through `Repository.addProgress` → `ops.plus`), and the "+N" amount sheet. Nothing is logged, no reward. Web/connector ops replayed by sync are not refused (they use `ProgressRules.plus` directly), so phone and online data can't disagree.
- **New timers:** `Timer.start` refuses a set-aside title (returns false). **Stopping** an already running timer is unchanged (`ops.timer` is not guarded), so a session never gets lost.
- **External launch:** Detail hides "Open in <app>" and `AppState.openExternal` / `AppState.start` ignore a set-aside title.
- **Detail screen:** no +1 and no Start timer for Someday / Abandoned; a timer already running for it still shows **Stop timer**. Kept: metadata editing, progress corrections (`ProgressEditor` → `ops.set`), favourite, the shelf actions (→ Up next, Play now, Give it another go, Pause...), and "Mark as finished" (deliberate historical completion).
- **Web:** `plusOne` ignores a set-aside title (it only shows +1 on current picks anyway); full web parity stays with B45.
- **Suggestions and promotion:** unchanged and verified: `nextAfterFinish`, `promoteAfterRecap`, `suggestNext` and What now? only use ACTIVE / UP_NEXT titles.
- **Evidence:** `LibraryCloseoutTest.f04NoPlusOnSomedayOrAbandonedButPausedStillCounts` (+1 and +N refused with SET_ASIDE, nothing logged; Paused and a current pick with a stale shelf still count), `f04CorrectionsRunningTimersAndADeliberateFinishStillWork` (correction saved, a running timer's 30 minutes saved, finish works and promotes nothing), `f04SomedayAndAbandonedStayOutOfSuggestionsAndPromotion` (no promotion from Someday/Abandoned at finish or at the Bedtime recap, even with a lower queue number; an Up next title still is). Emulator: no +1 / no timer on Someday, no +1 on Abandoned, Paused still takes a +1.

## Files
`data/LibraryQuery.kt` (`PlaceRules.changeMoment`), `data/Repository.kt` (`changeMoment`, `toggleFavorite`), `data/Model.kt` (`setAside`), `data/ProgressOps.kt` + `data/ProgressRules.kt` (`SET_ASIDE`), `system/Services.kt` (`Timer.start`), `ui/AppState.kt`, `ui/screens/Detail.kt`; `web/places.js` (new), `web/app.js`; `supabase/functions/hobbies-mcp/index.ts`; tests `library/LibraryCloseoutTest.kt` (new, 6 tests), `supabase/tests/connector-db.test.mjs` (+6), `supabase/tests/sync-db.test.mjs` (+2); `debug/.../TestHooks.kt` + `scripts/smoke.sh` (+7 B18 closeout checks).

## D32 gate (RISKY) on the closeout code
- **Unit tests:** CI Build APK run 47062107614 on `36ec68c`: `testDebugUnitTest` **BUILD SUCCESSFUL, 427 tests, all PASS** (421 + 6 new). Web/connector shared rule suites and the connector on an isolated database PASS; sync-db 55/55.
- **Unit tests on the final commit:** Build APK run 47071198091 (`9237b0f`, build 178): BUILD SUCCESSFUL, the same 427 tests PASS; connector-db and sync-db PASS (all 8 B18 F03/F04 database checks).
- **Targeted emulator run on the final code:** smoke run **47071197838** (`9237b0f`, build 178): **PASS, 0 failed checks in every section** (B02b, B03a, B03b, B04a, B04b, B05a, B12–B14, B15–B16, B17, B18). Core set: install, **update from the reviewed build 175** to this build, startup, +1, backup/restore round trips (B04a, B17, B18, B04b). All 7 new closeout checks pass: no +1 and no new timer on a Someday title, no +1 on an Abandoned title, Paused still takes a +1, Someday / Abandoned (progress 7.5 h kept) / Paused keep their place after a moment change.

### Earlier emulator runs in this closeout (kept for the record)
- Run 47062107689 (`36ec68c`, build 176): all 7 new closeout checks and all B18 checks except the Library screen dump passed; 4 failures in older or timing-sensitive checks, none in the changed code:
  1. **B03a "D29: the 2 freezes spent on old days are given back once"** got 3. The fixed B03a save's last log is 2026-11-30, and the old engine counts one more missed day from the 2026-12-03 game day (the migration record said `freezesSpentOnPastDays: 3`; the 3 freezes were each given back once). Same calendar ageing as the XP check hardened in B12–B14. The check now compares with the migration record's own count (at least 2); the exact count on a pinned date stays in `StableRewardsTest`.
  2. **B04a "core: restore brings back exactly the same save"**: the extra diagnostics (run 47066720646) showed the only difference is the hero's `pending` list: a "Boss defeated" moment of the B04a finish, kept for its recap, dropped quietly after the restore. That is the accepted B17 closeout F03 rule (a recap replaced by a restore never shows a second, separate Boss defeated moment; its gold, gear and stickers stay paid) and `pending` is a display queue, which `RpgStore.fingerprintSource` already leaves out. Whether it is still queued at backup time depends on whether the open app already showed it. The check now compares titles, history and settings exactly, and the hero exactly apart from that queue; it prints the differing fields if it ever fails. The B04b and B18 restore checks stay exact and pass.
  3–4. **B18 "the Library shows global search / the Someday list"**: the screen dump showed a B17 "Boss defeated" recap on top of the Library. The script now closes such a recap (Back) and looks again (it did so in run 47071197838 and both checks passed).
- Run 47066720646 (`38dfd62`, build 177): 1 and 3–4 fixed; 2 still failing, with the diagnostics above.
- No application code changed after `36ec68c`, so these were script fixes, not reruns of a flaky app (D32).
- Rollback: the closeout is one commit on top of `caa8eb4`; no data format changed, so build 175 data stays readable both ways.

## Unchanged / preserved
Room v5, backup format 8 (seals unchanged), D60 promotion, reward formulas and claimed IDs, accepted B17 behaviour, the B18 Library design. No redesign, no new feature.

## Carry-forwards
- **B22:** mood filter (no mood data yet).
- **B20:** real game lengths (games are "unknown" until then).
- **B45:** web parity (web Library view, +1 / timer rules on the web, recap screen).
- **Owner OK needed:** deploy the connector (shelf / favourite / normalisation).
- **Release gate:** older-client limitation above; all clients updated together.

## Older checks hardened (no app change; please confirm)
See "Earlier emulator runs" above: B03a D29 count (calendar ageing), B04a round-trip comparison (the hero's not-yet-shown moments queue), and the B18 Library dump (close a recap first).

## Owner phone retest
Visible behaviour changed only on the title screen of Someday / Abandoned titles (no +1, timer or "Open in"). Optional 2-minute check on build 178 (https://github.com/enmaar/Hobby-Tracker/releases/tag/hobbies-test-178): open a Someday title (no +1 / timer / Open in), change its moment in Edit (still Someday), and a Paused title still has +1.
