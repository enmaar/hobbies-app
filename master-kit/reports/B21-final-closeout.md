# B21 final closeout report: findings C01–C03

## 1. Batch, commit, build
- **B21 final closeout** after the independent review of build 209 (`bd12ffb`, 9.2/10, final focused closeout). Still **RISKY** (D32): hero state, replay reward eligibility, linked-app sync.
- Repository `enmaar/hobbies-app`, branch `claude/project-thread-a4qk4t`. Final closeout code `558efa3` (one commit on top of the reviewed `bd12ffb` and docs `ddbda7d`).
- **Build to install:** Hobbies Test build **210**: https://github.com/enmaar/hobbies-app/releases/tag/hobbies-test-210 · `Hobbies-Test.apk` · SHA-256 `2a49555054bafcb9abb376f043d4eccd9f0b22b82b2100846a7d72d52d452426` · package `com.hobbies.tracker.test` · test key only (cert `6abcf068…`).
- Preserved: D60, D62, D64, D66–D71, Room v6, backup format 10, every reward id and rate, the 90 % threshold. One owner decision recorded: **D72** (C03, below). No economy change, no Supabase change, nothing deployed, nothing merged.

## 2. Findings and fixes

### C01 Replay transition synchronization
- **Reports wait while a replay is pending** (`Runs.holdsSync`, checked first in `Repository.recordSync` and in `Runs.gate`): between the title reset and the reward round that commits the new run, the old run's gate no longer applies and the new run's gate (still inside `PendingReplay`) is not in force yet, so every linked-app report for that title is ignored. Nothing is lost: reports carry absolute progress and the next sync reads again; a pending replay ends at the next reward round (committed from its operation record) or is dropped within 2 minutes.
- **Restart in the middle:** the pending run lives in the hero file, so after a restart reports keep waiting until the first reward round commits run n+1 (from the REPLAY operation record) and its gate takes over (F05 rules unchanged).
- **One consistent read:** `Repository.snapshotNow` reads titles, logs and the REPLAY operation records in **one database transaction** (`db.withTransaction`), so reward processing never sees a replay's operation record without its title reset, or the reverse. As a second guard, `Runs.reconcile` never commits a pending replay while the title in the snapshot still is the finished run it replays (`finishedAt == fromFinishedAt`).
- A report read before the replay and applied after it is still refused by the B04a field check (the reset changed the fields it read).
- Files: `rpg/Runs.kt`, `data/Repository.kt`.

### C02 Caught up inbox lifecycle
- `CompletionRules.keep(ask, item, declined, now)` gives each kind of question its own validity and retention in `CompletionRules.reconcile`:
  - **"Caught up?"** stays while the title is still running, not finished, not already on the Caught up shelf, and at the newest chapter / episode out by `CaughtUp.atLatest` (which includes B20's look-up-only counts that `Progress.atEnd` does not know), or within the 10-minute grace time while its report may not be saved yet. A "Not yet" given to an earlier finish question no longer blocks it. It waits through quiet hours and restarts like any question (the screen still never asks at night or while driving).
  - **"Did you finish it?"** keeps its B17 rules, and is dropped for good once a look-up says the title is still running (D66); `askNow` answers DROP for it too. A dropped question is never brought back by a later metadata change; only a new linked-app report can ask again.
- Files: `data/Completions.kt`.

### C03 Reliable fixed replay goals (D72)
- `Runs.goalOf(i, tr)` now returns `Goal(goal, unit, best)`: the goal is the larger of
  - `Runs.knownSize`: what is known about the whole title: your own total **and the look-up's chapter / episode counts** (B20), 100 % for e-books, the audiobook length; guessed sizes (default boss sizes) never count;
  - `best`: the furthest progress **any** run of the title reached (`TitleRuns.best`, stored with the run, never lowered).
- So a manga marked finished at chapter 3 of a known 120 has goal 120; a run finished early, or a shorter replay, never lowers the next run's goal; a length correction never changes a goal already fixed, and a lower correction later can't push the next goal below progress really reached.
- **Games (owner decision D72, decision card 2026-12-05, option "At least half its length"):** a game's known length (look-up or your own) counts for half (`Runs.GAME_LENGTH_SHARE = 0.5`): the goal is your longest run, but at least half the known length. A game marked finished after one hour of a 40-hour game gets a 20-hour goal; a player who finished in 30 hours gets 30.
- Unchanged: D68 option A, the 90 % kill threshold, rates, reward ids (`drop:<id>:r<n>:<k>`, `kill:<id>:r<n>`), the D64 replay boss.
- New fields (`best` in `PendingReplay`/`TitleRuns`) are optional with defaults; no data format change.
- Files: `rpg/Runs.kt`, `master-kit/DECISIONS.md` (D72).

### Documentation corrections
- **210 in the phone checklist:** the reviewed commit `bd12ffb` still had the placeholder; it was filled in the docs commit `ddbda7d` right after (build 209). This round's checklist is `reports/B21-final-closeout_phone_steps.md`.
- **RELEASE_GATE:** the B21 web/Claude line now says that the web recognises Caught up as its own set-aside place and that the connector in the repository does too, while the deployed connector does so only after the (owner-approved) deployment. New release-candidate check for C01 (sync during a reread start and after a restart).

## 3. Tests
- **Unit tests** (`./gradlew testDebugUnitTest`, CI Build APK): **571 passed, 0 failed** (build 210, CI run 47549593824; 565 before + 6 new). Web and connector checks in the same run: all PASS (sync-db 56 passed, 0 failed; connector-db all PASS).
  - New in `RunsTest` (6):
    - `c01_staleReportBetweenTheResetAndTheCommit_waits_alsoAfterARestart`: reset saved, run not committed; stale reports (read from the reset and from the finished title) change nothing, also after a restart; the first reward round commits run 2 from the operation record, its gate then ignores the old end, and the app's lower report opens it.
    - `c01_aSnapshotReadAcrossTheReset_neverCommitsTheRun`.
    - `c02_caughtUpQuestion_lookupOnlyCounts_quietHoursAndRestart_keepIt`: manga and show with look-up-only counts, quiet hours past the grace time, restart (inbox file read again), unsaved report dropped after the grace time.
    - `c02_aDeclinedFinishQuestion_doesNotBlockCaughtUp_andObsoleteQuestionsNeverComeBack`: declined finish question, the series ending (Caught up dropped, no finish question), a finish question turning obsolete when the look-up says ongoing and not coming back, B17 rules kept.
    - `c03_knownLookupTotalsCount_andAnEarlyFinishDoesNotShrinkTheGoal`: look-up chapters and episodes, a prematurely finished manga, repeated replays, a lower typed total.
    - `c03_games_earlyFinishFastPlayersRepeatedReplaysAndLengthCorrections`: 1 h of 40 h, a fast 30 h player, a length correction during the run, a short second replay, then a full run paying its kill once at the first run's rate.
  - The test helper's sync mirrors `Repository.recordSync` (the wait while pending).
  - Before CI: a local plain-JVM run of the pure suites passed (RunsTest 36/36, ProgressOps 18, DurableOps 8, Surprises 11, ProgressStep 5, ProgressRewards 3).
- **Targeted emulator check (RISKY gate):** build 210 (`558efa3`), smoke run 47549593832, update from Hobbies Test 201 to this build, core set included. **Two attempts, reported as they are:**
  - **Attempt 1: 373 OK, 1 FAILED, Crashes: 1** (the script counts the failure). All new and earlier B21 checks passed, and so did the B20 previous-build sealed backup restore (format 9, seal still matching). The one failure was the B21 step's core check "restore brings back exactly the same save": the backup itself matched the save (the file's fingerprint was equal), the restore said "Restored", but the fingerprint read right after the restore had a different **hero** part. Items, logs and settings were identical.
  - **Attempt 2 (the same build, nothing changed): 367 OK, 0 failed, Crashes: 0.** It included that exact restore check, which passed. Fewer checks because the B20 previous-build restore did not run this time ("NOT RUN": the old build's backup wasn't made); it had passed in attempt 1 and in build 205's run.
  - So every check passed in at least one attempt on the final code, but the exact-restore failure is **not explained yet**. It passed in builds 205 and 209 and in attempt 2, so it most likely is timing (a reward round running right after the restore and changing a hero field the backup didn't settle), not this closeout's logic. Even so, an exact-restore failure counts for a RISKY batch, so it is **reported as an open finding** (§4) rather than called a clean pass. It is not re-run again: no code changed, and running it until it passes would prove nothing.

## 4. Carry-overs recorded
- **Open finding: one exact-restore failure in the emulator (attempt 1 of build 210).** Proposed: the hook prints which hero field differs after a restore (test-only change), then this check runs again in the next emulator run. Before any production release it is part of the Ultimate Bug Check anyway (an exact restore on the release candidate). The reviewer decides whether it blocks acceptance.
- **B04b hero read-back production release blocker: still UNRESOLVED.** D71 first-production-release safeguards unchanged.
- Claude connector Caught up guard (F04): committed, **not deployed** (needs the owner's approval, rule 8).
- B20 previous-build device backup restore: PASSED (recorded in the first closeout).

## 5. Owner phone retest and review
- Short retest: `reports/B21-final-closeout_phone_steps.md`. Review prompt: `reports/B21-final-closeout_chatgpt_prompt.md`.

## 6. Rollback
- No new data format: `best` is optional with a default; nothing else in saved data changed. Reverting `558efa3` leaves saves readable by build 209.
