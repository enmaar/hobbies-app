# P5-01 design: story canon and media spoiler boundaries (early, paper only)

**Status:** DESIGN (read-only, paper). Owner GO for an early design on 2026-12-13 23:15 UTC ("Yes start both", project chat),
recorded in `EXECUTION_ORDER.md`. No code, fixtures, builds, tests or spending. The **build waits** until Phase 4 is signed
off (P4-17 accepted, C06 slice passing) and needs its own owner GO.
**Branch:** `claude/project-thread-o9bzbx` from `integration` `9fd3a78`.
**Gates:** G14 (stage: *canon/spoiler schema proposal*, the "approve schema/spoiler contract before P5-01" step), G10
(narrative dependencies refined on the P4-13 queue). Both stay OPEN.
**Contracts:** C01, C05, C06, C11. **Integration rows:** I03 (canon event / dependency / spoiler frontier), I09 (validated
story/world unlock event). **Inherited case:** B40-T01 (milestones from legacy saves, duplicate claim).
**Kit files read** (Drive, sha256 checked against `v1.1/MANIFEST.tsv`, all equal): `prompts/P5-01.md`,
`specs/NARRATIVE_AND_WORLD.md`, `specs/AUDIT_CORRECTIVE_CONTRACTS.md`, `specs/PROGRESSION_AND_FEATURES.md`,
`DECISIONS_AND_GATES.md`, `TESTING_AND_ACCEPTANCE.md`, `registers/ORIGINAL_BATCH_CROSSWALK.md`,
`registers/ORIGINAL_ACCEPTANCE_CASES.md`, `registers/INTEGRATION_ACTIVATION.md`. Nothing from the kit is copied here; this
file only names its rules by ID.
**D-numbers:** D170–D176 reserved for this design (D166 = P4-15b, D167–D169 = P4-17a); assigned only on owner approval.

## 1. Goal in one paragraph

Phase 5 and 6 will tell one original fantasy story that grows from the owner's real hobbies: one main story plus one side
adventure per title, feeding each other. P5-01 builds only the **rails** for that story, not the story itself: a place to
keep the canon (what is true in the world, in which order, unlocked or not), one deterministic rule for when a chapter
unlocks, and one spoiler wall that every screen, widget, notification, export and AI request must pass. Real chapters,
art and the literary plan come in P6-01/P6-02. P5-01 proves the rails with a **synthetic** mock world (no real story, no
AI, €0).

## 2. What exists today (checked on `integration` `9fd3a78`)

- **Rewards:** derived from history, paid once per stable id (`RpgState.claimed`), with the P4-07 audit ledger
  (`rpg/Ledger.kt`, `LedgerEntry.ref` = stable reward id, D139). Finished runs are kept as `CompletionRecord`
  (`rpg/Runs.kt`, id `<itemId>:<finishedAt>`, `withdrawn` on correction).
- **Generation queue:** P4-13a jobs already carry `identityVersion` and `canonVersion` (`generation/GenModel.kt`, logical
  key D154), fixed at 1 until Phase 5; preparation horizon is 0 (every job is for an already earned entitlement).
- **Picture library:** asset versions already carry `spoiler`, `revealed` and `canonical` fields
  (`pictures/LibraryDb.kt`, `pictures/PictureBackup.kt`).
- **Spoiler-safe Workshop:** P4-13b shows only fixed texts; DEFERRED row "P4-13b design check (Phase 5 reveal)" makes a
  spoiler rule mandatory once the horizon goes above 0. This design is where that rule is defined.
- **No story store** exists. Backup format is 15 (`backup/BackupFormat.kt`).
- **IDs:** D128 (derived `<kind>:<part>…` ids for things with stable sources, minted `<kind>_<32 hex>` otherwise).
- **Hero file:** the phone is the only writer (rule 6); the online hero row carries a summary for web/Claude.

## 3. Design

### 3.1 The canon store (phone only, one writer)

A new local store `story.db` (Room, own exported schema in `app/schemas/`), written only by the phone, inside the
Hobbies backup (backup format: the next free number at build time, today 16). It is **not** synced online in P5-01 (§3.9).
New D128 kinds to register (DECISIONS + `scripts/ids-check.mjs`): `arc`, `snode`, `sent`, `fact`, `choice`, `unlock`.

| Record | ID (D128) | What it holds |
|---|---|---|
| **Arc** | derived `arc:main` or `arc:t<itemId>` (flat parts) | main story, or the side adventure of one title. One arc per title (a replay/rewatch continues the same arc as a new part; a deleted title's arc stays, archived, never re-keyed, rule 4) |
| **Story entitlement** ("one chapter owed") | derived `sent:<trigger kind>:<stable trigger parts>` from the reward/event ref | written once, when the real trigger is recorded, **even if no chapter exists yet** (C06: nothing earned is lost while the writer/consumer is absent); state `owed` → `bound` (to a node) → `unlocked`; survives update and restore |
| **Story node** (chapter, scene or short panel sequence) | minted `snode_<32 hex>` (never position-derived, so a cancelled branch's id is never reused) | arc, position, kind, the entitlement class it can fulfil, dependencies (nodes, choices, media position), canon version, state (§3.2), accepted text/panel manifest (opaque minted picture asset ids) |
| **Fact** (world bible entry) | minted `fact_<32 hex>` | character / place / faction / magic rule / artifact / mystery / event; **versions**, each with the node that introduced it; visibility (canon, a character's belief, draft) |
| **Choice** | derived `choice:<node hex>` | the question, options, the owner's confirmed pick and time, `locked` once a dependent node unlocks |
| **Unlock record** | derived `unlock:<entitlement parts>` | entitlement ref, node id, time, canon version; append-only, exactly once per entitlement |

Bidirectional main ↔ side: a node can require a fact introduced in another arc and can introduce facts other arcs may
use, so side stories inform the main story and back without copying text.

Real story text and the real world bible live only on the phone and in the owner's own Hobbies backups. Android's own
backup and device transfer **exclude** `story.db` (+ `-shm`, `-wal`, `-journal`) in `backup_rules.xml` and
`data_extraction_rules.xml`, as for `library.db` today, with the same unit-test assertion. The public repository holds
only the schema and the **synthetic** test world (§3.8, rule 16).

### 3.2 States and the earned-but-unwritten case

Node: `PLANNED` (outline) → `PREPARED` (validator accepted, still locked) → `UNLOCKED` (permanent) → optionally
`REVISED` (new version, old kept, §3.6). `PLANNED`/`PREPARED` nodes may be cancelled (branch change); `UNLOCKED` never
goes back.

- **Earned before written:** the entitlement stays `owed`; the owner sees "A new chapter is being written" (C06 pending).
  No fake or filler chapter. The pending count shown anywhere counts **only owed entitlements**, never `PREPARED` nodes
  (that would leak how far ahead the story is).
- **Undo / replay of the same real action** (C05 frozen outcome): an unlocked chapter stays unlocked. An `owed`
  entitlement whose trigger is undone before any chapter was bound is simply withdrawn (nothing was shown).
- **Wrong completion** (the owner marks a title finished by mistake and corrects it; C05 "approved compensation with
  audit history"): proposal, owner card 3: the chapter moves to an archive section "unlocked by mistake" (still readable
  there, never deleted), later nodes may not depend on it, and when the real finish happens the same chapter returns
  (no second chapter, no second cost). Alternative: keep it and fix forward. Final activation rules with G16.

### 3.3 The unlock rule (deterministic, no AI)

`unlock(entitlement, node)` succeeds only when **all** hold:
1. the entitlement is `owed` and its trigger is a stable reward/event id already recorded in the hero claims/ledger
   (encounter victory, 20 % manga checkpoint, boss stage, milestone card, true finish, approved habit milestone; C05);
2. the node fulfils that entitlement class, every dependency node is `UNLOCKED`, every required choice is confirmed and
   its media position is within the frontier (§3.4);
3. the node is `PREPARED` at the current canon version (otherwise re-validated first);
4. the trigger time is on or after `storyFrom` (§3.7), using the same game-day/time rule the ledger already uses.

Reading or unlocking story **gives no XP, gold or items**; rewards come only from the real event, as today. The unlock
emits the I09 *story/world unlock event* (durable; the world display comes in P6-05/06).

**Across stores (C03).** The trigger lives in `rpg_state.json`, the unlock in `story.db`, picture visibility in
`library.db`; they cannot share one transaction (`backup/RestoreEngine.kt`). Order: (1) hero claim recorded (exists
today) → (2) entitlement written in `story.db` (idempotent by id) → (3) unlock record → (4) only then may the picture
assets of that node be shown. A start-up reconcile repeats (2)–(4) for any claim without its entitlement or unlock
without visibility; it never runs them in the other direction. `story.db` joins the restore engine's save stores with
the same rollback as the others. Restoring an **older-format backup** (no story section) keeps nothing from the current
story: the story goes back to that backup's state (empty), then the reconcile rebuilds `owed` entitlements from that
backup's claims after `storyFrom` (no chapters are lost forever: their text is gone with the newer state exactly as an
older backup means; this is shown in the restore preview as a count). `storyFrom` lives in `story.db` (set once, at
activation; restored with it).

### 3.4 Two spoiler frontiers and one spoiler wall

**Story frontier:** unlocked nodes, plus for every fact the **newest version whose introducing node is unlocked**. A fact
revised by a locked node keeps showing its older, unlocked version.

**Media frontier (per title and run):** the monotonic maximum of the positions the owner has **logged** in the real
work, in that media type's existing units (chapter, episode, % or hours as `Progress` already stores them). Edits from
web or the Claude connector count once synced (they are the owner's own edits); lowering progress or starting a rewatch
never lowers the frontier of the earlier run. Unknown length or unknown position → no media-specific details at all.
Provider metadata (episode lists, release info, next volume titles, lengths) is **never** a frontier source and never
enters a generation request. In P6 the request carries only owner-reached facts, and the content rules forbid using
outside knowledge of the real work beyond the frontier (I03 rule for P6-01); P5-01 only stores the position each node
relies on and refuses a node past the frontier.

**The spoiler wall:** `visibleStory()` is the only way anything outside the story package reads story data. The DAO is
`internal` to the story package and a script check (like `scripts/check-test-hooks.sh`) fails the build if another
package imports it. It returns unlocked nodes, visible fact versions and the owed count. Consumers it covers now or
later: reader, dialogue (P6-04), previews, Home, widgets, notifications, Workshop labels, accessibility text, recap,
journal/trophy links (P5-13/P6-08), ordinary export. **Error texts:** story code reports only fixed codes to
`CrashLog`/`Redact` (as P4-12b does), because crash and error texts go online in the status record; a test plants a
locked string and checks it appears in no crash/error text. **Pictures:** story picture assets get minted opaque ids and
spoiler strings; no node id, fact or title reaches `library_events`, the job wire or the money journal. Whether a story
picture may be shown is derived from the unlock record, not from the picture `revealed` flag (that is the P5-03 reveal
step; C05 keeps them apart). Locked data leaves the phone only inside the Hobbies backup file; the restore preview shows
counts only.

### 3.5 Choices, branch changes and preparation (FQ09)

- Only the owner's **confirmed** pick changes the future plan; a character may suggest, never decide. A choice can be
  changed until a node depending on it unlocks; then it is `locked` (canon).
- Changing it: persist the pick, walk the dependency graph, cancel only `PLANNED`/`PREPARED` dependents and their queued
  generation jobs through the P4-13 queue (money spent stays spent and journaled, C02), reuse what does not depend on
  the choice, plan the new route with **new** node ids. Unlocked chapters, pictures and entitlements are never touched.
  Only one branch is prepared ahead at a time.
- **Preparation horizon.** Today the queue only makes things for earned entitlements (`PREPARATION_HORIZON = 0`,
  `generation/GenModel.kt`), so with no change a chapter is written only after it is earned (a short wait). Preparing
  ahead means paying for content before it is earned: a G07/G10 money decision, owner card 2 gives the direction only;
  the real change is P6-01's, with its own cost card. P5-01 keeps the horizon at 0. When it is raised: the planner must
  re-plan its open requests on start-up (DEFERRED P4-13a B-4) and every unearned job shows only as "New picture"
  (DEFERRED P4-13b design check).

### 3.6 Correction policy (canon repair)

When an inconsistency is found in an **unlocked** chapter:
1. **Default: fix forward.** A later chapter explains or corrects it; the old chapter stays exactly as it was.
2. **Only with the owner's OK on a card: a marked revision**: a new version with a provenance note (what, why, when); the
   old version stays readable in the archive with a "Revised" mark. Never silent.
Locked (`PREPARED`) content can be fixed freely (nobody has read it), with a new canon version.

### 3.7 Old history (B40-T01) and rollout

No story for the past is earned automatically (C05). At activation the app records `storyFrom`. Titles finished before
that appear in a **prologue** as legends of the hero's past (from `CompletionRecord`; unknown data shown as unknown),
which grants nothing. A legacy save restored later never creates entitlements for events before `storyFrom`.

### 3.8 AI output is a proposal, never authority

In P6 a model may draft text, panels or facts. A draft is committed only after the validator passes: chronology,
character identity/reference version, existing facts, both frontiers, content rules (original fantasy, no copied prose
or author imitation, mature but non-sexual, no narration audio). The draft format has **no** fields for XP, gold,
items, activity, entitlements, unlocks or choices. **In P5-01 there is no model:** hand-written synthetic fixtures (a
fake realm, three fake titles, a main arc with one choice) with fixed minted ids prove the rails. No real title names,
no owner data, no AI request, €0.

### 3.9 What the P5-01 build would deliver (after Phase 4 sign-off and its own GO)

- `story.db` with exported schema; Hobbies backup format +1 with exact round trip; older app refuses the new format.
  The real app also writes the new format (with an empty story section) from that build on, so an older Hobbies Test
  build refuses it, as with every format bump.
- Entitlements, `unlock()`, `visibleStory()`, start-up reconcile, choice change with graph invalidation, revisions,
  `storyFrom` + prologue data.
- **Nothing story-related is synced** online in P5-01 (no cloud row, web or connector change; the hero row is unchanged).
  An online story projection, if ever wanted, is its own sync design (rule 8, ChatGPT review).
- Hobbies Test only, behind a switch that is off; nothing visible in the real app (C06: producer accepted with pending
  consumers).

### 3.10 Inherited cases (C11 A15): where each lands

| Case / clause | Here | Elsewhere |
|---|---|---|
| B40-T01 legacy milestones, duplicate claim | §3.7, AC 7 | — |
| B40 data-driven, localization-ready, replayable once unlocked | node/fact text keyed for locales; unlocked stays readable (§3.2) | skipped/revisited chapter, offline, unavailable art → P6-02 (B40-T02) |
| B35 no names/transformations/final bosses leaked in widgets, notifications, previews, accessibility | the wall (§3.4) | per-collection spoiler mode, silhouette, reveal confirmation, TalkBack UI → P5-12/P5-13 |
| B30 no spoiler art by default, future boss identity hidden | wall + picture rule (§3.4) | boss families and art → P5-06/P5-07 |
| B38/B39 trophy room and journal link chapters, timezone test | unlock record has time + game day | screens → P5-13, P6-08 |
| B28 next-reward indicator | owed count only, never a chapter name | indicator → P5-02 |
| B29 quests from real activity | story gives no rewards (§3.3) | P5-02 |
| B41 companions | — | P5-08/P5-09, P6-04 |

## 4. Risk label and review route

- **RISKY** (D144: new backup format). Save format + new ID kinds → at build: two internal reviewers + one external
  ChatGPT review + RISKY emulator run with the core set + short owner phone test (D165).
- This design: one fresh-context design check before the owner cards (done, §9).
- Proposed as one batch (small without real content); if reviewers disagree, split P5-01a store + unlock + wall (RISKY)
  / P5-01b choices and branch invalidation with the queue.

## 5. Acceptance criteria for the later build (executed evidence each)

1. Golden canon fixture: three synthetic titles + main arc; facts flow both ways; chronology holds for any event order.
2. Branch change cancels only unreleased dependents and their queued jobs; new nodes get new ids; unlocked chapters
   byte-identical before/after.
3. Locked data (incl. a fact's future version) absent from every wall consumer, ordinary export, crash/error texts and
   Android's own backup rules; DAO import check passes.
4. Media frontier: a node past the logged position is refused; rewatch/lowered progress never lowers it; provider
   metadata reaches no request.
5. One entitlement and one unlock per trigger under retry, duplicate event, restart between steps (reconcile), restore
   of an older and a same-format backup, and Undo.
6. Story actions leave the ledger, gold, XP and items unchanged.
7. Legacy save (B40-T01): zero automatic entitlements, prologue only; duplicate claim → one entitlement.
8. Backup format round trip exact (owed, locked, unlocked, choices, revisions, `storyFrom`); restore preview counts only;
   older app refuses the new format.
9. Revision keeps the old version readable and marked; fix-forward leaves the old chapter untouched; wrong-completion
   path per owner card 3.
10. I03 and I09 producer tests; draft format has no reward/entitlement/unlock/choice fields.

## 6. The owner's choices (cards)

1. **Approve the story rails** (G14 schema/spoiler stage): the canon store and its records, the spoiler wall, the
   correction policy (fix forward; marked revision only with your OK), `storyFrom` + prologue (no story for the past),
   no online story sync, and a new backup format at build time.
2. **Preparing chapters ahead (direction only; the money decision is P6-01's):** (a) write after you earn it, short wait
   *(recommended for now: no money spent on chapters you may never reach)*; (b) text ahead, pictures after earning;
   (c) text and pictures ahead for the next chapter of each story.
3. **A finish marked by mistake:** (a) the chapter moves to a "by mistake" archive and comes back when you really finish
   *(recommended)*; (b) keep it as it is and let the story fix it forward.
4. **Story for big non-title achievements** (level-up, a full gym week, long streaks; G14 preliminary cadence): (a) a
   short scene for big ones only *(recommended)*; (b) nothing, only titles drive the story; (c) a full chapter each.

Deferred to P6, not asked now: whether you approve chapters before reading them (P6-02 G14 step) and how often the story
asks you to choose (P6-01 literary plan); the rails support every answer.

## 7. Risks and open points

- Real story quality, length and look are not proven here (P6-01/02 same-scene prototype, G14).
- Titles with unknown progress get no media-specific details until progress is logged.
- Locked content inside the Hobbies backup file could be read by someone opening the raw file: accepted, it is the
  owner's own file and the only way to restore exactly.
- Restoring an older backup loses newer story text the same way it loses any newer state; earned chapters are rebuilt
  as owed, so they are written again (a new cost in P6). Shown on the restore preview.
- Cost of drafts is P6 (G07); a cancelled branch's spend is lost money, so only one branch is prepared.

## 8. Order and dependencies

P4-17 accepted (C06 slice) → owner GO for the P5-01 build → P5-02 and later. P6-01 (literary plan) consumes I03.

## 9. Design check (one fresh-context reviewer, before the owner cards)

18 findings (7 high, 6 medium, 5 low; no privacy finding, no repo-rule conflict). All taken in this version:
pending entitlement record (§3.1/3.2), preparation horizon kept at 0 + card 2 (§3.5), minted node ids and flat D128
kinds (§3.1), Android backup exclusion (§3.1), crash/error texts (§3.4), versioned facts (§3.4), Undo vs wrong completion
+ card 3 (§3.2), cross-store order, reconcile and older-backup restore (§3.3), no online story sync (§3.9), picture
visibility from the unlock record with opaque ids (§3.4), media frontier rules (§3.4), inherited-case table (§3.10),
chapter-approval card deferred to P6-02 and card 1 itemised (§6), DAO import check, owed-only count, arc per title,
empty story section in the real app, fixed fixture ids.
