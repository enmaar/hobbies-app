# P4-05 closeout: external review 8.2, corrections 1–7 (RISKY, gate G03)

**Status:** CLOSEOUT READY FOR REVIEW. Acceptance stays pending until the external reviewer confirms the blocking finding is resolved. G03 and P7-12/C09 stay OPEN.
**Input:** external ChatGPT review of `849fe76` / Hobbies Test 256: **8.2/10, CLOSEOUT REQUIRED** (blocking: phone-only release state lost when a restore overtakes a check). The owner's phone test of Hobbies Test 256 passed (owner, 2026-12-08 20:13 UTC).
**Branch:** `claude/project-thread-uzae9q`. Commits: `963b7eb` (failing-first tests), `99e4e00` (corrections 1–7), `984b7ee` (internal round-1 fixes), `7a2f0b4` (device check line only). **Final app code: `984b7ee`; final commit tested: `7a2f0b4` = Hobbies Test 259.**
**Classification:** RISKY (release / restore path). No Room, backup-format, sync, web, connector or Supabase change. No spending. `releases.json` stays phone-only (D90). The release file goes to version 3, migrating v1 (B25) and v2 (P4-05) files.

## 1. Corrections
| # | What was wrong | What changed | Proof (all failed first) |
|---|---|---|---|
| 1 | A check that had read save A could reconcile, store an answer or clean the queue after save B was restored, wiping B's links, switches and queue. | New pure `data/ReleaseCore.kt`. `ReleaseChecker` reads the restore generation before the library. Every change is applied under the store lock only if that generation still holds: startup, recovery, restore reconcile, normal checks, manual link check, digest clean-up and claim, driving retry, and the new library observer. Network waits happen outside the lock and outside restore coordination. Titles are chosen from the reconciled state. An answer is applied to the title as the library has it now. `ReleaseAlerts`, `Backups`, `HobbiesApp` and `ReleasesUi` all go through it. Round 1: `data/RestoreEpoch.kt` turns the guard on before the generation goes up (review B-F1). | `P405RaceTest`: the checker is suspended after reading save A (or while its answer is on the way), save B is restored and used, then A resumes. B's link, switch, queue, disk copy and digest all survive. Covered for the check, reconcile (startup/recovery), manual link check, and digest with driving retry. Also covered: the same save restored, and the guard window. On the device: `test_p405 closeout` holds a real check's provider answer while the real `Backups.restore` restores another save. |
| 2 | A snooze or switch edit made before reconcile could adopt another title's queued release under a reused number. | `PendingRelease.key` holds the fingerprint of the title it was made for. `ReleaseFile.belongs` decides digest and clean-up membership. `withWatch(item)` drops another title's queue in the same step. `adopt` keeps the switch and snooze on a type change (also before reconcile). | `reusedIdSnoozeUnsnoozeNeverAnnouncesTheOldTitlesRelease`, `typeChangeKeepsSwitchAndSnoozeBeforeReconcile`, control `sameTitleSnoozeKeepsItsQueue` |
| 3 | TVmaze raising an earlier season's count re-announced the same episode. Picking the same entry again reset its high. | Series releases are identified by season + episode (`tvmaze:ID:sSeE`, `TitleWatch.hiS/hiE`, `PendingRelease.top/from`). Counts are recomputed with today's season sizes. `Releases.pick` on the entry already followed keeps its memory (high, baseline, queue). Another entry still gets a silent new baseline. | `[10,1]→[10,2]→[11,2]→[11,3]` queues `0,1,0,1` (S2 E2 and S2 E3 once each). Also tested: a recount after the digest, re-selecting with the announced list empty, a genuinely different link. On the device: `TV_QUEUED=0,1,0,1`. |
| 4 | Steam's `release_date: {}` read as "out". An untrusted (cancelled or unknown) first answer could act as the baseline. | `released` is null when unknown (Steam without `coming_soon`; RAWG with no date and not TBA; IGDB with no date or a vague date that has started). `Releases.trusted`: only a trusted answer sets the baseline (`TitleWatch.based`), moves the high or ends a rebaseline. No fallback to an earlier untrusted count. | `steamEmptyReleaseDateIsUnknown`, `rawgAndIgdbWithoutDateEvidenceAreUnknown`, `unknownGameStateNever…`, `missingDateEvidenceAfterReEnable…`, `firstCancelledAniListAnswerWithACount…`. On the device: `STEAM_EMPTY_*`. |
| 5 | A delayed answer that crossed an off→on could end the rebaseline with a count from before the pause. A title leaving and returning between checks was never rebaselined. | `setEnabled` and `setFollow` move link generations both ways, so in-flight answers are dropped. `Releases.applies` refuses answers for titles not followed at that moment. `Releases.markAway`, run by a new library observer in `HobbiesApp` and at every check, rebaselines a title the moment it stops being followed and drops its old queue (round 1, A-F2). | Race tests for per-title and global off/on crossing, a title leaving during the wait, and leave/return (with and without a queue). On the device: `AWAY_*`. |
| 6 | Partly watched B25 entries and mixed B25 + new entries claimed counts that could not be known. A cold screen read could publish an older file over a digest claim. | `lineFor`: when any entry lacks its first-new bound, the line says "new episodes, up to Episode 14" with no number, or "Episode 14 is out" when exactly one is left. `ReleaseStoreCore` publishes the first read and every write under one monitor. Persistence before notification is unchanged. The B25 emulator line `NOTIFIED=2` is kept. | `partlyWatchedB25LineMakesNoCountClaim`, `mixedB25AndNewLinesMakeNoCountClaim`, `b25LineOfATitleWithAColon`, `coldUiReadOverlappingAClaimNeverPublishesTheOlderFile` (two threads, latches). |
| 7 | D122 called an old passing problem (offline, odd answer) a failure while New releases is off. The report's static count was wrong. | `health`: while off, OFFLINE/ERROR don't count, while KEY and NOT_FOUND still need you. D122 text amended in DECISIONS. Static count corrected below. The approved date wording (D121) and the count-spike trade-off (A-F6, DEFERRED) are unchanged. | `transientProblemWhileOffIsNotAFailure` |

**Static count correction:** `reports/P4-05.md` §2 said "new `@Test` in `P405ReleasesTest` = 27". The file has **28** at `849fe76` (and at the final code). Corrected there.

**Changed on purpose (documented):**
- Series release ids are now `sSeE`, not `ep:N`. Migrated files keep the series' newest season and episode, so nothing is announced twice. The B25 emulator line now expects `tvmaze:9002:s1e4`.
- Picking a match for a title that is switched off or not on a followed list stores no answer until it is followed again (correction 5). Its title page already says "Off for this title" or "Only for titles you're…" (review A-F4/L3; DEFERRED row for the "Linked. Checking…" toast).
- Two existing unit tests were updated, not weakened. `ReleasesTest.cancelledAndIncomplete…` now starts from a trusted baseline (`based = true`, as migration and real checks give it). `differentSaveTitle…` now expects the newer link generation.

## 2. Evidence (executed vs static)
**Failing-first (executed, raw logs in the project pack):**
- Pure rules on the reviewed logic: 17 run, **15 failed** (the 2 that passed are controls).
- Restore and timing races on a faithful port of the reviewed checker and store (`963b7eb`): 11 run, **9 failed** (the 2 that passed are the cases the old fingerprint check already caught).
- Round-1 fixes reverted: 32 run, **4 failed**.

**Local JVM (final code):** the 5 release test classes, **95 run, 0 failed**.

**Static `@Test` counts:**

| Class | `@Test` count |
|---|---|
| P405ReleasesTest | 28 |
| P405CloseoutTest (new) | 19 |
| P405RaceTest (new) | 13 |
| ReleasesTest | 24 |
| ReleaseSourcesTest | 11 |

**CI unit (executed), full Android suite:**
- `99e4e00`: 858 run, 0 failed (run 48155528728).
- Final `7a2f0b4`: **862 run, 0 failed, 0 errors, 0 skipped** (72 classes; run 48162947320).

**Emulator (executed):**
- `99e4e00`, run 48155528751, update from Hobbies Test 251: 791 OK, 2 FAILED. Both failures were test-side:
  - The upgrade check read the file after the new build had migrated it. Fixed in `984b7ee`: the script copies the old file on the device before the update.
  - The hook's digest line was cut at ": ". Fixed in `7a2f0b4`.
  - All other closeout and upgrade lines passed.
- Final `7a2f0b4`: run 48162947431, update from Hobbies Test 251: **794 OK, 0 FAILED, 0 crashes**. Closeout lines: `B_LINK_KEPT`, `B_SWITCH_KEPT`, `B_QUEUE_KEPT`, `B_UNCHANGED_BY_STALE_CHECK`, `B_DIGEST_GAME` all true; `TV_QUEUED=0,1,0,1`; `STEAM_EMPTY_UNKNOWN=true`, `STEAM_EMPTY_QUEUED=0`; `AWAY_REBASE=true`, `AWAY_RETURN_QUEUED=0`, `AWAY_NEXT_QUEUED=1`; B25 `NOTIFIED=2` kept.

**Upgrade from build 251 with populated legacy state** (smoke update step, `[smoke-from:hobbies-test-251]`):
1. Build 251 runs its own B25 scenario. This leaves links, a switched-off then on show, a snoozed manga with a queued release, and 3 announced ids (`NOTIFIED=3`).
2. The file is copied on the device.
3. This build is installed over it.
4. `test_p405 upgrade` checks the following. Results: all passed on run 48162947431: `OLD_VERSION=1`, `OLD_NOTIFIED=3`, `MIGRATED_VERSION=3`, `ENABLED_KEPT`, `NOTIFIED_KEPT`, `PENDING_KEPT`, `SWITCHES_KEPT`, `BASELINES_KEPT`, `HIGH_AT_LEAST_LAST` true, `SERIES_POSITION=1/4`, `REPEAT_QUEUED=0`, `RISE_QUEUED=2` (`RISE_IDS=anilist:9001:ep:8,tvmaze:9002:s1e5`), `LEGACY_PENDING=1`, `LEGACY_LINES_HONEST=true`, `FILE_VERSION_SAVED=true`.
   - Old file = version 1.
   - Migrated = 3.
   - Switch, announced ids, queue, per-title switches and snoozes kept.
   - Every checked title keeps its baseline, with highs ≥ the last count.
   - Series position S1 E4.
   - The same answers queue nothing.
   - New releases still alert under stable ids (`anilist:9001:ep:8`, `tvmaze:9002:s1e5`).
   - B25 queue lines claim no number.
   - The file is saved as version 3.

## 3. Internal verification (D110)
- **Round 1** on `99e4e00`, two fresh-context reviewers: **A 8.7** (BLOCK on evidence: the upgrade check read an already-migrated file) and **B 9.0**. Fixed in `984b7ee`/`7a2f0b4`, each fix with a failing-first test where testable:
  - B-F1: generation and guard order.
  - A-F1: copy of the old file.
  - A-F2: queue dropped on leave.
  - A-F3: titles with ": ".
  - B-F2: `posAt` bound.
  - A-F5: device comparison narrowed.
- **Round 2** (final, fresh contexts) on `7a2f0b4`: **A 9.1, B 9.1**, lower **9.1** governs. Both found no data-loss, corruption, restore, duplicate-alert or signing defect. Both asked for the final CI/emulator evidence (§2) and for the correction-7 docs (done here).
- Low items carried to DEFERRED.md:
  - The "Linked. Checking…" toast for a title that isn't followed.
  - The restore doesn't take the release-store lock, so a digest claimed microseconds before a restore can still post save A's notification. B's state is never lost.
  - RpgStore/CompletionInbox read "guard, then generation" (pre-existing, outside P4-05).
  - The `LEGACY_LINES_HONEST` device line needs `LEGACY_PENDING ≥ 1` to prove anything (its value is in the run log: `LEGACY_PENDING=1` on run 48162947431, so the line did prove it).
- A stale comment above `ReleaseAlerts.epoch` describes the old order. It is left unchanged so the tested app code stays `984b7ee` (DEFERRED, cosmetic).

## 4. Residual risk
- **Low, deferred, unchanged:**
  - A one-off provider count spike silences a title until it is passed or relinked (A-F6, D118 trade-off).
  - "Use my online profile on this phone" replaces titles without a restore generation. It is narrowed by the observer reconcile and the per-answer fingerprint check.
- **Not checkable by Claude:** real providers and real notifications on the owner's phone (phone steps).
