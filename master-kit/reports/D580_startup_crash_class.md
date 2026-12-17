# D580: start-up crash class in RitualEngine, Discover and ReaderMarks

**Risk:** LOW-RISK (no save format, sync, ID, reward, money or migration change). **Decision:** D580 (D581–D584 unused).
**Source:** `DEFERRED.md` P5-15, "MUST before release (P7-09)".

## Problem
The P5-15 full run found a real start-up crash: `QuietHours` kept a Compose snapshot state inside a lazily created Kotlin
`object`. When the object is first touched off the main thread and a composition whose snapshot was taken earlier then
reads that state, Compose throws "Reading a state that was created after the snapshot was taken" (fixed in D437).
The same shape existed in:
- `rituals/RitualEngine.state`: first touched by the start-up coroutine in `HobbiesApp` (real app);
- `discovery/Discover` (11 fields): first touched by `DiscoverWorker` (real app, daily refresh);
- `story/ReaderMarks.changes`: found while fixing; touched by test hooks off the main thread.

## Change
- Each object keeps its state in a plain `MutableStateFlow`; the old property names stay as getters/setters (hooks and
  tests unchanged). `Discover` holds one `Ui` value; every setter is an atomic `update { copy }`, the Add-to-Someday
  check-and-set is one atomic update (a double tap still saves once), AI answers merge atomically.
- Screens observe with `collectAsState`: `DiscoverScreen` (page, each row, the Someday dialog), `RitualsPage` (every card),
  `StoryReader` shelf.
- Guard `app/src/test/.../system/NoSnapshotStateInObjectsTest.kt`: scans main + debug code outside `ui/` for
  snapshot-state constructors not inside `remember` (comments ignored; exact-line allow-list for five `MainActivity`
  fields); self-tests that it catches the old lines; checks the fixed objects hold no Compose import.

## Evidence
- Local `./gradlew testDebugUnitTest` on 6ea97ce9: 2,511 tests, 14 skipped, 0 failures. Guard re-run after the review fixes: 7/7.
- Targeted emulator run `[smoke][smoke-only:P7-01,P7-02,P6-02b]` in CI on the head commit (see the PR).
- Reviews (two fresh-context reviewers, one round): A 9.3, B 9.3, no blocker. Fix list applied (guard: real
  `remember` match, comments stripped, exact-line allow-list, both roots must exist). Deferred: `ui/` objects touched off
  Main by Hobbies Test hooks (`DEFERRED.md` "D580").

## R1–R7
R1, R2, R4, R5 not applicable (only in-memory UI state moved; no file, restore, sync, import or ID path changed).
R3 safe (one save per tap kept, now atomic). R6 safe (code and comments only). R7 safe (every write updates the latest
value; refresh still re-reads the file under the lock).
