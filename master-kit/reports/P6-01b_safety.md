# P6-01b safety prerequisites (story writer), 2026-12-17

**Risk:** LOW-RISK (no save format, migration, signing or release change). Touches the story writer's try limit
(money safety) → the ChatGPT review question is the owner's (rule 19: no sync/IDs/save-format change here; the
coordinator flagged money/IDs). **Money:** €0, free mock writer only, no G07 envelope, no shared money file changed.
**Decisions:** D595 (scope, owner card), D596 (try list), D597 (orphan close), D598 (paid binding rule for P6-01b), D599 reserved.

## Why
DEFERRED "P6-01a turn 2", MANDATORY before any paid story writer: (1) the per-node try limit must come from something
a restore can't rewind, never from the restorable desk tickets; (2) orphan OPEN tickets (no job on its way) are
closed at start-up, never re-sent blindly.

## What changed
| File | Change |
|---|---|
| `story/StoryTries.kt` (new) | This phone's append-only try list in `noBackupFilesDir/story-tries.txt`: `<node id> <job id>` lines (minted ids only), durable atomic write, never trimmed, damaged/unwritable/full = fail closed. |
| `story/StoryEngine.kt` | `Tries` interface; `passStored` must be given one (`pass` keeps a `Tries.NONE` overload for the in-memory shadow). `Writer.inFlight(job)` (mock: false). Each request is recorded BEFORE the writer is asked; a list that can't be read or written skips that request (code `tries:*`) and the rest of the pass still runs. |
| `story/StoryDesk.kt` | `request(..., outsideJobs)`: tries = distinct jobs of the node's refused + cancelled tickets ∪ the outside list; ≥ 2 = no request. `closeOrphans(s, inFlight)`: OPEN tickets not in flight → CANCELLED (kept, counted as a try). |
| `story/Story.kt` | `reconcile` closes orphans first (same write) and passes the phone's try list; Hobbies Test seed `seedOrphanForTest`; report adds cancelled / try-list numbers. |
| `debug/.../P601aHooks.kt` | `store:orphan`; report lines `S_CANCELLED`, `TRY_LINES`, `TRY_MAX`. No `TestHooks.kt` change. |
| `scripts/smoke-sections/0713-P6-01bs.sh` (new) | Device check (runs in the last shard; no shard list change). |

Not changed: `GenWire`, `GenQueue`, `GenModel`, `finance/`, `HobbiesApp.kt`, backup format, story version, ID kinds.

## Acceptance criteria → evidence
1. A restore that rewinds tickets never gives a node new tries → `StoryWriterSafetyTest` "a restore that rewinds the tickets…", "a beat restored after one stored try…"; smoke P6-01bs "the restore rewinds the tickets but not the try list", "at most two tries per beat".
2. Record-before-send, fail closed → "a try that can't be counted is never sent…"; damaged list test.
3. Orphan OPEN → CANCELLED at reconcile, kept, canon checks pass, node re-asks only within tries → two orphan tests; smoke "the next reconcile closes it as cancelled".
4. Real app unchanged in behaviour (stored engine stays Hobbies Test only; orphan close is a no-op without tickets).

## Executed results
- Local: `./gradlew testDebugUnitTest --tests 'com.hobbies.tracker.story.*'` – see PR / CI for the run of record.
- CI build + targeted emulator run `[smoke-only:P6-01a2,P6-01bs]`: see the PR checks.

## Review round (LOW-RISK, one round, D199)
Reviewer A 9.2 ACCEPT, Reviewer B 8.7 ACCEPT WITH FIX LIST. Applied: union count (B-F4), D598 whole-stem binding + key test rule (B-F1), DEFERRED keeps the journal half MANDATORY (B-F2), `Writer.inFlight` instead of a stub (A-L2/B-F3), D242 recorded in the P5-PICb plan + dependency (B-F5), list failures skip only requests (A-L1/B-F6), smoke settles after the close (A-M1), `passStored` without tries removed (A-L3), report read once, fsync note (B-F7).

## Residual risks / notes
- Clear data, uninstall or a NEW phone empty the list; there only the money journal protects paid tries (D598, MANDATORY with P6-01b).
- `LocalFiles.writeAtomic` does not fsync the folder after the rename (as `MemoryTombstones`): a power loss right after could lose one counted try; the journal is the backstop.
- A crash between record and the canon write counts one extra try (conservative; never an uncounted one).
- D242 text wire now belongs to P5-PICb2 (one wire v2 for briefs and text results).
