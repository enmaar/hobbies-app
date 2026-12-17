# Media cards C1: list pipeline and card pictures on the mock route (D650–D655)

Risk: **LOW-RISK** (D144): no save-format change, no migration, no money, no network. Sync/IDs/save format: **no**
(new job keys only in the local picture queue; the hero, its backup and its online row are unchanged).
Design: [MEDIA_CARDS_C_design.md](MEDIA_CARDS_C_design.md). Production stays switched off (D634, `MediaCards.APPROVED = false`).

## What was built
| File | What |
|---|---|
| `rpg/MediaLists.kt` (new, pure) | D651: `draftBrief` / `checkBrief` / `reaskBrief` (title name, media type, tier guide only; quotes and control characters of the title neutralised), `listKey`, `wanted` (started titles without a list, room under `MAX_TITLES`, once a day). Strict `parse` (whole answer refused on any bad field). D652: `settle` (draft vs check; one re-ask; lower tier stands) and `cards` (story order, ords 1..n, 20 % steps, Deity ≤ 3 / Legendary ≤ 4 stepping the earliest extras down). |
| `generation/MediaJobs.kt` (new) | D655: picture request per owned card (`media-card.<item>.<ord>.r<round>`, entitlement = earn id, category `card`, route `mock-card`), `next` / `due` (one gentle round after a refusal, then the frame; other save histories ignored), `picture` (newest READY round), `brief` (D511 recipe; the gentle round names neither title nor card; for C2's wire v2). `pump` (Hobbies Test only: `Generation.enabled` and `MediaCards.approved`) plans, runs the queue, publishes `pictures`. |
| `ui/screens/MediaCardsUi.kt`, `CardBookUi.kt` | An owned media card shows its painted picture when the library has it (`CardFrame(painted = …)`, same whole-card view as D566); else the part B frame. The shelf header starts one pump. |
| `debug/.../MediaCHooks.kt`, `TestHooks.kt` | Hook `test_mediac` (own small function): made-up title "MCC Saga", mock answers through the real parse / settle / caps / install, reward round, a scripted free refusal, mock pictures. |
| `scripts/smoke-sections/0746-MEDIA-C.sh` | Emulator section `MEDIA-C`. |

What is **not** in C1 (by design): any real AI call (needs P5-PICb2's wire v2 with the request brief and text results), the stored once-a-day retry state for list requests (C2, with the real list route), the tier reason and source links on the saved card (C2, save format 31), any money (C3, owner card D653), switching on (owner card D654).

## Evidence
- Unit tests (executed locally, `./gradlew testDebugUnitTest`, after the review fixes): **2631 tests, 0 failures**. New: `MediaListsTest` (11), `MediaJobsTest` (5), `MediaJobsQueueTest` (4: real queue + mock gateway + picture library: a card ends READY once and is never asked again; two free refusals → one gentle round paints it; four refusals → the frame, no third round, nothing re-sent; a job left stale by another save history is revived, not duplicated).
- `bash scripts/check-test-hooks.sh`, `bash scripts/smoke-select.sh --self-test`: clean.
- Targeted emulator run: `[smoke][smoke-only:MEDIA-C,MEDIA-A,MEDIA-B]` on the head commit (CI; result in the PR).

## Privacy (rule 16)
Only made-up names ("MCC …", "Mcc …") in code, tests, hook and smoke output; the hook never prints names. The list request carries the title's name, its media type and the fixed tier guide, nothing else. C1 sends nothing anywhere (mock answers are written by the test hook; pictures come from the in-app mock).

## Reviews (LOW-RISK: one round, fixes applied and verified by tests)
Reviewer A 8.8, reviewer B 9.0; no blocker, no data-loss / money / privacy finding. Fixed in this batch:
- A-F1 / B-F3: the device check now really reaches D655's gentle round (one card refused alone after the mock's budget is reset and other queued work drained; asserts `R1_REFUSED=true`, `GENTLE=1`).
- B-F1: a round left stale by a restore round trip is planned again (the queue revives the same job; never a new one, never paid again).
- B-F2 / R7: the pump re-reads ownership each pass, lets errors and cancels propagate, and publishes pictures only from a successful read; the screen logs real errors only.
- A-F4 / B-F6: the queue runs only while a card picture is waiting (opening the card book no longer moves other work).
- A-F2 / B-F7: a cap steps each card down one tier only (the Legendary cap takes real Legendary cards first).
- A-F7: the re-ask is clamped between the two verdicts.
- B-F4: a finished title never asks for a list.
- A-F8 / B-F8: names, reasons and links also refuse invisible Unicode (format and separator characters).
Carried to [DEFERRED.md](../DEFERRED.md) "Media cards C1": C-1 … C-6 (four-try worst case and free-refusal-only gentle round before paid routes, pump to the worker path, stored once-a-day retry, list-bound picture key, parse leniencies, the card book look on the phone).
