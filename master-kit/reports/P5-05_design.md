# P5-05 design: the wardrobe and the hero's visual evolution (early, paper only)

**Status:** DESIGN APPROVED 2026-12-14 23:59 UTC (D200–D203, §6). DESIGN (read-only, paper), design-checked (§8). Owner "Both" 2026-12-14 23:42 UTC in the
project chat to the coordinator's offer to plan P5-05 and P5-06 ahead. No code, fixtures, builds, tests or spending. The
**build waits** until P5-04 is accepted and merged (kit dependency); under D198 (5) approving this design is the build GO
for P5-05a once P5-04b is merged.
**Branch:** `claude/project-thread-dvxcon` from `integration` `9436a28`.
**Gates:** G06 (VDES-03 hero / equipment / wardrobe session) and G11 (visual milestones, house / wardrobe, fitness
muscularity). Both stay OPEN. G07 (spending) only for P5-05b.
**Contracts:** C01, C06, C11; C02 / I14 for the paid part. **Integration rows:** I07 (producer: hero appearance and
owned house tier), I02 (consumer: fitness strength stages from P4-16).
**Inherited cases:** B27-T02 (unlocked / locked choices and purchases; old cosmetic changes no power or currency),
B27-T03 (missing asset, no destructive replacement; optional stances / auras gated).
**Kit files read** (Drive, sha256 checked against `v1.1/MANIFEST.tsv`, all equal): `prompts/P5-05.md`,
`specs/AUDIT_CORRECTIVE_CONTRACTS.md`, `specs/PROGRESSION_AND_FEATURES.md`, `specs/ART_DIRECTION_BIBLE.md`,
`DECISIONS_AND_GATES.md`, `registers/ORIGINAL_BATCH_CROSSWALK.md`, `registers/ORIGINAL_ACCEPTANCE_CASES.md`,
`registers/INTEGRATION_ACTIVATION.md`. Nothing from the kit is copied here; rules are named by ID.
**D-numbers:** D200–D204 reserved for P5-05 (D196–D197 = P5-04b, D198 = hands-off builds, D199 = speed rule, D205–D209 = P5-06).

## 1. Goal in one paragraph

One **Wardrobe** page on the Hero tab shows, for weapon, armour and home: what you own, what you wear now and what comes
next, with the real requirement (gear pieces, level, gold) and a gold savings goal for the next home. The hero you made
in P5-04 **visibly grows**: new weapon and armour tiers, fitness strength stages and big achievements each get a
**whole new picture of the same hero** (not an old weapon pasted on). Every look you ever had stays in a **transformation
gallery** and can be worn again; wearing an older look changes nothing you earned (power, gold, tiers, claims). Nothing
is overwritten or made again by itself. Real AI houses are P6-05; here the 10 painted homes get the same
own / current / next / wear-older treatment.

## 2. What exists today (checked on `integration` `9436a28`)

- **Gear is derived, not bought:** weapon tier = gear pieces (`shards`) against `Gear.shardSteps` (10 tiers); armour
  tier = `(level − 1) / 3` (10 tiers); names per class in `HeroClass.weapons` / `Gear.armor`. Only the **home** is
  bought: `Shop.home` → `gold − homeCost[home]`, `home + 1`, ledger id `shop:home:<n>` (SPEND). No undo exists.
- **Art:** only the Monk has painted pieces (4 armour bodies a–d by tier band 0–2 / 3–5 / 6–8 / 9, 10 weapons with
  anchors), 10 painted houses, 4 skies; other classes use the drawn hero. Living scene moves the pieces (D146).
- **Looks:** `stable.looks` = class look history (D157); P5-04 adds `identity` with an `identity.shown` display pointer
  (D191) and a whole-body figure per approved identity version.
- **Fitness:** strength stages `habit:fitness:muscle:v1:<1–5>` at 4 / 12 / 26 / 52 / 104 **final met weeks**
  (`FitnessRules.kt` `finalMet`), plus the third-visit bonus `bonus3` per week; all claims live only in the P4-12b private
  box (`FitnessStore`), private XP (D162). D162 (d) left "may the build change reach AI art" to a P5-04/05 FQ05/G09
  decision (card D202). The I02 producer.
- **Weapon tier is not monotonic:** it is computed from the current `shards` (`RpgEngine.kt:493`) and a surprise Undo can
  lower shards (`Surprises.kt`). Armour uses `level`, which follows the D30 highest-level floor on stable rounds.
- **Home purchase:** `shop:home:<n>` is a ledger **SPEND** entry, not a claim (SPEND is outside the reward set and never
  in `claimed`); `buyHome` also queues a "New home!" big moment (`RpgStore.kt:330`).
- **Next reward bar** (P5-02, D178) already measures units to the next gear tier / home gold; the wardrobe reuses it.

## 3. Proposed design

### 3.1 The Wardrobe page (Hero tab › Wardrobe)

Three rows (Weapon, Armour, Home), each a horizontal strip of the 10 tiers:

- **Owned** = the highest tier ever reached: a `wardrobe.peak` marker per slot (weapon from shards, armour from the
  floored level, home from purchases), raised only after the source can no longer be undone (the next reward round after
  the surprise undo window); it never goes down, so a worn look never flickers away.
- **Owned** tiers show their art (the hero picture for that tier if one exists, otherwise the painted / drawn piece).
- **Current** tier is marked "your power"; the **worn** look is marked "wearing" (they can differ, §3.2).
- **Next** tier: its name, the exact requirement in clear units ("12 more gear pieces", "level 22", "1 400 gold, you have
  980: 420 to go") from the P5-02 measures; unknown stays unknown, never a made-up estimate.
- **Locked further tiers:** a dark silhouette and "locked"; no generated preview of a future look (a preview would cost
  money and spoil the surprise; truthful and spoiler-safe by construction). *(Claude pick under D198.)*
- Home row: **Buy** button for the next home (the existing `Shop.home`, unchanged price and ledger id). Weapon / armour
  have no Buy (they come from real activity, as today).

Accessibility: text label per tile, ≥ 48 dp, large text, reduced motion. The page and its Buy button are hidden in the
car moment and at bedtime (the build adds the same gate the Hero shop row uses and proves it, AC 12).

### 3.2 Power and looks are separate (B27-T02)

New hero-file record `wardrobe` (encoded only when used):

- `shown`: per slot (`weapon`, `armor`, `home`, `aura`, `stance`) the worn look, or `null` = "follow my power" (default,
  today's behaviour). Any owned look may be worn; a look you don't own can't be chosen (checked on write and on read:
  an invalid pointer falls back to `null`).
- `looks`: append-only list of evolution looks (§3.3), each `{ id = wlk_<32 hex>, trigger, at, identityV, assets +
  SHA-256, state }`; never deleted.
- Wearing a look writes only `wardrobe.shown`: no ledger entry, no claim, no `markTime`, no reward round, no change to
  `heroClass`, `stable.looks`, gold, shards, level, tiers or perks. Effective stats are computed exactly as today and
  ignore `wardrobe`.
- `heroClass` keeps deciding the old painted look when no P5-04 identity is shown (B27 fallback).

### 3.3 Visual evolution (whole hero, made once, never by itself)

An **evolution trigger** is a stable event: the `wardrobe.peak` weapon tier or armour band rising (§3.1, so an undone
surprise never starts a paid job), a fitness strength stage (I02, §3.5) or an approved big achievement (D173 list). When the phone first sees a new trigger after
`wardrobeFrom` (activation time), it creates one **evolution job** for the active identity version: logical key
`evo:<hid>:<identityV>:<trigger id>` (P4-13a key + try ordinal). Same trigger = same job forever: restore, reinstall,
retry or a second phone never make it twice.

The picture is the **whole hero** from the P5-04 sheet in the gear of that moment (current weapon tier, armour band,
strength stage). How many pictures that means (and so the cost) is card D201.

- **No automatic overwrite:** a new look appears in the gallery with a calm "new look ready" note on the Hero page. If
  the owner wears "follow my power", the scene switches to it; if the owner pinned an older look, the pin stays.
  *(Claude pick under D198.)*
- **No regeneration:** a model or style switch never remakes old looks; an identity v2 (P5-04) starts its own looks
  from the triggers reached after v2's approval; v1 looks stay wearable.
- **Missing / pending / broken picture** fallback chain: newest READY look → P5-04 scene figure → painted Monk / class
  art → drawn hero. Never an empty scene; never fetched in the car, at bedtime or by a widget.
- **After a restore** of an older backup the looks made since are missing from the save, but their jobs and pictures are
  still in the job store and library. When the phone sees the trigger again it **re-attaches** the READY picture by its
  job key: no new job, no new paid try (C05 recovery of later artifacts).
- Triggers reached **before** activation are not back-filled one by one: activation makes **one baseline look** for the
  current gear (FQ04 "start at current progress"), without a celebration. Later triggers each get their own look and a
  small big-moment.

### 3.4 Home purchase: lock, balance, undo, restore

- One write per purchase inside the existing `RpgStore.update` transaction (double tap = one purchase; the second sees
  the new `home` and the next price). Not enough gold → "You need X gold", nothing written (as today).
- **Undo:** for 2 minutes after a purchase, "Undo" sells the home back, unless any other gold was spent since (another
  purchase, pack or freeze); then it is refused with a short reason. Undo writes a ledger **CORRECTION** entry
  `shop:home:<n>:undo` linked to `shop:home:<n>`, `home − 1`, gold back; `goldEarned` is unchanged (a refund is not
  income) and the pending "New home!" big moment is removed if not yet shown. A later re-buy writes the ledger ref
  `shop:home:<n>:b2` (next ordinal; a ledger-ref rule, not a claim). *(Part of card D200, because it adds a compensation
  rule to the C05 contract.)*
- **Restore:** an older backup restores the older home and gold exactly (the ledger is in the save, D139); worn looks
  that the restored save doesn't own fall back to `null`. The game restore never rewinds the money journal (rule 14).

### 3.5 Fitness strength look (I02 consumer)

Strength stage `n` claimed after `wardrobeFrom` → one evolution trigger → one look with a more muscular build
(proportions bounded by the P5-04 `spec`). Exactly once per stage; a stage already claimed at activation only sets the
baseline build (no celebration, no retro grant). A missed week (D162) never takes a look away. The third-visit bonus
(`bonus3`) is a reward, not a look: it makes no picture.

**Privacy (FQ05 / G09, card D202):** fitness-triggered look records (trigger, stage, date) live **only in the P4-12b box**,
never in the hero file. The hero file's `wardrobe.shown` may point at such a look only by its opaque `wlk_` id.
**Owner D202 ("Also web and Claude"):** the picture maker gets body-shape words only (never gym, visits, weeks or dates),
and the online row keeps the worn-look pointer, so web / Claude may show the stronger look; the trigger, stage and dates
still never leave the box.

### 3.6 Auras and stances (B27-T03, gated)

Optional cosmetic extras drawn **in code** (no paid pictures): a soft aura (glow / particles, D146 style) and a stance
(pose variant of the rig). Earned only by existing real milestones (for example the last armour band or a 30-day streak
tier D186; not fitness, which stays private), never bought, never stats, reduced motion turns them still. Whether to
have them at all is card D203; their exact look is the VDES-03 taste session.

### 3.7 House (I07 producer)

The Home row is the I07 producer: `wardrobe` + `home` give "owned house tier, worn house look" with a version
(`wardrobe.v = 1`). P6-05 (AI residences) and P6-08 (museum) are the consumers; the scene, the four skies and the hero
widget (`HeroWidget.kt`, which reads `state.home` today) show the **worn** house; until then the painted houses are shown. Old houses stay
wearable; buying a new home never removes the old picture.

### 3.8 Sync, backup, older apps

- `wardrobe` is a new hero field → **new backup format** (next free number at build time, after P5-03 / P5-04), older
  reader refuses it cleanly, automatic backup before the first write (D158 pattern). Pictures go through the P4-12
  picture backup.
- Online row: worn-look pointers and owned tiers go online (web / Claude read only, rule 6), the fitness look's opaque
  pointer included (D202); its trigger, stage and dates never do (§3.5). Cloud replace / `mergeRemote` keep the local `wardrobe.looks` like `keepLedger` (P5-04 F1 pattern).
- An older app ignores `wardrobe` and shows today's class art.

### 3.9 Pictures and money (P5-05b)

Same route as P5-04 (D192): lab route now, encrypted in and out, pack import on the phone; nothing paid before an
owner-approved **G07 envelope card** (D204) with re-read prices. Only the identity spec text and the sheet picture leave
the phone (plus body-shape words if card D202 allows them); never fitness visits, dates or stages, hobby titles or personal data.

## 4. Proposed split and risk

| Part | What | Risk (D144) | Review | Owner |
|---|---|---|---|---|
| **P5-05a** | Wardrobe page, `wardrobe` record, wear older looks, home Undo, evolution triggers + jobs on mock pictures, fitness baseline (box), auras / stances in code (if D203), I07 producer, new backup format | **RISKY** (new backup format) | 2 internal + **ChatGPT** (save format, `wlk_` ids) | phone test |
| **P5-05b** | G07 envelope → real evolution pictures via lab route → VDES-03 taste approval → activation | LOW-RISK code, **paid** | 2 internal + **ChatGPT** (imports asset ids into the save) | envelope card, taste card, short phone test |

Order: P5-04b → P5-05a → P5-05b. Never two save-format batches at once (rule 18).

## 5. Acceptance criteria and evidence (for the builds)

1. **B27-T02:** every legacy class + no class + P5-04 hero: wear each owned tier → XP, level, gold, shards, tiers, perks,
   claims, ledger byte-equal; a locked tier can't be worn (UI and write check).
2. **Purchase:** double tap → one purchase; not enough gold → nothing written; Undo within 2 minutes → exact gold back,
   `goldEarned` unchanged, linked CORRECTION entry, "New home!" moment gone; Undo after 2 minutes or after a pack /
   freeze / other purchase → refused; buy again → `:b2` ref; restore before / after.
3. **B27-T03:** missing / broken / pending picture → fallback chain, never empty; no old picture deleted or replaced.
4. One job per trigger forever: restore, reinstall, retry, double event → same key; at most two paid tries (D154).
   Restore an older backup → the look is re-attached from the job store with no new job. A surprise Undo that lowers
   shards → no weapon trigger, owned tiers unchanged.
5. Identity across transformations: every look references the active identity version and its sheet SHA-256.
6. Pinned older look stays when a new look arrives; "follow my power" switches.
7. Baseline at activation: one look, no celebration, no back-fill; later triggers one look each.
8. **I02:** (a) a strength stage reached after activation → one look, once, no retro look for earlier stages; (b) the
   third visit of a week pays its `bonus3` once and makes no look; missed week → nothing removed.
8b. Privacy: the hero file, the online row and the web / connector fixtures contain no fitness trigger, stage, week or
   date (only an opaque `wlk_` pointer); provider requests carry body-shape words only (D202).
9. Next tier text equals the P5-02 measure; locked tiers show no picture or name of a future look beyond the next.
10. Older app and older backup format behaviour; online row per D202; cloud replace keeps local looks.
10b. I07: a worn older house shows in the scene under all four skies and in the hero widget; restore keeps ownership.
12. Wardrobe page and Buy hidden in the car moment and at bedtime.
11. Emulator: core set + a `P5-05` smoke section (wear old look, buy + Undo home, mock evolution job). Unit tests green.

## 6. Owner decisions (cards)

| Card | Question | Recommended | D |
|---|---|---|---|
| 1 | Approve the P5-05 plan and split (05a RISKY, 05b paid), incl. the `wlk_` ID kind and the home Undo rule (2 minutes, ledger CORRECTION linked to the purchase)? | Approve as proposed | D200 |
| 2 | How many new hero pictures as he grows? (money + look) | A: a whole new picture at every upgrade he reaches (10 weapon, 4 armour, 5 strength, big achievements; about 20–25 over the years, about €1–2 in total). B: armour + strength + achievements only, weapon swapped by code (about 12; differs from the kit). C: no new pictures, code only (differs from the kit). Recommended A | D201 |
| 3 | Fitness look: may the build change go to the picture maker, and may web / Claude see it? (privacy) | Picture maker yes, as body-shape words only (never gym, visits or dates); web / Claude no, phone only | D202 |
| 4 | Earned auras and stances (drawn in code, free)? (look) | Yes, a few, earned by real milestones | D203 |

**Owner answers 2026-12-14 23:58–23:59 UTC:** D200 "Approve as proposed", D201 "A: every upgrade", D202 **"Also web
and Claude"** (not the recommended option: shape words to the picture maker and web / Claude may show the fitness look;
records stay in the box), D203 "Yes, a few, earned".

Claude picks under D198 (small rules, no money / privacy / taste), listed for the owner: locked tiers as silhouettes,
no future preview; a pinned older look is never replaced; "owned" = highest tier ever reached.
D204 = the P5-05b G07 envelope card (later).

## 7. Traceability (C11 / A15)

| Item | Where |
|---|---|
| Prompt: whole generated hero with weapon / armour, level / achievement / fitness evolution | §3.3, §3.5, D201 |
| Prompt: owned / current / next gear, requirements, gold savings | §3.1 |
| Prompt: cosmetic vs effective stats, previous looks, transformation gallery | §3.2, §3.3 |
| Prompt: optional aura / stances | §3.6, D203 |
| Prompt: original asset access kept | §3.3 fallback, AC 3 |
| Prompt: house tiers + cosmetic ownership preview; AI residences P6-05 | §3.1, §3.7 |
| Prove: purchase lock / balance / undo / restore | §3.4, AC 2 |
| Prove: identity across transformations, no overwrite or regen | §3.3, AC 4–6 |
| Prove: upcoming preview truthful and spoiler-safe | §3.1, AC 9 |
| Prove: fitness visual once | §3.5, AC 8, 8b |
| B27-T02, B27-T03 | AC 1, AC 3 |
| B28 next milestones | §3.1 reuses P5-02 measures |
| B38 / B39 trophy room, journal | gallery entries carry date + trigger for P6-08; no new history screen |
| B44 late cosmetics, ascension | auras / stances only; ascension P6-11 |
| I02, I07 | §3.5, §3.7, AC 8, 10b |
| G06 VDES-03, G11 | D201 / D203 cards + P5-05b taste card |

## 8. Design check

One independent reviewer (fresh context, read the code and the kit files): **7.4 / 10**, 12 findings, **all taken**:
F1 fitness looks only in the box, opaque pointer, online strip (§3.5, AC 8b); F2 provider question added to card D202;
F3 card D201 now offers kit-compliant A and labels the deviations, with picture counts; F4 strength stages are final met
weeks, AC 8 split (§2, AC 8); F5 `wardrobe.peak` monotonic owned tiers, weapon triggers after the undo window (§3.1,
§3.3, AC 4); F6 + F7 Undo as a linked CORRECTION, `goldEarned` unchanged, clear refusal rule (§3.4, AC 2); F8 re-attach
after restore (§3.3, AC 4); F9 I07 consumers P6-05 + P6-08, worn house in skies and widget (§3.7, AC 10b); F10 armour
from the floored level (§2, §3.1); F11 car / bedtime gate as AC 12; F12 Undo rule named on card D200. Per rule 25 no
second review of the paper design; the builds get their own reviewers.
