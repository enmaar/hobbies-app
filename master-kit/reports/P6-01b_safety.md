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
| `story/StoryEngine.kt` | `Tries` interface; `pass`/`passStored` overloads take it (old signatures = `Tries.NONE`). Each request is recorded BEFORE the writer is asked; a record failure stops the pass (nothing sent, nothing written). |
| `story/StoryDesk.kt` | `request(..., usedOutside)`: limit = max(tickets' refused count, outside count) ≥ 2. `closeOrphans(s, inFlight)`: OPEN tickets not in flight → CANCELLED (kept). |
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

## Residual risks / notes
- On a NEW phone the list is empty; there only the money journal protects paid tries (D598, built with P6-01b).
- A crash between record and the canon write counts one extra try (conservative; never an uncounted one).
- D242 text wire now belongs to P5-PICb2 (one wire v2 for briefs and text results).
