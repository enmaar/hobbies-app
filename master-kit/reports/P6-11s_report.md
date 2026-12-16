# P6-11s report: prestige and endgame simulation (numbers for owner card D269)

**Batch:** P6-11s (design `reports/P6-10-11_design.md` §5, D266). **Risk:** LOW-RISK (test code only, no app code,
no save/sync/IDs change). **Status:** READY, internal review done (one round, D199).
**Code:** `app/src/test/java/com/hobbies/tracker/rpg/sim/P611PrestigeSimTest.kt` (new) and one test-only field
`refundsAt` in `EconomySim.kt` (written at checkpoints, not part of any existing output or fingerprint).
**Run:** `HOBBIES_SIM_611=1 HOBBIES_SIM_RUNS=3 HOBBIES_SIM_YEARS=5 ./gradlew testDebugUnitTest --tests '*P611PrestigeSimTest' --rerun`
on commit `9f5dcf9`, local cloud session, 3 threads, 5210 s, exit 0. Output: [`P6-11_simulation.md`](P6-11_simulation.md)
(full tables) and [`P6-11_xp_weekly.csv`](P6-11_xp_weekly.csv) (weekly XP and reward gold of all 21 runs, so other
threshold sets can be checked later without an 87-minute rerun). Normal CI is unchanged: without `HOBBIES_SIM_611=1`
only four fast checks run (about 0.5 s; the `[sim]` CI step sets `HOBBIES_SIM` only).

## What the numbers say
1. **Integrity:** 27 035 ledger checks, 0 problems, 0 rewards paid twice, 0 earned items lost.
2. **XP per year is steady:** an ordinary player earns about 42 000 XP a year in every year 1–5 (owner-like
   "five-moments" about 71 000). So straight-line extrapolation past year 5 is reasonable, but 10+ years out is a guess.
3. **Levels slow down a lot:** ordinary is level 30 after year 1 but only 66 after year 5 (7 levels in year 5,
   about 57 days per level). There is no maximum level.
4. **The shop runs out early:** homes, weapon, armor and all perks are done after about 1 year (busy player 4 years).
   After that an ordinary player still earns about 100 000 reward gold a year with only sticker packs left
   (161 of 164 stickers owned by year 5). A gold sink (village buildings, P6-05/P6-09) is worth planning.
5. **Hero XP can go down** after missed days (busy player: about 25 weekly dips in 5 years), but never below the start
   of the highest level reached. Thresholds on level starts never flicker; mid-level thresholds could make
   "Ascension available" appear and disappear.
6. **Option C bonus is small in levels:** +5 % from ★1 gives +1 level after 5 years, +10 % gives +2 (plus earlier
   level-up gold and skill points; lower bound).
7. **Option B projection** drops to "level 13" at every rank next to a real level 50–66: likely to feel like a demotion.

## Recommendation for card D269
**A: cosmetic ranks only, no bonus, no display projection**, with **set R thresholds = level 30 / 40 / 50 / 65 / 80**
(lifetime XP 43 500 / 78 000 / 122 500 / 208 000 / 316 000). For an ordinary player that is a rank at about years
1, 2, 3, 5 and 7.5; for the owner-like mix about every 6–8 months up to ★4 (year 3) and ★5 at about 4.4 years;
a very busy player gets ★1 only after about 4.6 years. Level starts never flicker. More ranks can be added later
above ★5 without changing earlier ones. Alternatives on the card: set L (slower: ★1 at level 40), set X (round XP,
flickers), B or C (see §6, §7).

## Limits
- Synthetic players, Adventure difficulty, "homes first" spending; 3 seeds (spread is small: at most ±1 level,
  long-games ±3). Busiest profiles simulated fewer years (five-moments 3, high 2) because the engine's cost grows with
  history; their later ranks are extrapolated (marked "≈").
- Lifetime XP = the saved, synced hero (hobby XP only). The Hero screen bar also shows private prayer/gym XP
  (D161/D162), so the level the owner sees runs a few levels ahead of rank progress. D269 should say which one ranks
  follow (recommended: the saved hero, so the online copy and web agree).
- The "never below the peak level" floor applies on the stable reward path (`RpgEngine.kt` ~470), which every current
  hero uses; a build should still test `xpFor(peakLevel) ≥ threshold`.

## Review (D110/D199, one round)
Two fresh-context reviewers: **9.0** and **8.6**. Findings (all fixed in `9f5dcf9`): XP can dip, so define lifetime XP
and prefer level starts (added set R, dip counts); §6 wording (bonus also moves gold and skill points); XP definition vs
D161 option R; §4 gold inflated by pack refunds (now reward gold, per year, unspent); n=2 median (rerun with n=3);
extrapolation and calibration caveats; time zone set once around the parallel runs; §2 rate scaled to 365 days;
near-constant test replaced. Fix verification on the final code: **9.3**, all 8 verified; its minor notes (fixed
"flat XP" wording is now backed by §2 with 5 years; set R vs T ★5 316 000 vs 335 000 stated above) need no change.
R1–R6: not applicable or safe (test code only; no restore, IDs, imports or private data).

## Owner stop
Card **D269** (numbers and taste) before the P6-11 build. Nothing else from the owner is needed for this batch.
