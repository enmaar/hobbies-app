# P4-14: design (economy simulations, universal-hero mapping and mastery: numbers first, changes later)

Status: **APPROVED** by the owner's design card 2026-12-12 12:55 UTC ("Approve as proposed") = **D155**.
Branch `claude/project-thread-6fm2lf` from `integration` `6ebc72b` (includes P4-13a, #22).
Kit files read (read-only, to `/tmp` only, all hashes match `v1.1/MANIFEST.tsv`): `prompts/P4-14.md`,
`specs/PROGRESSION_AND_FEATURES.md` §§1–7, `specs/AUDIT_CORRECTIVE_CONTRACTS.md` (C01, C05, C11),
`specs/ARCHITECTURE_AND_DATA.md` §§1–6, `specs/BEHAVIORAL_DESIGN_BIBLE.md`, `DECISIONS_AND_GATES.md` (G05, G11),
`TESTING_AND_ACCEPTANCE.md`, `registers/ORIGINAL_BATCH_CROSSWALK.md` (B26, B27, B30, B31, B32, B44),
`registers/ORIGINAL_ACCEPTANCE_CASES.md` (B26-T01, B26-T02, B26-T04).

## 1. Authorization
- Owner: "Go p4-13 to p4-15" (project thread, 2026-12-12 05:25 UTC) = preauthorized sequence (D110). P4-13a accepted
  (ChatGPT 9.5) and integrated (#22, 12:28 UTC). This thread does only P4-14.
- Dependencies: P4-07 (reward ledger) accepted + integrated (#9); P4-13a accepted + integrated (#22).
- Gates: **G05** (reward economy) and **G11** (universal hero, class conversion) stay OPEN. The kit says numbers and the
  class mapping are approved by the owner **after** simulations and **before** any change (B26-T04, G11).

## 2. What the app really has today (verified in code, not from the kit)

| Part | Value today | Where |
|---|---|---|
| XP | 1 XP per hobby minute (progress from before the app counts too); each title keeps the XP it earned at the rate of that moment (B03a) | `Stable.advanceXp`, `Stable.rate` |
| Level curve | total XP for level L = 50·(L−1)·L (100, 300, 600, 1000 …); **no maximum level** | `Rpg.xpFor` |
| Class | 5 classes, each **+20 % XP from one moment** (Knight Deck, Mage audiobooks/Kobo, Thief big screen, Paladin bedtime, Monk manga); free to change, counts from the change on; **class changes are not recorded anywhere** | `HeroClass`, `RpgStore.changeClass` |
| Perks | 7 perks, **19 ranks** in total (3+3+3+3+3+2+2), 1 skill point per level from level 2: all 19 can be learned at level 20 | `Perk` |
| Gear | **10 weapon tiers** from gear pieces (0, 3, 8, 15, 25, 40, 60, 85, 115, 150), **10 armor tiers** from level ((L−1)/3, top at level 28), **10 homes** bought with gold (150 … 6000 = 18 600 gold in total) | `Gear` |
| Gold in | 10 % loot drop = 10·tier gold (×2 at 25 %, ×5 at 5 %) + 1 gear piece; boss kill = 100·tier + 3 gear + a sticker; quest 25; all 3 quests +50 + 1 gear; weekly raid 200 + 2 gear + a sticker; level-up 20·L; surprises; duplicate-sticker refunds 5–500 | `Rpg.events`, `Surprises` |
| Gold out | homes, sticker pack 120, streak freeze 250 | `Shop`, `RewardRound.buyFreeze` |
| Surprises | crit 12 %, chest 8 %, lucky find 1 %, guaranteed chest after 12 logs, **max 3 a game day** incl. the guaranteed one, golden day once a week | `Surprises` |
| Stickers | 6 rarities, 3 sets (FF IX, FF X, Star Ocean 3); odds per pull kind | `Rpg.odds`, `Stickers` |
| Difficulty | **one fixed mode** (this is "Adventure"): a missed game day costs 30 HP and 75 XP (back after 3 active days, Iron Will −30 %/rank), the home looks damaged the next day, the level never drops (D30); a free weekly freeze (setting) and bought freezes protect days | `Stable.walk`, `Rpg.fairXp` |
| Hobby attributes | 5 stats (STR Deck, DEX big screen, INT audiobooks/Kobo, WIS manga, LUK bedtime), 1 point per hour | `Rpg.hero` |

The kit's "19 perk ranks / 10 gear-house tiers" is confirmed. A known open item from P4-07 (DEFERRED B-F6: the
`goldEarned` statistic undercounts in some correction paths; balances are right) is fixed with the activation part.

## 3. Proposed split (C11 A16; the kit allows "separate simulation from migration")

| Part | What | Label (D144) | Review |
|---|---|---|---|
| **P4-14a (now)** | (1) A **reproducible simulator** that runs the app's real reward code day by day on made-up histories (no real save). (2) A **simulation report** with distributions. (3) Written **proposals with options** for: Cozy / Adventure / optional Challenge, the class → universal-hero mapping, hobby mastery, weekly consistency, and the future reward sources. **No number, rule or save changes in the app.** | LOW-RISK (test code only; no backup format, migration, signing or release) | 2 fresh internal reviewers (both ≥ 9.0). No ChatGPT (no sync, IDs or save format). No phone test (the app doesn't change). |
| **Owner numbers card** (end of P4-14a) | The owner picks the difficulty rules, the class mapping and any number changes from the options, with the simulation results next to them (B26-T04, G05/G11 approval). | owner stop | |
| **P4-14b (later, own card)** | Switches on only what the owner approved: the difficulty setting, a recorded class history + universal-hero mapping record in the hero save, the B-F6 fix. | RISKY (hero save gets new fields = a data migration; automatic backup first) | 2 internal + 1 ChatGPT (save format) + owner phone test |

P4-14b may be merged into P5-04 (universal hero) if the owner prefers; that choice is on the numbers card, not now.

## 4. P4-14a: the simulator

- **Real code, no copies.** A JVM test-side tool calls `RewardRound.prepare` + `RewardRound.pay`, `Shop` and `Stable`
  exactly as the phone does, one reward round per simulated log, on synthetic `Snapshot`s. Nothing runs on a phone.
- **Reproducible.** Every run has a fixed seed; 200 runs per profile, 365 game days (3 years for the long profiles).
  The report lists seed, inputs and the commit, so anyone can re-run it and get the same numbers.
- **Profiles** (kit §1 matrix): ordinary (a few sessions a week), busy week / one favourite hobby, high volume, long
  games, ongoing manga with release bursts, faster audiobook listening, replay, clock / time-zone change, a missed week
  and recovery, a legacy high-level hero with a large inventory (synthetic fixture), duplicate stickers near set
  completion, and the owner's moment mix (five moments, no Kobo; no real data).
- **Spending styles:** buys a home as soon as it can / saves for the next home / buys packs and freezes.
- **Outputs per profile** (p10 / median / p90): level by month, days to each home, weapon and armor tier and to all 19
  perks, gold earned vs spent, share of XP and gold per source, surprises and guaranteed chests, sticker set completion,
  missed-day XP lost and won back, and a check that the ledger stays exact (zero drift) in every run.
- **Difficulty variants**, simulated side by side on the same histories: *Adventure* (today), *Cozy* (no HP / XP / home
  penalty for missed days), *Challenge* candidate (an opt-in, reversible extra goal with a small bonus; no permanent
  loss). This covers B26-T02 for breaks, freezes and recoverable penalties on paper; the real switch test is P4-14b.
- **Class mapping**, simulated on the same histories: XP per class vs a universal hero, so the owner sees what the
  +20 % really adds. Options for the card: (A) universal hero with a **"favourite hobby"** +20 % the owner picks (today's
  bonus, renamed; the old class becomes a kept title and its art stays selectable); (B) universal hero with **no bonus**
  (old class kept as a title only); (C) a small bonus on everything (same average XP). In every option all earned XP,
  perks, gear, home and stickers stay exactly as they are and changes count from the switch-over only (D04, D30).
- **Future sources** (encounter bundles, milestone cards, companion expeditions, habit check-ins, fitness visits,
  ascension) are modelled as **clearly labelled candidates** on top of the real results, to show how much they would add
  (inflation risk) at low / middle / high candidate values. They are **not** approved numbers and don't go into the app.
- **Mastery and weekly consistency proposals:** mastery = a rank per hobby from the existing stats (hours), no second
  XP system; weekly consistency = an optional bronze / silver / gold week from active game days, display only, no
  penalty. The simulator shows how often each would be reached.

## 5. Acceptance criteria (P4-14a)
1. The simulator uses the real reward code (no copied formulas), and the same seed gives byte-identical results (test).
2. Every profile in §4 runs; the report shows distributions, time-to-unlock, gold balance and variance (B26-T01).
3. Zero ledger drift, no duplicate reward id and no lost earned item in any simulated run (test).
4. Breaks, freezes, missed days and their recovery are shown per difficulty variant; nothing earned is ever lost
   permanently in any variant (B26-T02, paper part).
5. Class-mapping options keep every earned value (legacy fixture before = after) (G11 evidence).
6. No app code, number, rule or save format changes; all existing unit tests still pass; a CI run keeps the simulation
   output as a downloadable file.
7. The owner numbers card is posted; nothing is activated before the owner approves (B26-T04).

## 6. Boundaries and other batches
- No real save, no spending, no server or Supabase change, no `main`. Synthetic data only; no private routines or times.
- **P4-12b (encrypted private picture box, G09) is not affected**: P4-14a changes no backup, picture or privacy code.
  The habit sources are simulated with generic candidate values only. P4-12b still needs its own card before P4-15.
- Deferred findings found on the way go to `DEFERRED.md`.
