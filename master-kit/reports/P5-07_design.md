# P5-07 design: boss stage art and the active boss screens (early, paper only)

**Status:** EARLY DESIGN (paper only), written 2026-12-15 by the roadmap planning thread; picks marked (D198) were made
by Claude under the owner's standing D198 rule and can be changed by the owner before the build. Build needs the
dependencies integrated and its own GO (D198: approval of this plan = build GO after the batch before it merged).
**Depends on:** P5-06 (encounter model; design not written yet), the in-app picture route batch promised by D192
("planned before P5-07"), P4-13a/b queue and gateway (accepted).
**Gates:** G06 (VDES-04 boss visual session), G16 (stage boundaries are part of encounter timing). Both stay OPEN.
G07 for the paid part. **Contracts:** C01, C05, C06, C11; C02 via AM-02 (paid consumer). **I-row:** I04 (producer of
stage-art and short-chapter entitlements; manga stays pending). **Inherited case:** B30-T03 (locked spoiler).
**Kit files read** (Drive, sha256 equal to MANIFEST): `prompts/P5-07.md`, `specs/ART_DIRECTION_BIBLE.md`,
`specs/PROGRESSION_AND_FEATURES.md`, `specs/AUDIT_CORRECTIVE_CONTRACTS.md`, `registers/ORIGINAL_ACCEPTANCE_CASES.md`,
`registers/INTEGRATION_ACTIVATION.md`. Not read: `DECISIONS_AND_GATES.md`, `ORIGINAL_BATCH_CROSSWALK.md` (the build
must read the B30/B33/B38/B48 crosswalk clauses before work). Kit rules are named by ID, not copied.
**D-numbers:** D210–D214.

## 1. Goal
Each active boss gets a locked plan of visual stages (same creature, getting more damaged) and good screens to watch
it: a face-and-shoulders card on Home, a dedicated active-boss overview, full-height art on tap, a stage gallery, calm
local motion and hit effects on real activity. Stage art is paid only through the one gateway; until it exists the
boss shows a free local fallback and nothing waits.

## 2. What exists today
- Boss maths: `rpg/RpgEngine.kt` (`Boss`, `bossMinutes`, tiers under 5/15/40/100 h, `boss()`), stable HP per run
  (`BossRun`, `StableRewards.bosses`, D64) and title runs (`rpg/Runs.kt`, D68).
- Boss UI: only a list card with a red shaking HP bar on Hero › Bosses (`ui/screens/Hero.kt` `BossCard`, `ui/fx` `HitBar`)
  and the defeat recap (`ui/screens/BossDefeated.kt`). Home has no boss card.
- Art: lab-only boss stages 1–4 in `ui/screens/ArtLab.kt` (P4-10, "proven" 90/86). Look and model: D151.
- Motion: `rpg/SceneMotion.kt` / `LivingScene.kt` (breathing, Motion levels FULL/CALM/OFF, frame loop only on screen, D146).
- Pictures and money: picture library (`pictures/PictureLibrary.kt`, P4-11), queue + gateway (`generation/*`, category
  `boss` already has priority 1, D154), entitlement refs in job keys. The phone runs mock routes only today.
- D128 kinds: `enc`, `ent`, `ast`, `job` are registered; no stage kind yet.

## 3. Design
**Stage plan (locked).** When P5-06 opens an encounter, P5-07 locks a stage plan on it: version, list of damage
fractions, and the length class used. Ordinary/short titles get about 15 % steps, long ones about 10 % (prompt, owner
bound on card D213). Fractions are of the run's fixed max HP (D64), so later length or provider changes never move a
stage. Unknown length: the boss already has HP from the fallback estimate; it gets the ordinary plan and the label says
"about" (no invented percent). The plan is never changed after lock; a new run (replay) gets a new plan.
**Activation baseline (rule 5).** Stages count only from `stagesFrom` (set when P5-07a activates). A boss whose damage is
already past some boundaries at lock gets those stages as **baseline**: shown in the gallery with the free fallback, no
manga entitlement, no art job; only the current stage gets art. So activation never pays old history or bursts jobs.

**IDs (D210).** Stage id `bst:<item>:<run>:<encounter ordinal>:<stage n>` (new derived kind `bst`, D128 registry).
Reaching a stage = one entitlement for its art and one for its short prepared manga sequence (I04); each is unique per
stage id, so retry, restore or replay produce the same id and one job. Boss stages pay **no** currency or XP (C05: art /
chapter entitlement, not currency). Stage ids are distinct from the 20 % manga checkpoints and 25 % card milestones.
`bst` is added to all three kind lists (`data/Ids.kt:72`, `web/ids.js:57`, `supabase/functions/hobbies-mcp/ids.ts:58`)
and the golden cases; the repo copy only (a connector redeploy would be a rule 8 owner step, not needed to read the row).
The manga part is a story trigger (`StoryRules.triggers`, C03 order: hero record first, then `sent:` PANELS entitlement
on the title arc, only after `storyFrom`), never written into story.db directly.
**Art reuse.** The picture belongs to boss identity version + stage number, not to the run: a replay (new `bst` ids,
new manga entitlement) reuses the ready pictures of the same identity and stage, so replays never buy art again.

**Undo and display (D211).** A stage is "reached" once and stays reached in the gallery (unlock date and progress
kept). The Home picture follows current HP: an Undo that lifts HP back above a boundary shows the earlier stage again;
redo reuses the same stage id and job, never a second one. Restore of an older save shows that save's stages; a job
that arrives for a stage that the restored save has not reached is kept unowned (P4-11 quarantine), not shown.

**Screens.**
- Home card (normal density): face and shoulders crop, boss name, red HP bar and a separate media progress line;
  compact = small portrait strip, large = taller crop. Decoding off the main thread and cached; +1 keeps today's speed
  (≤ 300 ms everyday, C11 A12).
- Active-boss overview (from Home card or Hero › Bosses): full-height portrait with body and background; tap hides
  all UI (artwork-only); lore, HP, exact progress, next stage as "Stage 3 of 7", reward preview, history.
- Stage gallery: reached stages with date and progress; locked stages show one generic cover with no art, name or
  hint (B30-T03; no spoiler in art or labels).
- Motion (local, free): slow breathing and aura from `SceneMotion`; a hit effect by media category only on a genuine
  log (never on app open, sync or provider count). CALM slows it, OFF / Remove animations = still.
- Dialogue hooks (D212): stable line slots (intro, hit, stage change, last words) filled from local templates now;
  story-aware text is P6-04. No AI text in P5-07.

**Car and bedtime.** Driving: Home card still, no hit effect; a new stage's reveal waits in the vault (D187).
Bedtime: no floating damage, reveal waits until morning (D188). The stage is still reached at once.

**Missing art.** Order: stage art ready → show it; stage art pending → the newest ready stage of the same boss with a
local damage overlay (tint, cracks); nothing ready → today's drawn card. Never a spinner that blocks +1.

**Money (AM-02).** Stage pictures go through the one gateway and journal, category `boss`, entitlement = stage id,
identity version = the boss identity from P5-06; each stage uses the earlier stage as reference (proven chain in
P4-10). Free mock pictures first (Hobbies Test), paid only after the G07 envelope card (D213). Widgets never ask for
pictures. Prepare-ahead (one stage early, hidden until reached) is part of card D213.

**Save / sync.** Assumption: P5-06's encounter record carries the stage plan, reached list and `stagesFrom` (§ Depends). If it
does not, P5-07 adds them to the hero file and becomes RISKY (new save fields), with ChatGPT review either way (IDs).
Phone stays the only writer; the online hero row gets the plan as plain data; web shows nothing new in P5-07.

**Depends on unwritten designs (assumptions).** P5-06: encounter id and ordinal per run, boss identity record and its
version, spoiler-safe boss name, encounter record with room for `stagePlan` and `reached`, the victory flow (P5-07 does
not change it), and who decides whether a title name goes into a picture prompt (see P5-08–10 card D223).

## 4. Build split and risk
| Part | What | Risk (D144) | Review | Owner stop |
|---|---|---|---|---|
| P5-07a | Stage plan + `bst` ids, entitlements, Home card, overview, gallery, local motion, hooks, mock art | LOW-RISK (RISKY if it must add save fields, §3) | 2 internal + ChatGPT (IDs) | none beyond P5-06 |
| P5-07b | Paid stage art for real bosses, prepare-ahead | LOW-RISK, paid | 2 internal + ChatGPT (asset ids into save) | D213 envelope, D214 taste (VDES-04), short phone test |

Combine: P5-07a can share one build with P5-06's own UI child if P5-06 splits one off (same Hero › Bosses and Home
code), never with a P5-06 persistence part. P5-07b can share a paid lab/in-app run with P5-08b (same route, one
envelope card each).

## 5. Acceptance criteria and evidence
1. Same boss identity in every stage (identity version unchanged); P4-10 rubric identity score ≥ the proven bar.
2. Stage plan locked at encounter start; changing the length estimate or provider data does not move any stage (unit test).
3. Short, long and unknown-length titles get the right plan; unknown shows "about" (unit test).
4. Each stage id is reached once: repeated logs, retry, restore, replay of the same log give one entitlement, one job.
5. Undo above a boundary shows the earlier stage; redo reuses the id; no second job (unit + emulator).
6. Locked stages show no art, name or hint (B30-T03), in gallery, overview and notifications.
7. Home +1 latency unchanged with the boss card on compact, normal and large (emulator timing in log).
8. Artwork-only tap, exact progress, red HP apart from media progress; reduced motion and Motion Off give a still.
9. No hit effect without a genuine log; none while driving; bedtime reveal waits (unit tests on the trigger).
10. Pending art: fallback shown, later art fulfils once; a stale job after restore is quarantined (I04 row).
11. Owner same-subject approval (VDES-04) before P5-07b goes live.
12. Activation: a boss past 3 boundaries gets 3 baseline stages, no manga entitlement, one art job (current stage);
    a replay of the same identity makes no new art job (unit tests). If the RISKY variant applies (§3 Save): new backup
    format number, older format refused cleanly, automatic backup before the first write, older app reading the hero
    file does not crash (fixture).
Emulator smoke section `P5-07` (core set + Home card, overview, gallery lock, undo stage).

## 6. Decisions
| D | Question | Pick | Type |
|---|---|---|---|
| D210 | Stage ids and storage | `bst:<item>:<run>:<enc>:<n>`, locked plan in the encounter record, fractions of run HP; `stagesFrom` baseline; art per identity version + stage, reused by replays | small (picked under D198) |
| D211 | Undo/restore and the stage picture | reached stays in gallery; Home follows current HP; redo reuses id; stale jobs quarantined | small (picked under D198) |
| D212 | Boss dialogue in P5-07 | local template line slots only; AI later (P6-04) | small (picked under D198) |
| D213 | Stage schedule bound and stage art spending | A: about 15 % ordinary / 10 % long, long = tier 4+ (40 h+), one stage prepared ahead, envelope sized per boss (recommended); B: same steps, art made only on reach (cheaper, short wait); C: 25 % / 20 % steps (fewer pictures) | OWNER CARD: money (+ G16 bound) → **OWNER CHOSE A: about 15 % / 10 % (long), one stage prepared ahead** (card 2026-12-15 00:12 UTC) |
| D214 | VDES-04 boss look on the phone | A: face-and-shoulders Home card + full-height overview (recommended); B: slim portrait strip on Home; C: no boss on Home, overview only. Shown with the same boss in all stages | OWNER CARD: taste → **OWNER CHOSE A** (card 2026-12-15 16:10 UTC, free mock `P5-07_P5-12_look_mocks.md`) |

## 7. Traceability
| Prompt clause / case / row | Section |
|---|---|
| Locked schedule ~15 % / ~10 %, distinct from card 25 % and manga 20 % | §3 Stage plan, IDs; D213 |
| Full-height on tap, face/shoulders, densities, red HP vs progress | §3 Screens; AC 7–8 |
| Overview, gallery, breathing/aura, category damage, dialogue hooks | §3 Screens; D212 |
| Same identity, short/long/unknown, stage readiness, latency | AC 1–3, 7; D213 prepare-ahead |
| No hidden spoiler, artwork-only, reduced motion, owner approval | AC 6, 8, 11; D214 |
| B30-T03 locked spoiler | AC 6 |
| I04 stage art / short chapter entitlement, pending fallback, fulfil once | §3 IDs, Missing art; AC 4, 10 |
| C05 distinct ids, no currency; C06 pending; C11 A12 latency | §3; AC 4, 7, 10 |
| AM-02 one gateway, no widget generation | §3 Money |

## 8. Design check
One independent reviewer (fresh context, code + kit checked) 2026-12-15: 5 findings (H1/M3/L1); all taken:
F1 (H) no activation baseline: bosses already past boundaries would get old stages, manga and a job burst (rule 5) → `stagesFrom` baseline, AC 12;
F2 (M) a replay minted new `bst` ids and so paid for art again → art keyed by identity version + stage, reused, AC 12;
F3 (M) manga entitlement path open → story trigger in C03 order (`StoryRules.triggers`), `sent:` PANELS after `storyFrom`;
F4 (M) `bst` kind must be in `Ids.KINDS` + web + connector lists and golden cases (repo only, rule 8 for any redeploy);
F5 (L) RISKY variant lacked format/older-app checks → AC 12.
