# Media cards C3a: safeguards before any paid card list (D658, D659)

Risk: **LOW-RISK** (no save format, no migration, no money; mock routes only). Sync/IDs/save format: **no** (new files in
`noBackupFilesDir/media-lists` only). Production stays off (D634); paid routes stay closed (`MediaListJobs.PAID_APPROVED = false`).
Closes the ChatGPT C2 pre-paid-switch blockers (DEFERRED "Media cards C2"). C3b (first real run, D653 money card, D654
switch-on) stays with the owner.

## What was built
| File | What |
|---|---|
| `generation/MediaListJobs.kt` | `PAID_APPROVED` + `mayAsk(route)`; the brief frozen in `<ent>.brief` before the first ask and reused; an `<ent>.ended` record for a failed/cancelled request (survives a lost or trimmed queue); plans with `expectHistory`; `retryable` / `retry` / `tryAgain` (the owner's tap: next ordinal of the same brief; a READY answer the app refused is closed first); refusal markers keep the brief and ended files. |
| `generation/TextQueue.kt` | `plan(r, expectHistory)` (checked under the lock); `requeue(jobId, consumerRefused)` (owner tap: a READY job whose text the consumer refused is closed as FAILED, then the next ordinal). Defaults unchanged for other callers. |
| `ui/screens/MediaCardsUi.kt` | "N card lists couldn't be made · Try again" on the media shelf (Hobbies Test while off). |
| debug `MediaCHooks.kt`, `0746-MEDIA-C.sh` | `fail` / `retry` steps: a cancelled list is never asked again by itself; the tap asks it once more and the list is frozen. |

## Evidence
- Unit tests (local `./gradlew testDebugUnitTest`): **2692 tests, 0 failures** (14 skipped). New in `MediaListJobsTest`: c3a_ brief frozen across a lost queue
  (same key), ended record across a lost queue (no send), paid routes gated + history-bound plan, try again after cancel
  (next ordinal, sends 2), try again after a refused list (old job FAILED, sends 3).
- Targeted emulator run `[smoke-only:MEDIA-C,P5-PICB2]` on the head (CI).

## Privacy
Brief files hold the title and media word, like the queue file beside them, in `noBackupFilesDir` (never backed up or
sent anywhere but the list request itself). Made-up titles only in tests and hooks.

## Reviews (LOW-RISK: one round; fixes applied, verified by the unit suite and the emulator run)
Reviewer A 9.0, reviewer B 9.1; no blocker. Applied: the ended record is written right after each queue run (not only on
the next pass); the brief file is written only once the route may be asked; "Try again" clears a leftover marker when a
newer request is already under way (a crash between requeue and cleanup), and runs only the titles it asked again;
`requeue(consumerRefused)` documents its two writes. Not applied (low): a unit test of "try again after a refused check"
(the path is the same requeue; the device run covers the list path); the shelf count refreshes on the next screen visit.
