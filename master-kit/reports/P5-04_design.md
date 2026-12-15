# P5-04 design: the universal hero creator and identity reference sheets (early, paper only)

**Status:** DESIGN APPROVED 2026-12-14 23:17 UTC (D191–D194, §6). DESIGN (read-only, paper). Owner "Yes" 2026-12-14 23:02 UTC in the project
thread to the coordinator's offer "Say 'yes' if you want the P5-04 plan started meanwhile" (P5-02b PR #54 still open,
P5-03 design approved D184–D188, PR #55 merged). No code, fixtures, builds, tests or spending. The **build waits** until
P5-03 is accepted and merged (kit dependency), and needs its own owner GO.
**Branch:** `claude/project-thread-w4hr5x` from `integration` `1845fb0`.
**Gates:** G06 (art and system-specific visual approval: VDES-03 hero / creator session) and G11 (universal hero, class
conversion; the class mapping itself was already decided in D157). Both stay OPEN. G07 (spending) is needed for P5-04b only.
**Contracts:** C01, C06, C11, plus C02 / I14 (AM-02: P5-04 is a PAID CONSUMER). **Integration row:** I02 (consumer of
the P4-16 fitness strength stages; stays PENDING, §3.6).
**Inherited case:** B27-T01 (all legacy classes and migration; fallback and preserve original art).
**Kit files read** (Drive, sha256 checked against `v1.1/MANIFEST.tsv`, all equal): `prompts/P5-04.md`,
`specs/AUDIT_CORRECTIVE_CONTRACTS.md`, `specs/ART_DIRECTION_BIBLE.md`, `specs/PROGRESSION_AND_FEATURES.md`,
`DECISIONS_AND_GATES.md`, `registers/ORIGINAL_BATCH_CROSSWALK.md`, `registers/ORIGINAL_ACCEPTANCE_CASES.md`,
`registers/INTEGRATION_ACTIVATION.md`. Nothing from the kit is copied here; this file names its rules by ID.
**Design check:** 1 independent reviewer (7.4/10, 10 findings); all taken (§8).
**D-numbers:** D191–D197 reserved for P5-04 (D182–D183 = P5-02b, D184–D190 = P5-03).

## 1. Goal in one paragraph

Let the owner make **one universal hero of their own**: describe him (or her) in words, give him a personality and a
relationship to the owner (FQ08 H1), pick one of a few painted candidates, and approve an **identity reference sheet**
(stable ID + version: face, body, proportions, colours, clothes, views). From then on every picture of the hero
(Hero scene, portrait, later cards, boss victories, manga, P5-05 wardrobe and evolution) is made from that sheet, so he
always looks like the same person. Nothing earned is touched: XP, level, gold, gear tiers, home, perks, claims, the
class title and the old class looks all stay exactly as they are (D04, D30, D157). Making the hero pays nothing and
gives nothing. Until the new hero's pictures are approved and stored on the phone, the painted Monk (or the chosen
class look) stays, so the Hero screen never goes blank, offline or not.

## 2. What exists today (checked on `integration` `1845fb0`)

- **Hero file** (`rpg/RpgModel.kt` `RpgState`): `heroClass` (one of KNIGHT, MAGE, THIEF, PALADIN, MONK, or null),
  `name`, `perks` (7 perks, 19 ranks), `home`, gear from history. Phone is the only writer (rule 6); the online row
  `rpg/hero` is the same JSON minus the ledger (`Ledger.forCloud`). Web and the Claude connector read it.
- **D157 / P4-14b:** the class bonus is replaced by a favourite hobby (+20 %) from the owner's pick (`stable.favs`); the
  class stays as a kept title and **look**; changing the look writes `stable.looks` (`LookMark(at, cls name)`, last
  `MARKS_KEEP` kept) and sets `heroClass`. Unknown names never break the hero.
- **Hero art** (`rpg/HeroArtAssets.kt`, `HeroArt.kt`, `LivingScene.kt`, P4-10m D146): painted pieces in app assets:
  4 backgrounds, 10 houses, and only the **Monk** has a folder (`body_a..d`, `weapon_0..9`, `anchors.json` with fist /
  elbow / cuff points). Other classes fall back to the simple drawn hero. The living scene moves the pieces in code
  (puppet / rig + HD-2D effects, D146).
- **Art look and model:** D151 approved the painted HD-2D look of the P4-10 lab and `gpt-image-2.5-flare` medium
  (about 2 US cents per image in the compare run). P4-10 scored identity consistency 88 / 100 (proven); sprites 58
  (conditional).
- **Picture library** (P4-11, D152): `library.db`, content-addressed blobs, ownership / reveal / download state apart,
  READY pictures never deleted; backed up and restored exactly (P4-12, D153 era); private box for sensitive data
  (P4-12b, D159).
- **Generation queue + money** (P4-13a, D154): jobs with a logical key that already has an **identity version** field
  (`GenWire.identityVersion`, "empty until Phase 5"), the financial journal and one gateway. `finance/routes.json`
  holds only **free mock routes** approved; the OpenAI route is listed but `approved: false`. **Today the paid route
  runs only in the GitHub `lab` workflow** (P4-10); the phone queue runs mock routes only. P4-13a F04 (DEFERRED) is a
  mandatory fix before **any remote download** to the phone is switched on.
- **Money rules** (D132): CREATION ceiling €100 (usable €95), OpenAI hard limit $100 / month set by the owner.
- **Fitness strength stages** (P4-16, D162): `habit:fitness:muscle:v1:<n>`, private (P4-12b box), the I02 producer;
  consumer P5-04 / P5-05.
- **Story canon** (P5-01, D170–D173): chapters reference the hero; canon has its own version (`canonVersion`).

## 3. Proposed design

### 3.1 The creator (phone, Hero tab)

A calm, three-step screen reached from Hero › **Your hero** (never shown in the car moment, at bedtime or in quiet
hours; no notification ever points to it):

1. **Describe** – free text (up to 600 characters) plus optional guided chips (build, face, hair, skin, clothing
   colours, age look "adult"). Mature, non-sexual, original (Art Direction Bible, non-negotiable identity); a short local
   check refuses empty or too-long text and names of real people / brands (local word list, no AI). References: see card
   D193.
2. **Personality and relationship (H1)** – pick a temperament (for example calm, cheerful, stern, curious) and a role
   toward the owner (mentor, companion, friendly rival, protector) or write one line. Stored now; used later by dialogue
   (P6-04, G21) and story wording (P5-01). It changes no numbers.
3. **Preview and confirm** – a few **candidate portraits** (default 4) → owner picks one (or "none, try again", bounded
   by the envelope) → the app makes the **identity sheet** from that pick → owner checks the sheet side by side with the
   candidate and confirms. Only a confirmed sheet becomes an approved identity version.

Accessibility: every picture has a text label from the description ("your hero, front view"), large text works, all
buttons ≥ 48 dp (`Ds.kt`), reduced motion respected. Cancel is always possible; nothing is lost on cancel (§3.4).

### 3.2 Identity record (new hero-file data, P5-04a)

A new field in `RpgState`, `identity: HeroIdentity` (encoded only when used, like `ledger`):

- `id` = `hid_<32 hex>` (new minted D128 kind; made once at the first draft, never re-keyed or re-made).
- `versions`: append-only list of `IdentityVersion` { `v` (1, 2, …), `createdAt`, `state` DRAFT → CHOSEN → APPROVED, or
  CANCELLED / RETIRED; `description`, `personality`, `relationship`; `candidates` and `sheet` = picture-library asset
  ids with SHA-256; `provenance` (route id + version, model, prompt template version, journal intent ids, quality
  profile); `approvedAt` }. Versions are never deleted (gallery of earlier versions, ART bible: "never change identity
  reference silently; preserve prior version gallery").
- The **active identity** = the newest APPROVED version whose sheet pictures are READY in the library. No active
  identity = class look as today.
- `spec` (structured, per version, ART bible "Identity reference records"): proportions and height scale, palette and
  materials, clothing / equipment base, expression, age look (adult) and maturity, allowed and prohibited deviations,
  sprite scale / pivot / transparency for the scene figure, portrait and card crop rules, canon and spoiler frontier
  (P5-01 `canonVersion`), licence / provenance, and the versioned prompt-template id. Pictures alone never define the hero.
- A changed description later = a **new version** (v2) with its own sheet; v1 stays and can be shown again.
- **What the Hero screen shows** is a separate pointer `identity.shown` (`null` = the class look, as today; else
  `<v>`). Switching it is display only: it never changes `heroClass`, `stable.looks` (which stays the pure class history,
  D155 / G11 provenance), the favourite hobby or any number, and it runs **no** mark flow or reward round (no
  `markTime` / zone move). Switching back to the Monk = `shown = null`, so the same-class no-op of `withLook` can't trap
  the owner. It needs no class: a hero without a class (`canMark` false) can still be created and shown.
- **Older app versions** never see the field (the new backup format is refused by older readers; the phone is the only
  writer and can't be downgraded in place); if they ever did, they would ignore it and show the class art, since
  `heroClass` is unchanged.
- **Nothing enters the ledger and no claim is made:** creating, approving or switching a hero pays nothing (no retro
  grant). XP / gold / gear / perks are byte-for-byte the same before and after (B27-T01 fixtures).
- **Online row (D194, owner: "Also web and Claude"):** the identity record (description, personality, relationship,
  spec, versions, sheet asset ids + SHA-256, no picture bytes) is part of the online hero row, so web and the Claude
  connector can read it; they never write it (rule 6). Pictures never go online (P4-11 rule). The web reads it as text
  only (no hero JSON round trip through JavaScript, rule 6).
- **Cloud replace never wipes it** (design-check F1): `SyncEngine` replaces the phone's hero with the online row on
  profile recovery / "hero elsewhere", and `RewardRound.mergeRemote` takes unlisted fields from remote. Both keep the
  **local** identity when the online `id` matches (or the online row has none or an older version list), exactly like `HeroBook.keepLedger`, with
  a checked copy first; a different online `id` is shown to the owner, never silently taken. AC 5b.
- **Backups:** the identity is part of the hero file, so it is in every backup; the sheet pictures go through the P4-12
  picture backup. This adds a field the old reader doesn't know, so it is a **new backup format** (next free number at
  build time; P5-02b and P5-03 take the next ones) with the usual older-format refusal and automatic backup before the
  first write (D158 pattern).

### 3.3 The sheet (what gets made)

Per approved version, from one chosen candidate, made through the gateway with the identity text + the chosen portrait
as the image reference: **portrait (head and shoulders), full body front, side, back, a three-quarter "scene" figure on
a transparent background** (for the living scene), and a **card crop**. Six pictures, each checked for size, type and
SHA-256 by the library. Exact poses / views are the VDES-03 taste session (owner sees real pictures before approval).

In the living scene the new hero is shown as **one whole-body figure moved in code** (breathing, sway, light, shadow,
D146 effects) at the Monk's place and scale. Split limbs with anchors, weapon tiers, armour and evolution art per tier
belong to **P5-05** (wardrobe and visual evolution). Until then, gear stays visible as names and numbers in the gear list
and the old Monk weapon pictures stay with the Monk look.

### 3.4 Cancel, retry, restore, offline (no duplicate hero, no double pay)

- Every paid job uses the P4-13a logical key with `identity id + version + candidate / sheet slot + try ordinal`. The
  same key = the same job forever: a retry after a crash, a restore or a reinstall finds the existing job and never pays
  twice. A deliberate "try again" by the owner = next ordinal = a new job, counted against the envelope.
- **Cancel** before any paid job: the draft becomes CANCELLED, nothing else changes. Cancel after jobs were sent: the
  money already reserved / spent stays in the journal (a game restore never rewinds spending, rule 14); pictures that
  arrive later are kept as owned candidates of the cancelled version (never deleted), not shown.
- **Restore** of a save that has the identity: it comes back as it was; library pictures are matched by asset id +
  SHA-256, so an approved hero comes back exactly.
- **Restore of an OLDER save made before the hero existed** (design-check F2): the restored save has no `hid_`, and the
  library rows follow the restored manifest. So a restore must not mean "make and pay again". The phone keeps a small
  **identity anchor** outside the game save (like the money journal, a game restore never rewinds it): `hid`, approved
  versions, sheet SHA-256s, pack manifest. After such a restore the Hero screen offers **"Bring back your hero"**, which
  re-attaches the identity from the anchor and the stored pictures (or the re-imported pack) with the **same `hid`**; a
  new `hid` is minted only if the owner explicitly taps "Make a new hero". On the paid side the lab journal also
  deduplicates by `hid` + version + slot, so a re-run of the same version never pays again. AC 2b.
- **Attempts:** a job may be charged up to twice (D154: two paid tries per job, `t<attempt>` in the key). The guarantee is
  "the same logical job never starts a third paid try and never becomes a second job"; not "exactly one charge".
- **Offline / pictures missing / BROKEN:** the class look (Monk) is shown with a small "your hero's pictures are on their
  way" note on the Hero screen only; never an empty scene.
- **Model or style switch later:** no silent regeneration; approved pictures stay forever; a new look = a new version on
  the owner's tap (ART bible, "no silent regeneration after model or style switch").

### 3.5 Where the pictures come from (card D192)

Today only the `lab` workflow can make paid pictures. Two routes:

- **A, lab route now (recommended):** the phone keeps the draft and exports it **age-encrypted** (never as a plain
  workflow input, design-check F4: this repository is public, so workflow inputs, logs and artifacts are readable by
  others); the owner starts one `lab` run (like P4-10) with that file; the run decrypts it only inside the job, makes the
  candidates (a second run makes the sheet) through the same gateway and journal, scans its own log for description text
  (fails if found), and uploads the result pack **encrypted** to a key only the phone holds. The owner imports the pack
  on the phone; the app first copies it into app-private staging (so a slow Drive-backed file is never read under the
  library lock), decrypts it and checks every SHA-256 against the pack's manifest. No remote download to the phone, so
  F04 is not triggered; no live Supabase change. Needs the owner's approval of the `openai-flare-medium` route (today
  `approved: false`) with re-read prices. More taps for the owner, nothing new on the server.
- **B, in-app route:** the phone sends the job to a server gateway (new Supabase function holding the key, live
  journal), and downloads the result. Smooth, but it needs a live Supabase change (rule 8), the F04 fix, an approved
  OpenAI route and its own RISKY batch first. It will be needed anyway for bosses, companions and cards (P5-07, P5-08,
  P5-12), so the recommendation is to plan it as its own batch before P5-07 and let P5-04 use route A.

Either way: nothing paid before an owner-approved **G07 envelope card** for P5-04b with re-read prices. Proposed size
(for that card, not approved here): 4 candidates + 6 sheet pictures, at most 2 "try again" rounds of candidates and 1
sheet retry → at most 24 jobs, up to 48 paid tries (D154). Sheet requests carry the chosen portrait as an image input,
so they cost more than D151's text-only price. Expected spend about €1–2; proposed envelope **€5** from CREATION; the
gateway reserves each request's worst case before sending, so the envelope can never be passed.

**What leaves the phone:** only the description and the spec text (and, for the sheet, the chosen candidate picture) go
to OpenAI through the gateway; never personality / relationship, names of the owner, hobby titles or any other data
(hobbies-privacy-guard, FQ05).

### 3.6 Fitness strength stages (I02)

P5-04 does **not** consume I02 (a disposition for the owner on card 1, D191). The muscular evolution is visual evolution and belongs to P5-05 (it needs the sheet
first). P5-04 only proves the sheet can be the base for it (body proportions recorded in the sheet). I02 stays PENDING;
strength stages keep counting privately (P4-16, D162), nothing is granted twice or back-dated.

### 3.7 Contracts and safety

- **C01:** design only now; P5-04a and P5-04b each need their own GO; taste approval (G06 VDES-03) before activation.
- **C02 / I14 / AM-02:** every paid request, retry and fallback through the one gateway; no provider client or key in the
  app; widgets never trigger generation; spending only inside an approved envelope.
- **C06:** P5-04a ships the producer (identity record + creator on mock pictures) switched off in the real app until the
  owner approves real pictures; no claim of a delivered hero before the sheet is approved.
- **C11:** each inherited clause traced (§7); no acceptance by mapping alone.
- **Rules 4–6:** no re-key of old ids; no reward change; phone the only writer; the identity JSON never round-trips
  through JavaScript.
- **Privacy (rule 16):** the public repo gets the generic creator code and mock fixtures only; never the owner's real
  description, personality text or the approved pictures' prompts. Fixtures use made-up heroes.

## 4. Proposed split (A16) and risk

| Part | What | Risk (D144) | Review | Owner |
|---|---|---|---|---|
| **P5-04a** | identity record, creator screens, look switch, mock pictures in Hobbies Test, legacy fixtures, cancel / retry / restore, new backup format, online row strip | **RISKY** (new backup format) | 2 internal + **ChatGPT** (save format) | phone test |
| **P5-04b** | G07 envelope card → real candidates + sheet via route A (or B) → VDES-03 taste approval → activation | **LOW-RISK** code (pack import) but **paid**; reclassify if route B | 2 internal + **ChatGPT** (it writes identity versions and imports asset ids into the save, rule 19) | envelope card, taste card, short phone test |

**Before any P5-04a code: a VDES-03 creator-layout card** (G06; kit "creator UI alternatives", design-check F6): three
free mock layouts of the same creator, made in code with existing art (character-centric, scene-centric,
progression-centric), shown to the owner as pictures; the owner picks or combines one (D195). The flow in §3.1 is the
content every layout must hold, not the chosen look.
**Picked (D195, owner 2026-12-15 00:35 UTC):** B scene first (hero in the Hero world, steps in a bottom sheet with
step chips) plus C's "Earlier heroes" row on the last step (class look, earlier versions, new).

Order: P5-03a → P5-03b → P5-04a → P5-04b (all change the save; never two at once, rule 18).

## 5. Acceptance criteria and evidence (for the builds)

1. **B27-T01:** fixtures for every legacy class (Knight, Mage, Thief, Paladin, Monk), no class, a P4-14b save with
   favourite + looks + Cozy marks, and a save with a high level: after migration and after creating a hero, XP, level,
   gold, gear tiers, home, perks, claims, ledger, favourite and class title are equal; old looks still selectable;
   Monk art and fallback still shown when chosen or when pictures are missing.
2. One `hid_` per save forever: create → cancel → create again, restore mid-creation, reinstall + restore, double tap:
   never two ids; same logical key → same job, no second journal intent, at most two paid tries (D154).
2b. Approve hero → restore a save from before the hero → "Bring back your hero" re-attaches the same `hid` and sheet from
   the anchor; no new job, no new journal intent; a new `hid` only after "Make a new hero".
2c. Switch shown hero → Monk → hero: `heroClass`, `stable.looks`, `markTime`, XP, gold unchanged; no reward round.
3. Version history: v1 approved → v2 made → v1 still in the gallery and selectable; approved pictures never deleted.
4. Older app reads a save with an identity look → shows the class art, no crash; older backup format refused cleanly
   by the old reader rule; new reader restores old formats.
5. Online row carries the identity text (D194) and no picture; web / connector show the hero's name, description and
   personality read-only.
5b. Profile recovery / cloud replace / `mergeRemote` with an older or missing online identity keeps the local identity byte-for-byte
   (B04b-style read-back fixture); a different online `id` is shown, not taken.
5c. Route A: the lab log and artifacts contain no description text in clear (log scan + encrypted pack test).
6. Offline / missing / BROKEN picture → class look + note; never empty; no picture ever fetched in the car, at bedtime
   or by a widget.
7. Creator hidden in car / bedtime / quiet hours; no notification; TalkBack labels and large text checked.
8. P5-04b: every paid request has a journal record; totals reconcile with the OpenAI usage page within €0.10 (P4-10
   rule); envelope never exceeded; owner approves the sheet before activation.
9. Emulator: core set + a `P5-04` smoke section (mock creator flow, restore, look switch). Unit tests green.

## 6. Owner decisions (cards)

| Card | Question | Recommended | D |
|---|---|---|---|
| 1 | Approve the P5-04 plan and split (04a RISKY, 04b paid), incl. the new `hid_` ID kind (D128 registry) and moving the I02 muscle look to P5-05? | Approve as proposed | D191 |
| 2 | How are the hero pictures made? | Lab route now, in-app later (own batch before P5-07) | D192 |
| 3 | What may the creator use as a reference? | Words + app art only (no personal photos) | D193 |
| 4 | Who may read the hero's description and personality? | Phone only (recommended); owner chose **also web and Claude** | D194 |

**Owner answers 2026-12-14 23:17 UTC:** "Approve as proposed", "Lab route now, in-app later", "Words + app art only" = D191–D193; card 4 first "Phone only", then changed by the owner (23:18 UTC, card asked again) to **"Also web and Claude"** = D194.

D195 = VDES-03 creator-layout card (before P5-04a code); D196–D197 reserved (G07 envelope card, sheet taste approval /
activation in P5-04b).

## 7. Traceability (C11 / A15)

| Item | Where in this design |
|---|---|
| Prompt: owner description + approved references, personality / relationship (H1) | §3.1, card D193 |
| Prompt: whole-hero identity across portrait / sprite / card / manga, stable version | §3.2, §3.3 |
| Prompt: legacy class state and cosmetics without overwrite | §3.2, AC 1, D157 |
| Prompt: accessible creator preview / confirm, offline fallback | §3.1, §3.4, AC 6–7 |
| Prompt: I02 only with approved policy | §3.6 (not consumed; P5-05) |
| Prove: stable identity tests, cancel / retry / restore no duplicate, old appearance kept, Test art approved before activation | AC 1–4, 8 |
| B26 economy | no number changes (§3.2) |
| B27 gallery / old cosmetics | old looks kept (§3.2); full wardrobe P5-05 |
| B40 Monk story | canon keeps working; identity version available to story (P5-01, P6-02) |
| B41 companion / home | not in scope (P5-08, P6-05) |
| B44 ascension / aura | not in scope (P6-11) |
| A23, Idea-A4 | universal hero + visible evolution base (§1, §3.3); evolution P5-05 |
| FQ08 H1 | §3.1 step 2 |
| Prove: creator UI alternatives | VDES-03 layout card D195 before P5-04a code (§4) |
| G06 VDES-03, G11 | layout card D195 + P5-04b taste card; class mapping already D157 |

## 8. Design check

One independent reviewer (fresh context, read the code and the kit files): **7.4 / 10**, 10 findings, **all taken** into
this version: F1 cloud replace / `mergeRemote` keep the local identity (§3.2, AC 5b); F2 identity anchor + "Bring back
your hero" after an older-save restore (§3.4, AC 2b); F3 separate `identity.shown` pointer instead of `stable.looks`
(§3.2, AC 2c); F4 route A encrypted in and out, log scan, staging copy, route approval (§3.5, AC 5c); F5 structured
`spec` block (§3.2); F6 VDES-03 creator-layout card before code (§4, D195); F7 attempts and envelope maths (§3.4, §3.5);
F8 ChatGPT review for P5-04b, `hid_` kind on card 1 (§4, §6); F9 I02 disposition on card 1, classless hero (§3.2, §3.6);
F10 cards with real alternatives and "what leaves the phone" (§3.5, §6). Per rule 25 no second review of the paper
design; the builds get their own reviewers.
