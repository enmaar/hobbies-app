# P7-05d report: achievements, Hall of fame, What now and stats on the web and in Claude

**Status:** READY (web part: auto-merge; Claude connector part: its own owner-merged PR, `supabase/`). LOW-RISK by D144
(no backup format, migration, signing or release). Read only: no save format, ID, sync or server change, so no ChatGPT
review (rule 19). D730 (web), D731 (connector). Source: parity audit rows T27, F14, T8 (Claude), T16 (Claude).
**Nothing is deployed:** the live web page and connector change only with the P7-13 deploy (D85/D281).

## What changed (plain words)
- **Web Stats tab, Achievements (T27):** the phone's 22 achievements with a progress bar each, in the phone's order and
  wording. Everything is counted from your titles and sessions like the phone does, except two numbers that stay on the
  phone: the best streak (it counts the hero's streak freezes) and "picked a hobby over scrolling". For those the page
  uses what the phone itself reports (`status/phone`: `streak.best`, `scrollCatcher.choseHobby`), or says "Counted on
  your phone". An achievement the phone already unlocked stays unlocked here.
- **Web Stats tab, Hall of fame (F14):** every finished title as a cover tile with your stars, newest finish first, a
  moment filter (tap again to clear) and "N finished · average X.X★". Tapping a tile opens the title.
- **Claude (connector PR):** two new read-only tools. `what_now` = the phone's What now (optional time and mood);
  `get_stats` = hobby time per week/month/year/all, time per moment, top titles, highlights, every achievement with its
  progress, and the Hall of fame. They use exact copies of the web's modules (CI checks the copies), write nothing and
  read no hero data. Scrolling time stays on the phone. Long histories are read page by page (more than 1000 sessions).
- Phone: `Fame.kt` only moved its list rule into two small functions (`hallOfFame`, `hallOfFameAverage`) so the shared
  cases can call it; the screen behaves the same.

## Evidence
- Shared cases `test-fixtures/p7-05d/web-cases-4.json` (generator `generate-4.mjs`, made-up titles): the phone's
  `P705dFixtureTest` (3 tests: the list incl. which ids come from the phone's status, >60 values recomputed with the real
  `Snapshot`, Hall of fame order and average in the phone's database order) and `scripts/web-parity-check.mjs`
  (1,661 checks PASS on the web branch).
- `./gradlew testDebugUnitTest`: 2,772 tests, 0 failures (before the review fixes); P705dFixtureTest 3/3 after them.
- Browser render of the Stats tab with the fixture data (Playwright, stubbed backend, no network): no page errors.
- Connector PR: `scripts/connector-check.mjs` runs the real `index.ts` against a fake database that pages like the server: 36 checks PASS (What now smart/simple/empty, refusals, stats allow-list, Hall of fame, achievements from the phone status, 2,345 extra sessions counted whole, nothing written); the six `.ts` copies equal the web modules (web-parity-check 1,667 PASS); `supabase/tests/connector-db.test.mjs` on a throwaway PostgreSQL 16: 110 PASS, 0 FAIL (paged reads unchanged for the existing tools).

## Review (rule 19, LOW-RISK: one round, fixes applied)
Two fresh-context reviewers: web **9.2 / 9.3**; connector **8.6 / 9.2** (the 8.6 = more than 1000 sessions read in
one request; fixed by paging). Fixes applied: cached day lookups (speed with long histories), ties in the Hall of fame in
the phone's database order (+ a fixture world given in another order), moment chip toggles off, whole tile opens the
title, an unknown reported time zone falls back to the browser's, the phone test pins which achievements come from the
status row; connector: paged reads, a bad finish date can't break `get_stats`, comment placement, simple pick by queue.
R1 older data wins: n/a (read only) / R2 crash mid-save: n/a / R3 paid twice: no reward path touched / R4 loose import:
status numbers only as safe whole numbers, lists of strings only, zone/period/mood checked / R5 IDs: none made or changed
/ R6 privacy: made-up fixtures; Claude gets no hero, scrolling or private data / R7: n/a (nothing saved from a result).
Deferred: the phone formats the average with the phone's language ("4,0★" in Dutch), the web always "4.0★" (DEFERRED).

## Owner steps
None for the web part (auto-merge). Connector PR: owner merge (`supabase/`); deploying stays a P7-13 step.
