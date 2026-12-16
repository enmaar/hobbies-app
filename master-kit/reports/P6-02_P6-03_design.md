# P6-02, P6-03 design: story readers, cinematic scenes and celebration presentation (early, paper only)

**Status:** EARLY DESIGN (paper only), written 2026-12-15 by the roadmap planning thread; picks marked (D198) were made
by Claude under the owner's standing D198 rule and can be changed by the owner before the build. Build needs the
dependencies integrated and its own GO (D198: approval of this plan = build GO after the batch before it merged).
**Gates:** P6-02 G06, G14, G16; P6-03 G06, G15. All stay OPEN. **Contracts:** C01, C05, C06, C11 (+ C09 for P6-03:
not used, no background work). **I-rows (consumer):** I03 (canon), I04 (encounter/stage/chapter entitlement), I05
(companion identity), I08 (vault entitlement + reveal/visibility). **Inherited cases:** B40-T02 (primary, P6-02);
supporting clauses of B28, B30, B31, B33, B35, B38, B39, B40, B41, B48 checked at build (C11 A15).
**Amendment:** AM-02 (P6-02 PAID CONSUMER; P6-03 potential paid consumer, cached-content reader).
**Kit files read** (Drive, sha256 equal to MANIFEST): `prompts/P6-02.md`, `prompts/P6-03.md`, `specs/NARRATIVE_AND_WORLD.md`,
`specs/ART_DIRECTION_BIBLE.md`, `specs/ANDROID_UX_AND_QUALITY.md`, `specs/AUDIT_CORRECTIVE_CONTRACTS.md`,
`DECISIONS_AND_GATES.md`, `registers/INTEGRATION_ACTIVATION.md`, `registers/ORIGINAL_ACCEPTANCE_CASES.md`.
**D-numbers:** D249–D254 (this file); builds on D170–D174, D184–D188, D241 (panel script, `P6-01_P6-04_design.md`).

## 1. Goal
Give the owner a calm place to read what he earned: the story as a novel and as a full-colour manga of the same
scenes, with short local cinematic moves, and make reward reveals feel special (anticipation, then the reveal, and a
full scene for real encounter wins), while rewards stay owned the moment they are earned and nothing ever shows while
driving or at bedtime.

## 2. What exists today
- `story/Story.kt` `visibleStory()` (only read path), unlock records, nodes with `assets` (opaque picture ids); no reader.
- `rpg/Celebrate.kt`: `BigMomentOverlay` (full-screen, tap to skip, still card when Android "Remove animations" is on),
  `QuietMoment` (still top card), `Fanfare` (generated sounds), house crossfade. `ui/fx/Fx.kt`: `Motion.systemOff`,
  `driving` (drive mode 4 h), `nightOrDriving`, `celebrationNow` (night and driving win). `ui/fx/Transitions.kt`.
- `ui/screens/BossDefeated.kt`: local boss-defeated screen (the "generic immediate win").
- Vault: P5-03b design (D184): entries `vault:<rewardId>`, waiting/ready/revealed/revoked, four levels Secret/Hint/
  Preview/Full, reveal actions carry the restore generation; D187 car → wait in vault; D188 bedtime → wait until morning.
  Not built yet.
- Picture library (`pictures/`) and queue (`generation/`); paid pictures only via the owner-run lab route (D192).

## 3. Design
### 3.1 Same-scene prototype first (P6-02a, G14, VDES-10)
One synthetic scene (made-up hero and realm), 4–6 panels, drawn in the three kit styles (colour seinen, vertical
manhwa, painterly graphic novel) through the lab route and journal (C02), plus the matching novel page. The owner
compares on the phone (Hobbies Test, manual import) and picks style and layout (D251). No reader code before that pick.
Paid: D250. Free first step: local mock panels to prove the reader layout.

### 3.2 Readers (P6-02b)
- **Novel reader:** unlocked chapters per arc and the main story, in canon order; scalable text (follows the app text
  size), saved reading position, chapter list without locked titles (counts only), replay of anything unlocked,
  ordinary export as plain text of unlocked chapters only.
- **Manga reader:** panels from the node's `panels` script (D241) in its order; dialogue and captions are drawn by the
  app as text over the picture (D253), so text scales, is spell-checked by the validator, and TalkBack reads the
  caption/alt text in panel order. Pinch zoom, tap to hide UI, Back returns to the same panel.
- **Missing art:** a node unlocked with pictures pending shows its text and a calm "picture on its way" frame; when the
  picture lands it appears in place (no second unlock, no new entitlement). Offline: everything already stored shows.
- **Cadence (consumer only):** 20 % manga checkpoints, boss stage panel sequences and the full chapter per genuine
  encounter are separate `sent:` entitlements produced by P5-06/P5-07 (I04); one entitlement → one unlock record →
  shown once as "new", always readable after. Overlapping triggers (20 % and a stage at the same log) stay two
  entitlements; art may be reused (crop), the entitlement is not merged. True finish policy follows G16.
- **Cinematic sequences:** local only: pan/zoom over panels, fades, light particles (`Fx`), optional soft sound from
  `Fanfare` (sound setting respected), always a Skip button; with Remove animations or Reduced motion the panels show
  still. No narration audio, no per-frame generation, no new paid call when replaying.
- **Hero-versus-boss:** at the win the local `BossDefeated` screen shows at once; the personalised victory picture is a
  queued boss job (earned, priority 1 per D154) shown later in the chapter.
- **Spoilers:** no future chapter title, character or boss name in lists, previews, file names, notifications or
  accessibility text (wall + fixed placeholders).

### 3.3 Celebration presentation (P6-03)
- **Reveal flow:** opening a vault entry starts at its level (Secret/Hint/Preview) and steps up with each tap to Full;
  "later" and "leave" are equal buttons; "reveal all" exists; the vault never opens itself (D184).
- **Show once (D254):** an entry is marked revealed when Full is first displayed (also if the animation is skipped);
  interrupted before Full = it stays ready and shows again; revoked entries never show. Uses P5-03b's reveal call
  with its restore generation, so a reveal from before a restore is ignored. **Reward never depends on viewing.**
- **Encounter wins:** if the encounter chapter is ready, "Watch the scene" plays its cinematic (3.2); else the generic
  local win plus "chapter on its way". Story-linked items never above the wall level (generic placeholder).
- **Effects:** existing `Fx`, `Fanfare`, light haptics (existing vibration switch, `ui/fx/Feedback.kt`; system silent respected). Intensity per D252.
- **Car and bedtime:** unchanged D187/D188: nothing presents while drive mode is on or at bedtime; entries wait. The
  FQ10 passenger/parked request stays recorded and unbuilt: it needs a G15 physical-safety proof and its own card. No
  notifications are added (so nothing can leak on the lock screen); no background work (C09 not needed).
- **Accessibility:** Remove animations always wins over app settings; reveals readable by TalkBack without spoilers.

### 3.4 Save, sync, money
- No save-format change in either batch: reading position and "seen" marks for chapters are device display settings
  (D253; kept in the story package's own device-local store with opaque ids only, never in `PortableSettings`, the
  backup or the online row; lost on a new phone, the chapters are not); vault reveal state belongs to P5-03b; panel script came in P6-01a.
- No sync: story and vault stay phone-only (D170, D184 strips the vault from the online row).
- Paid: only P6-02a prototype pictures and the later chapter pictures (queue, journal, G07 envelope). Readers and
  celebrations never trigger generation (AM-02); missing pictures wait in the queue.

## 4. Build split and risk
| Part | What | Risk (D144) | Review | Owner stop |
|---|---|---|---|---|
| P6-02a | same-scene prototype (lab route), mock reader layout | LOW-RISK | 2 internal | D250 money; D251 style pick (G14) |
| P6-02b | novel + manga readers, cinematic player, missing-art states | LOW-RISK | 2 internal | combined phone test |
| P6-03 | reveal flow, show-once, encounter scene hook, effects | LOW-RISK | 2 internal | D252 taste; G15 approval; combined phone test |

**Combine (D199, D249):** P6-02b and P6-03 are one build: the same cinematic player, `Fx` layer and Hero/vault
screens; each keeps its own ACs. Kit labels both RISKY; under D144 neither changes a backup format, migrates, signs or
releases. Reclassify at once if the build needs a format change. The P6-03 reveal writes the vault state in the hero
save (through P5-03b's call), so the combined PR is owner-merged (D198 (3)), not auto-merge labelled.

**Depends on designs not yet approved:** P5-06 and P5-07 (`P5-07_design.md`; encounter, stage and chapter
entitlements, boss art: I04), P5-08/P5-09 (`P5-08-10_design.md`; companion identity in panels: I05), P5-13 (visibility versions for I08), P5-05 (hero look version in panels). Also
P5-03b and P6-01a built. Assumed: each entitlement has a stable derived id and maps to a story class.

## 5. Acceptance criteria and evidence
1. B40-T02: skipped and revisited chapters, reading offline, unavailable art, every unlocked story reachable.
2. Same scene, three styles shown side by side on Hobbies Test; identities and reading order match the script.
3. Text readability: largest app text size, TalkBack reads panels in order, no locked name in any accessibility text.
4. Overlapping 20 % / stage / chapter triggers give separate entitlements; one unlock each; no duplicate chapter after
   restore, catch-up or late picture.
5. Missing art: pending frame, then picture appears in place; no second unlock or job.
6. Cinematic: Skip works; Remove animations → still panels; no sound with sound off; replay sends no job.
7. Vault: show once; interrupted reveal shows again; reveal before restore ignored; revoked never shows; reward
   unchanged whether viewed or not (hero JSON equal except that vault entry's state/level, which lives in
   `rpg_state.json` per P5-03 §3.4: XP, gold, items, claimed and ledger identical).
8. Drive mode or bedtime: no presentation; entries wait; no notification posted.
9. Emulator sections `readers`, `celebrate` (one targeted run for the combined build) + core set.

## 6. Decisions
| D | Question | Pick | Type |
|---|---|---|---|
| D249 | Combine P6-02b and P6-03 into one build | yes, each keeps its ACs | small (picked under D198) |
| D250 | Money for the same-scene manga prototype. A: local mock panels only (no real comparison). B: small paid prototype (3 styles × 4–6 panels) under a G07 envelope from the €40 lab account, amount on the card from measured P4-10 cost per picture. C: skip, choose style from words. **Recommended B** | **answered B; envelope D515 €12** | OWNER CARD: money |
| D251 | Manga style and layout, after seeing the prototype: colour seinen / vertical manhwa / painterly; vertical scroll or pages. **Recommended: vertical scroll (phone-first); style picked from the samples** | **answered 2026-12-16: B vertical manhwa, vertical scroll** | OWNER CARD: taste |
| D252 | Celebration feel. A: calm (short reveal, scene only on "Watch"). B: full (anticipation build-up, encounter scene starts by itself, Skip always). C: ask each time. Plus quiet hours beyond bedtime: wait in the vault like bedtime (recommended) or still card as today. **Recommended B + wait** | open | OWNER CARD: taste |
| D253 | Reading position, "seen" marks, dialogue text | device display settings, no save change; dialogue drawn as app text over pictures | small (picked under D198) |
| D254 | When an entry counts as revealed | when Full is first shown (skip included); interrupted = shows again | small (picked under D198) |

## 7. Traceability
| Clause / case / row | Section |
|---|---|
| Written + full-colour manga, same canon, no narration (O23, A34, S40) | 3.2, D241 |
| 20 % / boss stage / encounter chapter cadence, true title policy (FQ03, G16, I04) | 3.2, AC4 |
| Same-scene prototype before reader (G14, VDES-10, Idea-A5) | 3.1, AC2 |
| Readability, reading order, skip, offline, missing art (B40-T02, S12, S22) | 3.2, AC1, AC3, AC5, AC6 |
| Generic immediate win, later hero-versus-boss art (Idea-A10) | 3.2 |
| Four-level anticipation, earned reveal, no forced consumption (O01, O06, O21, A14, A15, B35, FQ10, I08) | 3.3, AC7 |
| Driver safety, Remove animations, no notification leak (G15, C09, S23, S27, S32, B48) | 3.3, AC8 |
| Reward never depends on viewing (C05, B28, B31) | 3.3, AC7 |
| I05 companion identity in panels | §4 depends |

## 8. Design check
One independent reviewer (fresh context, code + kit checked) 2026-12-15: 4 findings (0 H / 1 M / 3 L); all taken:
F1 (M) AC7 "hero JSON equal" can't hold: the vault reveal state is in `rpg_state.json`; compare rewards, not the vault entry.
F2 (L) D253 storage made explicit: device-local, opaque ids, never in `PortableSettings`/backup/online row.
F3 (L) reveal writes hero save data: combined PR owner-merged (D198 (3)); haptics cite existing `Feedback.kt` switch.
F4 (L) P5-07 and P5-08-10 designs now exist (unapproved): cited.
