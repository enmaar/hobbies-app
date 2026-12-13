# P5-02 design: next reward bar, personal goals, adaptive quests and raids, game master (early, paper only)

**Status:** DESIGN (read-only, paper). Owner GO for an early design on 2026-12-13 23:47 UTC ("Start", project thread, to the
coordinator's offer "planning the next Phase 5 batch (P5-02) early. That's a plan only"), recorded in `EXECUTION_ORDER.md`.
No code, fixtures, builds, tests or spending. The **build waits** until Phase 4 is signed off (P4-17 accepted, C06 slice
passing), P5-01 is built and accepted, and needs its own owner GO.
**Branch:** `claude/project-thread-4uridq` from `integration` `1a2ccd4`.
**Gates:** G05 (reward economy: stable eligibility, quest/raid rules; numbers only after simulations) and G14 (the game
master reads the story only through the P5-01 spoiler wall). Both stay OPEN.
**Contracts:** C01, C05, C11. **Integration rows:** none primary (INTEGRATION: potential paid consumer, entitlement producer;
AM-02 applies to any paid game-master request). **Inherited cases:** B28-T01, B28-T02, B28-T03, B29-T01, B29-T02, B29-T03.
**Kit files read** (Drive, sha256 checked against `v1.1/MANIFEST.tsv`, all equal): `prompts/P5-02.md`,
`specs/PROGRESSION_AND_FEATURES.md`, `specs/BEHAVIORAL_DESIGN_BIBLE.md`, `specs/AUDIT_CORRECTIVE_CONTRACTS.md`,
`specs/NARRATIVE_AND_WORLD.md`, `DECISIONS_AND_GATES.md`, `TESTING_AND_ACCEPTANCE.md`, `TRACEABILITY.md`,
`ROADMAP_REVISED.md`, `registers/ORIGINAL_BATCH_CROSSWALK.md`, `registers/ORIGINAL_ACCEPTANCE_CASES.md`,
`registers/INTEGRATION_ACTIVATION.md`. Nothing from the kit is copied here; this file names its rules by ID.
**D-numbers:** D177–D183 reserved for this design (D170–D176 = P5-01); assigned only on owner approval.

## 1. Goal in one paragraph

Give the owner a small, honest "what's next" in the game without turning it into a chore: (1) a **next reward bar** that
says exactly how far the next real reward is, in real units, and admits when it only has an estimate or doesn't know;
(2) **personal goals** the owner sets for titles, series, chapters or time, which can be edited, paused or skipped with no
penalty; (3) the existing **three daily quests and the weekly raid** made adaptive (easy / adventure / epic, sized from
the owner's own recent activity, replace or skip with no penalty) and **saved once assigned**, so they never change
after the fact; (4) an optional **game master** that may only propose quest wording and validated choices from the
visible story, with no power over rewards or the save. Real activity is the only thing that earns; opening the app
earns nothing.

## 2. What exists today (checked on `integration` `1a2ccd4`)

- **Daily quests** (`rpg/RpgEngine.kt` `questPool`, 9 kinds): three per game day, picked deterministically per day from
  the moments that have an active pick, at most one per moment. Since B03a the picked keys are **fixed per day** in the
  hero (`StableRewards.quests`, 35-day window, `Stable.fixQuests`). Id `quest:<day>:<key>`; each pays 25 gold + a daily
  sticker pull; all three: `questall:<day>` 50 gold + 1 shard. Targets are fixed numbers (3 chapters, 30 min, 1 episode,
  60 min…). One kind ("Enjoy two different hobbies") requires variety.
- **Weekly raid** (`Rpg.raid`): 6 hours **and** 3 different moments in the RPG week (Monday 04:00 → Monday 04:00);
  id `raid:<monday>`; 200 gold + 2 shards + a raid pull. **Not saved:** every round re-evaluates every week since the
  hero began with today's code. Consequences: (a) any change to raid rules would re-judge old weeks (rule 5 risk);
  (b) a one-hobby week can never clear it (B29-T01 fails today).
- **Rewards:** derived from history, paid once per stable id (`RpgState.claimed`), audited in the P4-07 ledger (classes
  `QUEST`, `RAID`, D139). Gold multiplier from the Treasure perk. Game day 04:00 (D33), RPG week separate.
- **Progress shown today:** exact XP bar to the next level; weapon / armor / home names; gold; "x/3 today" quests.
  **No next-reward indicator.** Weapon tier comes from shards (`Gear.shardSteps`), armor from level, home is bought
  with gold, boss loot drops every 10 % of a title (length may be estimated or unknown, B20 confidence).
- **Difficulty / class:** D157/D158 favourite hobby +20 % and the Cozy switch (P4-14b). Quests ignore both.
- **Story:** P5-01 rails approved (D170–D173): `visibleStory()` spoiler wall, story gives no rewards, owed-chapter
  count only for indicators. Not built yet.
- **No personal goals, no game master, no quest notifications** exist.

## 3. Design

### 3.1 Next reward bar (B28, O21, A25)

One line, plus a small expandable list, showing the next real rewards with **unit, amount left and confidence**:

| Candidate | Measure | Confidence |
|---|---|---|
| Next level (and its armor step every 3 levels) | XP left, exact (respects the D30 gap: "make up 120 XP first") | exact |
| Next weapon | shards left (`shardSteps`) | exact |
| Next home | gold left to its price (a purchase, never automatic) | exact |
| Today's quests / this week's raid | units left (chapters, minutes, episodes) | exact |
| Next boss loot on a current title | units to the next 10 % | exact if the length is known (provider or owner-set), "about" + source if estimated, **"unknown"** if not known: then no number at all |
| Personal goal | units left | as the goal's measure |
| Story chapters owed (after P5-01) | count only, never a name (spoiler wall) | exact |

Rules: the default line is the candidate with the **smallest share left among exact ones** (ties: the owner's pinned
goal first); the owner can **pin** one. Never "almost there" wording, glow or countdown unless the number is exact and
small; no percentage when unknown; nothing rounded up to look closer (B28-T01: exact threshold shows "reached, paid on
the next reward round" (the round runs at start-up, after a log and after a sync), never a fake near miss).
Measures: boss loot units come from the inverse of the run's own damage rule (`BossRun` anchored length, replay caps),
not the title's raw fraction; "XP left" is exact in XP, while a translation into minutes or chapters is labelled
"about" (favourite and perk rates change it). The pin and the Home switch are device display settings (`UiPrefs`, not the
hero file, no reward meaning). Calm mode: during bedtime, quiet hours and driving the bar shows no
"one more" text or motion (B28-T03); reduced motion: no animation. **Hero only by default; Home only behind a Settings
switch** (card 2). The bar is a read-only view of numbers the app already computes: it grants nothing.

### 3.2 Saved assignments and a clean switch-over (B29, rule 5, C05)

- New hero record `stable.assign` (phone only): per game day `{ruleVersion, slots[{key, tier, target, unit, moment,
  state, since}]}` and per RPG week `{ruleVersion, targetMinutes, targetMoments, state}`. Written **once**, at the first
  reward round that sees that day or week. Sizes and eligibility come only from data **before** the day or week began
  (history up to its start, the picks and switches as they stood at its start, read from the mark history); a day or week
  assigned late whose start state can't be read gets the old fixed sizes (no gaming by hiding hobbies before opening the
  phone). Never rewritten by later hobby, title, favourite or difficulty changes (B28-T02, B29-T03).
- **Which record wins:** days before the switch-over keep using `stable.quests` exactly as today; from the switch-over on
  only `stable.assign` is read and `fixQuests` writes no `quests` entry for those days. `markTime`'s floor and the
  35-day trimming cover both records; raid week entries are kept 6 weeks, then closed.
- **Switch-over stamp `questsFrom` = a game-day key and an RPG-week key** (not a timestamp, so time zones and clock
  changes can't move it), set through the `markTime` floor (P4-14b F02 guard). New quest rules start at the **next game
  day** after the update, new raid rules at the **next RPG week**.
- **Old days and weeks stay exactly as they were:** days before `questsFrom` resolve their saved keys against a **frozen
  legacy quest pool** kept in the code forever (no key is ever removed from it). A saved key the app doesn't know (an older
  app reading newer keys) closes that day: it pays nothing more, and `questall` needs as many resolved, done quests as
  the day has saved keys. Weeks before the switch-over week are never judged again after the switch-over; the switch-over
  week itself stays on the old rule (6 h, 3 moments) until it ends plus the 35-day late-log window, then closes.
- **Older-backup restore:** a day or week with no assignment but with claimed `quest:<day>:*` / `raid:<monday>` ids is
  rebuilt from those claims and closed (never re-assigned with new keys); a day can never pay more than 3 quests + 1
  bonus, a week more than one raid.
- **Ids unchanged in shape:** `quest:<day>:<key>`, `questall:<day>`, `raid:<monday>`. A replaced quest's key stays in
  the record with state `replaced` and can never pay; the replacement gets a different key the same day.
- Logs count for their own game day (04:00, D33) even when they arrive late (offline, web, restore), inside the existing
  35-day window, and pay once (B29-T02). App opening, typed position edits (B21 rule), provider metadata edits, AI output
  and reveals never count.

### 3.3 Adaptive daily quests (B29, A25)

- **Three slots:** one **easy**, one **adventure**, one **epic**; if a personal goal is active, the epic slot may be a
  step toward it. **Quest eligibility** (its own pure rule, an input of the reward round and recorded in the assignment;
  not the What-now rule, so the car audiobook stays in): moments with an active pick, Kobo only when switched on,
  set-aside picks out. The owner's **favourite hobby** (D157) is preferred for one slot when eligible.
- **One paying slot per moment per day.** With fewer than three eligible moments the day simply has fewer slots (one
  hobby → one quest, which may be its adventure or epic size); one session can never finish two paying quests.
  **No quest requires variety** (the "two different hobbies" kind is not offered from the switch-over on; it stays in the
  frozen legacy pool for old days).
- **Size from the owner's own history:** each target comes from that moment's typical active day before the day began
  (median of the active game days in the 28 before it) scaled per tier, with **floors history can't go below** (never
  under today's fixed size for adventure). Scale, floors and caps are **candidate values** for the P4-14a simulator
  (busy week, one favourite hobby, long games, manga bursts, faster listening, tiny-log days) and an **owner numbers
  card** at build time (G05, B26-T04).
- **Until that numbers card is approved:** every slot keeps today's fixed target and today's pay (25 gold + daily pull;
  all-three 50 gold + 1 shard), the easy tier and busy day stay switched off, so effort per gold does not change without
  the owner.
- **Replace:** once per open slot per day, free, picks another eligible quest of the same tier deterministically from the
  day (not rerollable); the replacement counts only logs made **after** the replace (`since`). **Done slots are locked**
  (no replace, no skip). **Skip:** hides an open slot, no penalty, no gold lost; the all-three bonus then needs a
  replacement for it, never a skipped slot. **Busy day** (after the numbers card): one tap turns today's open slots into
  their easy versions, counting from the tap; done slots keep their pay.
- **Empty state:** no eligible active pick → no quests that day, card says how to get some; no claims (B28-T03, B29-T01).
- **Completed title mid-day:** quests measure the moment / media type, not the title, so finishing a title keeps the
  quest valid; the next eligible title takes over the wording (B29-T02).
- **Cozy / Adventure:** quests are identical in both; missing quests never costs HP, XP or streak.

### 3.4 Weekly raid (B29-T01/T03)

Saved per week (3.2). The time target becomes adaptive the same way (candidate values, simulated, owner numbers card;
until approved: 6 hours). The **variety rule is card 3**: recommended "the number of different hobbies needed = the
number with an eligible active pick at the week's start, at most 3", so a one-hobby week can clear it. Raid pay
unchanged until a numbers card.

### 3.5 Personal goals (B28, O21, A24)

- Kinds: finish a title; reach a chapter / episode / percent of a title by logging; X hours on a moment or title by a
  date or per week; **custom** (free text, ticked by hand). (A "series" goal needs a series field the items don't have:
  deferred, DEFERRED row.)
- Minted id `goal_<32 hex>` (new D128 kind `goal`, registered in DECISIONS + `scripts/ids-check.mjs`), saved in the
  hero (`stable.goals`, phone only). Fields: kind, target ref (item id / moment), amount, unit, optional date or period,
  created time, version, version start, state (`active`, `paused`, `done`, `skipped`), pinned.
- **Progress = logged work since the current version started** (no retro pay for history, typed position edits never
  count). Edit bumps the version: raising the target keeps progress, **lowering it restarts the count** from the edit;
  pause freezes the deadline display; skip archives. None of these ever costs anything. A deleted title marks its
  **open** goals `skipped` (never overwrites `done`; rule 4: ids never re-keyed). Nothing is hard-deleted once a reward
  is claimed.
- **Reward: card 4.** Recommended: measured goals pay once (`goal:<hex>`; per-period goals `goal:<hex>:<week>`), only
  with a **minimum amount of logged work** since the version start and **at most a few rewarded goals per RPG week**
  (exact minimum, cap and amount: candidates on the numbers card); custom goals pay nothing. Editing a done goal never
  pays again. The pay uses a **new C05 event class "personal goal"** (ledger class `GOAL`, not the `QUEST` fallback),
  which is part of the G05 approval on card 1.
- Hobby moments only: **no prayer or fitness goals** (C04, G09 privacy; their own rules stay in P4-15/P4-16).
- Privacy: goal names live in the hero file, which the cloud hero row carries for the web and Claude to read (like the
  titles already there); never in logs or error texts (`Redact`). Nothing goes to the public repo.

### 3.6 Game master (S17, G14)

- **A proposal, never authority.** The game master's output format has fields only for: quest wording, a choice of
  quest key **from today's validated eligible pool**, and showing an **existing** P5-01 choice that is already open (the
owner confirms it there; the GM never creates choices or branches, D170/D171). No fields for XP, gold, items,
  targets, tiers, claims, unlocks or the save. A validator rejects anything outside the pool, bounds or the P5-01 wall
  (`visibleStory()`; media frontier = logged progress only). Rejected → the plain template wording.
- **Card 5** decides what runs: recommended **local game master now** (template lines that can name visible story facts
  and current titles; €0, no network), AI version later through the one financial gateway (C02, AM-02, G07 envelope),
  with P6-04. "AI now" would need an approved G07 envelope (rule 14) and would send title names and visible story text
  to a provider (an outside-data privacy step). The GM never sends notifications and stays silent at bedtime, quiet hours
  and driving.

### 3.6b Story links (O23, D173)

- Quests, raids and goals pay no story; story entitlements stay P5-01's (event refs only). O23 here = the GM may name
  visible story facts, and the bar shows the owed-chapter count.
- D173 "short scene for big ones": proposed P5-02 triggers = a cleared weekly raid and a finished measured personal goal
  (each its own entitlement ref, P5-01 `sent:` kinds); level-ups stay out (too frequent). Exact list confirmed with the
  P6-01 literary plan; nothing written before P5-01 is built.

### 3.7 Save, sync, IDs

- New hero fields: `stable.assign`, `stable.goals`, `stable.questsFrom`, game-master switch. Hero JSON stays
  phone-written (rule 6); `RewardRound.mergeRemote` keeps them as phone-only bookkeeping; the cloud hero row carries them
  read-only, the web and Claude change nothing (no web or Supabase change).
- Backup format: next free number at build time (+1); exact round trip; older app refuses the new format. Automatic safety
  backup before the first switch-over (P4-14b pattern, fail-closed).
- New D128 kind `goal`. Quest/raid id shapes unchanged.

### 3.8 Inherited cases (C11 A15)

| Case | Covered by | Evidence at build |
|---|---|---|
| B28-T01 exact threshold, unknown estimate, no fake near miss | 3.1 | unit: threshold = 0 left, estimated length "about", unknown length no number |
| B28-T02 class/difficulty change, goal edits, offline sync, past claims, duplicates | 3.2, 3.5 | favourite/Cozy switch mid-day leaves assignment; goal edit after done pays nothing; late log pays once |
| B28-T03 quiet hours, empty state | 3.1, 3.3 | calm-mode rendering test; no eligible pick → no quests, no claims |
| B29-T01 busy day, one hobby, no active titles | 3.3, 3.4 | busy-day tap; one-hobby raid clears (if card 3 = B); empty state |
| B29-T02 replacement, midnight/game-day, completed title, offline claims | 3.2, 3.3 | replaced key never pays; 03:59 vs 04:01 log; finish mid-day; late log |
| B29-T03 historical snapshots, raid eligibility, no duplicates | 3.2, 3.4 | old days/weeks byte-identical after update; restore older backup; duplicate rounds pay once |

## 4. Risk label, split and review route

Too broad to review safely as one (C11 A16). Proposed children, in this order:

The kit labels P5-02 RISKY. Labelling two children LOW-RISK is a **risk reclassification**, an owner stop (rule 19):
it is asked on its own card line (card 1), not assumed.

- **P5-02a next reward bar** (3.1): read-only display, no hero or backup change (pin and Home switch are device display
  settings) → proposed **LOW-RISK** (2 internal reviewers, grouped
  emulator check, combined phone test). Could run early, right after Phase 4 sign-off, without P5-01 (story count added
  later).
- **P5-02b saved adaptive quests, raid and personal goals** (3.2–3.5, 3.7): new hero fields + backup format + new id kind
  → **RISKY** and touches IDs/save format: 2 internal reviewers + one external ChatGPT review + targeted emulator run with
  the core set + short owner phone test (D165). Owner numbers card (simulations) before activation.
- **P5-02c game master** (3.6): needs P5-01 built; local only → LOW-RISK unless it adds saved state beyond a switch.

## 5. Acceptance criteria for the later builds (executed evidence each)

1. Bar: every candidate shows unit, amount and confidence; unknown length shows no number; threshold exact; pinned goal
   wins; calm mode and reduced motion honoured; bar adds no reward or claim.
2. Assignments written once; later hobby / favourite / Cozy / title changes never alter a saved day or week.
3. Switch-over: every day and week before `questsFrom` keeps its exact old result and ids; nothing repays, nothing lost
   (save with 35 open days incl. a `two` quest, a raid week across the update, clock set back, zone change, restore of
   an older backup with claimed quests after it: rebuilt from claims, at most 3 + 1 per day; older app with new keys pays
   nothing more).
4. Replace / skip / busy day: no gold, XP, streak or HP change; replaced key never pays; replace not rerollable; done
   slots locked; replacement counts only logs after it.
5. One-hobby, empty and busy days behave as 3.3/3.4; no quest needs variety; one session never finishes two paying
   slots; late assignment uses start-of-day state or the old fixed size; until the numbers card, targets and pay are
   exactly today's.
6. Late, offline and 03:59/04:01 logs count for their own game day once.
7. Goals: progress only from logged work since the version start; lowering a target restarts the count; minimum work
   and weekly cap hold; measured goal pays once (per period for weekly goals); custom pays nothing; deleted title → open
   goals skipped, done stays done; no prayer/fitness goals.
8. Game master output with any reward/save field, an ineligible key or a locked fact is rejected; AI path absent or
   behind the gateway with €0 default.
9. Backup round trip exact; older app refuses; safety copy before switch-over; web/cloud unchanged and read-only.
10. All six inherited cases reported one by one with their evidence.

## 6. The owner's choices (cards)

1. **Approve these rails** (saved assignments with a switch-over, adaptive sizes and rewards as candidates for a later
   numbers card with today's sizes and pay until then, replace/skip/busy day without penalty, one paying quest per hobby
   a day, no forced variety in daily quests, the new "personal goal" reward class, the a/b/c split **including the
   reclassification of P5-02a and P5-02c to LOW-RISK**).
2. **Where the next reward bar shows:** Hero only / Hero + a Home switch, off by default (recommended) / Hero and Home on.
3. **The weekly raid's "different hobbies" rule:** keep 3 / adapt to the hobbies you have going, max 3 (recommended) /
   drop it (time only).
4. **Do personal goals give rewards:** none / measured goals once, custom goals none (recommended) / all goals.
5. **Game master:** local templates now, AI later behind the budget (recommended) / none until Phase 6 / AI now.

## 7. Risks and open points

- Adaptive sizes need good history; a new or returning owner gets the old fixed sizes until 28 days exist.
- Tier reward numbers stay open until the simulation and numbers card (G05); the build can ship with today's pay.
- Boss-loot "next" depends on length metadata quality (P4-04); unknown stays unknown.
- The game master's quality without AI is limited to templates; that is deliberate (€0, no spoiler risk).

## 8. Order and dependencies

P4-17 accepted (C06 slice) → P5-02a could start (owner GO). P5-01 built and accepted → P5-02b (owner GO; numbers card
before activation) → P5-02c. P5-03 (first win, combos, streak tiers) follows P5-02.

## 9. Design check (one fresh-context reviewer, before the owner cards)

21 findings (5 high, 10 medium, 6 low). All taken in this version: frozen legacy quest pool + unknown key closes the day
+ `questall` counts saved keys (§3.2); quest eligibility is its own rule, car stays in (§3.3); one paying slot per moment
(§3.3); today's sizes and pay until the numbers card, floors (§3.3); goal anti-farming: work since version start, lowered
target restarts, minimum work, weekly cap, per-period ids (§3.5); older-backup rebuild from claims, 3 + 1 cap (§3.2);
start-of-day/week state for late assignment (§3.2); `assign` vs `quests`, trimming (§3.2); `questsFrom` as day/week
keys through the `markTime` floor (§3.2); switch-over week closing rule (§3.2); new C05 class "personal goal" (§3.5,
card 1); D173 triggers (§3.6b); series goal deferred (§3.5); risk reclassification on card 1 (§4); done slots locked,
replacement counts after it (§3.3); favourite preferred, O23 (§3.3, §3.6b); boss/XP measures and round timing (§3.1);
goal-name privacy (§3.5); done never overwritten (§3.5); AI-now needs G07 + privacy, GM shows only existing P5-01
choices (§3.6).
