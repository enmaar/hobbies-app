# P5-08, P5-09, P5-10 design: companions (creation, motion, lifecycle, expeditions) (early, paper only)

**Status:** EARLY DESIGN (paper only), written 2026-12-15 by the roadmap planning thread; picks marked (D198) were made
by Claude under the owner's standing D198 rule and can be changed by the owner before the build. Build needs the
dependencies integrated and its own GO (D198: approval of this plan = build GO after the batch before it merged).
**Depends on:** P5-08: P5-05, P5-06, P4-10 (accepted, D146/D151). P5-09: P5-08. P5-10: P5-09, P5-03.
**Gates:** G06 (VDES-05 companion motion, VDES-07 sanctuary/memorial), G17 (lifecycle, animation, expeditions), G05
(P5-10 gifts). All stay OPEN; G07 for paid art. **Contracts:** C01, C05, C06, C11; C02 via AM-02 (P5-08/09 are paid
consumers). **I-rows:** I05 (P5-08/09 producers: identity, lifecycle, scene requests), I06 (P5-10: expedition, specialty,
gift). **Inherited cases:** B41-T01 (P5-09: inactivity/break, evolution lifecycle, no punishment), B41-T02 (P5-10: gift
cap/undo, no extra currency); P5-08 has no primary case.
**Kit files read** (Drive, sha256 equal to MANIFEST): `prompts/P5-08.md`, `prompts/P5-09.md`, `prompts/P5-10.md`,
`specs/ART_DIRECTION_BIBLE.md`, `specs/PROGRESSION_AND_FEATURES.md` (§5 companions), `specs/AUDIT_CORRECTIVE_CONTRACTS.md`,
`registers/ORIGINAL_ACCEPTANCE_CASES.md`, `registers/INTEGRATION_ACTIVATION.md`. Not read: `DECISIONS_AND_GATES.md`,
`ORIGINAL_BATCH_CROSSWALK.md` (each build reads its B27/B38–B41/B48 clauses first). Kit rules named by ID only.
**D-numbers:** D215–D224.

## 1. Goal
Every title the owner starts gets its own original creature that walks with the hero, grows through a few forms as
the title progresses (same creature, never a different one), and really moves (code-driven puppet, D146). When a
title is truly finished the companion settles for good in a sanctuary; only an explicit, confirmed Abandon makes it
fall (a dramatic scene, a permanent memorial), and resuming brings the same companion back. While the owner really
plays, reads or watches, companions go on small automatic expeditions and bring back bounded gifts. No feeding, chores,
fusion, punishment or grinding.

## 2. What exists today
- No companion or pet code. Title statuses incl. Abandoned / Caught up / Finished (`data/Model.kt`), runs per title
  (`rpg/Runs.kt`, D68), stable rewards and `claimed` (`rpg/StableRewards.kt`, `RpgModel.kt`), audit ledger (D139/D140:
  class "companion" reserved), surprise Undo by stored log id (`rpg/Surprises.kt`, P5-03 first win).
- Motion: `rpg/SceneMotion.kt`, `LivingScene.kt`, `ui/screens/HeroScene.kt` (puppet pieces + HD-2D effects, Cinematic
  look D146, frame loop only on screen, CALM/OFF). Hero pieces + anchors: `rpg/HeroArtAssets.kt`.
- AI frame sheets are conditional (P4-10: 58/56); D151 keeps motion as code-driven puppet pieces.
- Queue/gateway with category `companion` (priority 2, D154), picture library, mock routes only on the phone.
- Story: `story/*` (P5-01, D170–D174) with SCENE entitlements (D173) that can wait for art.
- Hero UI sections: `ui/screens/HeroSections.kt`. D128 kinds in `data/Ids.kt` (no companion kinds yet).

## 3. Design
**Record and IDs (D215).** One companion per title, for all runs: id `cmp:<item>` (derived D128 kind `cmp`), so
restore, replay or a second device can never make a second one. Stored in the hero file (`stable.companions`, omitted
when empty, phone only writer, rule 6): born at, body plan, trait seed, name (local name list + owner rename), identity
version, asset ids per form, highest form reached, `life` event list (empty until P5-09). The online hero row carries it
as plain data (no picture bytes); web and Claude only read it. New derived kinds `cmp`, `evo`, `cml`, `exp` go into all
three kind lists (`data/Ids.kt:72`, `web/ids.js:57`, `supabase/functions/hobbies-mcp/ids.ts:58`) and the golden cases
in P5-08a (repo only; any connector redeploy is a rule 8 owner step). Prompt input is spoiler-safe traits from media type and
genre; whether the title name may go in is card D223.

**Forms and rollout (D216).** Forms are reached at locked progress fractions of the current run (count from card
D222; final form only at true FINISH, caught-up handling per P5-06/G16). Event id `evo:<item>:<form>`, keyed per
title, not per run: a replay never pays or plays an evolution twice. Evolutions give an art entitlement and a local clip,
no currency (C05). A form once reached stays (an undone FINISH brings the companion back
to the hero in the form it had). Rollout uses `companionsFrom`: titles already active get their companion at the form matching current
progress, with earlier forms marked baseline (no clip, no reward, no burst of jobs beyond the current form).
Legacy finished titles: card D221.

**Motion (D217).** Each companion is a set of painted transparent pieces (body, head, limbs or wings, tail) on one of a
few rig templates (four-legged, bird, serpent, floating spirit, small two-legged) with anchors, moved in code: idle,
walk, sleep, jump, signature. That is the kit's "approved articulated equivalent", with real limb motion, never a
floating still. Evolution clip = local code cinematic (glow, light swirl, crossfade between the two forms with the same
markings and palette, skippable, about 3 s); no video generation. All active companions appear around the hero; past a
screen limit they rotate in and a "+N" chip opens the full list (all accessible). Offscreen: frame loop stops. CALM =
slower; OFF / Remove animations = still pose. Driving: still, clips wait in the vault (D187); bedtime: sleep pose, clips
wait until morning (D188). Tap = detail sheet: form, history, signature button, Talk slot (pending P6-04).
**Proof first:** P5-08p builds the rig in Hobbies Test only with 2 body plans (free code-drawn pieces, then a few lab
pictures under an envelope) for the VDES-05 card D222, before any product renderer (prompt: physical proof + approval).

**Missing art.** Free local first: a code-drawn creature per body plan, coloured from the trait seed. Pending form art
shows the previous form's pieces with a glow; later art fills in once (job entitlement = `evo:` id).

**Lifecycle (D218, P5-09).** Paused, inactive or on a break: nothing happens (B41-T01). Abandon on the phone shows a
confirmation naming the companion; Cancel changes nothing. An Abandoned status that arrives by sync, web or connector
does not kill: the companion waits and the phone asks next time. Confirm writes `cml:<item>:<n>` (fell) and, for the
first fall only, a SCENE entitlement (a story trigger in C03 order, `StoryRules.triggers`: hero event first, then
`sent:` on the title arc after `storyFrom`; undone event = trigger not live = entitlement withdrawn) (colored manga death scene, pending; P6-02 fulfils; local fallback:
still pose, dimmed, short template text). The memorial entry is permanent and never removed (only restoring a save from before the fall shows that save). Undo in the snackbar
window marks the event undone (no memorial). Resume (status back to Current/Up next/Paused) writes the next ordinal
(revived), same `cmp` id, first revival gets a special story SCENE entitlement; repeats reuse earlier scenes, so no art
farming. A death scene that arrives after revival is shown in memorial history only; nothing re-kills. True FINISH: final
form, moves to the sanctuary (archived but owned); a replay brings it back to the hero in its final form. Sanctuary =
Hero section with paged areas by media type (presentation P6-07). Nothing earned is ever taken.

**Expeditions and relationships (D219, P5-10).** Only a genuine log (exactly `Surprises.eligible`, `rpg/Surprises.kt:63`:
PLUS/TIMER with progress, as P5-03) can start an expedition: id `exp:<log id>`. The outcome (which companion, specialty, gift) is a deterministic roll seeded
by that id and rule version, frozen; specialty from media type, traits, rarity and form. App open, sync, provider counts,
time passing, downtime and viewing the sanctuary never grant. A daily cap of expedition gifts, separate from the surprise
cap (C05); gifts are existing gold/shards or a cosmetic keepsake, never a new currency (B41-T02). Undo of the log
reverses the gift via a linked ledger entry; redo (a new log id) reuses the frozen roll through the surprise `replays`
map (new log → undone log, `rpg/StableRewards.kt` day record), so +1/Undo/+1 never re-rolls. The frozen outcome
(companion, specialty, gift) is stored with the claim in its ledger entry and the daily cap is counted from those
entries per game day; if the ledger can't carry it, an `expeditions` map joins P5-08a's format bump. Pays only from `giftsFrom` (activation),
never old history (rule 5). Amounts and cap: card D224; a node simulation joins `scripts/progression-check.mjs`.
Relationships are derived (titles sharing a moment or genre over shared active days), cosmetic only: pair interactions
near the hero, no stats, no storage.

**Backup, restore, sync.** New hero-file fields (`companions`, `companionsFrom`, `giftsFrom`) = new save content: P5-08a
is RISKY (new backup format, D144): next free format number at build time, older
format refused cleanly, automatic backup before the first rollout write (creating companions for active titles). Restoring an older save shows that save's companions; jobs for unknown `evo:` or
scene ids are quarantined (P4-11), never re-own. Gift and evolution claims use `claimed` + ledger, so replay pays once.

**Money (AM-02).** Paid: piece sheets per form (and one identity sheet) through the one gateway, category `companion`,
mock first. Death/revival scene art is paid later in P6-02, not here. Widgets never trigger generation. Rough size
(D151 ~2 cents a picture, at most 2 tries, D154): a few pictures per companion; the rollout covers only active titles.

**Depends on unwritten designs (assumptions).** P5-06: caught-up vs FINISH lifecycle (G16/G17 shared substage), encounter
victory does not end a companion, run ids. P5-05: hero placement/wardrobe layers the companions stand beside. P5-04b /
D192 route for paid pictures; the in-app route batch before P5-07.

## 4. Build split and risk
| Part | What | Risk (D144) | Review | Owner stop |
|---|---|---|---|---|
| P5-08p | Rig proof in Hobbies Test, 2 body plans, free pieces then a few lab pictures | LOW-RISK (paid lab) | 2 internal | D221 envelope (lab part), D222 VDES-05 card |
| P5-08a | `cmp`/`evo` record, rollout, renderer around hero, detail sheet, local clip, mock art | **RISKY** (new save fields) | 2 internal + ChatGPT | phone test |
| P5-08b | Paid piece sheets for real companions | LOW-RISK, paid | 2 internal + ChatGPT (asset ids) | D221, D223 |
| P5-09/10 | Lifecycle, memorial, sanctuary + expeditions, gifts, relationships | LOW-RISK (fields exist from 08a; RISKY if new fields are needed) | 2 internal + ChatGPT (IDs, save, rewards) | D224 G17/G05 card, VDES-07, one phone test |

Combine: P5-09 and P5-10 in one build (D199): same companion record, same Hero sections (sanctuary, memorial, detail
sheet), and neither adds save fields; each keeps its own ACs. P5-08b can share a paid run with P5-07b. P5-08a stays alone
(RISKY persistence; never in parallel with another RISKY persistence batch, rule 18).

## 5. Acceptance criteria and evidence
1. One `cmp` per title across runs, restore, replay and re-import (unit + fixture with many active titles).
2. Rollout: active titles start at the matching form; no clip, reward or extra job for baseline forms.
3. Real frame motion: idle/walk/sleep/jump/signature move pieces (frame-count check in hook, like P4-10m); no identity
   change between forms (same markings, palette, identity version), while each form is clearly more epic than the
   last (D314: new silhouette and features per form, not only size; Pokemon-like but mature).
4. Offscreen pause, CALM/OFF, Remove animations, driving and bedtime rules (unit + emulator).
5. All active companions reachable (+N list) with 12 active titles; missing art shows the local creature.
6. Abandon: Cancel = nothing; Confirm once = one fall, one memorial, one scene entitlement; sync-only Abandoned does not
   kill; Undo, restore, repeated abandon/resume give no duplicate companion, memorial or reward (B41-T01, I05).
7. Death art after revival: memorial history only, companion stays alive; stale art quarantined.
8. Pause, inactivity and missed days never change a companion (B41-T01).
9. Expeditions only from genuine logs; app open, sync, downtime, sanctuary view grant nothing; cap holds; Undo
   reverses, redo same outcome; no new currency (B41-T02, I06); simulation output in the report.
10. Relationships change no stats or rewards. No feeding, maintenance or fusion anywhere.
11. Owner VDES-05 approval before the product renderer; evolution cadence approved (D222); VDES-07 before P5-09/10.
12. Save format (P5-08a): exact backup round trip; older backup format refused; an older app reading the hero file
    doesn't crash; restore of a pre-rollout save shows no companions and re-runs the baseline without clips or rewards.
13. +1 → Undo → +1 gives one expedition with the same outcome; FINISH/SYNC logs and connector status changes start none.
Emulator smoke sections `P5-08`, `P5-09`, `P5-10`.

## 6. Decisions
| D | Question | Pick | Type |
|---|---|---|---|
| D215 | Companion id and storage | derived `cmp:<item>`, one per title for all runs, in the hero file | small (picked under D198) |
| D216 | Evolution ids and rollout | `evo:<item>:<form>` per title; `companionsFrom` baseline, no retro pay | small (picked under D198) |
| D217 | Motion technique | painted pieces on rig templates moved in code (D146), local evolution clip; proof P5-08p first | small (picked under D198) |
| D218 | Lifecycle rules | phone-confirmed fall only; ordinal `cml` events; first fall/revival get scenes; memorial permanent | proposal; approved on the D224 G17 card |
| D219 | Expedition rules | `exp:<log id>` frozen roll in the ledger, `replays` for redo, own daily cap, `giftsFrom`; relationships derived, cosmetic | proposal; approved on the D224 G17 card |
| D220 | Build split | P5-08p, P5-08a (RISKY), P5-08b, P5-09/10 combined (§4) | small (picked under D198) |
| D221 | Companion art spending and old finished titles | A: paid art for active and new titles; titles finished before rollout get a free local creature in the sanctuary (recommended); B: also a paid batch for old finishes later, own envelope; C: no paid companion art, local creatures only | OWNER CARD: money → **OWNER CHOSE A: paid art for active and new titles; older finishes get a free local creature** (card 2026-12-15 00:12 UTC) |
| D222 | VDES-05 after the proof: motion look and number of forms (+ VDES-07 sanctuary/memorial sketch as a second pick on the same card, or its own short card before P5-09/10) | A: painted puppet pieces, 4 forms (start, 33 %, 66 %, final at finish) (recommended); B: same look, 3 forms (cheaper); C: 5 forms | OWNER CARD: taste → **OWNER CHOSE A: puppet pieces, 4 forms** (card 2026-12-15 08:29 UTC, after the P5-08p proof) |
| D223 | May the title name go into companion (and boss) picture prompts? | A: title name + genre, never notes, ratings, dates or private habits (recommended); B: genre and media type only; C: ask per title | OWNER CARD: privacy → **OWNER CHOSE A: title name + genre only, never notes, ratings, dates or habits** (card 2026-12-15 00:13 UTC) |
| D224 | G17 state/gift rules (D218, D219) and expedition gift numbers (G05), before P5-09/10 work | approve D218/D219 as written, plus candidates after the simulation: at most 2 gifts a game day, small gold/shards or a keepsake (recommended); or 1 a day; or keepsakes only | OWNER CARD: G17 + G05 (gate approval) |

## 7. Traceability
| Prompt clause / case / row | Section |
|---|---|
| P5-08 one companion per started title, initial stage from progress | §3 Record, Forms; AC 1–2 |
| P5-08 real sprite motion, clips, same identity, all around hero, tap detail | §3 Motion; AC 3–5; D217, D222 |
| P5-08 fallback, later fulfilment, offscreen pause, reduced motion, proof before renderer | §3 Missing art, Proof; AC 4–5, 11 |
| P5-09 final form/sanctuary, caught up vs completion, confirmed Abandon, death scene, memorial, resurrection | §3 Lifecycle; AC 6–8 |
| P5-09 cancel, duplicate death, art after resume, Undo/restore, repeats | AC 6–7 |
| P5-10 genuine activity only, specialties, bounded gifts, stable outcome, relationships | §3 Expeditions; AC 9–10 |
| B41-T01 / B41-T02 | AC 6, 8 / AC 9 |
| I05 / I06 | §3 Lifecycle, Record / Expeditions; AC 6–9 |
| C05 distinct classes, no retro, Undo frozen; C06 pending; AM-02 gateway | §3; D216, D219, D221 |

## 8. Design check
One independent reviewer (fresh context, code + kit checked) 2026-12-15: 9 findings (H1/M4/L4); all taken:
F1 (H) G17 needs owner approval of P5-09/10 state/gift rules before work (GATES G17), but D218/D219 were D198 picks → on the D224 gate card;
F2 (M) VDES-07 (sanctuary/memorial, G06) had no owner card → second pick on D222 (or own short card), AC 11;
F3 (M) redo after Undo mints a new log id, so `exp:<log id>` would re-roll; outcome and cap had no storage → `replays` map, outcome in ledger entry, AC 13;
F4 (M) `cmp`/`evo`/`cml`/`exp` not registered → three kind lists + golden cases in P5-08a;
F5 (M) RISKY 08a lacked format number, older-format refusal, pre-rollout backup, old-app ACs → §3 Backup, AC 12;
F6 (L) "PLUS/TIMER/finish" differed from P5-03's rule → exactly `Surprises.eligible`;
F7 (L) scene entitlement now a story trigger in C03 order (withdrawn on Undo);
F8 (L) memorial "never removed" vs restore, undone FINISH unspecified → one line each;
F9 (L) D199 is cited from the unmerged planning branch; fine once that branch lands (no change).
