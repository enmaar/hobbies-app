# B21 acceptance condition: the hero difference after a restore (emulator attempt 1, build 210)

## Result
**Harmless post-restore bookkeeping, not a save or reward integrity problem.** The restore is exact; afterwards the app's screen removes the save's not-yet-shown celebration moments (`RpgState.pending`) whose Boss defeated recap the restore dropped. That queue is display only: their gold, loot, stickers, XP and claimed ids were paid before and stay. No app code changed. The fingerprint checks are unchanged (not weakened), and a new deterministic device check now proves the clean-up touches nothing else. **Acceptance condition closed** (final review 9.6/10, owner phone retest of build 210 passed). B21 is ACCEPTED.

## 1. The failure being explained
- Build 210 (`558efa3`), smoke run 47549593832 attempt 1: in the B21 step, "core: restore brings back exactly the same save" failed. The backup file matched the save, the restore said "Restored" (the restore engine verifies the restored stores against the backup before it finishes), items, logs and settings were identical, but the **hero** part read right after the restore differed. Attempt 2 of the same build and builds 205 and 209 passed the same check.
- That run printed only whole-part hashes, so its own output cannot name the field. Hence the test-only diagnostics below.

## 2. Diagnostics (test-only; `app/src/debug` and `scripts/smoke.sh`)
- `TestHooks.heroFields`: a short hash of every hero field (the stable reward inputs one level deeper), in a fixed order, plus the number of unshown moments (`pendingN`) and stashed surprises. Printed with the backup, right after the restore, and in the B21 state step a few seconds later. The smoke script prints which fields changed between them (no check, information only).
- `test_b21 settle`: does exactly what the screen does once it may show celebrations (`MainActivity.BigMoments` → `RpgStore.takePending(completions.heldItems())`), so the post-restore clean-up is compared field by field instead of racing the screen. New check: **"after restore: the screen's clean-up changes only the not-yet-shown moments"**.
- The exact-restore fingerprint checks are untouched.

## 3. Evidence
- **Build 211** (`7a767ee`, diagnostics), smoke run 47573657030: **374 OK, 0 failed**. The backup held `pendingN=9` and one Boss defeated recap was waiting. Fields changed backup → right after restore: **none**; backup → a few seconds later: **none**. The waiting recap was dropped by the restore (1 → 0), as designed (B17 closeout F02: nothing from before a restore is celebrated). At that hour the screen held celebrations back (quiet hours), so the queue was not touched yet.
- **Build 212** (`f299877`, settle check), smoke run 47577066192, update from Hobbies Test 201: **375 OK, 0 failed, Crashes: 0**. After the restore the clean-up took 3 moments, and the only field that changed is **`pending`**. Claimed ids, gold, XP, inventories, stickers, stable reward inputs and runs are identical.
- So in attempt 1 (run at 18:05 UTC, outside quiet hours) the screen performed this clean-up between the restore and the hook's fingerprint read. In the other runs the read came first, or the screen was waiting. This is the documented B17 closeout F03 behaviour ("a reward whose recap is gone is removed quietly; its gold, gear and stickers were paid and stay"), the same family as the pre-existing B17 carry-forward "restored pending moments can show after a restore".
- The other writer that could run after a restore, the reward round, changed nothing in either run (backup → later: no field changed).

## 4. What stays open (unchanged)
- **B04b hero read-back production release blocker (CI run 47154917261): still UNRESOLVED.** It may belong to the same family, but that is not proven, so it stays a blocker (RELEASE_GATE).
- D71 first-production-release safeguards; Claude connector deploys pending owner approval (B17–B21 changes, incl. the B21 Caught up guard).
- Deferred (`DEFERRED.md`): the exact-restore checks of B19/B20/B21 read the hero while the screen may clean up its queue. They pass reliably only because the read usually comes first. Making every such check read before the clean-up (or compare with the queue aside plus the settle check, like B04a) is test-tooling work for later.

## 5. Also done in this round (owner instructions)
- **Review policy D73** recorded in the root `CLAUDE.md`, `DECISIONS.md` and `CHATGPT_HANDOVER.md`: accept at 9.0 or higher unless a data-loss / corruption / update / restore / signing risk; everything else goes to the deferred register; at most 2 review rounds; LOW-RISK 1 round.
- **`master-kit/DEFERRED.md`** created: the one deferred register, consolidating the non-blocking carry-forwards of earlier batches for the post-Phase-3 rethink (release blockers stay in RELEASE_GATE.md).
- Nothing else changed. Stopped before B22.
