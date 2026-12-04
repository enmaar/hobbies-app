# B20 closeout report: F01–F04 (review 8.5/10)

## 1. Batch, commit, build
- **B20 closeout** (Phase 3, **RISKY**: hero state, saved lengths). Fixes only the four review findings B20-F01 to F04, plus the requested RELEASE_GATE note. No new provider, no economy change, no new decision. Room v6, backup format 9, D57, D60, D62, D63–D65 and every reward id are unchanged.
- Branch `claude/project-thread-rto7xi`, from the reviewed B20 build 192 (`1863ed2`; docs `3d7b25c`). Code `9150c08`; `20cf230` changes one test expectation only.
- **Build to install: Hobbies Test build 194** (`20cf230`): https://github.com/enmaar/Hobby-Tracker/releases/tag/hobbies-test-194 · `Hobbies-Test.apk` · SHA-256 `3818a46f85244029ee5060e2324b4428d4f93d756f39ff09512c7fb148503930` · package `com.hobbies.tracker.test` · test key, never the production key. (Build 193 = `9150c08`, same app code.)

## 2. Findings and fixes

### B20-F01 XP and reward isolation
- **Cause:** `LengthFound.applyTo` filled empty `episodeMinutes`, `seasonEpisodes` and `totalChapters`. XP (`Rpg.legacyMinutes` → `Stable.credited`) and boss tiers read those fields, so confirming a look-up could change earned XP of titles with old progress; and `Rpg.tier` used the new length, so an estimate could change a boss tier (and the gold of its future drops).
- **Fix:** a look-up now changes **only** `Item.length`. The counts the source knows live inside the length (`LengthEstimate.episodes` = aired per season, `planned`, `episodeMinutes`, `chapters`) and are used only by lengths, time left, pace and the Library (`Durations.seasonCounts/episodeMinutes/chapters`: yours first). `Rpg.tier` is back to the accepted B03a rule (`totalMinutes`, your own fields only). XP never reads a length.
- Tests: `f01_aLookUpNeverMovesEarnedXpTiersOrLoot` (show with history from before the app, manga, game; three look-ups confirmed: own fields, XP, tiers, claimed ids, payouts and boss HP unchanged; later progress earns exactly what a control hero without look-ups earns); `f01_aLookUpChangesOnlyTheLengthNeverYourCounts`; `applyingAMatchChangesOnlyTheLength`.

### B20-F02 Boss anchor integrity
- **Cause:** `advanceRuns` compared only total minutes; when progress and a new length arrived in one update, the new progress was folded into the anchor (never counted); a changed denominator with equal minutes (seasons 10+10 → 12+8) looked like progress; an estimate below the playtime pinned the bar at 99 % so later progress did nothing.
- **Fix (`RpgEngine.parts/progressIn/advanceRuns`, `BossRun`):** a run now records the unit progress is measured in (%, chapters, audiobook minutes, episodes with their season counts, minutes of work), the denominator and the progress last seen. When the denominator changes, progress made at the same time is **first counted under the old denominator**, and that damage becomes the anchor; the rest of the HP is spread over the work still to do. If the new estimate is already below what was done, the boss keeps the work it still had (same unit), else 15 % of what was done (the headroom the old game guess always used, `totalMinutes`). Max HP, loot ids (`drop:<id>:1…9`, `kill:<id>`) and claimed rewards unchanged; no new economy rule (no rate, gold or tier changes).
- A run saved by the first B20 test builds (190–192) has no unit yet: it starts again from the boss as it is, keeping its max HP.
- Tests: `f02_progressAndANewLengthArrivingTogetherBothCount` (together = one after the other = as if it was always so), `f02_aNewDenominatorWithTheSameTotalIsNotProgress`, `f02_anEstimateBelowThePlaytimeStillLetsProgressHit` (the original emulator scenario: 3 h played, length 2 h; HP kept, no loot burst, the next hour hits, undo/redo exact, finishing pays the rest once), `f02_runsFromTheFirstB20TestBuildStartAgainSafely`; the earlier B20 boss tests (longer/shorter estimates, undo/redo, corrections, backup/restore, sync merge) still pass unchanged.

### B20-F03 Consistent duration interpretation
- **Your own whole-series length** is spread over all episodes, so "This season", "Whole series" and catch-up all respect it (`Durations.episodesLeft`).
- **Planned vs aired:** AniList's `episodes` is kept as `planned`, the aired ones (next to air − 1) as `episodes`. The whole length uses planned episodes; **catch-up uses only what has aired**; for a show still airing without a known plan no whole-series time is invented. TVmaze stores aired episodes per season.
- **Your counts and progress are never replaced** (a look-up fills nothing, F01).
- **Detail and Library use one length** (`LibraryQuery.totalMinutes` = `Durations.whole`) for every type; audiobooks with only a chapter count now show the same rough "chapters × about 30 min" (LOW) on the title page that the Library already used.
- Tests: `f03_yourWholeSeriesLengthIsUsedForEveryTimeLeftLine`, `f03_anAiringAnimeKeepsPlannedAndAiredApart`, `f03_theLibraryUsesTheSameLengthAsTheTitlePage` (10 titles of all types), `anAiringAnimeWithPlannedEpisodesKeepsBothCounts`, updated `seasonSeriesAndCatchUpAreSeparate`.

### B20-F04 Honest pace calculations
- **Known length required** before any date (D65): `PaceRules.of` returns "Length unknown" when `Durations.whole` is unknown (e.g. an e-book without its reading time).
- **No invented manga speed:** the timer records time only for manga, shows and e-books (units 0), so the "personal minutes per chapter" path was removed, and a timer session adds no progress units (it still counts as a session and as time). Units come only from what was recorded: +1 units, game timer hours, audiobook timer minutes when time left is known.
- **Catch-up vs completion:** a show still airing gets "Caught up around …" / "Caught up in about N weeks" (to what has aired), never "Done"; without aired counts there is no date.
- Insufficient history, inactivity (14 days) and paused / Up next / finished behave as before (tested).
- Tests: `f04_noFinishDateWithoutAKnownLength`, `timerSessionsCountAsHistoryButNeverAsInventedChapters` (logs as the app writes them: timer units 0 + +1 chapters), `mangaNeverClaimsAPersonalReadingSpeed`, updated `ongoingSeriesCatchUpPace`.

### Release gate
- RELEASE_GATE "B20": older-phone compatibility of the boss-run map (an app before B20 ignores and drops it on its next save, shows bosses with the old formula; nothing earned is lost; release the phone app first; runs from builds 190–192 restart safely) and a check that look-ups leave counts, XP, tiers and claims unchanged on the isolated copy of the real save. The **B04b hero read-back blocker stays UNRESOLVED**.

## 3. Changes by file
- `data/Length.kt`: `LengthEstimate` count fields; `Durations` (counts helpers, whole/left without logs, manual-aware episodes, planned vs aired, `episodes()`), `PaceRules` (known length, recorded units only, catch-up), `Pace.catchUp`, `LengthText.home` wording.
- `net/Lengths.kt`: `LengthFound` without count fields; `applyTo` sets only the length; AniList planned/aired; TVmaze aired counts in the estimate.
- `data/LibraryQuery.kt`: one length for all types.
- `rpg/StableRewards.kt`: `BossRun` (unit, denominator, progress, anchor, rest). `rpg/RpgEngine.kt`: `tier` back to `totalMinutes`; `parts`, `progressIn`, `boss`, `advanceRuns`.
- `debug/.../TestHooks.kt`: the shorter length in `test_b20 run` is 2 h again (below the 3 h played), as in the review.
- Tests: `DurationsTest` (+6, 3 updated, 1 replaced), `LengthsLookupTest` (+1, 1 replaced, 3 updated), `StableRewardsTest` (+5).
- Docs: RELEASE_GATE, ROADMAP, DEVELOPMENT_LOG, handover; this report, phone retest, review prompt.

## 4. Tests
- **Unit tests:** **528, all PASS** (CI Build APK run 47217461515 on `20cf230`). The run on `9150c08` (47216555075) had 1 failure: a wording expectation in `ongoingSeriesCatchUpPace` (4 aired episodes at 4 a week is about one week, not "this week"); the app was right, the test expectation was corrected.
- **Targeted emulator check (D32 RISKY):** smoke run **47217461494** on build 194, update from the reviewed build **192** (its saved boss runs and format 9 backup): **PASS, 0 failures** (`Crashes: 0`; every section B02b–B20 reports 0 failed checks; 319 OK checks, including the core set: install, update over 192, startup, +1, backup/restore round trip with the same fingerprint).
- The B20 device checks now include the original two-hour scenario: length 2 h after 3 h played keeps the HP, and one more hour still hits.

## 5. Owner phone retest
`reports/B20-closeout_phone_steps.md` (short; visible behaviour changed for shows, pace and the Library).

## 6. Open points
- Carry-forwards unchanged: B21 replay resets a title's boss run; web/connector show no lengths (B45).
- **B04b hero read-back production release blocker: UNRESOLVED.**

## 7. Backup, migration, rollback
- No Room or backup-format change (still v6 / 9). New optional keys inside the `length` JSON and the hero's boss runs; older readers ignore unknown keys. Rollback = revert `9150c08`/`20cf230`; nothing merged or deployed; real app and live Supabase untouched.
