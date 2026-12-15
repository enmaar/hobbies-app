# P6-05, P6-06, P6-07 design: living world, regions and sanctuary (early, paper only)

**Status:** EARLY DESIGN (paper only), written 2026-12-15 by the roadmap planning thread; picks marked (D198) were made
by Claude under the owner's standing D198 rule and can be changed by the owner before the build. Build needs the
dependencies integrated and its own GO (D198: approval of this plan = build GO after the batch before it merged).
**Gates:** G06 (world / sanctuary visual approval, VDES-06 and VDES-07), G17 (companion lifecycle and sanctuary), G22
(world controls and building unlocks; a bounded prototype must be approved before the product renderer). All OPEN.
G07 only if paid world art is used (card D259).
**Contracts:** C01, C06, C11; AM-02 (any paid picture goes through the one gateway). **I-rows:** I07, I09, I12 (P6-05),
I09 (P6-06), I05, I06 (P6-07). **Inherited cases:** B27-T04, B41-T03 (P6-05); B40-T03 (P6-06); none primary for P6-07.
**Kit files read** (Drive, sha256 equal to `v1.1/MANIFEST.tsv`): `prompts/P6-05.md`, `prompts/P6-06.md`,
`prompts/P6-07.md`, `specs/NARRATIVE_AND_WORLD.md`, `specs/ART_DIRECTION_BIBLE.md`. Not read here (the build reads them):
`specs/AUDIT_CORRECTIVE_CONTRACTS.md`, `registers/INTEGRATION_ACTIVATION.md`, `registers/ORIGINAL_ACCEPTANCE_CASES.md`
(their repo summaries in `v1.1/CONTRACTS.md`, `INTEGRATION.md`, `ACCEPTANCE_CASES.md` were used).
**D-numbers used:** D128, D146, D151, D157, D187, D188, D198, D199; new D255–D260.

## 1. Goal
Turn today's single Hero picture into a small **living village**: the owned home in the middle, the hero and all active
companions moving in the HD-2D style drawn in code (D146), day and night, fictional weather, buildings and decorations
that come only from real achievements and validated story unlocks. Around it, **regions** themed on the owner's media
open up over time, with optional light walking and immediate shortcuts everywhere. A **sanctuary** shows every
completed companion, the memorial and the expedition history. The world is presentation only: it never pays, never
asks for chores, and every tracker action stays one tap away.

## 2. What exists today
- `rpg/LivingScene.kt` + `rpg/SceneMotion.kt` (P4-10m, D146): layered painted scene (sky, house, hero), parallax,
  depth-of-field, rays, fireflies, rim light, grade, vignette, calm rules (night, driving, Remove animations → still).
  Living look is **Hobbies Test only** (`ui/screens/HeroScene.kt` `HeroSceneChoice.allowed = IS_TEST`, Cinematic default).
- Painted assets in `app/src/main/assets/hero/` (`background/` 4 skies, `house/` 10 homes, `monk/` rig pieces).
- Home tier: `RpgState.home` (0..9), names in `rpg/RpgModel.kt` `Gear.homes`; bought in `rpg/RpgStore.kt`.
- Story unlock records `unlock:<…>` in phone-only `story.db` (P5-01, D170), the I09 producer.
- No village, regions, companions, sanctuary or world map exist. No ambient sound exists.

## 3. Design
**3.1 Renderer (P6-05).** Grow `LivingScene` into a `WorldScene`: a wide village strip (about 3 screens) with the same
layers (far sky, mid buildings, ground path, sprites, front foliage, light/particles). One frame clock only while on
screen (existing pattern); sprites are culled by viewport plus a margin; bitmaps decoded lazily from the picture library
(P4-11) with a small LRU cache; still frame for Motion Off, Remove animations, car and bedtime (D187/D188 calm). Hero
and companions are puppet rigs moved by code (D146, D151: AI frame sheets stay conditional). No 3D engine. A Test hook
spawns N synthetic entities (100/300/500) and reports frame time, culled count and "all reachable" for the smoke run.
**Accessibility:** every entity also appears in a plain list ("Who is here") with search; nothing is reachable only by
the canvas (C06, culling never hides ownership).

**3.2 World state (derived, not stored).** Buildings, decorations and regions are a **pure function** of data that is
already saved and restored: owned home tier (I07, plus the P5-05 house look pointer), validated story unlock records
(I09), achievement claims in `RpgState.claimed`, companion lifecycle records (I05). A versioned catalog in assets
(`world/catalog.json`, `version`) maps each place to its unlock condition. Catalog ids are D128 **derived** ids
`rgn:<slug>`, `bld:<slug>`, `dec:<slug>` (static, never saved, so no wire ID); the build registers the kinds in the D128
registry (`web/ids.js` `KINDS`, `scripts/ids-check.mjs`) and a slug is permanent (a renamed place keeps its slug). Result: restore, reinstall and offline
always rebuild the same world; nothing can be lost by a render bug; no backup format change, no sync change.
Cosmetic owner choices (scene look, ambience on/off, Home preview on/off) go into `UiPrefs` (backed up in
`extras.ui` without a format number, B12 pattern). `UiPrefs` is also the synced `prefs` row and an older build's
`normalized()` drops keys it doesn't know (`data/UiPrefs.kt:68`, `:114`; the v12 bump for `kobo` was needed because that
loss mattered): acceptable here only because every key is cosmetic and falls back to a harmless default; nothing that
counts as owned or earned goes into `UiPrefs`.
**3.3 Unlock rules (G22).** Places unlock only from real activity and validated story events (D260 card); never from
gold unless the owner picks that; walking, opening or visiting never pays (no reward code path takes a world event).
Locked regions show a neutral silhouette and no name or preview text (spoiler wall: names come from `visibleStory()`).
**3.4 Regions and light exploration (P6-06).** A map screen: central village plus media-themed regions (one per
switched-on moment family to start). Optional tap-to-walk moves the hero on a path; tapping an NPC or object shows a
short text card (P6-04 dialogue when present, local text otherwise). A shortcut bar (Log, Timer, Library, Hero, Stats)
is always visible; every destination is also a list row.
**3.5 Sanctuary (P6-07).** A region with areas per media family; each completed companion stands in its area; active
companions stay near the hero in the village. Search and filters (family, status: active, paused, finished,
caught-up, fallen, revived). Memorial gallery shows the P5-09 death panel and resurrection link; the original identity
is permanent. Expedition history reads P5-10 events (I06): read only, so rendering can never regrant a gift.
**3.6 Day/night, weather, sound.** Sky from the existing clock phases; weather is fictional, picked from a date seed
(no location, no network). Ambient sound is off by default and the first build ships none (D256); the kit's
"optional sound" stays an open, reported item for a later small part.
**3.7 Home preview + widgets (I12).** Home gets an optional small village strip (off by default, D257) with direct
shortcuts. P6-05 produces a pure `SceneManifest` (sky phase, home tier/look, visible companion ids, asset refs) for
P7-07 widgets; widgets read it and never trigger generation.
**3.8 Money and missing art.** Default world uses existing painted pieces plus code-drawn shapes and light (free). Any
new building/region/house art is a paid consumer through the one gateway with a G07 envelope (D259), mock pictures
first. Missing or pending art shows the code-drawn placeholder, never a blank or a crash.
**3.9 Privacy.** Region themes use moment families, never habit data; prayer and fitness never appear in the world.

**Depends on unwritten designs:** P5-05 provides the owned-house look pointer and house tiers (I07); P5-06 encounter
history; P5-08 companion rigs and identity; P5-09 lifecycle states incl. fallen/revived; P5-10 expedition events. If any
is missing, that part shows an honest "coming later" row and its acceptance stays open.

## 4. Build split and risk
| Part | What | Risk (D144) | Review | Owner stop |
|---|---|---|---|---|
| P6-05p | Bounded world prototype on Test (renderer, 300 entities, controls mock), no product screens | LOW-RISK | 2 internal | G22 prototype approval + world taste card D258 |
| P6-05 | WorldScene, village, catalog, day/night, Home preview, SceneManifest | LOW-RISK | 2 internal | G06 world visual approval, phone group test |
| P6-06+07 | Map, regions, light walking, sanctuary, memorial, expedition history | LOW-RISK | 2 internal | G22 (P6-06/07 controls and unlocks, approved separately per GATES), G06/G17 visual approval, phone group test |
P6-06 and P6-07 are **combined into one build** (D199 rule 4): same map/region screens, same renderer and catalog, both
read-only consumers. No part changes the save format, sync or IDs (derived state, §3.2), so no ChatGPT review; if a build
finds it must store world state, it stops and is relabelled (sync/save → ChatGPT; new backup format → RISKY).
Paid art (if D259 says so) is its own small part after the free world is accepted. The kit proposes RISKY for all
three; the LOW-RISK labels follow D144 and are recorded as a reclassification when the owner approves this design.

## 5. Acceptance criteria and evidence
1. Village renders on Hobbies Test with the hero, all active companions, owned home and decorations; synthetic 500
   entities: culled off-screen, every one reachable through the list; frame loop stops when off screen (Test hook counts).
2. Reduced motion, Motion Off, car and bedtime show a still frame; no sound ever in car or bedtime.
3. B27-T04 / B41-T03: old home tier and owned decor appear after restore of an older backup; day/night phases correct;
   car/night calm effects.
4. Restore and reinstall rebuild the identical world (same derived ids) offline; no network call per frame.
5. B40-T03: map and every region have text equivalents for TalkBack; all core tracker functions reachable without walking.
6. Locked region: no entry, no name, no preview; unlock appears only after the validated I09 event; it persists after restore.
7. No reward path takes a world event: walking, visiting, opening, sanctuary viewing give no XP/gold/items (unit test on
   the reward engine with world events).
8. Sanctuary lists hundreds of synthetic companions, searchable; fallen, revived, finished, caught-up states correct
   (I05); expedition history shown with no regrant (I06).
9. Missing art → placeholder; widget manifest produced and never queues a job (I12 fixture).
10. Unit tests green; emulator smoke sections `world` (P6-05) and `regions` (P6-06+07) plus the core set.

## 6. Decisions
| D | Question | Pick | Type |
|---|---|---|---|
| D255 | Split | P6-05p prototype, P6-05 product, then P6-06+P6-07 as one build | small (picked under D198) |
| D256 | Renderer | Extend `LivingScene`/`SceneMotion` in Canvas; puppet rigs; viewport culling; LRU decode; fictional seeded weather; no sound files in first build | small (picked under D198) |
| D257 | World state | Derived from saved data + static catalog `rgn:/bld:/dec:`; cosmetic choices in `UiPrefs`; Home preview off by default | small (picked under D198) |
| D258 | World look and controls (VDES-06/07, G22 controls) | A: side-scrolling HD-2D village strip + illustrated map, tap-to-walk optional (recommended). B: illustrated map only, no walking. C: free 2.5D top-down walking with joystick | OWNER CARD: taste |
| D259 | World art spending | A: free first (existing painted pieces + code-drawn), paid pack later on its own G07 card (recommended). B: small lab-route art pack (houses/regions) with the prototype under a new envelope. C: never paid art for the world | OWNER CARD: money |
| D260 | Building/region unlock rule (R13, G22) | A: only real achievements + validated story events (recommended). B: A plus optional gold for cosmetic variants of already unlocked places. C: gold purchase of buildings | OWNER CARD: G22 economy |

## 7. Traceability
| Clause / case / row | Section |
|---|---|
| Renderer, hundreds of entities, culling, offscreen drain, reduced motion (P6-05) | 3.1, AC 1–2 |
| Old house ownership, day/night, restore; B27-T04, B41-T03; I07 | 3.2, AC 3–4 |
| Customizable AI houses prospectively, G22 no assumed gold | 3.3, 3.8, D259, D260 |
| Home small preview, shortcuts; I12 | 3.7, AC 9 |
| Regions, locked/spoiler, light movement, no grind; B40-T03; I09 | 3.3–3.4, AC 5–7 |
| Sanctuary, memorial, expeditions, no idle rewards; I05, I06 | 3.5, AC 8 |
| House gallery, shelves, book library, card gallery, garden, vault, observatory kept or equivalent | each a `bld:` place in the catalog opening a screen: house/card galleries = P6-08, book library = Library tab, vault = P6-03, observatory = Stats/P6-10, garden = decor only; an equivalent needs G06 approval |
| AM-02 one gateway; offline fallback | 3.8 |

## 8. Design check
One independent reviewer (fresh context, code + kit checked) 2026-12-15: 5 findings (0 H / 2 M / 3 L); all taken:
F1 (M) `UiPrefs` is synced and older builds drop unknown keys: limited to cosmetic keys, stated (§3.2).
F2 (M) G22 says P6-06/07 are approved separately: added to the P6-06+07 owner stop (§4).
F3 (L) new kinds `rgn`/`bld`/`dec` registered in the D128 registry; slugs permanent (§3.2).
F4 (L) kit's preserved places and optional sound traced explicitly (§3.6, §7).
F5 (L) kit RISKY → D144 LOW-RISK recorded as a reclassification at design approval (§4).
