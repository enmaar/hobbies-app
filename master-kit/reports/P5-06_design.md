# P5-06 design: encounters, rollout and the boss lifecycle (early, paper only)

**Status:** DESIGN APPROVED 2026-12-15 00:00 UTC (D205–D208, §6). DESIGN (read-only, paper), design-checked (§8). Owner "Both" 2026-12-14 23:42 UTC in the
project chat to the coordinator's offer to plan P5-05 and P5-06 ahead. No code, fixtures, builds, tests or spending. The
**build waits** until P5-01, P5-03 and P5-05 are accepted and merged (kit dependencies); under D198 (5) approving this
design is the build GO for P5-06a once P5-05b is merged. P5-06a is RISKY and owner-merged.
**Branch:** `claude/project-thread-dvxcon` from `integration` `9436a28`.
**Gates:** G05 (reward numbers), G16 (encounter timing and full reward scope) and the G17 **shared lifecycle substage**
(catch-up / replay / final policy only; companion art and motion are P5-08). All stay OPEN; G16 + G17 lifecycle must be
approved **before** any encounter is switched on.
**Contracts:** C01, C05 (encounter victory and true FINISH rows), C06, C08 (old-client compatibility), C11.
**Integration row:** I04 (producer: encounter / stage / chapter / victory entitlement; consumers P6-02, P6-03, P6-08
stay PENDING).
**Inherited cases:** B30-T01 (long manga, episodic series, unknown game progress), B30-T02 (replay, changing estimated
HP, family count, completion undo, legacy boss history), B30-T04 (loot ledger, no double claims).
**Kit files read** (Drive, sha256 checked against `v1.1/MANIFEST.tsv`, all equal): `prompts/P5-06.md`,
`specs/AUDIT_CORRECTIVE_CONTRACTS.md`, `specs/PROGRESSION_AND_FEATURES.md`, `specs/ART_DIRECTION_BIBLE.md`,
`DECISIONS_AND_GATES.md`, `registers/ORIGINAL_BATCH_CROSSWALK.md`, `registers/ORIGINAL_ACCEPTANCE_CASES.md`,
`registers/INTEGRATION_ACTIVATION.md`. Nothing from the kit is copied here; rules are named by ID.
**D-numbers:** D205–D209 reserved for P5-06 (D200–D204 = P5-05; D210+ = later batches).

## 1. Goal in one paragraph

Today every title is one boss: its HP comes from its length, it drops loot every 10 % and dies on the true finish. That
fails for long and ongoing works (a manga you are caught up on never dies; a new season can't be a new fight). P5-06
adds **encounters**: a title can have several fights over its life (an arc, a season, a catch-up), each with its own
stable ID, HP and victory, kept separate from the title's status. A catch-up victory pays the **full encounter reward**
and earns the story chapter **without** marking the title finished. New releases open a **new** encounter only at a
meaningful boundary; an old defeated boss stays defeated forever. Titles you are already in get their current
encounter at your real progress, with nothing paid back for the past. Boss families (by media and size) count your
victories and give titles. Bosses stay beatable by any hobby, with no manual combat.

## 2. What exists today (checked on `integration` `9436a28`)

- **Boss = title** (`RpgEngine.boss`): max HP from length (`bossMinutes`, B20), fixed per run (`stable.bosses`
  `BossRun`, D64), damage from real progress, capped at 99 % until FINISH; tier 1–5 by length (frozen once it paid,
  B03a). Loot `drop:<item>:<n>` every 10 %, kill `kill:<item>` on the true finish; replays `kill:<item>:r<k>` /
  `drop:<item>:r<k>:<n>` (D68). Completion history `stable.runs` (D67), kept when a title is deleted (D69).
- **Caught up** (D66): an ON_HOLD shelf; reaching the last released chapter / episode asks "Caught up?"; **no kill, loot
  or recap**; new content marks "New chapters out", never changes the pick or queue; Resume puts it on top of Up next.
- **Story** (P5-01, D170–D174): a chapter is earned only by a true finish for now; encounter victories become triggers
  with their producing batch (this one). Spoiler wall: no future boss identity shown.
- **Next reward bar** (P5-02): units to the next 10 % loot; unknown length = no number.
- **Hobby attributes exist:** the five hero stats `Stat` (STR / DEX / INT / WIS / LUK), one per moment
  (`RpgModel.kt:5-19`), computed from minutes (`RpgEngine.kt:442`). Mastery reuses them (§3.4), no new XP.
- **Drops on finish:** `events()` pays drops 1..9 plus `kill:` when the boss is dead (`RpgEngine.kt:603-613`);
  `Runs.ofRun` counts every `drop:<item>:` id without `:r` as run 1 (`Runs.kt:124-126`).
- **"Caught up?"** is only asked when the look-up says the title is ongoing (`data/CaughtUp.kt`). There is no volume
  data in items or look-ups.

## 3. Proposed design

### 3.1 Encounter record (new, separate from title status)

`stable.encounters: Map<itemKey, List<Encounter>>`, each `Encounter` { `id` = **derived** D128 id
`enc:<item>[:r<k>]:s<ord>` (from stable sources only, so a restore, re-rollout or second phone always reaches the same
id; the `enc` kind is already in the D128 registry), `item`, `run` (D68), `ordinal` (1, 2, … within the run), `scope`
(WHOLE / SEGMENT), `from` and `to` progress in the title's own unit (`to` = null while open-ended), `state` PLANNED →
ACTIVE → WON → ARCHIVED, `wonAt`, `cause` (FINISH / CATCH_UP / BOUNDARY), `family` and tier (**fixed when won**),
`stages` (§3.1b), `rule` version }.

- **HP and damage:** each segment ≥ 2 is its own `BossRun` keyed `<item>[:r<k>]:s<ord>` and reuses `advanceRuns`
  anchoring (`RpgEngine.kt:258`) when its end grows with new releases; no new damage math. **Segment 1 is the existing
  `BossRun`** of the title (whole-title HP, same `drop:` ids and 10 % steps), so nothing already claimed changes.

- **Finite works** (a game, a book, a finished series): **one WHOLE encounter per run**, its victory = today's
  `kill:<item>[:r<k>]` (same id, so nothing pays twice and old saves need no migration of kills).
- **Ongoing works** (manga, running series): SEGMENT encounters. For seasonal series, once segment 1 is WON, the
  title's old `BossRun` **freezes**: it pays no more drops, also not on a later finish; later segments are the only loot source until the true
  finish, and the next reward bar (`NextReward.kt`) measures the open segment. The open segment's `to` is the latest released
  chapter / episode **as you reach it**; a catch-up ("Caught up?" → wait for more) **wins** the segment: claim
  `enc:<encId>:win`, state WON, shelf CAUGHT_UP as today (no FINISH log, no queue move, D66 unchanged).
- **New releases** (G3 grouping, owner **D208 "Only new seasons"**): a new SEGMENT is opened only by a **new season**
  of a series (TVmaze season identity, P4-05). Titles without seasons (manga, books in progress) get **one catch-up
  win** (segment 1, the first time you catch up) and then carry on exactly as today: segment 1 does **not** freeze for
  them, its `BossRun` keeps growing with new chapters (D64 anchoring) and keeps paying its 10 % drops, and the true
  finish pays `kill:` as today. Later catch-ups on them pay no new win. "New chapters out" shows as today. A provider correction
  (count goes down / up) never opens, revives or re-pays an encounter (C05: metadata never grants).
- **True finish** of an ongoing work later: closes the open segment (or, if you were already caught up, the last
  segment stays WON) and pays the existing `kill:` as the title's final victory; **never any drop twice** (frozen
  segment 1, per-segment drop ids). The policy "a true finish is its own event, separate from an encounter win, and an
  encounter win never pays the finish" is part of gate card D207; the size of any extra final bundle is the numbers card
  (D209).
- **Old defeated bosses stay defeated:** a WON encounter is never reopened, re-scored or removed. Undoing a catch-up
  (owner says "not caught up after all") keeps the win and fixes forward (D172 pattern): the next segment simply starts
  where the old one ended.
- **Replay** (D68): a new run gets its own encounters (`run` = k) at the same balanced numbers; the "stronger-looking
  variant" is a visual flag for P5-07, no extra reward.

### 3.1b Locked stage schedule (G16, I04 "stage")

When an encounter is created it gets a **locked stage plan**: visual damage stages about every 15 % (ordinary / short)
or about 10 % (long works; the "long" threshold is part of the numbers card), with derived ids
`stage:<encounter id>:<n>`. The plan never moves when metadata changes (D64). The stages produce only I04 entitlements
(PENDING; pictures P5-07, manga P6-02); they pay no XP or gold. **Unknown length:** no % and no stages until the owner
sets a length (existing length card, B20) or finishes / catches up; no notification asks for it.

### 3.2 Rollout to existing saves (FQ04, B30-T02 legacy)

At activation (`encountersFrom` = activation time, stamped once):

Legacy encounters are derived **only from saved records** (`stable.runs`, `stable.bosses`, claimed ids), never from
live counts, so a restore of an older backup followed by a second rollout gives the same ids and claims.

- Every finished run already in `stable.runs` gets **one archived WHOLE encounter** marked "legacy" (date from the
  record, unknown stays unknown), so the trophy room and family counts see it; it pays nothing and claims nothing.
- Every ACTIVE / Up next / paused title gets segment 1 = its existing `BossRun` (HP and claimed `drop:` ids exactly as
  they are), ACTIVE from its current progress.
- Every CAUGHT_UP title gets segment 1 as a WON legacy segment (no payout); its next segment waits for the next boundary.
- SOMEDAY and ABANDONED titles get their encounter **lazily** when they are resumed, from their existing `BossRun`.
- No backlog generation (no pictures, no story, no rewards for the past); the rollout is idempotent (run twice = same
  result; a stamped `encountersFrom` is never moved).

### 3.3 Rewards (C05) and what stays switched off

- A segment victory pays the **full encounter bundle** (XP, gold, loot, chapter entitlement), not reduced by any cap; it
  is the ledger class VICTORY with id `enc:<item>[:r<k>]:s<ord>:win`. Until the owner approves the numbers (G05 / G16
  simulation card D209, like
  D182 for goals), the bundle **pays nothing**: the encounter is recorded and shown, the story entitlement is created
  (I04 producer, PENDING consumer), nothing else.
- Loot inside a segment ≥ 2 uses the 10 % rule over that segment's own `BossRun`: `drop:<item>[:r<k>]:s<ord>:<n>`
  (run part included). Segment 1 keeps today's ids. The build updates every id reader: `Runs.ofRun`, `RecapRewards`
  (`RecapRewards.kt:47`) and the tier scan (`StableRewards.kt:521`), with fixtures for both forms.
- Finite works: no change to today's pay at all.
- Every id is derived from stable sources (item, run, ordinal); undo, restore, sync and a second phone reach the same ids
  and pay once (`RpgState.claimed`, ledger D139).

### 3.4 Families, mastery and milestones (B30)

- **Family** = media type × tier (5 sizes) → for example "Manga · Titan" (names are a VDES-04 taste item, P5-07).
- Each family counts WON encounters (legacy included, shown as "earlier victories"). Family **titles** at 1 / 5 / 10 /
  25 / 50 victories, shown on the Hero and the trophy room. **No number bonus** (no hobby-specific combat bonus), so no
  hobby is ever needed to beat any boss and no forced variety. *(Claude pick under D198; numbers stay a G05 matter.)*
- **Mastery** = the existing hero `Stat` of the family's moment (STR / DEX / INT / WIS / LUK) plus finished runs from
  history (B30: reuse the hobby attributes, no redundant XP); display only.
- Original family lore lines: written later with the boss art (P5-07), behind the spoiler wall.

### 3.5 Boss identity per title

Each encounter gets a boss identity record (`name`, `kind`, `lore` short text, `spoilerSafe` flag), made **locally**
for now from the family and media type (no AI, no money). Whether a boss may be a real antagonist from the work, when
rights and spoilers allow, or is always an original creature inspired by it, was card D206: the owner chose **"Real
villains when safe"**. Rule: a real antagonist only when (a) the provider's public character data names them, (b) the
spoiler wall (P5-01) shows they are known at the owner's current progress, and (c) the art is an original painted
interpretation (no copied commercial art or logos, P5-07); otherwise, and whenever unsure, an original creature. The
record keeps `source` (REAL / ORIGINAL) and a REAL boss that later fails a check falls back to ORIGINAL without
touching the encounter or its rewards. P5-06a ships ORIGINAL only (local, no character data yet); REAL bosses switch on
with the boss pictures (P5-07). Pictures are P5-07.

### 3.6 Shared lifecycle and correction policy (G16 + G17 substage, card D207)

Proposed policy for the gate (approved **before** the build, as G16 asks): catch-up victory = encounter WON + chapter
entitlement; the title's companion (P5-08) stays with you and grows, but reaches its **final form only on the true
finish**; a replay keeps the same companion (new run, same identity); abandoning a title never deletes a WON encounter.
**FINISH vs encounter:** the true finish is its own event (`kill:`), an encounter win never counts as a finish and never
pays one; for finite works the one WHOLE encounter's win *is* the `kill:` (one payout). **Corrections** fix forward
(D172 pattern): a wrong "Caught up" or finish keeps the win and its entitlement; the next segment starts where the old one
ended; nothing is taken back silently. Encounters stay switched off until this card is approved.

### 3.7 Sync, backup, older apps (C08)

- `stable.encounters` is a new hero field → **new backup format** (next free number), older reader refuses cleanly,
  automatic backup before the first write. Old ids (`kill:`, `drop:`) are not re-keyed (rule 4). An older app drops
  unknown hero fields when it writes; what protects encounters is the backup-format gate plus `mergeRemote` keeping
  `local.stable` (`RewardRound.kt:96-100`), tested with a newer cloud row read and written back by an older app.
- Online row: encounters go online for web / Claude read-only (they already see bosses); legacy web and connector ignore
  the field; the `enc` id kind is added to the phone, web and connector id lists (golden fixtures, C08).
- Cloud replace / `mergeRemote` keep the local encounters when the online row is older (P5-04 F1 pattern).

## 4. Proposed split and risk

| Part | What | Risk (D144) | Review | Owner |
|---|---|---|---|---|
| **P5-06a** | encounter record, rollout, catch-up victories, release boundaries, families / titles / mastery display, I04 producer (pending), story trigger, new backup format; bundle pays nothing | **RISKY** (new backup format) | 2 internal + **ChatGPT** (IDs, save format) | phone test |
| **P5-06b** | numbers: simulation (P4-14 harness) of the encounter bundle and final bundle → numbers card D208 → activation D209 | **RISKY** (reward change) or LOW if numbers only switch on | 2 internal + **ChatGPT** | numbers card, short phone test |

Order: P5-05b → P5-06a → P5-06b; P5-07 (boss pictures) after P5-06a.

## 5. Acceptance criteria and evidence (for the builds)

1. **B30-T01:** fixtures for a long ongoing manga (first catch-up = one win, later chapters keep paying drops as today,
   a second catch-up = no new win, provider count drops = nothing), an episodic series (new season = new segment), a game with unknown length (no % shown,
   victory only on finish).
   D66 exact: an ongoing title with an unknown or missing look-up asks no "Caught up?" and wins nothing; "Caught up"
   reached by editing progress by hand pays the win once, and Undo never pays it again.
2. **B30-T02:** replay gets new encounters with the same numbers; a changed length estimate never changes a fixed
   `maxHp`, a stage plan or a WON result; family and tier fixed at the win; family counts include legacy; completion undo
   / "not caught up" keeps the win and fixes forward; legacy finished runs appear as earlier victories.
3. **B30-T04:** every claim once: undo, redo, restore before / after a win, double event, second phone, older backup;
   `claimed` and ledger reconcile; finite-work kills keep today's ids; a true finish after segments never pays any drop
   twice; replay of an ongoing work gets its own `:r<k>:s<ord>` ids.
4. Rollout: run twice = same; restore an older backup and roll out again = same ids and claims; old `drop:` claims
   untouched; resumed SOMEDAY / ABANDONED titles get their encounter then; no reward, picture or story for the past.
5. Catch-up: no FINISH, no queue move, no auto-resume (D66); new segment never revives an old one.
6. Cap-exhausted day (P5-03 surprise cap reached) → the encounter bundle is not reduced (when numbers are on).
7. I04: entitlement created once and stays PENDING until P6-02; restore keeps it; no story chapter is unlocked from a
   non-recorded trigger (P5-01 rule).
8. Older app / older backup / web / connector read a save with encounters without loss or crash (C08 fixtures).
9. Emulator: core set + a `P5-06` smoke section (catch up → win, new segment, rollout). Unit tests green.

## 6. Owner decisions (cards)

| Card | Question | Recommended | D |
|---|---|---|---|
| 1 | Approve the P5-06 plan and split (06a RISKY, 06b numbers), with derived encounter ids `enc:<title>:s<n>` and segment 1 = today's boss? | Approve as proposed | D205 |
| 2 | Who are the bosses? (look / story) | Always an original creature inspired by the title (no real villains, no spoiler risk) | D206 |
| 3 | Gate G16 + G17: catch-up, companion lifecycle, finish vs fight, corrections | Catch-up = full fight win + chapter; companion final form only on the true finish; finish is its own event; mistakes fix forward | D207 |
| 4 | Gate G16 (G3): when do new releases make a new fight? | A new season, or at least 10 chapters / 6 episodes | D208 |

**Owner answers 2026-12-14 23:59 – 2026-12-15 00:00 UTC:** D205 "Approve as proposed", D206 **"Real villains when
safe"** (not the recommended option; rule in §3.5), D207 "Approve as proposed", D208 **"Only new seasons"** (not the
recommended option; seasonless titles in §3.1).

Claude picks under D198, listed for the owner: family titles only, no number bonus; mastery is display only; legacy
victories count for families but pay nothing. D209 = the P5-06b numbers card (bundle sizes, final bundle, the "long"
threshold for stages) and activation.

## 7. Traceability (C11 / A15)

| Item | Where |
|---|---|
| Prompt: unique boss per title, real antagonist only if permitted and spoiler-safe | §3.5, D206 |
| Prompt: stable HP / run / encounter ids | §3.1 |
| Prompt: active media start at real progress, no retro rewards, no backlog | §3.2 |
| Prompt: catch-up full rewards apart from FINISH; G3 grouping; new releases never revive | §3.1, §3.3, D207, D208 |
| G16: stage schedule ~15 % / ~10 %, unknown length, correction contract | §3.1b, §3.6 |
| Prompt: replay stronger-looking, same mechanics | §3.1 |
| Prompt: family mastery, milestones, counts / titles / bonuses, any hobby can win | §3.4 |
| Prompt: G16 + G17 lifecycle before enablement | §3.6, D207 |
| Prove: rollout idempotent, metadata corrections, regrouping, no auto-resume, permanent victories, finish and replay, undo / restore / sync once | AC 1–5 |
| Prove: I04 producer pending, cap-exhausted full reward, older client | AC 6–8 |
| B20 / B21 / B25 baseline (D64, D66–D69, release tracking) | §2, §3.1 |
| B26 economy, B34 reward transparency | numbers via D209; ledger entries per win |
| B28 next milestones | next-segment measure added to the P5-02 bar (units to the boundary) |
| B38 trophy room | WON encounters + legacy feed P6-08; no new history screen |
| B30-T01, T02, T04 | AC 1–3 |

## 8. Design check

One independent reviewer (fresh context, read the code and the kit files): **7.0 / 10**, 14 findings, **all taken**:
F1 derived encounter ids instead of minted (§3.1, card D205); F2 run part in segment drop ids + every id reader updated
(§3.3, AC 3); F3 segment 1 = today's `BossRun`, frozen after its win, finish never pays a drop twice (§3.1, AC 3); F4
locked stage schedule, unknown-length rule, correction and FINISH-vs-encounter policy moved into gate card D207 (§3.1b,
§3.6); F5 mastery on the existing `Stat` (§2, §3.4); F6 no volume boundary (§3.1, D208); F7 segment `BossRun` with
`advanceRuns` anchoring (§3.1); F8 rollout from saved records only (§3.2, AC 4); F9 SOMEDAY / ABANDONED lazily (§3.2);
F10 D66-exact fixtures (AC 1); F11 family / tier fixed at the win (§3.1); F12 build-GO wording per D198 (status); F13
older-app protection named and tested (§3.7); F14 card 1 asks the real choice. Per rule 25 no second review of the paper
design; the builds get their own reviewers.
