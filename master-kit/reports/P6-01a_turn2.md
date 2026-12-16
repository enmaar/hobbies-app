# P6-01a report, turn 2 (save chain): the story engine stored in story.db

**Batch:** P6-01a turn 2 (D445 split), design `reports/P6-01_P6-04_design.md` §3.1, decisions D241, D243, D445, D447, D448.
GO 2026-12-16 16:24 UTC (coordinator relay of the owner's standing "start the next save-chain batch automatically", after
P5-14b #173 merged). **Risk:** RISKY (D144: new backup format 27, story.db rewrite = migration). Touches the save format,
so it gets the two internal reviewers plus one external ChatGPT review (rule 19). **Branch:** `claude/project-thread-l40vrf`.

## What was built
- **Story version 2** (`story/StoryModel.kt`, D241/D447): a node gets `lang` (`en` only), `src` (`Src(job, check)`: the
  writer job id and the `DraftCheck.VERSION` that passed the text) and `panels` (`Panel(asset, alt, caption, lines)`,
  `PanelLine(speaker, text)`); the canon gets `scenesFrom` (D243, set once) and `tickets` (`DeskTicket(job, target, node,
  state)`, OPEN → STORED / REFUSED / CANCELLED, never removed). `StoryState.VERSION = 2`.
- **Rules** (`StoryRules.problem` / `transitionProblem`): version 2 only; `scenesFrom` only on a switched-on story and set
  once; `lang` known; `src` = a minted `job_` id with a known validator version, naming a STORED ticket of the same node;
  panels bounded (24 panels, 12 lines, 2,000 chars, minted `ast_` ids, non-blank speakers); tickets with minted unique
  job/target ids, a known node, at most one OPEN per node and at most 2 REFUSED per node (D154); a ticket is never removed
  and a settled one never changes. An unlocked node's new fields can't change (the existing "node-changed" rule).
- **Desk in the canon** (`StoryDesk`): the desk is its tickets (`Desk(tickets)`, the old maps are read-only views); a
  stored draft sets the node's text, `src`, facts and its STORED ticket in one change; a refused one keeps its REFUSED
  ticket (tries survive a restart); a duplicate delivery is a no-op also when the desk lost its tickets (`src` checked);
  `prepare` clears an old `src`.
- **Stored engine** (`StoryEngine.passStored`, `switchOn`, `chooseStored`; `Story.reconcile`, `Story.engineOn`;
  `StoryInputs.kt`): the exact turn-1 pass on story.db's canon, its tickets and its `scenesFrom`, written in the same one
  story.db transaction as before (all or nothing). Runs only in Hobbies Test with the free mock writer
  (`Story.engineAllowed`); in the real app a canon with `scenesFrom` is reconciled as in P5-01 (real writer and real-app
  switch: P6-01b, D248). The shadow (`StoryShadow`) and the stored engine share the input builder.
- **Upgrade path (D448):** `StoryBackup.decode(section, format)`: formats 16–26 must hold version 1 in P5-01's exact
  spelling (`encodeV1`; any new field or version 2 refuses the file), then are upgraded in memory (defaults only); format
  27 must hold version 2. `StoryRows.read` reads a version-1 story.db the same way (no tickets or scene clock allowed in
  it; unknown row kinds and future versions refused); `Story.upgradeIfNeeded` rewrites it as version 2 once, only after a
  checked whole-phone safety copy (`before-p601a-…`); a failed copy leaves story.db untouched and the story waits
  (`upgrade:no-copy`). `Story.engineOn` also makes a safety copy before stamping `scenesFrom`. A restore of a pre-16 backup
  keeps `scenesFrom` like `storyFrom`.
- **Backup format 27** (`BackupFormat.CURRENT`, format history text): older apps refuse it ("made by a newer version").
- **D242 wire v2 moved to P6-01b** (D447): its first consumer is the real text writer; this batch changes one shared
  contract (the save format) only.
- Hobbies Test: hook `test_p601a store:get|on|on:all|run|failcopy|v1` (numbers only; `P601aHooks`), smoke section
  `P6-01a2` (`scripts/smoke-sections/0711-P6-01a2.sh`, shard 6).

## Evidence
- Executed locally: full unit suite 2,260 tests, 0 failures, 10 skipped (as before). New `StorySaveV2Test` (10 tests after the review fixes): stored pass + provenance + settle, engine off/on and the scene clock,
  tries/stored jobs/duplicates across a restart (rows round trip), branch cancel on a stored canon (AC2), invalid D241
  fields and tickets, story.db rows v2 round trip and v1 upgrade/refusals, format 27 round trip + older app refuses,
  every format 16–26 story section restores into version 2 and mixed/altered sections are refused (AC4), golden files
  written by the pre-batch code (commit 3474456, pinned by SHA-256 in `app/src/test/resources/p601a/`) read back as
  version 2 from a backup section of every format 16–26 and from story.db rows, and an owner revision clears `src`.
- Static checks: `check-story-wall.sh` (+ self-test), `ids-check.mjs`, `check-test-hooks.sh`, `smoke-select.sh --self-test`.
- CI build + targeted emulator run `[smoke-only:P6-01a,P6-01a2]` on the head commit: see the PR (evidence of record).

## D319 checklist (implementer's own answers; reviewers answer separately)
R1 older data wins: a version-1 section/database is read strictly and upgraded with defaults only; nothing older is
overwritten without a safety copy · R2 crash mid-save: one story.db transaction per pass; the v1 rewrite happens after a
checked copy; a crash before it leaves the v1 rows readable · R3 paid twice: nothing paid (mock, €0); tickets keep tries
and stored job ids across restarts and restores, duplicates are no-ops · R4 loose import: strict exact-spelling decode
per format, unknown row kinds/versions refused · R5 ID stability: no new ID kind; existing ids unchanged; `job_`/`ast_`
minted · R6 privacy: synthetic fixtures; no text leaves the phone; the hook prints numbers only.

## Review (rule 19, RISKY: 2 internal + ChatGPT)
Two fresh-context reviewers (high effort), D319 R1–R6 answered: **A 9.2 / B 9.2**, both ACCEPT WITH MINOR FOLLOW-UP, no
data-loss, corruption, update, restore, signing, privacy or money finding. Fix list applied:
- A F1 / B F1: golden files from the old code (above) instead of only self-made version-1 sections.
- B F2: `revise` clears `src`. Test.
- A F2 / B F3b: switch-on fail-closed checked on the device (`store:failcopy` → `store:on:all` = off, no copy); KDoc and D448
  wording (copy when a story.db exists). B F3a: no safety copy while a restore runs.
- A F3: the device section fails instead of skipping the version-1 upgrade checks.
- A F4: `Story.engineReport` is `internal` and named in `check-story-wall.sh` (only the engine hook may use it).
- A F5: the engine's inputs are gathered only when its clock is set.
- A F6/B F4/B F5/B F3c: DEFERRED "P6-01a turn 2". A F8: test count corrected.

## ChatGPT review and closeout (2026-12-16)
External review: **BLOCK, 8.2/10** (F01–F05). Same architecture, D447/D448, format 27 and scope; no redesign, no new
D-number. Failing-first: the new `StoryCloseoutTest` (13 tests) was run on the pre-fix code and **9 failed** (all F01 and
F03 cases, and 4 of the 8 F02 race cases; the other 4 F02 cases cover boundaries the old code already stopped at), then
all 13 passed after the fixes.
- **F01 strict story.db reading** (`StoryRows.read`): only the known metadata keys (`version`, `storyFrom`, `canon`, plus
  `scenesFrom` from version 2; a duplicate key is refused too) → `db:meta`; a version-1 node row with `lang`, `src` or
  `panels`, even at its default → `db:fields`; each row's key must equal its record's id (arc/ent/node/fact/choice/
  unlock id, frontier key, ticket job) → `db:id`; the upgraded canon must pass `StoryRules.problem` → `db:invalid:<rule>`.
  Earlier fixed codes unchanged; the golden P5-01 rows still read back (test unchanged and green).
- **F02 restore race**: the rewrite and the switch-on moved into `StorySwitch` (no Android; `Story` wires it to the story
  lock, `RestoreGuard.epoch` and `Backups.safetyCopy`). Both take one restore generation (`RestoreEpoch.current()`) at
  the start and check it at the first look (inside the lock), before the copy, after the copy and inside the lock just
  before the write; a restore that runs, ran or started at any of those points abandons the work (rewrite:
  `restore-active`; switch-on: `false`) and nothing is written over the restored story. The no-story.db path is tied to
  the same generation; a story that appears there without a restore stops with `upgrade:no-copy` (no write without a
  copy). Deterministic coroutine tests (`runBlocking`, the real `Mutex` and `RestoreEpoch`, an in-memory store with the
  Room store's write rules): restore during the inspection, during the copy, after the copy before the write (rewrite);
  during the switch-on copy, before the switch-on write, and creating the story on a phone without one (switch-on);
  plus the normal one-copy paths and "restore running = refused".
- **F03 ticket lifecycle**: an OPEN ticket is valid only on a PLANNED node with tries left (fewer than 2 REFUSED) →
  `ticket-open` in `StoryRules.problem`, so story.db rows (`db:invalid:ticket-open`) and format-27 sections
  (`backup:ticket-open`) that hold one are refused. `StoryRules.choose` itself now closes the cancelled nodes' open
  tickets (CANCELLED) in the same change as the cancel, so the pick's result is always valid on its own
  (`StoryEngine.chooseStored` returns the same canon). Hostile row and section tests.
- **F05**: `StorySaveV2Test` compares `switchOn` on a switched-on canon directly with the canon.
- **F04 executed evidence**: below (final code).
- Kept as **mandatory P6-01b activation prerequisites** (DEFERRED "P6-01a turn 2"): the paid writer's per-node try limit
  comes from the non-rewindable journal (not the restorable tickets), and orphan OPEN tickets are closed on start-up.

**Closeout verification (D110, fresh reviewer, high effort): 9.3, ACCEPT**, F01–F05 all fixed, no data-loss, corruption,
restore, update or signing finding; hooks and device-check expectations unchanged. N1 (low) applied: `Story.reconcile`
returns early while the restore guard is on instead of raising `restore-active`. N2 (info) in DEFERRED.

### Final evidence (F04)
- Local, final code: full unit suite **2,275 tests, 0 failures, 10 skipped**; `check-story-wall.sh`, `check-test-hooks.sh`,
  `ids-check.mjs` (300 PASS) green.
- CI runs (Build APK = unit tests + APKs; Smoke = targeted emulator run `[smoke-only:P6-01a,P6-01a2]` with the core set:
  install, update over the previous build, start-up, +1, backup and restore round trip):
  - `3d04277f` (F01–F05 fixes): Build APK 49871621770 **success**, Smoke 49871621931 **success**.
  - `67223d3c` (final app code: + review N1): Build APK 49872080436 **success**, Smoke 49872080381 **success**.
  - Then `integration` merged in (D311; docs conflicts only in DECISIONS/EXECUTION_ORDER, resolved keeping both sides):
    local full unit suite on the merge **2,331 tests, 0 failures, 10 skipped**; its own Build APK + Smoke runs on the PR
    head are the evidence of record for the merge commit (listed in the PR).

## Residual risks / deferred
- The stored engine feeds no reveal yet (`StoryShadow.scenes` stays the P6-03 hook in Hobbies Test); wire the stored
  scenes into the reveal with P6-01b/P6-03 activation.
- OPEN tickets never persist with the in-pass mock writer; with the queue (P6-01b) an OPEN ticket restored from an older
  backup may name a job the queue no longer has: P6-01b must close such tickets (no blind resend).
