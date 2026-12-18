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
from the rank number, no new stored ids. R6 privacy: no private data. R7: see INDEPENDENT_REVIEW.md checklist.

## Deferred
`DEFERRED.md` "P6-11b": village monument places, web display, owner phone look.
