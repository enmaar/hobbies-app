# P6-04a report, save part: what the characters remember (story version 3, backup format 28)

**Batch:** the save part of P6-04a (design `reports/P6-01_P6-04_design.md` §3.2 "Memories", "Sync and backup"; AC4,
AC8), the next save-chain batch after P6-01a turn 2 (#189). GO 2026-12-16 19:15 UTC: coordinator relay of the owner's
standing "start the next save-chain batch automatically". **Risk:** RISKY (D144: new backup format 28 and a story.db
rewrite = migration). It touches the save format and adds an ID kind, so it gets the two internal reviewers plus one
external ChatGPT review (rule 19). **Decisions:** D244, D247 (owner card: C), D403, D404; D401 unchanged (the talk and
its memories stay Hobbies Test only until the owner approves G21's memory half). **Gates:** G09, G14, G21 stay OPEN.
**Branch:** `claude/project-thread-dk78hd`.

## What was built
- **Story version 3** (`story/StoryModel.kt`, D403): `StoryMemory(id, character, source, ref, at, summary, scope,
  state)` and on the canon `memoriesFrom` (the memory clock, set once) and `memories` (sorted by id). `StoryState.VERSION = 3`.
  - id: minted `mem_<32 hex>`, a new D128 kind registered in Kotlin only (`Ids.KINDS`; phone-only like `hid`).
  - character `hero` / `companion` / `all`; source `finish`, `evolve`, `boss`, `raid`, `choice` (story events),
    `talk` (D247 C conversation summary), `bookmark` (one shown line); scope follows the source (story / personal).
  - ref = the stable event it came from (`finish:<log id>`, `evolve:<item>:<form>`, `boss:<encounter id>`,
    `raid:<monday>`, a choice id, `talk:<bubble>:<game day>`, `<line key>@<time>`), so one event is remembered once.
- **Rules** (`StoryRules.memoryProblem`, `memoryTransitionProblem`): minted unique ids, known character / source /
  scope / state, time > 0, one-line ref ≤ 200, one memory per character and ref, an active summary is one trimmed line
  ≤ 140 characters, a deleted one has no text, memories need the clock, at most 20,000. A normal write never removes a
  memory, never changes its id, character, source, ref, time or scope, never un-deletes it; only an active summary may be
  edited; the clock is set once.
- **What is remembered** (`story/Memories.kt`, pure): `events(hero, items, logs, story)` gives the significant events
  (a FINISH log, a companion's new form, a won non-rollout boss fight, a cleared raid, a picked choice whose question
  is visible); `remember` keeps those at or after the clock, once, never one tombstoned on this phone. `talked` keeps a
  template summary per question topic per game day (D247 C: never the spoken lines); `bookmark` keeps one shown line
  word for word (double tap = one). `edit`, `delete` (text gone at once), `applyTombstones`, `relevant` (≤ 5, for
  P6-04b), `recall` (event memories only, checked like every line), `export` (plain text, active summaries only). Every
  summary passes `clean` (one line, ≤ 140, no placeholder, no reward or guilt word). Names pass `TalkLive.safeName`
  ("Gold Rush" titles are left out). No private habit, place, time-of-day, note or rating input exists (field-name test).
- **Tombstones outside the save** (`story/MemoryTombstones.kt`): ids and `ref:<character>:<ref>` lines in
  `noBackupFilesDir/memory-tombstones.txt` (never a text; not in Android backup, device transfer or the Hobbies
  backup), written before the delete reaches story.db; file replaced whole (temp + rename). After every restore
  `RestoreEngine` applies them (`SaveStores.memoryTombstones`) before writing the story, so a memory forgotten after a
  backup stays forgotten when that backup is restored on this phone (on a new phone it comes back, as the G21 card says).
- **story.db** (`StoryRows`): `mem` rows and the `memoriesFrom` meta key from version 3 only; a version-2 or version-1
  database with either is refused. `StorySwitch` rewrites any older database (1 or 2) as version 3 once, only after the
  checked whole-phone safety copy (the D448 path, unchanged: `before-p601a-…`, fail closed, one restore generation).
- **Backup format 28** (`BackupFormat.CURRENT`, format history text; `StoryBackup`): format 28 holds story version 3;
  format 27 must hold version 2 in P6-01a turn 2's exact spelling (`encodeV2`; a memory field or version 3 refuses the
  file); formats 16–26 version 1 (`encodeV1`). Older sections are upgraded in memory. A format-27 app refuses format 28.
- **Story API** (`Story`): `memories`, `rememberEvents` (inputs read before the lock, dropped when a restore ran
  meanwhile), `rememberTalk`, `bookmark`, `editMemory`, `deleteMemory` (tombstone first), `exportMemories`, `recall`,
  `memoryTombstones`; one checked write each; nothing is written and no story.db is created when nothing changes.
- **Screens (Hobbies Test only, D401):** on the Hero talk a tap on a hero or companion line keeps it ("Kept in
  memories."), an answered bubble keeps the day's topic summary, the open remembers new events, and a plain greeting may
  add one recall line. Settings › Home & moments: "What they remember" (list, Edit, Forget with a confirm, Share as
  text through the share sheet, like the story export).
- **The P6-04p proof** keeps its in-memory book as `MemoriesProof` (unchanged behaviour; its screen and hook only).
- Hobbies Test: hook `test_p604m get|v2|failcopy|events|talk|keep|edit|del` (numbers and fixed codes only;
  `P604a2Hooks`), smoke section `P6-04a2` (`scripts/smoke-sections/0712-P6-04a2.sh`, shard 6).
- Docs: DECISIONS D403/D404, `content/story/DIALOGUE_BANK.md` §6 (summary templates), EXECUTION_ORDER, DEVELOPMENT_LOG.

## Evidence
- **Executed locally** (Hobbies Android build environment): full unit suite **2,342 tests, 0 failures** after the fixes
  of older format-27 assertions (17 tests that pinned format 27 / story version 2 updated to 28 / 3 with the history
  note; none weakened: the "next format is refused" test now uses 29); `StoryMemoryTest` 11 new tests; `assembleDebug`
  OK; `check-story-wall.sh` ok; `check-test-hooks.sh` clean; `smoke-select.sh --self-test` 0 failures;
  `.claude/hooks/test_hooks.py` 97/97; `ids-check.mjs` 300 cases pass (web and connector lists unchanged).
- **Golden files:** `app/src/test/resources/p604a/story-v2-*.{json,tsv}` were written by the code of integration
  `d5b9ee7` (before this batch, in a separate worktree) and are pinned by SHA-256 in `StoryMemoryTest`.
- **CI** (evidence of record): `Build APK` and the targeted emulator run `[smoke-only:P6-04a,P6-01a2,P6-04a2]` on the
  head commit; see the PR.

## Reviews
- **Round 1** (two fresh-context reviewers, high effort): A 8.4 BLOCK, B 8.0 BLOCK. Fixed in round 1:
  - F1a: the P6-01a2 device section still expected story version 2: `smoke.sh` now reads `STORY_VERSION_NOW` from
    `StoryState.VERSION` (like `BACKUP_FORMAT_NOW`), used by P6-01a2 and P6-04a2.
  - F1b: a Hero visit with the talk on created story.db and started the memory clock. Now `Story.rememberEvents` does
    nothing without story.db or a running clock; the clock starts only with the first kept memory (talk answer or
    bookmark), or the Hobbies Test device check (`start = true`). New device check: a Hero visit leaves a version-2
    story.db at version 2, no clock, no copy. D403 wording updated.
  - F2: the tombstone list is written through `LocalFiles.writeAtomic` (durable, read back, never deleted first); new test
    with rename and atomic replace both failing: the earlier list stays byte for byte.
  - F3: forgetting a memory deletes the cached text export. F4: the talk summary uses the game day (04:00), not the
    calendar date. Doc fixes (`memoryProblem` KDoc, `BackupFormat.storyOf` comment).
  - Rest in `DEFERRED.md` "P6-04a save part".

- **Fix check** (fresh reviewer, on 4b13d5a): 9.2 ACCEPT; CI on 4b13d5a green (Build APK 49891060331, targeted emulator
  run 49891060489).
- **ChatGPT** (owner, 2026-12-16 20:29 UTC): 7.5 BLOCK, F01-F06. Closeout:
  - F01: `Story.readForBackup` (every memory reader, the backup and the export) applies this phone's tombstones inside the
    story lock; every memory write applies them too, so a forget cut short after its tombstone is hidden and stored with
    the next change. `deleteMemory` writes the tombstone and the canon in one story-lock section after the restore checks;
    `replaceForRestore` re-reads the list in the lock and the restore check compares with the list as it is then.
    Tests: interrupted forget (view, export, backup, next write) and a forget landing during a restore.
  - F02: talk summary, bookmark, edit and forget carry the restore generation their screen data was read in
    (`Story.generation()`); `Story.commitAllowed` drops a change when a restore runs or ran since. Unit test + device
    check `test_p604m stale` (all four refused, nothing changes).
  - F03: a bookmark's ref is the line's key + when that line was put on screen (`shownAt`), so the same shown line is
    kept once, also after an edit or a forget (any state and tombstones count). Tests + device check (keep again after edit).
  - F04: one canonical ref rule `StoryRules.memoryRefOk` (no control character, no outer space, bounded) used when making,
    reading story.db, backups and the tombstone list (read exactly, never trimmed); an active summary must equal
    `Memories.clean`; nothing before the memory clock. Tests through `StoryRows.read` and `BackupCheck.inspect` (with a
    control case proving the rewrite itself is accepted).
  - F05: the text export is written by `Story.exportMemoriesFile` under a lock with a forget counter: an export read
    before a forget is never written after it; a cached file that can't be removed is emptied or fails with a fixed code.
  - F06: the tombstone list is never trimmed; when full (100,000 lines) a forget is refused and nothing changes. Test.
  Unit suite 2,373 tests, 0 failures (after merging integration).
- **Closeout fix check** (fresh reviewer, cf3f509): 8.6 BLOCK on two gaps, both fixed: F02 the screen's generation is
  `RestoreEpoch.current()` (-1 while a restore runs, so data read mid-restore never commits; screens re-read when a
  restore ends); N1 `Memories.clean` turns every control character into a space (making and checking now agree; a tab in
  a title no longer blocks memory writes). A talk or bookmark from before the clock (phone clock went back) is skipped.

## Acceptance (design §5, the parts in this batch)
- AC4: every older story section (formats 16–26 version 1, 27 version 2) restores into version 3 exactly; altered or
  mixed sections are refused; an older app refuses format 28; round trip equal (`StoryMemoryTest`, `StorySaveV2Test`,
  `LegacyRestoreMatrixTest` with a relabelled format 27).
- AC8: bookmark, edit, delete, export, restore (D247 rule): a memory deleted after a backup stays deleted after
  restoring that backup on the same phone (unit test through the real restore engine + device check); no transcript
  stored (summaries are templates; the only verbatim text is a line the owner bookmarked).
- AC11: emulator section `P6-04a2` + core set.

## Residual risks and limits
- On a new phone the tombstone list is empty: a memory forgotten after the restored backup was made comes back (by
  design, stated on the G21 card).
- An undone finish leaves its memory (the owner can forget it); memories are not rewards and pay nothing.
- The memory clock starts at the first memory; events before it are never back-filled.
- Real-app exposure: none (the switch, the Hero lines and the card are Hobbies Test only, D401). The format and the
  story.db rewrite do reach the real app (an empty memory book).

## D319 checklist
R1 older data wins: strict per-format reading, pinned golden v2 files, never-removed records. R2 crash mid-save: one
story.db transaction per change; the version-3 rewrite only after a checked safety copy; the tombstone is written
before the delete. R3 paid twice: nothing is paid. R4 loose import: strict decoding, exact spelling per format, rules
after the upgrade. R5 ID stability: minted once, never re-keyed; refs are existing stable ids. R6 privacy: phone only,
never synced or sent, no private-habit input, synthetic data in tests and fixtures, numbers-only hook output.
