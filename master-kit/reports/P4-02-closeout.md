# P4-02 closeout: F01–F04 and the minor corrections

**Status: READY FOR REVIEW** (closeout of the 8.8/10 review; not accepted; G01 stays OPEN; the B04b real-save blocker stays OPEN).
Risk: RISKY. Base: `092235a` (Hobbies Test 230, owner phone test PASSED). Closeout commit `7cb744f` = **Hobbies Test 231**,
plus this report (docs only, `[skip ci]`). No P4-03 work.

Application behaviour is unchanged: the only `app/src/main` code is still the P4-02 seam (unchanged since 230). Everything
in this closeout is Hobbies Test hook code (`app/src/debug`), unit tests, test scripts and docs. That is why **no new owner
phone test is needed** (review rule: only when behaviour, persistence or sync changes).

## Fixes
| # | Finding | What changed | Proof |
|---|---|---|---|
| F01 HIGH | Circular stash expectation | `P402Expect.settledHero(exact, held, readOnly, stashHandedOver)` is a pure function of the exact (pre-clean-up) hero and the rule inputs read **before** the clean-up: the recaps that still wait, read-only, and the screen's motion level (`Motion.withPref(levelNow, motionPref)`; `BigMoments` hands the stash over only at Full). The hook then runs the app's own steps deterministically (`takePending(held)`, plus `takeStash()` only when the rules hand it over), so it no longer matters whether the screen did it first. The result is never used to compute the expectation. Every other field stays strict. | `P402ExpectTest` (6 tests, failing-first): the old rule **accepted** a wrong deletion, and the new one refuses it; a wrong retention fails; wrong queues fail; read-only changes nothing; gold or name changes fail. |
| F02 HIGH | Source → backup completeness | New hook `test_backup_checked`. It settles first (same deterministic clean-up), reads the **live** save (SOURCE), runs the real `Backups.backupNow`, then decodes the newest backup file from disk (FILE). It requires SOURCE == FILE for every part (titles, history, hero with its queue and stash, settings) and that the save after the backup is still SOURCE. All 6 core paths (B02b daily, B04a, B19, B20, B21, B04b) use it. The restore check then requires **restored == FILE and restored == SOURCE**. The queue is never excluded: its clean-up is settled deterministically before the source read (and, for B02b, by a strict settled check of the v2 restore). | Emulator: see the evidence table below. |
| F03 MEDIUM | Fresh capture | `restoreExact` deletes any old capture before the restore. It writes the capture through a temporary file plus a rename, stamped with this restore's `RestoreGuard.generation`. If the restore did not commit or the capture failed, it deletes everything and reports `EXACT_CAPTURED=false`. `settled` refuses (`SETTLED_OK=false…`) without a complete capture of the latest restore, and uses a capture only once. The meta-race path now also checks `EXACT_CAPTURED` and `SETTLED_FRESH`. | Emulator: a settled check with no fresh capture fails closed. |
| F04 MEDIUM | Test database isolation | `supabase/tests/disposable-db.mjs` requires **all** of these: the explicit opt-in `HOBBIES_DISPOSABLE_DB=1`; `PGHOST` is local (localhost, 127.0.0.1, ::1 or a socket); the login is a superuser (a hosted Supabase project never grants that); and the server has no Supabase schemas (auth, storage, realtime, supabase_functions, extensions, vault). `hero-readback.test.mjs` checks this before it starts the test server. The hosted-name refusal stays as a second line. The CI step sets the opt-in. | `disposable-db.test.mjs` (13 cases, failing-first: the old blacklist let 4 of 5 refused cases through), CI Build APK 47851845903. Locally on a throwaway PostgreSQL 16: refuses without the opt-in, and the 20-pattern read-back still passes with it. |

**Minor corrections**
- **Backup matrix wording** (`LegacyRestoreMatrixTest` KDoc and this report). Formats 2, 3, the B03a legacy-hero save and the build-192 format-9 backup are committed **historical fixtures**. Format 1 is the v2 fixture relabelled. Formats 4–8 and 10 are **synthetic current contents relabelled** to that format. Format 11 is made by today's code. "An older app refuses a newer file" runs today's `BackupCheck` with the older app's **configured supported-version limit**, not the historical APKs. The previous Hobbies Test's real update and its own backup remain the executed emulator check.
- **Hook guard** (`scripts/check-test-hooks.sh`). Any spacing around `val` and `=`, an optional `;` or `//` comment, and spaces around the dot are now handled. An unreadable or missing file, or no files at all, fails closed. The supported pattern and its limits (a typed alias, or a chain split over lines) are documented in the script. The Gradle compile stays the final check. New sample `bad-spacing.kt.txt` (pinned). It still refuses all three historical slips; correct hooks are unchanged.
- **G07 / P4-10.** GATES: P4-09b is the **real durable journal with mock providers**, not a mock journal. C02 is added to P4-10's contracts (ROADMAP_INDEX and CONTRACTS).

## Executed evidence (final code `7cb744f`, Hobbies Test 231)
| Check | Run | Result |
|---|---|---|
| Hook guard self-test (2 bad samples, unreadable file) + all debug hooks | Build APK 47851845903 | PASS |
| Disposable-database check (13 cases) + strict hero read-back (20 patterns, failing-first) | Build APK 47851845903 | PASS |
| All unit tests (incl. `P402ExpectTest`, `LegacyRestoreMatrixTest`, `LegacyRoomStaticTest`) | Build APK 47851845903 (`testDebugUnitTest`) | PASS (green; per-test report not downloadable from my environment) |
| Targeted emulator run + core set, update from Hobbies Test 230 | Smoke 47851846039 | **PASS: 550 OK, 0 failed, 0 crashes**; every batch block "device checks failed: 0"; "P4-02 SUMMARY: exact restore checks 7, source==backup checks 6, legacy Room v2->v7 run, failed 0" |
| F02 on the device | Smoke 47851846039 | 6/6 core paths: source == backup file (every part and field) and the backup changed nothing; 6/6 restored save == source save; 7/7 restored == file + strict settled |
| F03 on the device | Smoke 47851846039 | meta race captured fresh and settled used it; a settled check without a fresh capture **failed closed** as required |
| Legacy (unchanged code, re-run) | Smoke 47851846039 | direct Room v2 → v7 all checks, update from Hobbies Test 230, its own backup restored exactly, core set |

**Static count (not executed numbers):** 697 `@Test` methods in `app/src/test` (691 + 6 new in `P402ExpectTest`).

Honest note on F01 coverage. On the emulator the motion level was not Full in every check (`STASH_HANDED_OVER=false`; the emulator runs with animations off), and the stashes were empty. So the device run exercised the "retain" branch and the pending-queue clean-up (one source had a queued moment). The "hand over" branch, and the wrong-deletion and wrong-retention cases, are proven by the executed unit tests (`P402ExpectTest`), not on the device.

Process decision recorded in this docs update: **D99 Fast plan** (AM-08; root CLAUDE.md rule 18; master-kit/CLAUDE.md; EXECUTION_ORDER log). It is prospective and only takes effect after P4-02 is accepted. It authorizes nothing by itself.

## Remaining risks (unchanged)
- **The B04b real-save blocker stays OPEN.** The read-back proof covers the isolated test path only.
- AM-06 check (4), the D71 reinstall, and the real-save checks belong in the Ultimate Bug Check. D85 and the physical background checks are unchanged.
- `P402Expect` copies the screen's rule (stash only at Full motion). If `BigMoments` ever changes that rule, this expectation must change with it. That is a known coupling, and it is documented in the code.
- The hook guard is pattern-based (see its documented limits).
