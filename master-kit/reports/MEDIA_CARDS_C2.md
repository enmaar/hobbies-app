# Media cards C2: AI-drafted lists on the text wire, card backs, backup format 31 (D650, D656, D657)

Risk: **RISKY** (D144: new backup format 31). Kind: save format. Sync/IDs/save format: **yes** (format 31, HERO_FORMAT 4;
the online hero row's content is unchanged). ChatGPT review: one external review (rule 19).
Design: [MEDIA_CARDS_C_design.md](MEDIA_CARDS_C_design.md) §8 (design check 7.5, M1–M5 + m1–m6 all taken). Production
stays switched off (D634, `MediaCards.APPROVED = false`); the real app has no text queue (`Generation.text` = null), so the
list pass runs on the free in-app mock text routes (`mock-cardlist`, `mock-cardcheck`) in Hobbies Test only. No money.

## What was built
| File | What |
|---|---|
| `rpg/MediaCards.kt` | `MediaCard` gets `why` (≤ 200), `src` (0–2 unique https links ≤ 200), `role` (≤ 120), `scene` (≤ 200), all `EncodeDefault.NEVER` (a card without them encodes exactly as in format 30). `textProblem` (in `setProblem`): lengths, no control/format/separator characters, no blank or untrimmed text, links unique and https. `hasBack`. |
| `backup/BackupFormat.kt` | `CURRENT = 31`. A file older than 31 whose hero has a card back, or carries any of the four keys inside `cards.media.sets.*.cards[*]` (`backKeys`, by key), is refused whole. A format-30 app refuses a format-31 file (as always). |
| `rpg/HeroSections.kt`, test `hero-formats.tsv` | `HERO_FORMAT = 4` + its snapshot line. The guard's signature now keys lists and maps by their element types (before, every `ArrayList` shared one key, so `MediaCard`, reached only through a list, was never hashed: the guard could not see this change). |
| `rpg/MediaLists.kt` (rewritten) | Brief (`briefFields`: title cleaned, clipped to 200 on a code-point boundary; media for all six types). Strict readers at the recipe's limits: `parseList` (1–30 entries, exact keys, plain integers, Deity ≤ 3, Legendary ≤ 4, unique names, a bad link dropped) and `parseCheck` (one verdict per draft entry, same order, exact names, `agree` exactly when the tier is the draft's). `settle` (D657: never asks again). `cards` (story order, caps, 20 % steps, D656 spoiler flag, backs). `wanted` (started, not finished, no list, not blocked; oldest first). |
| `generation/MediaListJobs.kt` (new) | The list pass: opaque entitlements (`ml:` / `mc:` + 32 hex), a sink that always ends a delivered answer (kept file or refusal marker, in `noBackupFilesDir/media-lists`, write-then-rename, sha-checked), the check planned only after a clean draft, install under the store's guard and token with the title re-checked, files deleted after the save, leftovers cleaned, an older restore's lost list redelivered free (never bought again), at most one NEW list per pass, FAILED/CANCELLED never asked again by itself. |
| `rpg/RpgStore.kt` | `installMediaList(token, item, cards, ours)`: the guarded install (BLOCKED after a restore, REFUSED when `install` says no). |
| `ui/screens/MediaCardsUi.kt`, `Hero.kt` | Tapping a named card opens its back (tier, reason, links; a spoiler card's reason only once owned, D656). The Hero screen runs one pass when it opens (Hobbies Test, not while calm/driving, not read-only). |
| `debug/.../MediaCHooks.kt`, `scripts/smoke-sections/0746-MEDIA-C.sh`, `0745-MEDIA-A.sh` | `list` / `again` / `lose` / `back` steps through the real pass; MEDIA-A's backup line reads the current format. |

## Evidence
- Unit tests (executed locally, `./gradlew testDebugUnitTest`): **2680 tests, 0 failures** (14 skipped, as before). New or
  rewritten: `MediaListsTest` (9), `MediaListJobsTest` (10: real text queue + mock gateway, and the pass against fake app ports: list and check kept and settled,
  check bound to the draft's canonical key and checksum, nothing paid twice, a lost draft redelivered free with the same
  text; a bad list ends with a refusal marker; nothing written once the save changed; damaged files deleted, cleanup by
  entitlement), `MediaCardsTest.backup_format31_…` (round trip, format-30 app refuses, card backs in a format-30 file
  refused, a damaged back never installed), `BackupSectionMatrixTest` row 31 (strict, planted by key in formats 16–30),
  `LegacyRestoreMatrixTest` v30, `P704aGuardTest` (format 4). Every test that pinned format 30 now pins 31.
- `bash scripts/check-test-hooks.sh`: clean.
- Targeted emulator run: `[smoke][smoke-only:MEDIA-C,MEDIA-A,MEDIA-B,P7-04]` on the head commit (CI; result in the PR).

## Privacy (rule 16)
Only made-up names ("MCC …", "Mcc …", "Mock figure n") in code, tests, hook and smoke output; the hook never prints names.
The list request carries the title's name and media type only (the server adds the tier guide). Entitlements, file
names and logs never hold a title. Media lists and backs stay on the phone and in backups (`Cards.forCloud` sends no media
block).

## Not in C2
Real picture recipes (C-1, C-4), the worker path and the owner's "try again" tap (C2-1, C3), money (D653), switch-on
(D654). See [DEFERRED.md](../DEFERRED.md) "Media cards C1" and "Media cards C2".

## Reviews
Round 1: reviewer A 8.3, reviewer B 8.0 (no critical; production off, no money at risk). Fixed in this batch:
- B-1 / A-2 (evidence): the pass is now `MediaListJobs.run(queue, files, ports)` and unit-tested against fake app ports
  (one new list per pass, freeze, nothing asked again, cancelled = never asked by itself, restore stops the pass, a
  blocked install keeps the files, an older restore gets the same list back free, inactive book, unaskable title, changed
  title, another hero). The test hook passes only its own titles (`only`), so the fixture's started titles on the test
  phone are left alone (the device expectations were unreachable before).
- A-1 / B-2 (money): the phone reads answers at the recipe's own limits: invisible format characters, separators and stray
  spaces are tidied instead of refusing a paid answer; `at` = a whole number as JavaScript sees one (`40.0`); control
  characters still refuse (as the recipe). Links ≤ 200 in total.
- A-3 / B-3 / B-4: only a lasting plan refusal (its grammar or recipe) marks a title; a passing one waits; no list is
  asked while the card book is not active.
- A-4: every plan, send and freeze checks that the hero, the restore and the save history are still the pass's.
- B-5: the Hero screen runs one pass per visit (an install no longer chains the next ask).
- A-6: matrix row 31 expects its own reason in a format-30 file and plants an EMPTY back key (refused by key).
- A-7 / B-7: check files are cleaned with their list; a title whose media type changed ends with a marker.
- A-10 / A-12 / B-8 / A-8: smoke spoiler check both ways and the lowered start count explained; the guard asserts MediaCard
  is hashed; the back dialog shows the link's site; report counts corrected.
Carried to DEFERRED "Media cards C2": C2-5 … C2-8 (marker reset with C3's tap, durable "ended" record, sink owner check,
title re-check timing).

## ChatGPT review (8.4) and closeout
| # | Fix | Test (MediaListJobsTest unless named) |
|---|---|---|
| F01 | The pass reads only its own save history's jobs; a STALE list or check of this history comes back through `TextQueue.plan` with its frozen fields, route and ordinal (same job, same key, no purchase). | `f01_…AtoBtoA_sameJobSameKey…`, `f01_…ReceivedListAndAPendingCheck…` |
| F02 | `TextQueue.runOnce(sink, only)`: offers and sends only the pass's own eligible jobs (its titles' lists and their checks); default unchanged for other callers. | `f02_thePassSendsOnlyItsOwnJobs…` |
| F03 | One source rule `MediaCards.sourceOk` (https, valid host, no user info or port, printable ASCII, ≤ 200) for reading, saving and showing (`sourceHost`); invalid AI links are dropped (so can't move a tier); an invalid saved link refuses. | `f03_oneStrictSourceRule…` |
| F04 | Raw control characters (escaped LF, CR, tab too) refuse before tidying; invisible/spacing cleanup kept. | `f04_…`, `MediaListsTest` |
| F05 | A written refusal marker deletes the title's kept draft and check; a failed marker write deletes nothing. | `f05_…` |
| F06 | `RpgStore.installMediaList` freezes through `MediaCards.installNew`: never replaces an existing list, earned or not; `install` unchanged. | `f06_aFrozenListIsNeverReplaced…` |
Pre-paid-switch blockers recorded in DEFERRED (durable ended history, brief recovery, explicit paid authorization, generation-bound dispatch, expired redelivery). No format change; format-31 gate, hero format 4 and settlement unchanged.

