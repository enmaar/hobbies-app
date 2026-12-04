# B04b closeout — targeted fixes after the independent review (9.2/10)

Branch `claude/project-thread-6vvmnc`, final commit `5780972`, Hobbies Test **build 133**. RISKY batch (sync, backup/restore, migrations). Not merged, nothing deployed, production Supabase and the real save untouched. B05a not started.
The review prompt as received: `master-kit/prompts/B04b-closeout-owner-approved-2026-12-01.md`.

## 1. Results of each targeted verification
| § | Check | Result | Evidence |
|---|---|---|---|
| 1 | D36–D43, D45 approved; D44 revised | Recorded (DECISIONS.md). D44 implemented as below. | SyncEngineDbTest `d44_*` (4) |
| 2 | Run-78 fingerprint mismatch | **Real defect, found and fixed** (see §4 below). Assertion unchanged and strict. | MetaGuardTest (4), emulator `test_meta_race` |
| 3 | Failed or interrupted restore vs. unsent changes | **Defect found and fixed:** a restore that failed or was interrupted put the save back but not its unsent changes (the outbox was emptied with the restore). Now the outbox is stored in the restore journal (device-only, never in an export) and put back on rollback and on recovery after a kill; a successful restore never replays the abandoned history's changes (they stay in the safety copy). Restore and "use online" dialogs now say how many changes are unsent and where they are kept (D45). | SyncBackupTest `closeout3_*` (4: failure, kill before apply, kill during rollback, kill after commit) |
| 4 | Operation ids across save histories | **Defect found and fixed on the server:** a stored success was answered "duplicate" even after the profile was replaced without that change. Operation records now carry their save history: in another history the answer is "duplicate" only if the change's session is in the profile, otherwise "stale" (nothing changed, never acknowledged). Epoch is checked before any write or acknowledgement; same id with other parameters is still "mismatch"; a new operation after a replacement works. Phone and connector handle "stale" (phone: pause, keeps the change; Claude: clear message). Idempotency scope: one operation id = one request per profile *per save history*. | sync-db "4/29 closeout" ×2, connector-db closeout ×4 |
| 5 | Concurrency and pending changes | Pending progress kept on incoming changes and counted once on ack (existing tests pass). D38 stale correction: sets progress only, newer web rename and session stay. **Two defects found and fixed:** (a) a new title's sessions were sent in the same batch as the title, so on a number collision a session could point at another device's title online; sessions now go only after their title is online. (b) Undo right after a synced +1: the next pull brought the undone session back on the phone as a hidden local-only session; a known version of a row that is gone here is no longer put back. Page boundary inside a multi-row write and a failed page not moving the cursor: verified on the real database. Undelete restores only sessions removed with the title. One pick per moment: existing tests pass. | SyncEngineDbTest `closeout5_d38_*`, `b04b_23` (extended), `d44_sameId…`; sync-db "18 closeout", "19 closeout" |
| 6 | Hero ownership | Every hero write now carries the ownership generation; a write from before a transfer is refused even from the same device. A phone that learns it lost the hero becomes read-only (no rewards, shop, gear), keeps its unsent hero changes in a sealed recovery copy and shows the online hero. Recovery claims ownership only after the recovered save was checked. Claimed rewards travel with gold/inventory in the whole hero (never merged), so claims can't hide missing items or pay twice. | sync-db "6 closeout"; SyncEngineDbTest `closeout6_*`, `b04b_30_32_33` |
| 7 | Recovery copies | Sync recovery copies are sealed with a SHA-256 of their exact content and read back before they count. The copy of a replaced profile is exactly the previewed profile (a change in between replaces nothing). Putting it back (stage + commit) restores the old profile exactly, hero seed included; retrying gives "duplicate", no extra history. The online archive equals the replaced profile row by row. "Before using the online profile" backups now show in Backup history. Procedure in RELEASE_GATE.md. No new recovery UI. | RecoveryCopyTest (2), SyncEngineDbTest `closeout7_*` (2), sync-db "7 closeout" |
| 8 | Deployment window, legacy clients, rollback, staging | Direct writes from older apps: still work on never-replaced profiles (with change numbers, no resurrection); ignored after a replacement; hero writes ignored once a B04b phone owns it. Tested rollback script (refuses after B04b writes; otherwise migrate → roll back → migrate again works); forward-repair rule. Mandatory staging checklist added. **Staging NOT run** (deferred to the release gate). | sync-db "8 closeout" ×2, "12 closeout" ×2; RELEASE_GATE.md |
| 9 | Testing policy | Unit tests on every push; isolated PostgreSQL for all server checks; app code changed, so one targeted emulator run on the final code. | §5 |

## 2. Defects found and corrected
1. Cover/info look-up could write the old title's metadata onto a restored save (run-78 cause).
2. Failed/interrupted restore lost unsent changes.
3. Server acknowledged an operation whose effect was no longer in the replaced profile.
4. Build-127 D44: progress sent online without its session (now never).
5. Same-number title: the phone's title was replaced by another device's and its sessions then pointed at the wrong title (now paused, nothing overwritten).
6. A new title's sessions could reach the profile before the title was confirmed (wrong reference on collision).
7. Undo right after a sync: the undone session came back on the phone.
8. Hero writes weren't tied to an ownership generation; a phone that lost the hero discarded its unsent hero changes silently.
9. Undelete brought back sessions deleted on their own (now only those removed with the title).

## 3. D44 final policy
An online progress change is never applied without its session. If an offline session's number is taken online by a different session, belongs to a session deleted online, or the change belongs to a replaced save history (also a title whose number another device used): nothing of it is sent (one transaction), the deleted session is not brought back by itself, nothing is dropped (title, progress, session and the waiting operation stay on the phone with the same ids, so reward ids stay and nothing pays twice), and syncing pauses with a plain note until you choose "Replace my online profile with this phone" (keeps them; old profile archived and copied) or "Use my online profile" (they stay in the backup made first). No re-keying.

## 4. Root cause of the run-78 mismatch
On every cold start Hobbies Test looks up covers for titles without one (network). That look-up read its list of titles **before** a restore and wrote the result **after** it, by number, onto the restored title with the same number (another title's cover/description). The test hook restored right after a cold start, so it only happened when the network answer came back at the wrong moment: intermittent. It is the restore's exact state being changed afterwards, not legitimate reward settlement. Fix: a look-up only applies if no restore happened since it started and the title is still the same (title and type); the start-up look-up stops after a restore; test hooks wait until start-up has finished. Proven deterministically (unit test + emulator `test_meta_race`: restore between read and write → refused, restored save unchanged). The fingerprint assertion was not changed.

## 5. Tests
- Unit tests: **273** (257 + 16), all pass in CI ([run 133](https://github.com/enmaar/Hobby-Tracker/actions/runs/46682558668)). Two build-127 tests were rewritten for the approved D44 change (`b04b_29`, `b04b_sameId` → `d44_*`); `b04b_23` was extended.
- Phone sync engine against the real database (part of the unit tests): **29** (was 23).
- Isolated database: sync-db **41** (was 31), connector-db **24** checks (was 20), all pass locally and in CI.
- Targeted emulator run on the final code: **PASS, 0 failures** ([smoke run 85](https://github.com/enmaar/Hobby-Tracker/actions/runs/46682558542), build 133). Core set: install, update over build 132 with data kept, startup, +1, backup/restore round trip exact (strict fingerprint check unchanged). Batch checks: restore during a cover look-up → late result refused, restored save unchanged; all B04b, B03a, B03b and B02b device checks 0 failures. No unrelated historical steps added or re-run on purpose.

## 6. Test APK
Hobbies Test build **133**, commit `578097250416c291cbf9aa95b4a820945642afe0`, pre-release `hobbies-test-133`, SHA-256 `d02d0c363c4310b9725237a163186c4580889776461349b0764282be1bed997d`, test-key certificate `6abcf06883f9f6433393e785afb1665b7fe55a89888d6cbfb18cff44bd0e9e7c`.

## 7. Remaining limitations and release blockers
- Staging checklist (RELEASE_GATE.md) not run: real Auth/PostgREST/JWT/RLS/grants, real website and connector, Realtime, migration with synthetic legacy data, old/new client mix. Blocks production.
- Until the strict step, two *older* clients writing the same row directly can still overwrite each other (today's behaviour).
- A D44 pause needs your choice; it is rare (needs a number collision) and loses nothing.
- Deployment (migration, website, connector, app, strict step) needs your approval, then the Ultimate Bug Check.

## 8. Owner phone checks
Not required: the changes are in sync paths Hobbies Test can't reach (no online profile) and were tested on the isolated database and the emulator. Optional, 2 minutes on build 133: Settings → Backup → restore a backup → the dialog now says "syncing pauses until you choose"; restore works as before.

## 9. Recommendation
Accept B04b. All targeted checks are done, nine defects were fixed with regression tests, and nothing was weakened. Production remains blocked by the staging checklist and the release gate.

## Simple summary
We checked every point from the review. We found and fixed nine problems, the most important ones: a cover search could change a just-restored save (that was the random test failure), and some unsent changes could get lost after a failed restore or in rare number clashes. Now nothing gets lost and nothing gets half-sent: when the app can't decide safely, it pauses and lets you choose. All 273 tests pass. The real-server test round (staging) still has to happen before a release.
