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
- Card milestones (review F1): the season baseline (`Cards.seasonBase`) is stored as `season.coerceIn(1, 100 000)`, so a
  negative season, which now reaches the milestone code instead of crashing before it, never writes a baseline the
  backup check (`Cards.problem`) refuses. `due()` already starts at 1, so nothing pays differently.
- Detail editor: `withEpisodesThisSeason(i, n)` writes the count into season 1's slot and saves the title as season 1.
- Detail editor (review L3): a season above 1000 is left untouched (no list of a billion zeros).
- Web (`web/edit.js planEdit`): a season below 1 or above 1000 (the phone's season bound), or not a number, is refused
  with "Season must be between 1 and 1000."; the box has `min="1" max="1000"`. The web title card and bar
  (`web/app.js`) clamp an old season-0 row like the phone (review L1). An emptied box still saves season 1; an untouched season is never checked or written.
- Connector (D522): `add_item`/`update_item` refuse a season below 1 or above 1000 ("\"season\" must be between 1 and
  1000."; nothing written), in its own small owner-merged PR (supabase/ is owner-merged; deploying the function is an
  owner step, rule 8). Checked by `scripts/connector-check.mjs` (0, -2, 0.4, 1001 refused; 2 saved).

## Rule 5 (rewards)
Before the fix such a title made every round throw, so nothing was ever paid on its progress and no claimed ID refers to
it. It now counts exactly like season 1 (`parts` and `progressIn` are equal for season 0 and season 1, unit-tested), so a
later fix of the season to 1 moves no progress and pays nothing twice. Claimed IDs, the ledger and the save format are
untouched.

## Evidence
- `app/src/test/.../rpg/SeasonZeroTest.kt`: engine/next reward/progress/What now/runs equal to season 1 for seasons
  0, -1, -7, `Int.MIN_VALUE`; the Detail editor writes season 1; a full reward round with an active season-0 (and -2)
  title still pays XP and builds the next reward list. Run against the old engine/Progress/WhatNow code (helper kept),
  2 of its 3 tests fail with `IllegalArgumentException: Requested element count -1 is less than zero.`
- `P511Test.milestones_seasonBaseAlwaysValid_d520`: seasons 0, -1, -7, `Int.MIN_VALUE`, 200 000 and `Int.MAX_VALUE` keep
  `Cards.problem` null at activation, in a later round and after the season is fixed (only seasons that really ended
  pay). Fails with the unclamped baseline.
- Full `./gradlew testDebugUnitTest`: green locally (CI is the record).
- `node scripts/web-parity-check.mjs`: season 0, -1, 0.4, -0.6 and text refused; 3 saved; 0.6 → 1; emptied → 1; an
  untouched season 0 not rewritten.
- Emulator section `SEASON0` (hook `test_season0`, solo list): made-up series stored with season 0 through the real
  repository; reward round, hero, next reward list, progress (0.125 = 3 of 24), card book check, a +1, Home open,
  season -1 round + card book check, Detail editor → season 1.
  Targeted run: `[smoke][smoke-only:SEASON0]` (results in the PR).

## Reviews
Internal round 1: 9.4 (ACCEPT WITH MINOR FOLLOW-UP) and 7.5 (BLOCK on F1: negative season → invalid card baseline →
backups and restore refused). Fixes: F1/F2 (clamp + tests + device check), L1 (web display), L3 (upper bound). L2/F3
(`episodesThisSeason` for season <= 0) deferred on purpose: making it read season 1 would let a +1 "roll over" from
season 0 to season 1 at episode 1, moving progress backwards. N2 wording fixed.

## Not changed
`Item.episodesThisSeason` (still null for season <= 0: the +1 rule then just adds an episode, as before); old rows with
season 0 are not rewritten in the save.
