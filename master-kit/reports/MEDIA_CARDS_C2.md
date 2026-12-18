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
- Unit tests (executed locally, `./gradlew testDebugUnitTest`): **2674 tests, 0 failures** (14 skipped, as before). New or
  rewritten: `MediaListsTest` (10), `MediaListJobsTest` (4: real text queue + mock gateway: list and check kept and settled,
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
(Filled in after the two internal reviews and the ChatGPT round.)
