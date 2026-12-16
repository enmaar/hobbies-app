# Season-0 fix (D520–D522), 2026-12-16

**Risk:** LOW-RISK (reward code, rule 5 applies; no save-format, sync or ID change; no migration). **Branch:** `claude/project-thread-7fxrbt`.
**Origin:** leftovers pass 3 finding (DEFERRED, P7-05a2 section, [Medium]).

## Problem
A series or anime whose `season` is 0 or less can be stored by the web edit box (a typed 0) or the Claude connector
(`{"season": 0}`). The phone computes progress with `seasonCounts.take(season - 1)`, and `take(-1)` throws. One such
**active** title made every reward round throw (`RpgStore.process` → `Rpg.hero` → `Rpg.parts`): no XP, loot, quests or
next reward for any title until the season was fixed. Home's progress bar (`Progress.fraction`), What now
(`WhatNow.almostDone`), the next reward bar (`NextReward`) and the Detail editor's "Episodes this season" box
(`counts[season - 1]`) crashed the same way.

## Fix
- `Item.seasonsBefore` (Model.kt): seasons before the current one, 0 for any season <= 1 (no overflow at `Int.MIN_VALUE`).
  Every `take(season - 1)` uses it: `Rpg.parts`, `Rpg.progressIn`, `Rpg.legacyMinutes`, `NextReward.limitOf`/`advance`,
  `Runs.unitsDone`, `Progress.fraction`, `WhatNow.almostDone`. Code that already clamped (Length, ProgressView, CaughtUp,
  Releases, Cards, StoryRules) is unchanged.
- Detail editor: `withEpisodesThisSeason(i, n)` writes the count into season 1's slot and saves the title as season 1.
- Web (`web/edit.js planEdit`): a season below 1 (or not a number) is refused with "Season must be 1 or more."; the box
  has `min="1"`. An emptied box still saves season 1; an untouched season is never checked or written.
- Connector (D522): refuses a season below 1 in its own small owner-merged PR (supabase/ is owner-merged; deploying it
  is an owner step).

## Rule 5 (rewards)
Before the fix such a title made every round throw, so nothing was ever paid on its progress and no claimed ID refers to
it. It now counts exactly like season 1 (`parts` and `progressIn` are equal for season 0 and season 1, unit-tested), so a
later fix of the season to 1 moves no progress and pays nothing twice. Claimed IDs, the ledger and the save format are
untouched.

## Evidence
- `app/src/test/.../rpg/SeasonZeroTest.kt`: engine/next reward/progress/What now/runs equal to season 1 for seasons
  0, -1, -7, `Int.MIN_VALUE`; the Detail editor writes season 1; a full reward round with an active season-0 (and -2)
  title still pays XP and builds the next reward list. On the old code 2 of its 3 tests fail with
  `IllegalArgumentException: Requested element count -1 is less than zero.`
- Full `./gradlew testDebugUnitTest`: green locally (CI is the record).
- `node scripts/web-parity-check.mjs`: season 0, -1, 0.4, -0.6 and text refused; 3 saved; 0.6 → 1; emptied → 1; an
  untouched season 0 not rewritten.
- Emulator section `SEASON0` (hook `test_season0`, solo list): made-up series stored with season 0 through the real
  repository; reward round, hero, next reward list, progress (0.125 = 3 of 24), a +1, Home open, Detail editor → season 1.
  Targeted run: `[smoke][smoke-only:SEASON0]` (results in the PR).

## Not changed
`Item.episodesThisSeason` (still null for season <= 0: the +1 rule then just adds an episode, as before); old rows with
season 0 are not rewritten in the save.
