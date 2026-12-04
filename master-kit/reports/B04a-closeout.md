# B04a closeout — targeted checks after the independent review (9.3/10)

Branch `claude/project-thread-0pwp7a`, final commit `b03668c`, Hobbies Test **build 117**. Not merged, nothing deployed.

## Targeted checks
| Check | Result | Evidence |
|---|---|---|
| 1. Timer or Undo note consumed, then the save fails or is interrupted | **Defect found and fixed.** The timer note and the Undo note were taken (read and cleared) **before** the database transaction. A failed save, an interruption, or a restore running at that moment lost a real timer session or a still-valid Undo. Fix: the note is read first and cleared only after the save, or when it can never apply (already saved, title deleted, too old, already undone, a newer change won). It is cleared only if it is still the same note, so a newer note stays. Two Stops still save once (operation id), and two Undo taps still undo once (the second finds the log gone). If the timer can't be saved, it keeps running and the app says "Not saved yet…" | `ProgressCloseoutTest.closeout_c1_*` (5 tests; 3 failed against the old take-first order) |
| 2. The 600 ms double-tap guard vs. different intentional actions | **Small defect found and fixed.** A chosen amount, another title, a timer, finishing and other operation types were never caught by the guard. One case was: a +1 tapped within 600 ms after **Undo** was swallowed as the second half of a double tap. Fix: Undo resets the guard for that title. A real double tap is still caught. | `closeout_c2_doubleTapGuardOnlyCatchesARepeatedPlusOne` (failed before the fix); emulator check `PLUS_AFTER_UNDO` |
| 3. Three-way Undo when a newer change returns a field to its earlier value | No defect. Every logged newer activity moves `lastActivityAt`, which Undo also compares, so Undo is refused even if the chapter is back at the same value (linked app 6→7→6: refused, both newer changes stay). Newer activity in fields +1 didn't touch (listening time without progress, a cover, a note) is kept by Undo. A field edited away and back with no new activity leaves the title exactly as +1 left it, so Undo is allowed and loses nothing. | `closeout_c3_undoWhenANewerChangeComesBackToTheSameValue` |
| 4. `extras.dayRuleAt` with the previous B03b format-5 reader | No defect. Checked locally with the actual B03b code (`BackupFormat.kt`/`RestoreEngine.kt` from commit `fbc3b94`) on a backup written by B04a: **opening** gives Ok and **restoring** gives Restored, with items and logs exact. A B03b **re-export** of that save has no `dayRuleAt` (B03b never stored it). Restoring that re-export on B04a keeps the phone's current moment, so nothing goes wrong, the moment just isn't carried. On B04a, restore followed by a new backup keeps the moment exactly, across a third device too (new CI test). Format stays 5. No-downgrade policy unchanged: Android doesn't install an older build over a newer one. | `ProgressBackupTest.closeout_c4_restoringAndBackingUpAgainKeepsTheMoment`; local B03b-reader run (inspect Ok, restore Restored, re-export without the field, B04a keeps the current moment) |
| 5. D34 promotion never launches a media app at bedtime | No defect. The web and Claude never promote at Bedtime, and promotion only changes a title's status. On the phone the only automatic app start is Listen when the car's Bluetooth connects (an existing, user-enabled setting). The bedtime reminder is a notification that opens nothing until it is tapped. Every other app opening is a tap. | Code inspection (`AppLinks`, `Receivers`, `Notifier`); fixtures + `connector-check.mjs` Bedtime case |

## Tests
- Unit tests: **207** (199 + 8 new), all pass in CI: [build run 117](https://github.com/enmaar/Hobby-Tracker/actions/runs/46639919622). The first closeout push (run 116) didn't compile (a return type and an import in Android-only code). That was fixed in the next commit, and no test failed.
- App code changed, so one targeted emulator check ran (amended D32): [smoke run 69](https://github.com/enmaar/Hobby-Tracker/actions/runs/46639919566) on build 117: **PASS, 0 failures, 0 crashes** (76 OK lines). Core set: install, update over build 115 with data kept, startup, +1 (exactly one log), backup/restore round trip exact. Changed behaviour: the timer stopped twice saves 15 minutes once and is then cleared; a +1 right after Undo counts; all earlier B04a checks (e-book 20 min, double tap, Undo once, Finish once, no auto-start, rewards kept). (Run 68 was cancelled: it belonged to the commit that didn't compile.)
- No unrelated historical emulator steps were added or re-run on purpose; the script runs its standing steps as before.

## Test APK
Hobbies Test **1.0.117-test**, build 117, commit `b03668cb6ac1ce05351d56621a55e771295318d0`, pre-release `hobbies-test-117`,
SHA-256 `d35bf19f8b3d365d3b4f3aae8a22b0d92f1ca21fa5b64481afd94ce9726b1007`, test-key certificate
`6abcf06883f9f6433393e785afb1665b7fe55a89888d6cbfb18cff44bd0e9e7c`.

## Remaining limitations and B04b carry-forwards
- The phone's operation IDs live in memory. If the app is killed between saving a timer session and clearing its note (a tiny window), the next Stop could save it again. Durable operation IDs are a B04b item.
- The full B04b list from the review is in ROADMAP.md and, as production release blockers, in RELEASE_GATE.md: durable op IDs, keeping Claude's `operation_id` and unknown fields, concurrent remote retries, cross-client atomicity and conflicts, remote writes during local transactions, distributed one-pick-per-moment, reward/claim/inventory reconciliation, time-zone history across clients, post-restore sync, new-device recovery, cursors/tombstones/deletions, real isolated database integration tests, and all B02b/B03a/B03b safeguards.

## Recommendation
Accept B04a. An owner phone check is optional: build 117 only changes what happens when a save fails, plus a +1 right after Undo. A quick check would be: start the timer, stop it, and confirm the time is saved once.

## Simple summary
Two small problems were found and fixed. If saving a timer session or an Undo failed, the app used to forget it; now it keeps it so you can try again. And a +1 tapped right after Undo is no longer ignored. The other three checks found nothing wrong. All 207 tests pass.
