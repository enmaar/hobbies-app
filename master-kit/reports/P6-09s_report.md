# P6-09s report: collection gold simulation (numbers for the D263 amount card)

**Batch:** P6-09s (design `reports/P6-08-09_design.md` §3.3; owner card D263 2026-12-16 09:11 UTC = "B: looks + small
gold", amount by simulation and a numbers card before the P6-09 build). **Risk:** LOW-RISK (test code only, no app
code, no save/sync/IDs change). **Status:** READY FOR REVIEW.
**Code:** `app/src/test/java/com/hobbies/tracker/rpg/sim/P609CollectionSimTest.kt` (new) and three test-only fields in
`EconomySim.kt` (`finishedWhat`, `killDays`, `setDoneDay`: written during a run, not part of any existing output or
fingerprint).
**Run:** `HOBBIES_SIM_609=1 HOBBIES_SIM_RUNS=3 HOBBIES_SIM_YEARS=3 HOBBIES_SIM_THREADS=4 ./gradlew testDebugUnitTest --tests '*P609CollectionSimTest' --rerun`,
local cloud session, 2 666 s, exit 0. Output: [`P6-09_simulation.md`](P6-09_simulation.md). Normal CI is unchanged:
without `HOBBIES_SIM_609=1` only three fast checks run (one 120-day run, a few seconds).

## Method
The real reward engine plays 8 made-up player types (the P4-14a matrix: ordinary, owner-like five-moments, busy,
high volume, long games, ongoing manga, fast audio, missed weeks), 3 seeds each, 3 years (high volume 2). From each
run's real finishes, boss kills and completed card sets the test reads the day each candidate set is complete, then
prices three gold options. Rule 5 as in the design: a set pays once, only if it is completed on or after
`collectionsFrom`; a set already complete before it gets its mark and monument but no gold (§4 = the owner's case,
collections switched on after one year of history).

**Candidate catalog (10 sets):** the P6-08p proof sets the engine can drive (manga shelf 1/3/5/10, every corner = one
finish in each of the 5 core moments, boss hunter 1/5/10, the 3 card sets) plus an audiobook, game and anime/series
shelf (1/3/5/10) and a long "library" set (10/25/50 titles). Not simulated: "five-star shelf" (ratings) and "second
run" (replays); the engine draws neither. The real catalog is the build's job; these sets only give the rhythm.

**Options (gold per completed set, by how many members it needs):**
- **A token:** 100 for every set.
- **B small, by size:** 150 (up to 5) / 300 (up to 10) / 500 (bigger).
- **C generous, by size:** 500 / 1 000 / 2 500.

## What the numbers say
1. **Integrity:** 19 227 ledger checks, 0 problems, 0 rewards paid twice, 0 earned items lost.
2. **Sets finish slowly and then run dry:** an ordinary player finishes about 3 sets in year 1, 3 in year 2 and
   about none in year 3; the owner-like mix 4 / 2 / 2. Card sets almost never complete within 3 years (the last rare
   cards take long; P6-11s saw 161 of 164 after 5 years). Narrow players (one hobby) finish 0 to 2 sets in 3 years.
   New sets come only with new catalog versions.
3. **Every option is tiny next to normal gold:** an ordinary player earns about 93 000 to 104 000 reward gold a year.
   Collection gold is 0.2–0.3 % of that (A), 0.8–1.0 % (B) or 2.6–4.3 % (C). Only the very low-gold "ongoing manga"
   player sees more (B 5 %, C 17 % in its one good year). No option changes the economy; the choice is about feel.
4. **Existing hero (owner's case):** with one year of history, about 3–5 sets are already complete on the switch-on
   day: they get monuments but no gold (rule 5). Over the next two years 3–4 more sets pay: A 300–400, B 1 100–1 600,
   C 4 500–7 000 gold in total.
5. **Feel, compared with today's prices and rewards:** B pays about a weekly raid (200) to a strong boss kill per set,
   and a big set pays about one Epic card craft (500). C pays a home upgrade or a Legendary craft (1 200–3 000) for a
   big set. A is less than a single raid.

## Recommendation for the D263 amount card (D430)
**B: 150 / 300 / 500 gold by set size**, paid once on completion through the same gold rule as other rewards (so the
Treasure perk applies), no XP. It reads as a real but small gift (like a raid or a boss kill), matches the owner's
"a little gold", and stays under 1 % of yearly gold. Alternatives on the card: A (token) or C (bigger, still under
5 % of yearly gold for most players).

## Limits
- Synthetic players, Adventure difficulty, "homes first" spending, 3 seeds; collection gold is added after the run
  (not fed back into spending), so the shop dates of P6-11s stay as they were; at these sizes the effect is a few days
  at most.
- Card-set completion is read from the hero's completed sets after each reward round, so it can be one round late.
- The candidate catalog is ours, not the build's. A catalog with more or bigger sets scales the totals in §5 of the
  simulation file linearly; the per-set amounts and shares per set stay the same.

## Review (D110/D199, one round)
Pending.

## Owner stop
Card **D430** (gold amount per completed set) before the P6-09 build. Nothing else from the owner is needed for this batch.
