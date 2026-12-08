# P4-05 closeout round 2: external verification 8.8, corrections 1–4 (RISKY, gate G03)

**Status:** CLOSEOUT READY FOR REVIEW. Acceptance stays pending until the external reviewer confirms. G03 and P7-12/C09 stay OPEN.
**Input:** external verification of `7a2f0b4` / Hobbies Test 259: **8.8/10, acceptance pending**. The original stale-check blocker passed and is kept unchanged (its tests too). The owner's phone test of 259 passed (owner, 2026-12-08 22:49 UTC). This is external round 2 of 2 (D73).
**Branch:** `claude/project-thread-uzae9q`. Commits: `19a1f29` (failing-first), `e619a4e` (corrections 1–3), `2e0165e` (internal round-1 fixes), `af1e6bb` (internal round-2 fixes) = **final app code, Hobbies Test 262**.
**Classification:** RISKY (restore path, phone-only release memory). No Room schema, backup-format, sync-format, web, connector or Supabase change (the Room database class only gains a wrapped DAO getter; the schema and identity hash are unchanged). No spending. `releases.json` stays phone-only, version 3.
**Owner decision:** D124 (card 23:07 UTC): B25 TVmaze counts that can't be told apart: **never repeat** (may miss as many alerts as an earlier season shrank, usually one, once).

## 1. Corrections
| # | Finding | Change | Proof (failed first) |
|---|---|---|---|
| 1 (blocker) | A delayed or stale title action for save A could overwrite save B's phone-only settings after a restore reused the number. | `ReleaseChecker.act`: snooze, end snooze, per-title switch, link and unlink take effect only if (a) no restore started since you acted (generation checked again under the store lock), (b) the library still holds the same title (number + added-at), and (c) the memory under that number isn't stamped for another title (checked inside the locked update). The digest's "Snooze 7 days" carries the title's fingerprint (`EXTRA_KEY`); a notification without one (posted before this version) is refused. Provider answers are applied only to the same title they were asked for. All UI actions go through it (`ReleasesUi`, toasts only on success). | `heldTitleActionOfSaveANeverChangesSaveB` (each of the 6 actions held after reading save A; B restored and used; A resumed; B's manual link, switch, snooze, queue, disk copy and digest checked), `staleTitleActionAfterBIsActiveChangesNothing`, `oldNotificationSnoozeAfterBIsActiveChangesNothing`, `actionOnALibraryReplacedWithoutARestoreNeverOverwritesOtherMemory`; control `ownTitleActionStillWorks`. Device: `A_*_REFUSED`, `B_KEPT_AFTER_A_ACTIONS`, `B_OWN_SNOOZE_WORKS`. |
| 2 | B25 migration: a rolled-back TVmaze episode could be announced again; a first cancelled AniList answer acted as a baseline. | A cancelled answer is neither high nor baseline; announced and queued ids still are. A TVmaze count beyond the last answer's seasons reaches that far into the newest season (`posBeyond`, D124), so nothing it may have covered is announced again, whatever TVmaze sends next (answers without season sizes, a grown earlier season). No hold: the next new episode alerts. | `b25AnnouncedTvmazeEpisodeWhoseLastAnswerRolledBack…`, `b25QueuedTvmazeEpisode…StaysQueuedOnce`, `b25FirstCancelledAniListAnswer…IsNotABaseline`, control `b25AnnouncedHistoryNextToACancelledAnswerIsKept`, `rolledBackB25EpisodeMeetingUnsizedAnswers…`, `earlierSeasonGrowingAfterTheUpdate…`, `b25SeriesWithoutSeasonSizesIsNeverHeldBack`; changed on purpose (D124): `b25SeriesCountAboveTodaysSeasonsIsPlacedWhenAnAnswerReachesIt` (was B-F2 "announce S2 E3": that repeats in the roll-back history). |
| 3 | A fast leave/return the library observer didn't see, and a first-ever request (no memory) crossing New releases off → on, could announce pause-time releases. | `data/ItemWrites.kt` wraps the item DAO: before every `update`/`upsert` (app, widgets, quick actions, sync) a title leaving its list is marked away (`Releases.leave`: link generation up, rebaseline, queue dropped), also with no memory yet. `ReleaseFile.onGen` goes up on every off/on; an answer asked under an older value is dropped. The hook never blocks a write (errors are logged). | `rapidLeaveAndReturnWithoutTheObserver…`, `rapidLeaveAndReturnDuringTheProviderWait…`, `firstEverRequestCrossingGlobalOffOnIsDropped`, `firstEverRequestCrossingALeaveAndReturnIsDropped`. Device: `FAST_*` (series baseline, leave + return, pause episode silent, next alerts). |
| 4 | Docs | Phone checklist: release links, switches and snoozes live on the phone only, never in a backup. DEFERRED A-F6: picking the same entry again keeps its high; unlink and link to reset it. | — |

## 2. Evidence (executed vs static)
**Failing-first (executed, logs in the pack):**
- On the 7a2f0b4 logic (old behaviour ported in `19a1f29`): 12 run, **10 failed** (2 controls passed).
- Round-2 review fixes on the `2e0165e` logic: 16 run, **3 failed** (the three new cases).
- All release test classes on the final code: **111 run, 0 failed** (local JVM).

**Static:** `P405Round2Test` 16 `@Test` (new), `P405CloseoutTest` 19, `P405RaceTest` 13, `P405ReleasesTest` 28, `ReleasesTest` 24, `ReleaseSourcesTest` 11.

**CI unit (executed), full Android suite:** `e619a4e`: 874 run, 0 failed (Room compiled with the wrapped DAO). Final `af1e6bb`: **878 run, 0 failed, 0 errors, 0 skipped** (73 classes; run 48184267769).

**Emulator (executed), update from Hobbies Test 251 with its populated B25 state:** run 48184267727: **805 OK, 0 FAILED, 0 crashes**. Round-2 lines: `A_UNLINK_REFUSED`, `A_SWITCH_REFUSED`, `A_SNOOZE_REFUSED`, `A_NOTIFICATION_SNOOZE_REFUSED`, `B_KEPT_AFTER_A_ACTIONS`, `B_OWN_SNOOZE_WORKS` all true; `FAST_BASELINE_QUEUED=0`, `FAST_AWAY_REBASE=true`, `FAST_AWAY_SILENT=0`, `FAST_AWAY_NEXT_QUEUED=1`; first-closeout lines (`B_LINK_KEPT`, `B_QUEUE_KEPT`, …) still true.
Upgrade lines: `OLD_VERSION=1`, `OLD_NOTIFIED=3`, `MIGRATED_VERSION=3`, `BASELINES_KEPT`, `HIGH_AT_LEAST_LAST` true, `SERIES_POSITION=1/4`, `REPEAT_QUEUED=0`, `RISE_QUEUED=2` (`anilist:9001:ep:8,tvmaze:9002:s1e5`), `LEGACY_PENDING=1`, `LEGACY_LINES_HONEST=true`, `FILE_VERSION_SAVED=true`. B25 `NOTIFIED=2` kept: `NOTIFIED=2` OK. `LEGACY_PENDING ≥ 1` is now asserted by the script.

## 3. Internal verification (D110)
- **Round 1** on `e619a4e`: **A 9.0, B 8.4.** Findings: correction 4 docs not done yet; a held B25 count could silence a series without season sizes; the device "fast leave" check was vacuous. Fixed in `2e0165e`.
- **Round 2** (fresh) on `2e0165e`: **C 9.1, D 8.9 (lower 8.9).** Findings: an answer without season sizes ending the hold could repeat one episode (D-M1); a grown earlier season could repeat one (C-L2); "Use my online profile" window for title actions (L1). All three fixed in `af1e6bb` with failing-first tests, by replacing the hold with D124's conservative position (simpler: no held state at all) and a stamp check at commit. **Both internal rounds are used and the lower round-2 score was below 9.0**, so under D110 these bounded fixes are verified by their tests and CI only; no third internal round was run. The owner was told.
- No reviewer found a data-loss, corruption, restore, signing, privacy or financial defect in the final design.

## 4. Residual risk (DEFERRED)
- The write hook runs before the row is written: a rolled-back title write rebaselines that title once (low).
- Digests posted before this version: their Snooze does nothing (info).
- One extra row read per title update (info).
- The device `FAST_AWAY_REBASE` line can't tell the write hook from the observer if the observer runs between the two writes; the unit tests prove the hook.
- Unchanged: A-F6 spike trade-off; physical background/digest/driving proof (P7-12/C09).
