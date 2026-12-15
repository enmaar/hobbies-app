# P6-01, P6-04 design: story engine, shared dialogue and memories (early, paper only)

**Status:** EARLY DESIGN (paper only), written 2026-12-15 by the roadmap planning thread; picks marked (D198) were made
by Claude under the owner's standing D198 rule and can be changed by the owner before the build. Build needs the
dependencies integrated and its own GO (D198: approval of this plan = build GO after the batch before it merged).
**Gates:** P6-01 G10, G14; P6-04 G09, G14, G21. All stay OPEN. **Contracts:** C01, C02, C05, C06, C11 (+ C04 for P6-04).
**I-rows:** I03 (canon, consumer), I09 (story unlock event, P6-01 co-producer), I14 (job/finance, consumer), I05 (companion
identity, P6-04 consumer). **Inherited cases:** no primary cases; supporting clauses of B27, B28, B29, B30, B39, B40,
B41, B45, B47 are checked at build (C11 A15). **Amendment:** AM-02 (both are PAID CONSUMERS: one gateway, one journal).
**Kit files read** (Drive, sha256 equal to MANIFEST): `prompts/P6-01.md`, `prompts/P6-04.md`, `specs/NARRATIVE_AND_WORLD.md`,
`specs/AUDIT_CORRECTIVE_CONTRACTS.md`, `specs/AI_GENERATION_AND_BUDGET.md`, `DECISIONS_AND_GATES.md`,
`registers/INTEGRATION_ACTIVATION.md`, `registers/ORIGINAL_ACCEPTANCE_CASES.md`. Not read: `ORIGINAL_BATCH_CROSSWALK.md`
(needed at build for exact clauses). **D-numbers:** D240–D248 (this file); builds on D128, D154, D170–D174, D181, D191–D194.

**Content prep (2026-12-15):** tone dark epic (D341); style guide, synthetic literary sample, generic scenes and the local
dialogue bank are drafted in [`master-kit/content/story/`](../content/story/README.md) for the P6-01a mock writer and
fixtures, the G14 literary sample and the G21 sample dialogue.

## 1. Goal
P6-01 turns the P5-01 story rails into a real story: one adventure per title that feeds one main story, planned ahead,
written as an original fantasy novel (and the panel script the manga in P6-02 draws from), with rare owner choices that
only change unreleased chapters. P6-04 lets the hero, companions, bosses and story characters talk from that same canon,
remember significant moments, and grow a little, without ever granting anything, nagging, or leaking private data.

## 2. What exists today
- `story/` (P5-01, D170/D174): `story.db` (generic `story_records` rows), `StoryState` with arcs, `sent:` entitlements
  (OWED/BOUND/UNLOCKED/WITHDRAWN), `snd_` nodes (PLANNED/PREPARED/UNLOCKED/REVISED/CANCELLED; kinds chapter/panels/scene),
  versioned facts (canon/belief/draft), choices, unlock records, media frontiers; `StoryRules.choose` returns cancelled
  node ids; spoiler wall `Story.visibleStory()`; strict backup section `extras.story` (format 16, `StoryBackup.kt`);
  `StoryDraft` has no reward fields. No model, no writer, no reader UI.
- `generation/` (P4-13): queue (`job_` ids, logical key, max 2 tries, priority hero > boss > companion), mock gateway,
  `PREPARATION_HORIZON = 0`, picture-only results (`pictures/LibraryModel.kt` allows PNG/WebP/JPEG only).
- Paid requests today only through the owner-run `lab.yml` workflow and the Neon journal (D131, D192); no in-app route.
- `rpg/GameMaster.kt` (P5-02c): local templates, `validate` with banned reward words; the AI version must pass it.
- Hero identity (P5-04 design, D191–D194): `hid_` record with personality/relationship; text syncs to web/Claude, but
  personality and relationship never go to OpenAI.
- Open DEFERRED items: wire branch-change job cancellation (P5-01), AI game master passes `GameMaster.validate`.

## 3. Design
### 3.1 Story planner and literary engine (P6-01)
- **Plan = existing records.** Each title arc gets a short outline of `PLANNED` nodes (next 1–3 beats), the main arc gets
  beats that cite side-story facts; foreshadowing and mysteries are `fact` records with `draft` visibility until a node
  that reveals them unlocks. Planning is deterministic code over templates plus (later) a model proposal.
- **Writer:** a draft request is a typed job (`category = story`) whose `targetAsset` is a minted opaque text-asset id
  (mapped to the node only inside `story.db`): no node id, fact or title on the job wire, in `library_events` or in the
  journal (P5-01 §3.4). The prompt payload (visible facts, frontier fraction, hero look text per D194, the D246 inputs)
  is built separately at send time and never stored outside `story.db`. The answer is a `StoryDraft` (text, panel
  script, proposed facts). **Validator before commit:** chronology, character identity version, no contradiction of a
  canon fact, frontier (nothing past logged progress), spoiler wall, content rules (original, mature non-sexual, no
  imitation), and field whitelist. Mechanical checks work on structured fields (fact refs, speaker ids, frontier refs,
  a scan for locked names/phrases); free-text contradictions are caught by the G14 literary sample and fixed forward
  with a marked revision (D170). Failure = node stays PLANNED, job counted, no retry beyond D154's 2 tries.
- **Text result durability:** the received text is written to `story.db` (node PREPARED, `src` = job id) in one
  transaction before the job is marked stored; a crash before that refetches or retries the same job id (no new
  intent); a duplicate delivery whose job id is already in a node's `src` is a no-op.
- **Story format change (one bump, D241):** a node gains `lang` (fixed `en` now, localization-ready), `src` (job id +
  validator version: provenance for C05 correction) and `panels` (ordered panel script: picture asset ref, caption/alt
  text, dialogue lines with speaker id) so P6-02 needs no format change; `StoryState` gains `scenesFrom` (D243). Old
  sections still restore (missing fields default; explicit upgrade path in the strict decoder; fixtures from every older
  story format). Format number = next free at build. `story.db` rows are JSON with defaults: no Room version change.
- **Wire change (D242):** job wire v2 adds a text result (UTF-8, size-capped, sha256) beside picture results; golden
  fixtures on both sides (`generation/GenWire.kt`, `finance/`); picture batches keep v1 until both sides read v2, an
  unknown version is refused whole; picture library unchanged (text lands only in `story.db`).
- **Choices (FQ09):** owner confirms a pick → `StoryRules.choose` → cancel queued jobs of cancelled nodes through the
  queue (closes the DEFERRED item), money already spent stays journaled (C02, F01), safe assets reused, new node ids.
- **Big achievements (D173, D243):** level-up (claim id `level:<N>`), raid clear (`raid:<monday>`), companion evolution
  (P5-09's stable id), silver/gold streak tier (D186 is a label without a claim id, so the trigger id is
  `streak:<tier>:<first game day of that streak>`: once per tier per streak, withdrawn by Undo like any trigger).
  No fitness or prayer trigger: D174 (later than D173) bars private habit milestones, and a scene dated to a gym week
  would leak private-box provenance into the game save (D159, D162). Only triggers at or after a new `scenesFrom`
  (stamped at P6-01a activation, not `storyFrom`) count; nothing for old history (prologue only, B40-T01).
- **Offline/fallback:** unlocked chapters are local text, always readable and replayable; an owed chapter with no
  ready node shows "chapter on its way" (no fake canon). Hallucinated events cannot grant: drafts have no reward fields.
- **Money:** P6-01a is mock only (€0). Real text and preparing ahead (D171, horizon > 0) wait for D248.

### 3.2 Shared characters and memories (P6-04)
- **One character context** built only from `visibleStory()`, the identity record (P5-04), companion identity (I05,
  P5-08/09) and boss identity (P5-06/07). Per character a knowledge boundary: canon facts unlocked so far plus that
  character's `belief` facts (marked as opinion). A character never sees locked nodes.
- **Talk modes:** (1) local reactions and greetings (templates, cached lines; €0, offline, default); (2) suggested
  question bubbles answered locally from visible facts; (3) optional free text, paid only (P6-04b). No live call on
  app opening; in-app only (Hero screen, after an event); silent in the car, at bedtime and in quiet hours.
- **Output rules:** every answer is a proposal: text + referenced fact ids. Rejected when malformed, too long, citing a
  non-visible fact, containing a locked name or phrase (local check against locked texts), or using reward or guilt
  words (`GameMaster.validate` list plus "lonely", "miss you", "abandoned"…). Rejected → cached line. No field can write
  rewards, the save, choices or unlocks.
- **Memories (G21):** record `mem_<32 hex>` (new minted D128 kind, D244; registered in the phone, web and connector ID
  lists and `scripts/ids-check.mjs`, as D174 did) in `story.db`: character, source (unlock id,
  bookmark of a conversation line), time, short summary, scope (`story` or `personal`), state (active / deleted
  tombstone without text). Defaults per D247. No full transcripts: live chat text lives in memory only until the
  screen closes unless bookmarked. Only relevant memories (same character, same arc, max 5) go into a request.
- **Personality growth (M1, D245):** derived, not stored: a pure function of identity + unlock records (victories,
  evolutions, losses) gives small trait shifts, so restore and replay stay consistent and nothing new syncs.
- **Sync and backup:** memories and dialogue stay phone-only (never in the online hero row; web and Claude keep reading
  only the D194 identity text). Memories are in the Hobbies backup (new format, P6-04a). Delete = removed at once;
  restore behaviour per D247. A restore replaces `story.db` whole, so the D247 tombstone list (memory ids only, no
  text) lives outside it in app-private no-backup storage; after any restore, listed ids are deleted again. On a new
  phone the list is empty: a memory deleted after the restored backup was made comes back (stated on the G21 card).
  Memories cite unlock/fact ids and show the visible (possibly revised, C05) fact text, never a stale copy.
- **Privacy (C04, G09):** no prayer, fitness place, location, logs, times, notes or ratings in any request or memory
  source. Outbound data per D246. Fixtures use made-up heroes and titles only (rule 16).
- **Money:** each free-text message = one job intent with a reservation in the journal, 1 try, no blind resend; at cap
  or offline: "can't talk right now" + cached line. Paid route needs the in-app gateway batch (D192, not designed yet).

## 4. Build split and risk
| Part | What | Risk (D144) | Review | Owner stop |
|---|---|---|---|---|
| P6-01a | planner, validator, story format bump (`lang`, `src`, `panels`), wire v2 text result, branch cancel wiring, D243 triggers, mock writer | RISKY (new backup format) | 2 internal + ChatGPT (save format, wire) | phone test; G14 literary sample on synthetic story |
| P6-01b | real text via gateway (lab route first; in-app needs the D192 route batch), preparation horizon (D171, with its preconditions: start-up re-plan DEFERRED P4-13a B-4 and "New picture/chapter" labels) | LOW-RISK; owner-merged (money, D198 (3)) | 2 internal (high effort, money) | D248 money card, D246 |
| P6-04a | character context, local talk modes, validator, memories `mem_` + backup format | RISKY (new backup format) | 2 internal + ChatGPT (save format, IDs) | G21 approval (D247 + sample dialogue from local templates on synthetic data) before any P6-04a code; phone test |
| P6-04b | paid free-text dialogue | LOW-RISK; owner-merged (money, privacy, D198 (3)) | 2 internal (high effort) | D246, D248; needs in-app gateway batch |

Combining (D199): P6-01b and P6-04b share the paid text route and the D248 envelope: one build. P6-01a and P6-04a both
bump the story backup section; they could share one bump only if G21 is approved before P6-01a starts (kept separate
by default, D244). Kit labels all four RISKY; under D144 only the format-bump parts are.

**Depends on designs not yet approved:** P5-05 (hero look version used as identity reference), P5-06 and P5-07
(`P5-07_design.md`; encounter, stage and chapter entitlements: I04 triggers), P5-08/P5-09 (`P5-08-10_design.md`;
companion identity, lifecycle and evolution id: I05), P5-15 (phase 5 close),
the in-app gateway route batch (D192). Assumed: each delivers a stable derived trigger id and an identity version.

## 5. Acceptance criteria and evidence
1. Two titles + main arc on synthetic data: main beats cite side-story facts; same fact text in novel and panel script.
2. Choice changed while jobs are in flight: only unreleased dependents cancelled, journal keeps spent money (F01/F03),
   unlocked chapters byte-identical, new node ids.
3. Draft with a reward field, a past-frontier ref, an unknown speaker or a locked fact/name is refused; nothing granted.
   Crash after receipt or duplicate delivery → one PREPARED node, no second intent. No node id, fact or title on the
   job wire, journal or `library_events`. No trigger before `scenesFrom`; one scene per tier per streak; no fitness or
   prayer trigger.
4. Every older backup format with a story section (16 and the P5-03/P5-04 formats) restores into the new one; an
   older app refuses the new file ("made by a newer version"); altered section refused strictly; round trip equal.
5. Wire v2 golden fixtures (Android + mock gateway); text result over the cap refused.
6. Offline: every unlocked chapter readable and replayable; owed chapter shows pending, no fake text.
7. Dialogue: future-spoiler injection ("what happens next?") yields no locked name; malformed/oversized output → cached
   line; guilt and reward words blocked; no write to hero, save, choices or unlocks (field-name test).
8. Memories: bookmark, edit, delete, export, restore (D247 rule); a memory deleted after a backup stays deleted after
   restoring that backup on the same phone; no transcript stored.
9. Prompt minimization test: request body holds only D246 fields; planted prayer/fitness/location strings absent.
10. Budget: cap reached / journal down → deferred or cached, never sent (F06); no auto chat on open.
11. Emulator sections `story-engine` (P6-01a), `memories` (P6-04a) + core set.

## 6. Decisions
| D | Question | Pick | Type |
|---|---|---|---|
| D240 | P6-01 split | 01a mock engine + format bump (RISKY), 01b paid activation (LOW) | small (picked under D198) |
| D241 | Story format bump contents | node `lang`, `src`, `panels`; one bump in 01a | small (picked under D198) |
| D242 | How text results travel | job wire v2 text result, stored only in `story.db` | small (picked under D198) |
| D243 | Which achievements get a short scene (D173) | level-up, silver/gold streak, raid clear, evolution, from `scenesFrom`; no fitness or prayer trigger (D174 wins over D173's gym example) | small (picked under D198) |
| D244 | P6-04 split, memory id, storage | 04a local + memories (RISKY), 04b paid; `mem_<32 hex>`; phone-only; separate bump from 01a | small (picked under D198) |
| D245 | Personality growth | derived from identity + unlocks, not stored | small (picked under D198) |
| D246 | What may paid story/dialogue requests send? A: title name + progress fraction + visible canon + typed message + ≤5 memory summaries; no personality/relationship text (D194 holds). B: A plus the temperament word from the creator's fixed list (amends D194 a little). C: no title names (owner-written theme per title instead). **Recommended A** | open | OWNER CARD: privacy |
| D247 | What is remembered and how deletion works? A: significant story events automatically + conversations only when bookmarked; delete removes at once and a device-kept tombstone list re-deletes after restoring an older backup. B: bookmarks only. C: A plus automatic conversation summaries. **Recommended A** | open | OWNER CARD: privacy |
| D248 | Money for AI text (story writing, preparing ahead, chat) | A: mock/local until a measured text pilot card. B: small text pilot from the €40 lab account via the lab route now. C: operational €10/month incl. preparing ahead. **Recommended A, then B with measured numbers** | OWNER CARD: money |

## 7. Traceability
| Clause / case / row | Section |
|---|---|
| P6-01 adventure per title, main story shaped by side stories (B28/B29/B40, O23, Idea-A5) | 3.1 |
| Validated choices, invalidate only unreleased, reuse art (FQ09) | 3.1, AC2 |
| No AI narration, original novel, same canon for manga (A34, S40) | 3.1 (`panels`), P6-02 |
| Cost reserve/release, no spending rewind (C02, I14) | 3.1, 3.2, AC2, AC10 |
| No hallucinated grants (C05) | 3.1, AC3 |
| I03 canon/frontier, I09 unlock event | 3.1, AC1, AC6 |
| P6-04 shared engine, bubbles + free text (B27, B30, B41, Idea-A4/A6, S17, S24) | 3.2 |
| Memories, bookmarks, retention (FQ08, G21, B39, B45, B47 export) | 3.2, AC8, D247 |
| Spoiler injection, malformed output, minimization, no guilt (S28, C04, G09) | 3.2, AC7, AC9 |
| I05 companion identity | 3.2, §4 depends |

## 8. Design check
One independent reviewer (fresh context, code + kit checked) 2026-12-15: 12 findings (1 H / 6 M / 5 L); all taken:
F1 (H) fitness-week scene dropped from D243 (D174 bars private habit triggers; D159/D162).
F2 (M) no node id/fact on job wire or journal (P5-01 §3.4): opaque text-asset target.
F3 (M) text result crash/duplicate delivery: one write keyed by job id.
F4 (M) trigger ids defined (streak tiers have no claim id); new `scenesFrom`.
F5 (M) memory tombstones kept outside `story.db` (restore replaces it whole).
F6 (M) AC4: all older story formats, older app refuses.
F7 (M) P6-01b/P6-04b owner-merged (D198 (3)); D171 preconditions, route.
F8 (L) contradiction checks: structured + G14 sample + marked revision.
F9 (L) G21 approval before P6-04a code.
F10 (L) P5-07, P5-08-10 designs cited.
F11 (L) `mem` kind in ID lists / ids-check.
F12 (L) wire v1/v2 coexistence stated.
