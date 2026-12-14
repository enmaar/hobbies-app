# P5-03 design: first win, combos, streak tiers and the reward vault (early, paper only)

**Status:** DESIGN APPROVED 2026-12-14 22:50 UTC (D184–D188, §6). DESIGN (read-only, paper). Owner "Yes" 2026-12-14 22:39 UTC in the project thread to the coordinator's offer
"Want me to start the P5-03 plan now, while these two finish?" (P5-02b PR #54, P5-02c PR #53 still open). No code,
fixtures, builds, tests or spending. The **build waits** until P5-02b and P5-02c are accepted and merged, and needs its
own owner GO.
**Branch:** `claude/project-thread-6b2lmt` from `integration` `f1de6f0`.
**Gates:** G05 (reward economy: new event classes, numbers only after simulations) and G15 (celebrations and behavioural
safety: vault, four reveal levels, car/night presentation). Both stay OPEN.
**Contracts:** C01, C05, C06, C08, C11. **Integration rows:** I08 (producer: vault entitlement + reveal/version/visibility;
consumer P6-03 cinematic reveal), I12 (producer: streak tier version; consumer P7-07 widgets).
**Inherited cases:** B26-T03, B31-T01, B31-T02, B31-T03 (B31-T04 belongs to P7-07).
**Kit files read** (Drive, sha256 checked against `v1.1/MANIFEST.tsv`, all equal): `prompts/P5-03.md`,
`specs/AUDIT_CORRECTIVE_CONTRACTS.md`, `specs/PROGRESSION_AND_FEATURES.md`, `specs/BEHAVIORAL_DESIGN_BIBLE.md`,
`DECISIONS_AND_GATES.md`, `registers/ORIGINAL_BATCH_CROSSWALK.md`, `registers/ORIGINAL_ACCEPTANCE_CASES.md`,
`registers/INTEGRATION_ACTIVATION.md`. Nothing from the kit is copied here; this file names its rules by ID.
**D-numbers:** D184–D190 reserved for P5-03 (D182–D183 = P5-02b, on PR #54).
**Design check:** 1 independent reviewer (6.8/10, 14 findings); all 14 taken into this version (§8).

## 1. Goal in one paragraph

Make the start of a hobby session feel rewarded and a good week feel visible, without pushing: (1) a small **first win**
for the first real hobby activity of each game day; (2) an optional **combo** when two or three different moments get
real activity on the same day, which never nags; (3) visible **bronze / silver / gold streak tiers** on top of the
existing streak, with freezes that only protect days from the moment they were got; (4) a **reward vault**: everything
earned is owned at once, and its *showing* is a separate step (waiting → ready → revealed) with four visibility levels,
so nothing is ever lost, forced or spoiled, and the car and bedtime stay calm. Opening the app, a reveal or an AI reply
never earns anything (C05).

## 2. What exists today (checked on `integration` `f1de6f0`)

- **Surprises** (`rpg/Surprises.kt`): crit 12 %, chest 8 %, lucky find 1 %, guaranteed chest every 12 logs (pity), at
  most 3 per game day (04:00–04:00); pity owed on a full day is paid first on the next log with room (D05,
  `rollOne`). Only `PLUS`/`TIMER` logs with progress count (`Surprises.eligible`); `SYNC` (linked-app reports) and
  `FINISH` never do. Ids `crit:/chest:/lucky:<logId>`, paid once via `RpgState.claimed`, only from `surprisesFrom`,
  within a 7-day window (`SURPRISE_WINDOW_DAYS`); paid amounts are frozen per id (`FrozenRoll.gold`). Undo lasts
  5 minutes; a surprise of an undone log can be taken back for 10 minutes (`UNDO_WINDOW_MS`, found by parsing the log
  id out of the reward id). Ledger class `SURPRISE` (P4-07).
- **First win / combo:** do not exist. The daily quest "Enjoy two different hobbies" (`two`) and the raid's
  3-moment rule already reward variety (P5-02b removes `two` from the pool from `questsFrom`, D183).
- **Streak** (`data/Stats.kt` `currentStreak`, `RpgEngine.streakInputs`): days with activity, saved by the free weekly
  freeze, bought or chest freezes (`StableRewards.tokens`, `FreezeToken(id, at)`) and break/Cozy days (D157).
  Freezes are **already forward-only**: a token only protects days on or after its `at`. Streak titles `streak3`,
  `streak7`, `streak30`, `streak100`; Flame Keeper perk +5 % XP per rank at 3+ days.
- **Night / car stash** (`RpgState.stash`, `RpgStore`): surprise lines found at night or while driving are shown as one
  banner the next lively time. It keeps only the **last 10 lines** (`takeLast(10)`): the rewards are owned, but older
  lines are silently dropped. **Big moments** (`RpgState.pending`: level-ups, boss kills, rare stickers) are a separate
  display queue.
- **Online hero row:** the P4-07 ledger is stripped by `Ledger.forCloud` in `cloudJson`/`fingerprintSource`;
  `replaceFromCloud` (profile recovery) rebuilds the hero from the online row.
- **Pictures** (`pictures/LibraryModel.kt`): ownership (`refs`), reveal (`revealed`, `spoiler`) and download state are
  already separate; P5-01 derives story-picture visibility from the unlock record, not from `revealed`.
- **Logs** arrive from the phone (+1, timer, notification, widget), web and Claude, all as `LogEntry` rows; since B04b
  each has a unique `opId` (older logs have none). Backup format today: 16 (P5-02b proposes 17).

## 3. Proposed design

### 3.1 First win (B31 core, C05 "surprise / pity / first win")

- **Qualifying activity:** exactly the surprise rule: a `PLUS` or `TIMER` hobby log with progress, from the phone,
  widget, notification, web or Claude/connector. Never `SYNC` (provider count changes), `FINISH`, corrections, app
  opening, a reveal, an AI reply, prayer or gym visits (those keep their own private rewards, D161/D162). B31-T01's
  "integration" case = a Claude/connector `PLUS` log.
- **Id and freezing:** `first:<gameDay>`, paid once (`claimed`). Both the dice (seed `first:<gameDay>`) **and the paid
  amounts** are frozen per id (a `FrozenRoll`-style record), so a perk or tier change between Undo and redo can't pay
  more. The gift records the **paying log id**.
- **Which log:** the earliest qualifying log of the game day by (`at`, `id`), whatever source. A web or Claude log that
  arrives late but is timestamped earlier counts against **its own** game day and cap, inside the same 7-day window
  as surprises; the id is per day, so nothing pays twice.
- **Cap order (D05, O10), per log:** owed pity first → first win → chest / crit / lucky, all inside 3 per day.
  Examples for the day's first log: `pityOwed` 0 → first win + normal roll (room 2 left); `pityOwed` 2 → 2 pity chests +
  first win (day full); `pityOwed` 3 → 3 pity chests, first win becomes owed and pays on the next qualifying log with
  room **that same day**; if the day ends still full, that day has no first win (never carried to another day).
- **Undo:** if the paying log is undone, the take-back path finds it through the stored log id (not by parsing the
  reward id) and takes the first win back; the next qualifying log that day gets the **same** frozen outcome.
- **Start (rule 5):** `firstWinFrom` is stamped once **at activation** (the next game day after the owner's numbers
  card, after one checked safety copy), not at install. Logs before it, imported or restored, never pay.
- **Car and bedtime:** paid at once, shown later through the vault (§3.4); no sound or buzz (D54/D59).

### 3.2 Combo (optional, never nags)

- Ids `combo2:<gameDay>` and `combo3:<gameDay>`: paid when 2 and then 3 **different moments** got qualifying activity
  that game day. Repeating the same moment never counts; a moment counts only if it was switched on at the log's time
  (Kobo off by default, D100). Not inside the surprise cap (C05: own class `COMBO`). Same frozen-amount rule and
  `comboFrom` = `firstWinFrom` (stamped at activation).
- **No pressure (Behavioral Bible, forced-variety row):** the app never says "log one more moment for a combo"; the next
  reward bar (P5-02a) does not show combos; no combo streak; nothing is lost when you skip it.
- **Undo:** the gift stores the logs that made each distinct moment; a combo is taken back only when the live distinct
  count that day drops below 2 (or 3). A redo gives the same frozen outcome.
- **Overlap:** combo2 pays for the same behaviour as the legacy `two` quest and the raid variety rule; the P4-14
  simulator includes this overlap before the numbers card (card 2 also offers "off").

### 3.3 Streak tiers (visible only, no new money)

- Bronze / silver / gold shown beside the existing flame on Home, Hero and Stats, derived from the **same**
  `currentStreak` the screens already use. Proposed thresholds match the existing titles: 3 / 7 / 30 days (card 3).
- Tiers pay nothing and take nothing: losing a streak drops the tier, never a title or reward already earned (rule 5).
- **Freezes forward-only** stays exactly as built (`FreezeToken.at`); P5-03 adds the B26-T03 proof (break days, Cozy
  days, weekly freeze, a token got after a missed day never repairs it).
- **I12 producer:** `streakTier {tier, days, version: 1}` in the widget snapshot; widgets (P7-07) keep the previous safe
  value or show an honest "pending" until they consume it.

### 3.4 Reward vault (I08 producer, G15)

- **Ownership vs showing:** a reward is owned the moment it is paid (ledger + hero), exactly as today. The vault only
  tracks **presentation**: `waiting` (earned, not allowed to show yet: car, bedtime) → `ready` → `revealed`, plus
  `revoked` (its reward was taken back by Undo; a redo reuses the same entry). Revealing never pays, re-rolls or
  changes anything (C05).
- **What goes in:** every surprise (crit, chest, lucky), first win, combo, and the big moments now in `pending`
  (level-ups, boss kills, rare stickers). Quests, raid, goals and recap rewards keep their own screens and only get a
  vault line when they are earned in the car or at bedtime. `pending` and `stash` are replaced by the vault.
- **Entries:** `{id = vault:<rewardId>, rewardId, class, earnedAt, state, level, version}`; one entry per paid reward id
  (unique), so a restore or a stale callback can never make a second entry or a second payment. Reveal actions carry
  the restore generation (the `MarkGuard` pattern): a reveal from before a restore is ignored.
- **Four visibility levels (FQ10 B), proposed:** 1 **Secret** ("something is waiting"), 2 **Hint** (kind and rarity),
  3 **Preview** (spoiler-safe name, blurred art), 4 **Full**. Story-linked items never go above what P5-01's
  `visibleStory()` allows. Default: Preview for ordinary rewards, Secret for story-linked ones (card 1).
- **No forced reveal:** the vault never opens itself; "reveal all", "later" and "just leave" are equal choices. No loot
  purchase, no paid randomness, no re-roll.
- **Stash and pending migration (once, after a checked safety copy):** old stash lines and pending big moments move in
  as **`ready`** entries with legacy ids `vault:legacy:<n>` (they were never seen, so they are not marked revealed).
- **Storage and privacy:** a field in `rpg_state.json`, stripped from the online row by the same `forCloud` path as the
  ledger (so web and Claude never see unrevealed contents), included in the Hobbies backup. Profile recovery
  (`replaceFromCloud`) keeps the vault from the checked local copy. Bounded: revealed entries older than 90 days fold
  into a count.
- **Car / bedtime:** cards 4 and 5 (§6).

### 3.5 Contracts and safety

- **C05:** new event classes `FIRST_WIN` (inside the surprise cap) and `COMBO` (own class): stable id, rule version 1,
  frozen dice and amounts, Undo through the stored log ids, no automatic retroactive grant, Undo-after-reveal covered by
  `revoked`.
- **C06 / I08 / I12:** producers with explicit pending state; P5-03 is accepted as producer only; consumers (P6-03,
  P7-07) activate later; no entitlement is lost while they are absent.
- **C08:** golden fixtures for the new ids and the vault field (Android, web, connector); an older client keeps the
  unknown field and never drops or writes it (fail closed).
- **One save:** payment, ledger row and vault entry are written in the **same** `update{}` save; the celebration runs
  only after the commit succeeds (rewards persist before celebration).

## 4. Proposed split (A16) and risk

| Batch | Scope | Risk | Why |
|---|---|---|---|
| **P5-03a** | first win, combo, streak tiers (display), switch-over at activation, B26-T03 proof, I12 producer | **RISKY** | new reward ids + new persisted fields (next free backup format number at build time) |
| **P5-03b** | reward vault, four levels, stash/pending migration, car/bedtime policy, I08 producer | **RISKY** | new persisted structure + one-time migration |

03a and 03b both touch the save, so they run **one after the other** (rule 18), 03a first. Each: two internal
reviewers (rule 19), one ChatGPT review each (IDs and save format), targeted emulator run (core set + own `smoke.sh`
section), owner phone test (RISKY). Pay amounts follow D182's pattern: candidates through the P4-14 simulator (incl.
the combo/quest/raid overlap), owner numbers card before activation; until then first win and combo ship **switched
off**. (03b's vault can activate on its own: it pays nothing.)

## 5. Acceptance criteria and evidence (for the builds)

- **B31-T01:** first log via widget, web, manual +1 and a Claude/connector `PLUS` each wins once per day; a second source
  the same day does not; a `SYNC` log never does.
- **B31-T02:** duplicate `opId` (and a pre-B04b log without one), Undo/redo same outcome and amount, cap 3 with first
  win + `pityOwed` 0 / 2 / 3, late web log against its own day, timezone change and the 04:00 boundary, imported or
  restored history before `firstWinFrom` pays nothing.
- **B31-T03:** 2/3 distinct moments vs the same moment repeated, Kobo off, streak break and freeze, quiet (night/car)
  shows nothing and keeps everything in the vault.
- **B26-T03:** freezes and break days keep the streak rules; a freeze got after a miss never repairs it.
- **Vault (I08):** show once; interrupted/restarted reveal leaves the same state; no new claim on reveal; Undo after
  reveal → `revoked`; stale reveal after restore ignored; older backup restores its exact vault without new payments;
  online row has no vault; story items never above their wall level.
- Unit tests, golden fixtures, targeted emulator section per batch, owner phone steps (D165 short form).

## 6. Owner decisions (cards)

1. **Rails + split:** approve §3 and the 03a/03b split (both RISKY, one after the other, pay features off until the
   numbers card), default vault levels Preview / Secret for story. → D184.
2. **Combo:** (A) on, quiet: pays when it happens, never nudges (recommended); (B) only the 3-moment combo; (C) off.
   → D185.
3. **Streak tier thresholds:** (A) 3 / 7 / 30 days, like the existing titles (recommended); (B) 7 / 30 / 100. → D186.
4. **In the car (G15, FQ10 vs D54/D59):** (A) keep calm: earned at once, saved in the vault, shown next time you're not
   driving; open the vault yourself any time (recommended; keeps D54/D59, never loses one); (B) also a small still card
   while driving (no sound, no tap) — only after the P6-03 physical-safety proof. → D187.
5. **At bedtime (quiet hours, separate open question):** (A) same as the car: saved, shown in the morning
   (recommended, today's behaviour); (B) a small still card, no sound or buzz. → D188.

**Owner answers (2026-12-14 22:50 UTC):** 1 "Approve as proposed" = D184; 2 "On, quiet, never nudges" = D185; 3 "3 / 7 / 30 days" = D186; 4 "Wait in the vault" = D187; 5 "Wait until morning" = D188.

D189–D190 stay reserved for build follow-ups. The numbers card (pay amounts) comes at build time, after simulations.

## 7. Traceability (C11 / A15)

| Crosswalk | Clause for P5-03 | Disposition |
|---|---|---|
| B26 | breaks/freezes keep streak rules, no retroactive loss (B26-T03) | P5-03a test (§5) |
| B28 | next milestone honesty | done in P5-02a (bar); combos deliberately not on the bar (§3.2) |
| B31 | first win, combos, tiers, quiet, no flood (T01–T03) | P5-03a; quiet via P5-03b vault; T04 → P7-07 |
| B32 | economy controls / no paid randomness | no purchase, no re-roll, numbers card (§3.4, §4) |
| B34 | reward transparency, no spoilers in locked detail | vault levels + ledger provenance (§3.4) |
| B36 | fair collection, duplicates | vault never changes ownership or odds; stickers unchanged |
| B46 | streak tier for widgets | I12 producer only; widget look → P7-07 |

## 8. Design check

One independent reviewer (fresh context, read-only) scored the first draft 6.8/10 with 14 findings (qualifying log
kinds, Undo for day-keyed ids, cap order, switch-over at activation not install, frozen amounts, cloud stripping and
recovery, one-save write, vault scope, stash imported as ready, revoked state and stale reveals, traceability, car vs
bedtime cards, combo overlap, small fact fixes). All 14 are taken above.
