# P6-11b report: ascension marks (opt-in prestige, backup format 32)

**Batch:** P6-11b, the save part of P6-11 (design `reports/P6-10-11_design.md` §4, D269 A, split D450). **Risk:** RISKY
(new backup format 32, HERO_FORMAT 5; save chain after media cards C2). **Decisions:** D685 scope, D686 rules, D687 format.

## What changed
- `rpg/Ascension.kt` (new): `AscMark(at, rank, def, cancel)` in `stable.ascend`, append-only, never trimmed, max 60.
  `available` (next rank, reached by `max(lastLevel, peakLevel)`, set-up hero), `ascend`, `cancel` (highest held rank,
  its opt-in the newest mark, inside the 10-minute Undo window on the mark clock), `held`, `titles` (`asc:<n>`), `problem`
  (times, order, top-only cancels, bound, ranks not above the saved level), `forReplace` (online: valid marks taken,
  damaged dropped). Looks only: no claim, gold, XP or ledger line.
- `RpgStore.ascend / cancelAscend`: bound to a token (a restore or online replacement voids a tap), one checked safety
  copy before the first mark ever (tag `p611`, fail closed), only `stable.ascend` may change (checked under the lock).
- `BackupFormat` 32 + `BackupCheck`: damaged marks refuse the file; an `ascend` key in a file older than 32 is refused.
  `HeroSections`: field `ascend` (CUSTOM `Ascension.forReplace`, sent online), HERO_FORMAT 5 + snapshot line.
- `Ids.KINDS` + `asc` (title ids, Kotlin only). `RpgEngine`: held ranks add titles.
- `RanksUi`: badge and aura follow ranks TAKEN; "Ascension available" quiet line under the badge (never a pop-up);
  Overview card: reached/taken rows, "Ascend to …" button, "Undo ascension" inside the window, code-drawn monuments.
- Hook `test_p611` (lift/unlift TEST ONLY, ascend, cancel, stale, failcopy, age, backup, touch, restore) and smoke
  section `P6-11` extended (fail-closed copy, order, reach, nothing else changes, Undo in/after window, backup 32 round
  trip, older app refuses, stale tap blocked, Hero badge shows rank taken, hero written back exactly).

## Acceptance (design §6, P6-11 rows)
| # | Criterion | Evidence |
|---|---|---|
| 6 | High levels, opt-in, cancel, repeat; no level/XP/gold/gear/card change | `AscensionTest` (in order, other-fields equality, undo + re-take); smoke `OTHER_BEFORE = OTHER_HASH` |
| 7 | No bonus (D269 A); backup/restore and cloud row keep ranks; older app refuses | `AscensionTest.format32_…`, `onlineReplacement_…`; `BackupSectionMatrixTest` row 32; smoke backup/restore |
| 8 | Thresholds approved (D269) | unchanged set R from P6-11a |
| 9 | Undo/restore never duplicates; cancel after the window refused; append-only | `undoOnlyTheTopRank_…`, `afterTheWindow_…`, `problemRefusesHandMadeMarks`; smoke `age,cancel` |
| 10 | Unit tests green; smoke section | local `testDebugUnitTest` 2 725 tests, 0 failures; CI + `[smoke-only:P6-11]` on the PR |

## R1–R7 (D319)
R1 older data wins: online/backup marks checked whole; damaged online marks dropped (cosmetic, ranks stay reached).
R2 crash mid-save: one atomic hero write; the safety copy is made before. R3 paid twice: nothing is paid. R4 loose
import: `problem` on every restore and replacement; older files with the key refused. R5 ID stability: `asc:<n>` derived
from the rank number, no new stored ids. R6 privacy: no private data. R7 stale action: every hero writer (the reward round
included) rebuilds inside `HeroBook.update` from the current hero, so no writer drops `stable.ascend`; an ascension tap
is bound to the token of the hero the card was drawn from and re-checked by rank under the lock.

## Reviews (D110, RISKY: 2 internal + ChatGPT)
Round 1 on `7efb2dc0`: A 8.5, B 8.4 (both BLOCK on the device step). Fixed in the follow-up commit:
- Smoke `age` moved only the newest mark (broke the order) and the window step tested the wrong rule: `age` now moves
  every mark; the window is tested on a re-taken newest opt-in; lift 66 so "taken 3 / reached 4" is visible; the badge
  check also requires no `rank 4 of 5` (A-F1/F3, B-F1).
- Undo reopened when the clock moved back: now measured by the real clock, a clock earlier than the mark refuses (B-F2).
- Level 50/100/200 fixtures with all five ranks (A-F4, B-F3).
- Tap token taken when the card is drawn (A-F2, B-F4); "Ascension available" hidden on a read-only hero, TalkBack says a
  reached rank can be taken (B-F5).
- Docs: R7 answer, wardrobe look variant deferred (A-F4).

## ChatGPT review (8.3, BLOCK) closeout
- F01 (HIGH): `Ascension.replay` now refuses unknown rules versions (`def` only 1..DEF), a cancel that does not directly
  follow its own opt-in, and a cancel stamped 10 minutes or more after it on the mark clock; `cancel` never writes one
  (refused when the mark clock is already past the window). Backup refuses, online drops (tests `f01_…`).
- F02 (MEDIUM): one online decoder `HeroSections.decodeOnline` for `canRead` and `replaceFromCloud`: a malformed
  `stable.ascend` (wrong type, missing fields) is read as no marks; any other damage still refuses; backups stay strict
  (test `f02_…`).
- F03 (MEDIUM): taps carry what the card saw (`Ascension.Seen`: mark count + newest mark), re-checked under the lock with
  the MarkGuard token; a delayed Undo after Undo + take again is refused (test `f03_…`, smoke `delayed:3`).
- F04, F05 (LOW): DEFERRED P6-11b-7/8. No format change.

## Owner phone test
RISKY batch: one short look in the next relaxed phone session (DEFERRED P6-11b-3); not a merge condition (D310).

## Deferred
`DEFERRED.md` "P6-11b": village monument places, web display, owner phone look.
