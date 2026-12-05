# B21 closeout report: findings F01–F05

## 1. Batch, commit, build
- **B21 closeout** after the independent review of build 205 (`95724ce`, 8.3/10, focused closeout). Still **RISKY** (D32): hero state, replay reward eligibility, linked-app sync.
- Repository `enmaar/hobbies-app`, branch `claude/project-thread-a4qk4t`. Closeout code `845ed4b`, `5123d1b`, `bd12ffb` on top of the reviewed `e1ca1df`; build 209 is `bd12ffb`.
- **Build to install:** Hobbies Test build **209**: https://github.com/enmaar/hobbies-app/releases/tag/hobbies-test-209 · `Hobbies-Test.apk` · SHA-256 `8a7e1442b2aeef2ca1af482bbdd1d3930f721d503d52253ac7777f41526afcac` · package `com.hobbies.tracker.test` · test key only (cert `6abcf068…`).
- Preserved: D60, D62, D64, D66–D71, Room v6, backup format 10, every reward id and rate. No economy change, no Supabase change, nothing deployed, nothing merged.

## 2. Findings and fixes

### F01 Replay transaction integrity
- **Evidence instead of "anything changed":** `ProgressOps.replay(id, fromFinishedAt, opId, reset)` now writes an operation record (`OpRecord(opId, "REPLAY", …)`) in the **same transaction** as the title reset, and refuses an operation it already applied. `Snapshot.replays` carries these ids (`OpDao.replayOps()`, a query on the existing `operations` table, no schema change), and `Runs.reconcile` commits a pending replay **only** when its operation id is in that set, or when the title carries that replay's exact start time (`startedAt == pending.at`, written by the same transaction; covers a save recovered from the online profile, which has no operation records). A correction, a reopen, "Put back in the queue", Undo or a delete never commits it; a pending replay without that evidence is dropped after 2 minutes (also for a deleted title).
- **Failed requests:** `Repository.replay` cancels the pending run at once (`RpgStore.cancelReplay`, `Runs.cancel`, only that operation id) when the reset is refused or throws. A replay operation already recorded in the database answers DONE before anything else.
- **Durable identity:** `TitleRuns.replayOps` keeps every committed replay operation (the 20-entry trim is gone; at most one per title per day).
- Files: `rpg/Runs.kt`, `data/ProgressOps.kt`, `data/Stats.kt` (`Snapshot.replays`), `data/Db.kt` (`replayOps` query), `data/Repository.kt`, `rpg/RpgStore.kt`, `rpg/RpgEngine.kt`.

### F02 Stable replay reward eligibility
- `RpgEngine.replayBoss(b, logged, goal, run)`: the replay boss's damage is its own D64 boss run (`stable.bosses["<id>:r<n>"]`: fixed max HP, anchors on any length or count change), capped by **progress logged in the run over the run's goal**. The goal is fixed when the replay is asked for (`Runs.goalOf`, stored in `PendingReplay`/`TitleRuns.goal`/`goalUnit`) and never read from the current duration again.
- **Progress contract** (`Runs.recorded`, matching `ProgressRules`): +1 and linked-app reports record units (chapters, episodes, percent, hours); game timers record hours; audiobooks with a known length count listening minutes (their timer counts the time left down); manga, episode and e-book timers are time only (0); finishing records nothing; a typed correction makes no log.
- Goals: manga = chapters reached (or the total), shows = episodes watched, e-books = 100 %, audiobooks = total minutes (else chapters), games = hours of the finished run (else the boss length).
- Kill only when finished **and** logged ≥ 90 % of the goal (unchanged D68 option A threshold). Same rates, same ids (`drop:<id>:r<n>:<k>`, `kill:<id>:r<n>`). This is how option A is implemented, not a new eligibility policy; no owner decision was needed.
- A run from build 205 without a goal gets one once from the title at that time (test builds only).

### F03 Reliable completion history
- **Store path:** `RewardRound.prepare` (used by `RpgStore.process` and by the tests) now lists each run's boss rewards in its completion record **every round**, also when nothing new is paid and the store returns early; `RewardRound.pay` lists the rewards just paid. The separate call in `RpgStore.process` is gone. `Runs.noteRewards` targets the latest shown record of each run and fills a closed run's missing list once (reward ids are per run, so this is exact); a list already written in a closed run never changes.
- **Delete:** `Repository.delete` erases the history only after the deletion itself was saved (title gone), never before.
- **No hero:** `Runs.notReady` / `RpgStore.openReplay` refuse a replay without a hero (`NO_HERO`, "Make your hero first (Hero tab)") and while the hero isn't migrated yet (BUSY). The title is never reset without its history being kept.

### F04 Caught up action and prompt consistency
- **Set aside everywhere:** `Item.setAside` now includes Caught up (phone: no +1 from app, widget, notification or tile, no new timer, no "Open in"); web `places.js` (`placeOf`, label, `setAside`, `withPlace`); Claude connector `setAside`, shelf list and descriptions, `log_progress` refusal text. Corrections, "It's really finished", Resume, Start now and Pause instead stay. (Full web presentation stays B45.)
- **Linked apps:** `recordSync` now records a **"Caught up?"** question (`FinishAsk.caughtUp`, `CompletionRules.askCaughtUp`) when a linked-app report reaches the newest chapter/episode that is out of a running title, before and after the save (the B17 F05 pattern), instead of only suppressing "Did you finish it?". `CompletionRules.askNow(ask, item)`: ASK at the newest chapter out, WAIT while the report isn't saved, DROP when finished, gone, already Caught up or no longer running. The dialog (`BossDefeated.kt`) offers Wait for more / Keep it as my pick / It's really finished. Repeated or stale reports ask nothing (`CaughtUp.reached` needs a step onto the newest chapter), one question per title at a time, and the current pick never changes by itself.
- The Claude connector change is in the repository only; deploying it to the live project needs the owner's approval (rule 8). Until then the deployed connector shows Caught up titles as Paused and would log a session on them.

### F05 Synchronization gate transaction
- `recordSync` no longer opens the gate before the report is saved: it remembers (run, gate) and calls `RpgStore.openGate(itemId, run, gate)` only after `ProgressOps.sync` returned Done; `Runs.opened` clears the gate only for the same run and the same gate value, so an old or overlapping report (or one read before a newer replay) can't open it. A refused lower report keeps the gate, so a late report at the old end is still ignored. The gate lives in the hero file (survives a restart).

## 3. Tests
- **Unit tests** (`./gradlew testDebugUnitTest`, CI Build APK): **565 passed, 0 failed** (build 209, run 47538010500). Web and connector checks in the same run: all PASS (sync-db 56 passed, 0 failed; connector-db all B21 F04 checks PASS). Earlier rounds, kept for the record: build 207 (run 47534523297) had 1 failure, `CompletionCloseoutTest.f05_memoriesAndAnswersAreSavedOnTheAppScope` (a source-order check: the new Caught up dialog was placed before the finish dialog), fixed in `5123d1b` by moving it after.
  - New in `RunsTest` (14): F01 failed reset then unrelated reopen never commits; interruption after the database commit is committed from the operation record (also long after the window) and the same operation is refused twice; recovery without operation records uses the reset title; deleted before the reset drops the pending and keeps history; replay operations kept for good (25+). F02 shorter/longer totals and a look-up length unlock nothing, finish without enough logged progress pays no kill; manga timer sessions give no replay loot, Undo takes the step back, a fully logged run pays its kill once at the first rate; games (hours, a new length changes nothing) and audiobooks (listening minutes). F03 migrated records list loot earned before through the store path with nothing new paid; no hero means no reset. F04 Caught up takes no +1 but corrections, Resume and finishing work; a linked app at the newest chapter asks "Caught up?" once, the pick unchanged, repeated reports ask nothing, WAIT/DROP. F05 a refused lower report keeps the gate so a stale old report is still ignored, survives a restart, a saved lower report opens it; the gate belongs to its run.
  - The test helper now mirrors `RpgStore.process` exactly (same early return, no extra bookkeeping) and `Repository.replay`/`recordSync`.
  - One existing assertion changed on purpose: `caughtUp_shelfQueueAndNewContent` now expects Caught up to be set aside (F04 asked for it).
  - Web and connector checks (CI, local Postgres): `sync-db.test.mjs` "B21 closeout F04 web" and `connector-db.test.mjs` "B21 F04" (log_progress refused on CAUGHT_UP with nothing changed, shelf reported, kept by edits, explicit finish works).
  - Before CI: a local plain-JVM run of the pure suites passed (RunsTest 30/30, ProgressOps 18, DurableOps 8, Surprises 11, ProgressStep 5, ProgressRewards 3).
- **Targeted emulator check (RISKY gate):** **PASS** on build 209 (`bd12ffb`), run 47538010551: update from Hobbies Test 201 to this build, **374 OK, 0 failed (46 B21 checks), Crashes: 0**, core set (install, update, startup, +1, backup/restore round trip) included. Earlier round: build 208 run 47534926863 had 373 OK and 1 failure in the new 'no +1 while Caught up' device check; the app was right (the hook's second +1 fell inside the double-tap window and was answered DUPLICATE before the Caught up check), so only the test hook changed (`bd12ffb`, explicit amount).
  - New device checks: no +1 while Caught up; a linked app at the newest chapter asks "Caught up?", not "Did you finish it?", report saved, nothing moved.

## 4. Carry-overs recorded
- **B20 previous-build device backup restore: PASSED** (B21 emulator run 47518362659: the format 9 backup made on Hobbies Test 201 restored on build 205 with its seal matching). Recorded in RELEASE_GATE.
- **B04b hero read-back production release blocker: still UNRESOLVED.** D71 first-production-release safeguards (one-time backup, reinstall, restore with the owner's OK) unchanged.
- Claude connector: F04 guard committed, **not deployed** (needs the owner's approval).

## 5. Owner phone retest and review
- Short retest: `reports/B21-closeout_phone_steps.md`. Review prompt: `reports/B21-closeout_chatgpt_prompt.md`.

## 6. Rollback
- No new data format: the new fields (`goal`, `goalUnit`, `FinishAsk.caughtUp`) are optional with defaults; operation records use the existing table. Reverting this commit leaves saves readable by build 205.
