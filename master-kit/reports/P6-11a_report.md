# P6-11a report: endgame ranks display (save-free part of P6-11)

**Batch:** P6-11a, the save-free part of P6-11 (design `reports/P6-10-11_design.md` §4, owner card D269 = A, numbers
from `reports/P6-11s_report.md`). Split recorded as D450. **Risk:** LOW-RISK (display only, no save, sync, ID, backup
format or reward change). **Left for P6-11b (save chain, RISKY):** opt-in tap and its Undo, saved `stable.ascend` marks
and `asc:<rank>` ids, the village monument, the backup format bump, the online row and web display.

## What changed
- `rpg/AscensionRanks.kt` (new, pure): set R ranks at level 30 / 40 / 50 / 65 / 80 (lifetime XP 43 500 / 78 000 /
  122 500 / 208 000 / 316 000). Rank = number of thresholds reached by `max(hero level, stable.peakLevel)`: the saved
  hero's hobby level (never the private habit bar, D161), on level starts, so a missed-day XP dip never removes a rank.
  Names (D451): Awakened, Tempered, Ascendant, Exalted, Eternal. Calm words (no "almost", countdown or nag).
- `ui/screens/RanksUi.kt` (new): rank badge under the hero's level line, a code-drawn aura (glow, ground rings, motes,
  moving only with Motion Full outside quiet hours and while not driving), an Overview card listing every rank, and the
  Settings switch card (Settings › Home & moments). `RanksPreview` = Hobbies Test-only, memory-only preview level.
- `data/Prefs.kt`: `ranks` switch, **off by default**, own DataStore key `ascension_ranks`, on this phone only (not in
  backups, not synced, not in the hero file), like the game master switch.
- `Hero.kt`: three call sites only (aura overlay, badge, Overview item shown only when the switch is on).
- Test hook `test_p611` (`P611Hooks.kt`, own entry line), smoke section `P6-11`.

## Acceptance (this part)
| # | Criterion | Evidence |
|---|---|---|
| 1 | Ranks follow the saved hero's lifetime XP at D269 set R | `AscensionRanksTest` (thresholds, XP values, level starts via `Rpg.xpFor/levelFor`) |
| 2 | XP dip never removes a rank (peak level) | `peakLevelKeepsTheRankAfterAnXpDip`; smoke `calc:49/50` = 3 |
| 3 | High-level fixtures 50 / 100 / 200 (B44-T01 display part) | `highLevelFixtures` |
| 4 | No level/XP/gold/claims/save change | smoke: saved-hero hash, claims and gold equal before/after |
| 5 | Switch off by default; nothing shown when off | `switchIsOffByDefault`; smoke switch/badge checks, Hero dump without badge |
| 6 | Badge visible on the real Hero screen when on | smoke `rank 3 of 5` in the Hero dump (preview level 52) |
| 7 | Calm wording, TalkBack text | `badgeAndWordsAreCalm`; badge and rows carry spoken text |

Unit tests: `./gradlew testDebugUnitTest` local on `5ef943c`, 2 024 tests, 0 failures; `AscensionRanksTest` + compile again after the fixes. CI build and the targeted run
(`[smoke][smoke-only:P6-11]`) are the evidence of record (see PR).

## Reviews (D110/D199, LOW-RISK = one round)
Two fresh-context reviewers on `5ef943c`: **A 9.2**, **B 9.3** (both ACCEPT WITH MINOR FOLLOW-UP, no blocker). Fixes
applied in the follow-up commit (verified by the implementer, no second round per D199):
- Hero-position lookup (`heroFeet`) ran on every hero-card frame even with the switch off: now only when on, remembered
  per look/sky (A1, B nit).
- Aura glow drawn over the figure was too strong (up to 0.48 alpha): now 0.10–0.21, lower on the body; comment fixed (A2, B M3).
- Decorative aura had a TalkBack stop repeating the badge: removed (A3, B M2).
- Off-state smoke grep `of 5` too broad / could dump the wrong region: now requires the level line on screen and no
  `rank N of 5` or `Ascension` text (A4, B M4).
- Settings read by four extra collectors: the Hero screen passes its own settings down; components no longer collect (A5).
- Header may show the combined (habit) level while ranks follow the hobby level: wording now says "hobby level" (B M1, A6).
Info only: the switch, like every DataStore preference (e.g. the game master switch), is inside Android's own device
backup on release builds; it is not in the Hobbies backup (`PortableSettings` allowlist) or sync.

## R1–R6 (D319)
R1 older data wins: nothing saved. R2 crash mid-save: nothing saved (one DataStore boolean). R3 paid twice: no pay.
R4 loose import: no import. R5 ID stability: no ids. R6 privacy: no private data; habit XP not used.

## Owner
Nothing needed. Phone look (aura) can be part of a later relaxed phone session: Settings › Home & moments › Ascension
ranks › Show ascension ranks; the badge appears from level 30.

## Integration
2026-12-16: `integration` merged in (P7-01 proof landed; only DEVELOPMENT_LOG conflicted, both lines kept). Compile and
`AscensionRanksTest` green after the merge; the targeted run is repeated on the new head.
