# B02b follow-up report — Final corrections and verification

Batch: **B02b** (complete backup, exact restore and recovery), after the independent review (9.0/10, 2026-11-30).
Branch: `claude/project-thread-6tcmja` (not merged). Status: **READY FOR FINAL INDEPENDENT REVIEW AND OWNER TESTING** (not accepted).
Nothing was merged into `main`, no production release was published, no production or Supabase data was touched, and B03a was not started.

Commits after the first B02b report (`ac7fe06`, build 90):

| Commit | What |
|---|---|
| `385dce0` | The corrections below (code, tests, smoke script, CI checks) |
| `be4417b` | Compile fix (`deleteOldFile` result type); DECISIONS D24–D26; ROADMAP carry-forward items |
| `665ec43` | Corrected the expected read count in test `f01` (see §4) |
| `3a8e511` | Smoke script: time limits on device commands, log saved to a file, thread dumps if the app stops answering |
| `7757a52`, `e6cd74d` | Smoke script: scroll within the emulator's screen size; match screen text containing `&` (for the screenshots) |
| `8fc16eb` | Restore preview wording for a backup without a chosen hero (found on the screenshot) + test `f12` |
| `8a9ea50` | Emulator smoke test only when asked (`[smoke]` or by hand), test rhythm D27 (owner request) |
| (this report) | Report and registers, `[skip ci]` |

## 1. Assessment of the review findings

I agree with every finding. Two points needed a closer look; my reasoning and evidence are below, and I changed course where the review was right.

| § | Finding | Assessment | What I did |
|---|---|---|---|
| 1 | Owner decisions D1 (old single file) and D2 (folder frequency) | Agree | Recorded as D24 and D25 in DECISIONS.md and in the development log; the app follows them (§2.1) |
| 2 | Backups could mix moments (Room, settings and hero read separately) | Agree. The first version read the three stores one after another, so a +1 or a reward landing in between could produce a backup that never existed as a whole | Double-read snapshot (§2.2) |
| 3 | Manual hero changes during a restore were only detected afterwards, not blocked | Agree | Hero changes are now refused while a restore runs; plus a blocking "Restoring your save…" screen (§2.3) |
| 3 | Journal and safety copy durability, protection from pruning, commit-point interruption | Agree | `fsync` writes, journal "committed" flag, safety copy excluded from pruning, tests on both sides of the commit point (§2.3) |
| 4 | Two backups in the same minute could collide; providers without atomic rename; filename-only ownership | Agree. Drive (and other SAF providers) can't rename safely; the first version overwrote a same-named file | Folder backups are always new documents with seconds + a random tag; pruning reads each file and only removes checked copies of this same app (§2.4) |
| 5 | Picked file could be truncated; synthetic fixtures accepted by production; legacy wording; test hooks callable by other apps | Agree | Non-empty picked files refused; fixtures marked synthetic and refused by the real app; wording changed; hooks moved to the debug build and locked with `android.permission.DUMP` (§2.5) |
| 6 | Syncs not drained before writing; hold set after writing; "Update online profile from this phone" implied an exact replacement | Agree | Drain → hold first → write; hold survives restart (emulator check); the replace button is removed until B04b (§2.6) |
| 7 | Header said "protected" with only a phone copy | Agree | Header now separates the five states asked for (§2.7) |
| 8 | Report said the real APK is a CI artifact on this branch; and that `latest` last changed on 2026-11-26 | Agree, both were wrong in my report | Corrected in §6 |

Where I kept the earlier design (with reasons):

1. **The local daily file stays one per day** (`files/backups/hobbies-YYYY-MM-DD.json`). Today's file is replaced only by a newer copy that has itself been written to a temporary file, read back and checked; only then is it renamed over today's file (the phone's own storage does rename atomically). Earlier days are never touched, and the safety copy of an unfinished restore is never pruned. The review's "unique names" concern is about the backup folder (Drive), where it is now fixed. Unit test: `s11_*`, `f05_*`.
2. **Test hooks are kept, but locked down** rather than removed: the emulator restore/recovery drill needs them. They now exist only in Hobbies Test (`src/debug`), need the `DUMP` permission (only `adb shell` and the system have it), and only accept a plain file name inside Hobbies Test's own folder. CI fails if the real app contains the receiver or if the permission is missing (build 93 log: "Hobbies Test declarations: all separate from the real app."). Emulator check: a path (`../databases/hobbies.db`) is refused.

## 2. Changes made

### 2.1 Owner decisions (D24, D25, D26)
- **D24 — old single backup file**: never written, never deleted automatically, still restorable (Backup & recovery › "Your old backup file" › **Restore it…**). Deleted only when the owner taps **Delete it…** and confirms; that releases the app's permission for it too (`Backups.deleteOldFile`). Pruning code can't match it (`s13_*`, `f06_*`).
- **D25 — folder backups stay daily**, 7 checked generations; manual backups and safety copies kept; no after-every-session external backups. Debounced local backups recorded as an optional future idea.
- **D26 — after a restore the online-profile sync stays held**; replacing the online profile with a restored save is gated until B04b.

### 2.2 Consistent snapshots (`RestoreEngine.snapshot`)
A backup reads items, logs, settings and hero, then reads them all again. It is accepted only when both readings have the same fingerprint (nothing changed in between). Otherwise it tries again, up to 5 times with growing pauses (150–750 ms). If the save never stops changing, no backup is written and the owner sees: "Your save kept changing while the backup was being made. Try again in a moment." Covers +1s, rewards, linked-app syncs and hero changes, because all of them change at least one store that is in the fingerprint.

### 2.3 Restore and recovery
- **Order** (`Backups.restore`): set the cloud hold (saved) → mark the restore active → wait for running online and linked-app syncs to finish and keep new ones out (`CloudSync.drained`, `Sync.drained`) → pause +1s/timers (`withProgressPaused`) → staged restore.
- **No hero changes during a restore**: `RpgStore.update` (shop, gear, perks, renames, rewards) returns the current hero unchanged while `RestoreGuard.active`. Rewards also check the restore generation. A blocking "Restoring your save…" screen shows while a restore or recovery is running.
- **Durable files**: the safety copy and the journal are written with `flush` + `fsync`, to a temporary file that is read back and checked before it takes the real name; temporary files are removed on any failure.
- **Commit point**: after the restored save passes its fingerprint check, the journal is rewritten as `committed`, then deleted. On the next start: journal without `committed` → put the safety copy back; journal with `committed` → keep the restored save and just clear the journal.
- **Safety copy protected**: the safety copy named in an unfinished journal is excluded from pruning.
- **Failure never claims success**: if putting the save back also fails, the result is `NeedsRecovery`, the restore stays active (rewards, sync and hero changes stay off), the app stays usable and says so, and recovery is retried at every start.
- **Persisted vs derived**: a backup holds what is stored (items, logs, settings, the hero file with gold, stickers, equipment, claimed reward IDs and the 64-bit seed). Level, XP and quest progress are worked out from the history and are not in the file. After a restore they are recalculated from the restored history, and already-claimed reward IDs prevent double payouts (`s06_*`). Making historical reward rules frozen is B03a (carried forward, not done here).
- **v1/v2 limits**: v1 files have no hero and no settings, so the current hero and settings are kept (shown in the preview as a warning). Keeping the current hero with older history can mean the hero has rewards the restored history no longer explains; nothing is paid twice, but nothing is taken away either. v2 has the hero but not the settings.

### 2.4 File reliability (`backup/FolderBackup.kt`, new and unit tested)
- Folder backups are always **new documents**, named `<prefix>-yyyy-MM-dd-HHmmss-xxxx.json` (seconds + a random 4-hex tag, re-drawn if taken). Nothing is ever renamed or overwritten, so providers without atomic rename (Google Drive) are safe.
- The new document is written, **read back and checked** (same text, passes inspection). Only then are older copies pruned. If anything fails, the half-written new document is removed and every older file stays as it was.
- **Pruning reads each candidate**: only files whose own contents pass the check and carry this app's environment label (v3) can be counted or removed. Damaged files, unlabelled (v1/v2) files, files of the other app, notes and the old single file are never counted and never removed. 7 checked generations are kept.
- Local copies: as before (verified temp file + rename), with fsync and tmp clean-up.

### 2.5 Isolation
- Hobbies Test writes `hobbies-TEST-backup-…` to its own destinations; the real app writes `hobbies-backup-…`. Pruning also checks the label inside each file, so even in a shared folder neither app counts or removes the other's files (`f09_*`).
- **"Save a copy to a file…"**: if the chosen file already has content, nothing is written: "That file already has something in it, so Hobbies won't write over it. Choose a new file name instead." This covers choosing a real backup from Hobbies Test (`f10_*`).
- Choosing the real app's folder in Hobbies Test: Hobbies Test only adds its own new, differently named files and can't remove the real app's files (`f09_*`).
- The real app refuses v3 test backups (`s12_*`) and **made-up saves** (top-level `"synthetic": true`, or the synthetic title pattern), even legacy ones without a label: "This is a made-up test save for Hobbies Test. It can't be restored into your real Hobbies app." (`f11_*`).
- Legacy warning now says: "It has no label and no seal, so Hobbies can't tell which app made it or whether it was changed."
- The seal (SHA-256) only detects accidental damage or edits; it is **not** proof of who made the file (documented in `BackupFormat.kt` and here).
- Tests use synthetic stand-ins only. No test used the owner's real backup files.

### 2.6 Cloud
- Running syncs finish before any restore write; new ones are kept out.
- The hold is saved **before** writing, so a kill halfway still leaves sync off; checked on the emulator after a force-stop and restart.
- No background or linked-app writes during a restore (locks + guard); after a restore, online sync stays held.
- The online profile is never changed by a restore. The "Update online profile from this phone" button is removed; the hold banner says the online profile is unchanged, the phone isn't syncing, and safe replacement comes in a later update. Tracked in ROADMAP under B04b. No changes to the sync architecture and no contact with production Supabase.

### 2.7 Backup & recovery screen
Header states (pure logic in `BackupStatus.summary`, unit tested):

| State | Header |
|---|---|
| Checked phone copy + checked folder copy, both recent | **Your adventure is protected** (green) |
| Checked phone copy, no folder chosen | **Saved on this phone only** (amber; "if the phone is lost, so is the backup") |
| A copy older than 36 h, or folder chosen but no copy yet | **Your backups are getting old** |
| Last phone or folder backup failed | **A backup didn't work** (with the reason) |
| No checked phone copy | **No checked backup yet** |
| Unfinished restore | **A restore needs finishing** |

Below it, two rows ("On this phone", "In your backup folder") show checked / old / failed / not set up and the time. The "included" ticks only show when a checked phone copy exists. Same dark cozy style.

### 2.8 Security and release
- B02a safeguards unchanged: separate package and test key, manifest isolation check, release body with commit/SHA-256/certificate, production key unchanged (`791948e7…ba1bc3c4`, build 93 log: "Same signing key as the app on the phone").
- New CI checks: the real app must not contain the test hook receiver; the receiver must require `DUMP`.
- Added to B05a: the RAWG key is in the settings store that Android's own backup includes (pre-existing; never in a Hobbies backup file, `s15_*`).

## 3. Test results (actual)

**Unit tests** — `./gradlew testDebugUnitTest`, CI run for the final code (commit `8fc16eb`): **92 tests, all PASS** (41 in `BackupRestoreTest`, of which 12 new: `f01`–`f12`). [Build APK run 46479769839](https://github.com/enmaar/Hobby-Tracker/actions/runs/46479769839) (unit tests, both builds, package/signing and isolation checks PASS; publishing the pre-release was refused, see §6). The same suite (91 tests, without `f12`) also passed in builds 93–96.
Earlier runs on the way: `385dce0` didn't compile (result type in `deleteOldFile`); `be4417b` failed one test, `f01`, which expected at least 5 reads. The snapshot correctly settled after 4 reads (the change lands inside the first read of try 2; the second read then matches). The expectation was miscounted, so it was corrected to exactly 4. This is stricter, not weaker.

**Emulator** (Android 14 emulator in CI, synthetic saves only, Hobbies Test): all checks PASS, 0 crashes, in [smoke run 46469393386](https://github.com/enmaar/Hobby-Tracker/actions/runs/46469393386) (commit `3a8e511`), [smoke run 46473804718](https://github.com/enmaar/Hobby-Tracker/actions/runs/46473804718) (`7757a52`) and [smoke run 46477205158](https://github.com/enmaar/Hobby-Tracker/actions/runs/46477205158) (`e6cd74d`, with the screenshots):

| Check | Result |
|---|---|
| Update test: previous Hobbies Test build installed with data → this build installed over it → data and database kept | OK (`update-over-previous-test-build`, 93 → 94 and 94 → 95) |
| Hero, stickers and first-adventure screens (earlier smoke checks) | OK |
| Restore the v2 fixture; create a checked backup on the device; restore the v3 fixture; restore the device backup | OK, round trip gives exactly the same fingerprint |
| Interrupted restore (journal left behind, cold start) | OK: journal cleared, the save from before is back |
| Online-profile hold after a force-stop and restart | OK: still on |
| Test hook given a path (`../databases/hobbies.db`) | OK: refused |

Notes on the emulator runs: the first run for `665ec43` was stopped by GitHub after 45 minutes and GitHub kept no log, so I can't say where it stopped. I added time limits to every device command, a log file that survives a stopped job, and thread dumps if the app stops answering (`3a8e511`). With those, every run finished in about 20 minutes with no hang and no "no answer from the test hook". One rerun was needed because GitHub's emulator image download failed before the app was installed. Two more commits only fixed how the script scrolls to the screenshots (small emulator screen; `&` in screen text).

## 4. Coverage matrix (17 scenarios + new checks)

A = automated unit test (CI), E = emulator (CI), I = code inspection, M = manual owner step.

| # | Scenario | A | E | I | M |
|---|---|---|---|---|---|
| 1 | v1/v2 compatibility | `s01_*` | v2 fixture restore | | step 6 |
| 2 | v3 round trip | `s02_*` | backup on device → other save → restore → same fingerprint | | steps 3–5 |
| 3 | Exact hero (64-bit seed, gold, gear, stickers, claims) | `s03_*` | | | step 4 |
| 4 | Settings and achievements | `s04_*` | | | |
| 5 | Older backup replaces claims | `s05_*` | | | |
| 6 | No duplicate rewards | `s06_*` | | | step 4 |
| 7 | Corrupt / truncated / invalid | `s07_*` | | | |
| 8 | Safe cancel | `s08_*` | preview opened and cancelled (screenshot) | | step 4 |
| 9 | Failed or interrupted restore | `s09_*`, `f03_*` (killed just before / just after commit), `f04_*` | journal left behind + cold start → save from before is back | | |
| 10 | Storage unavailable / no permission / no space | `s10_*`, `f05_*` (injected "no space" halfway through a write and "permission denied" on the phone backup and on the restore's safety copy: last good backup intact, no half file, restore doesn't start), `f08_*` (the same for the folder) | | `Backups.friendly` | step 7 (optional) |
| 11 | Failed backup keeps the last good one | `s11_*`, `f05_*`, `f08_*` (create, write, read-back and list failures) | | | |
| 12 | Production rejects test backups | `s12_*`, `f11_*` | | | step 8 |
| 13 | Test can't overwrite production files | `s13_*`, `f09_*`, `f10_*` | | CI manifest check | |
| 14 | No sync or background interference | `s14_*`, `f01_*`, `f02_*` | hold survives restart | lock order in `Backups.restore`; guards in `RpgStore`, `CloudSync`, `Sync`, `BackupWorker` | |
| 15 | No secrets in exports | `s15_*` | | | |
| 16 | Update keeps Hobbies Test data | `s16_*` | update test previous build → this build | | step 1 |
| 17 | Existing tests and smoke | all 51 older unit tests | hero / stickers screens | | step 2 |
| new | Consistent snapshot | `f01_*`, `f02_*` | | | |
| new | Hero changes blocked during restore | `s14_*` | | `RpgStore.update` | |
| new | Unique folder names | `f07_*` (same moment and the same random tag drawn twice: the second gets a new tag; first file untouched) | | | step 7 |
| new | Prune only checked own files | `f06_*`, `f09_*` | | | |
| new | Preview says what a restore replaces | `f12_*` (hero file without a chosen hero vs. no hero file) | screenshot §5 | | step 4 |
| new | Persistent sync hold | | force-stop + restart → hold still on | | |
| new | Test hooks locked | | path refused | CI: hooks only in Hobbies Test, need `DUMP` | |

Not run: anything on the owner's phone (owner steps below), a real Google Drive folder, and the real app (no production build is published from this branch).

## 5. Screenshots (Hobbies Test on the CI emulator, synthetic data)

Captured by the smoke test (`scripts/smoke.sh`, section "Screenshots") on the small CI emulator (320×640). The version line in the emulator build reads "1.0-test, Build 1" because the smoke job builds its own copy without the release build number; the published APK is 1.0.96-test.

1. **Backup & recovery header** — `b02b-backup-screen.png`: "Saved on this phone only" (amber shield) with the lost-phone warning; "On this phone: ✓ Checked today at 5:58 PM"; "In your backup folder: Not set up"; ticks for what is included. No green "protected" state without a folder copy.
2. **Backup history** — `b02b-backup-history.png`: checked copies with date, titles, sessions and a Restore button each. (The emulator test runs several restores, so these are all safety copies "Before a restore".)
3. **Restore preview** — `b02b-restore-preview.png`: "Restore this backup?" with where it comes from, when it was made, made by "Hobbies Test 1.0-test", titles, sessions, hero, settings, the note that online sync waits after the restore, and Cancel / Restore. This screenshot showed the hero line "not in this backup: your current hero stays" for a backup made before any hero was chosen. That was misleading (restoring it does replace the hero file), so it now reads "no hero chosen yet in this backup: restoring it replaces your current hero too" (`8fc16eb`, test `f12`). The screenshot is from the run just before that fix.

The files are attached next to this report (project files `master-kit/`).

## 6. APK

**Hobbies Test build 96** (for owner testing): https://github.com/enmaar/Hobby-Tracker/releases/tag/hobbies-test-96 (pre-release)
- File `Hobbies-Test.apk`, version `1.0.96-test`, build number 96, batch B02b
- Commit `e6cd74d8c71312bd245657c6f94eb264eb354e23` (branch `claude/project-thread-6tcmja`)
- SHA-256 `7b8405c13f1b1addccdc92e581f26567118dc711533d7f0ba9bd3d058d7001bb`
- Signing certificate (test key, public SHA-256) `6abcf06883f9f6433393e785afb1665b7fe55a89888d6cbfb18cff44bd0e9e7c`; real app key unchanged (`791948e7…ba1bc3c4`)
- Package `com.hobbies.tracker.test`: installs next to the real app and updates the Hobbies Test already on the phone. Data survives the update (emulator update test 95 → 96: OK).
- Also on that page: `synthetic-save-v3.json` and `synthetic-save-v2.json` (made-up saves; the real app refuses them).
- [Build APK run 46477205249](https://github.com/enmaar/Hobby-Tracker/actions/runs/46477205249), [smoke run 46477205158](https://github.com/enmaar/Hobby-Tracker/actions/runs/46477205158): all PASS.

**Difference with the final code**: build 96 is one commit before `8fc16eb`. The only change after it is the hero line in the restore preview (§5) and its unit test; nothing in backup, restore or recovery changed. The CI run for `8fc16eb` passed all tests and checks, but GitHub refused to create its pre-release ("Resource not accessible by integration", 403, twice, from about 18:00 UTC). Builds 93–96 published normally an hour earlier with the same workflow, so the repository's Actions permission for releases seems to have changed. Once "Read and write permissions" is back on (GitHub › repository Settings › Actions › General › Workflow permissions), re-running that job publishes build 97 with the final code.

Corrections to the first B02b report:
- "The real app (`Hobbies.apk`) of this branch is only a CI artifact" was wrong. The production-signed APK is uploaded only from `main`; development branches don't publish or upload it (B02a follow-up). This branch has no downloadable real-app APK.
- "The `latest` release was last changed on 2026-11-26" was wrong. 2026-11-26 is when the release was first published. Its `Hobbies.apk` asset was last replaced on **2026-11-29 at 21:03 UTC** (the last merge into `main`). Nothing in B02a or B02b changed it.

## 7. Owner phone steps (Hobbies Test only)

Use only **Hobbies Test**. Don't restore anything in the real Hobbies app.
1. Open the APK link from §6 on your phone and install it. It updates the Hobbies Test you already have; your test data stays. The real Hobbies app isn't touched.
2. Hobbies Test › Settings › **Backup & recovery**. Check the header says "No checked backup yet" or "Saved on this phone only" (not green, because no folder is chosen).
3. Tap **Create backup now**. The header becomes "Saved on this phone only" and "On this phone" shows "Checked · today at …".
4. Add a +1 somewhere. Then Backup history › the newest backup › **Restore**. Check the preview, tap Restore. While it runs you see "Restoring your save…". The +1 is gone; hero and gold are as before.
5. Backup history now also shows **Before a restore**. Restore it: the +1 is back.
6. Optional: download `synthetic-save-v3.json` from the release page, then **Restore from a file…**. You should see "Test Monk", 345 gold. Restore **Before a restore** to go back.
7. Optional: **Choose** a new, empty folder (e.g. in Google Drive) as backup folder, then **Create backup now** twice. Two files `hobbies-TEST-backup-<date>-<time>-<code>.json` appear, and the header turns green.
8. Real app: only open it and check it still works. Don't restore there.

## 8. Limitations and deferred items
- **B04b**: reconciling the online profile after a restore (deleted records, logs, settings, hero, remote changes, conflicts, sync cursors). Until then, after any restore the phone stops syncing with the online profile, even when signed in.
- **B05a**: RAWG key in Android's own backup; removing the plaintext signing fallback.
- **B03a**: frozen historical reward inputs; until then derived values (level, XP, quests) are recalculated from the restored history.
- v1 files restore titles and history only; v2 has no settings (warned in the preview).
- A real "no space" or revoked permission is simulated in unit tests, not on a device.
- In the CI emulator (320×640) the smoke script's older "pick a class" tap doesn't find "Monk", so the emulator's own hero isn't created there; the screens still open without crashes and the B02b checks use the fixtures' heroes. Pre-existing smoke weakness, not a B02b change.
- The emulator can't test a real Google Drive folder; covered by the `DocStore` fake (`f06`–`f09`) and owner step 7.

## 9. Recommendation
**Ready for final independent review and owner testing.** Not accepted yet. After acceptance (and only then): the owner decides about merging, and the next batch is B03a.

## 10. Approvals
- Owner approval: pending.
- Independent review (ChatGPT): pending (second review).
