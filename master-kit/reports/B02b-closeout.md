# B02b closeout report

Answers the final independent review (9.5/10). Branch `claude/project-thread-6tcmja`, not merged. Nothing was published to production, no production or Supabase data was touched, and B03a was not started.
Full details stay in `reports/B02b.md` and `reports/B02b-followup.md`; this report only covers the seven closeout steps.

## 1. Snapshot vs. a half-finished multi-store change

**Finding: it can happen, and the existing design handles it safely.** A +1 (or finishing a title) is saved in Room first; its hero reward is saved a moment later by a separate reward round (`Repository.addProgress` → `afterLog` → `RpgStore.process`). A backup made in that gap reads the same thing twice, so the double read accepts it: it has the progress without the reward yet.

Why that is safe:
- Rewards are not stored as separate facts. They are worked out from the history and paid once per event ID (`RpgState.claimed`, root CLAUDE.md rule 5). A restored save with the progress but without the claim simply still owes that reward.
- The normal reward round runs at every app start and after every +1, so the owed reward is paid exactly once. Nothing already in the backup is paid again.
- The opposite case can't happen: a reward is only saved after the progress that earns it. (Undoing a +1 is the same pattern in reverse: the reward round takes the surprise back.)

New test **`f13_aBackupTakenBetweenProgressAndItsRewardPaysTheRewardOnceAfterRestore`**: it finishes the current title (item row + log), takes the backup through the real double-read snapshot before the reward is saved, and restores it on another "phone". It then checks that exactly the missing loot (`kill:<id>` and drops) is owed and nothing else, and that after paying it the claims equal the original phone's.

I first added an extra reward round straight after every restore. The emulator showed that this made the save differ from the backup it was restored from, because daily quests and surprises depend on the time. I removed it (`708fda1`): a restore stays an exact copy of the backup, and the regular round pays what is owed.

## 2. Changes already running before a restore or recovery

| Kind of change | How it is coordinated |
|---|---|
| +1, timer, widget and notification +1 | `Repository.progressLock`: the restore takes it, so a running +1 finishes first and new ones wait |
| Library edits (add, finish, reorder, move, rate, put on hold, change moment, delete, link, timer log, undo, covers) | **New `EditGate`** (`backup/EditGate.kt`): each edit counts itself in before it reads anything. A restore or recovery first switches the guard on (new edits change nothing), then waits until the running ones have finished. Only then does it make the safety copy. If they don't finish within 10 s, the restore doesn't start ("Hobbies was still saving a change. Try again in a moment."). Cover look-ups read the item again right before writing, so a slow network answer can't write an old copy back. |
| Hero changes (shop, gear, perks, rename, rewards) | `RpgStore.update` refuses changes while the guard is on; a change already inside the hero lock finishes before the restore writes the hero (same lock); rewards also check the restore generation |
| Online-profile sync and linked-app syncs | `CloudSync.drained` and `Sync.drained` wait for a running sync; new ones stop on the guard |
| Settings changes from the screen | The blocking "Restoring your save…" screen stops new taps. A write that still lands during the restore makes the final check fail and everything is put back (test `s14`) |
| Recovery at app start | The guard is on before anything else starts. Recovery takes the same locks, waits for edits, and the app's first-start jobs (list seeding) skip while the guard is on |

Order in `Backups.restore`: hold → guard on → online sync drained → linked-app sync drained → library edits drained → +1s paused → staged restore.
New test **`f14_editsAlreadyRunningFinishBeforeARestoreAndNewOnesWaitOut`**: an edit that started before the restore keeps the restore waiting until it is done, a new edit during the restore changes nothing, and nested edits don't deadlock.

## 3. Test build publication

The 403 ("Resource not accessible by integration") appeared on two runs at about 18:00 UTC and was gone by the next push. Build 99 published normally with the same workflow, and I changed nothing. The workflow already asks for only `contents: write` (needed to create a release) and nothing else, which is the minimum. If it comes back, the setting to check is GitHub › repository Settings › Actions › General › Workflow permissions.
Final APK: §7.

## 4. Test rhythm

`master-kit/TESTING.md` now says:
- Low-risk changes (texts, layout, docs, small UI fixes) rely on unit tests until the run at the end of the batch.
- High-risk changes always get the emulator test, both on the commit that makes them and at the end: backups and restore, rewards and the hero, synchronization, database migrations, and anything preparing a production release.
- A batch is never reported ready without a green emulator run on its final code.

D27 in DECISIONS.md.

## 5. Post-restore cloud reconciliation

This stays scheduled for **B04b** (ROADMAP.md, B04b carry-forward). The real app ships no "replace the online profile" option. After a restore the phone simply stops syncing (`cloudHoldSince`, checked in `CloudSync` before every sync). The online profile is never changed, and the screen says so. Nothing unfinished in sync reaches production. The hold can't be lifted in the app until B04b delivers a tested reconciliation.

## 6. Screenshots

The three Backup & Recovery screenshots are attached separately (`b02b-backup-screen.png`, `b02b-backup-history.png`, `b02b-restore-preview.png`), captured on the CI emulator. The restore preview screenshot shows the old hero wording; the corrected text is in §7.

## 7. Test results and APK

**Unit tests** (`./gradlew testDebugUnitTest`, CI): **94 tests, all PASS** (43 in `BackupRestoreTest`; new here: `f13`, `f14`). The first try of `f13` used a +1 that earns no loot, so its own precondition failed; it now finishes a title. The assertions were not changed. Runs: [build 100](https://github.com/enmaar/Hobby-Tracker/actions/runs/46493918600), [build 101](https://github.com/enmaar/Hobby-Tracker/actions/runs/46499413111) (final code).

**Emulator** ([smoke run 46493918746](https://github.com/enmaar/Hobby-Tracker/actions/runs/46493918746), commit `708fda1`, the last change to backup or restore code): all checks PASS, 0 crashes.
- Update test 99 → 100 keeps the data.
- Restore the v2 fixture, then the v3 fixture.
- Backup made on the device → restore gives the same fingerprint (`558d757e…`).
- Restoring the v3 fixture twice gives the same save.
- Interrupted restore is recovered at the next start.
- The online-profile hold survives a restart.
- The test hook refuses a path.

The first attempt of this run counted one "app closed" in the older first-adventure step, which comes before any B02b check. Every B02b check passed. A rerun of the same commit was fully green. The run before that (`aeb18a5`) caught the extra reward round described in §1.

**Screenshots** come from the green run above. The restore preview now shows "no hero chosen yet in this backup: restoring it replaces your current hero too". One later, text-only change (`861a9c2`) replaced the line "Syncing with your online profile waits after the restore until you say so" with "After the restore this phone stops syncing with your online profile, and the online profile is not changed. Safe syncing comes back in a later update." The old line suggested a choice the app doesn't offer until B04b. Per the test rhythm it ran unit tests only.

**APK for the owner's phone test**
- **Hobbies Test build 101**: https://github.com/enmaar/Hobby-Tracker/releases/tag/hobbies-test-101 (pre-release)
- Version `1.0.101-test`, commit `861a9c231b74ec5310f0769801bcc219ecc74118` (final code, includes both preview wording corrections)
- SHA-256 `f0abd63bc12ba484b03b386127e2d6bae952158c4dfe28a21949715fb736e6b7`
- Test signing certificate `6abcf06883f9f6433393e785afb1665b7fe55a89888d6cbfb18cff44bd0e9e7c`; real app key unchanged (`791948e7…ba1bc3c4`, "Same signing key as the app on the phone"); isolation checks PASS ("Hobbies Test declarations: all separate from the real app", Android backup off for Hobbies Test)
- Updates the Hobbies Test already on the phone and keeps its data (emulator update tests 99 → 100 and earlier: OK).

## 8. Remaining limitations
- A reward that was still on its way when a backup was made is paid at the next app start or +1, not at the moment of the restore (§1).
- After any restore, online-profile sync stays off until B04b.
- RAWG key in Android's own backup: B05a. Frozen historical reward inputs: B03a.
- Real "no space" or a revoked permission, and a real Google Drive folder, are covered by unit tests with fakes and by owner steps, not on a device.
- The owner's phone test is still to do (steps in `reports/B02b-followup.md` §7, using the APK above).

## 9. Recommendation
Ready for acceptance once the owner has done the phone test. No merge, production release or B03a until the owner explicitly approves.
