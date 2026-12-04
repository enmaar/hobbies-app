# B20 final closeout report: C01–C03 (review 9.2/10)

## 1. Batch, commit, build
- **B20 final closeout** (Phase 3, **RISKY**: backup seal, hero boss runs, saved lengths). It fixes only C01–C03. There is no new provider, no economy change and no new decision. Room v6, backup format 9, D57, D60, D62, D63–D65, every rate, tier, max HP and reward id are unchanged.
- Branch `claude/project-thread-rto7xi`, from build 194 (`20cf230`). Code: `ab8b80e`. The test fixture and the C02 test refinement: `53b1d76`. Emulator script only (no app code): `05d8fbf`.
- **Build to install: Hobbies Test build 196** (`53b1d76`): https://github.com/enmaar/Hobby-Tracker/releases/tag/hobbies-test-196 · `Hobbies-Test.apk` · SHA-256 `fe72a65d9fdabfcda64bb282dc08029c871b5a03f9913b87433e7f4b8febdff9` · package `com.hobbies.tracker.test` · test key, never the production key.

## 2. Findings and fixes

### B20-C01 Format 9 backup seal compatibility
- **Cause:** the seal (`BackupFormat.checksumOf`) re-encodes items with every default and null. The four count fields added in the closeout were written as `"episodes": null` etc. A build-192 backup with a length therefore had a different canonical spelling on build 194, and its seal no longer matched. Shown locally: build 194's code reports the build-192 fixture as *"damaged or incomplete: its contents don't match its seal"*.
- **Fix:** `episodes`, `planned`, `episodeMinutes`, `chapters` (and the new `found`, C03) carry `@EncodeDefault(NEVER)`, so they are left out of every encoding while unset. This is the same mechanism `Item.length` already uses. A build-192 length is spelled exactly as build 192 spelled it. Set values are written and read as before. The hero was never affected: a backup keeps it as the raw JSON element it was sealed with.
- **Real build-192 backup:** `test-fixtures/b20/build192-backup.json` was written and sealed by **build 192's own backup code** (`BackupFormat.make` + `encode` at `1863ed2`, on a plain JVM; generator `Gen192.kt.txt`). It contains a game with your own length and an anchored boss run, an airing anime with an AniList look-up, an audiobook with a page-count length and a Monk hero with build-192 boss runs. It is read as written and never resealed.
- **Device check (written, NOT RUN yet):** the update test is set up to make a hero, the B20 game and a backup **on the installed build 192 app** (`smoke/prev-backup.json`). After the update, the B20 step would restore that file unchanged and check: format 9, a length and boss runs present, "Restored", the length and boss run back, file hash unchanged. In run 47286633577 the first test hook on build 192 timed out right after its cold start, so no backup was made and the step reported `NOT RUN`. `05d8fbf` adds a wait and one retry, but GitHub refused to start that run (`startup_failure`, account billing). The C01 evidence is therefore the unit test on the backup sealed by build 192's own code, not a device restore.
- **v1–v8:** unchanged, because those formats have no length object. The existing fixture tests (v2, v3, B03a, B03b, B04a, B04b) keep running in CI.
- **Downgrade limit (documented in RELEASE_GATE):** going back to an earlier B20 *test* build is not supported. A new backup can fail the seal on builds 190–194 when a title holds counts or a remembered look-up, and builds 190–192 can't read the new boss-run shape. Production never had B20, and older apps refuse format 9.
- Tests: `BackupRestoreTest.c01_aSealedBuild192BackupWithLengthsAndBossRunsRestoresWithoutResealing` (seal verified, restored fingerprint equals the file's contents, file byte-identical, build-192 boss runs restart with their max HP, a new backup has no unset count keys); `DurationsTest.c01_unsetCountsAreNeverWrittenSoOldBackupsKeepTheirSeal` (length keys = exactly build 192's eight; set counts and `found` round-trip through both encoders).

### B20-C02 Repeated estimate changes and boss anchors
- **Cause:** when a new estimate was already below the progress, `advanceRuns` kept "the old raw denominator minus progress". After one anchoring, that denominator was itself the too-low estimate. With 35 h → 2 h → 1 h and 3 h played, the boss went from about 32 h of work to 0.15 × 3 h = 27 minutes, so the next hour paid about 8 drops. Audiobooks measured progress as *current total − time left*, so a corrected total counted as minutes listened.
- **Fix (`RpgEngine.advanceRuns`, `progressIn`):** the work the boss really still had, in its own unit. For an anchored run that is `rest − (progress − p0)` (undo: `rest + (p0 − progress)`), else `den − progress`. It is used when the new estimate is below the progress; otherwise nothing changes (the rest is spread over the work still to do; 15 % headroom only when nothing is known). Audiobook progress under the old run is `old total − time left now`, so only a real drop in time left is listening. `boss()` reads the same way.
- **Unchanged:** max HP (fixed per run), tiers (B03a, own fields only), XP rates, gold, loot ids `drop:<id>:1…9` / `kill:<id>`, claims.
- Tests: `StableRewardsTest.c02_repeatedEstimatesBelowThePlaytimeKeepTheWorkTheBossReallyHad` (35 h → 2 h → 1 h with 3 h played: HP ±1, max HP and claims unchanged, rest = 32 h; next hour: HP > 90 % of before and at most 1 new drop; undo/redo exact; a later 2 h correction keeps 31 h; tier unchanged; finishing pays drops 1–9 and the kill once); `c02_progressAndACorrectionTogetherEqualOneAfterTheOther`; `c02_anAudiobookLengthCorrectionIsNotListening` (600 → 700 min with the same time left: HP ±1, no drops; 50 min listened hits; listening + correction together = apart; 700 → 500 no burst; completion once). Without the fix, the first and third tests fail (checked locally).
- Device: the B20 hook adds a second, even shorter length (1 h after 2 h, both below 3 h played): `SHORTER_AGAIN_NO_JUMP` and `NO_BURST` (the next hour leaves more than 75 % of the HP).

### B20-C03 Manual overrides and ongoing metadata
- **Your own length keeps the source's facts:** `LengthEstimate.manual(minutes, now, prev)` keeps aired episodes, planned episodes, minutes per episode, chapters and "still running", and remembers the look-up it overrides in `found`. "Still running" now comes from the length itself, also under your own length, so catch-up text, time left and pace stay correct.
- **Clear mine** (`clearManual`) brings that look-up back. Without one, the length is unknown as before. Changing your length again keeps the original look-up, never your earlier number.
- **Unknown plan:** a show still airing whose planned episodes nobody knows (and without your own counts) is `soFar`. The title page says **"About 5 h aired so far"**, never "in all", and the Library counts it as *unknown* length. With your own length on such a show, the episodes out (this season, catch-up) use the source's minutes per episode. No minutes per episode are invented from your total ÷ aired. "Whole series" is your length minus what you watched.
- Tests: `DurationsTest.c03_yourOwnLengthKeepsWhatTheSourceKnowsAboutAnAiringAnime` (14 h over 28 planned: catch-up 6 × 30 min, whole series 24 × 30 min, pace catch-up "Caught up…", source "your own estimate · reliable · still running"; Clear mine gives exactly the look-up's lines back); `c03_anUnknownPlanIsNeverShownAsTheWholeSeries` ("aired so far", Library unknown, your 20 h: catch-up and season 7 × 24 min, whole series 20 h − 5 × 24 min, pace "Caught up…", clear back to "aired so far", a finished show still "in all").

## 3. Changes by file
- `data/Length.kt`: count fields `@EncodeDefault(NEVER)`; `found`; `manual(…, prev)`; `clearManual`; `LengthInfo.soFar`; ongoing from the length; open-ended manual series time left; "aired so far" wording.
- `data/LibraryQuery.kt`: `soFar` is unknown length.
- `rpg/RpgEngine.kt`: `progressIn(…, den)`, `advanceRuns` remaining work, `boss()` reads with the run's denominator.
- `ui/screens/LengthCard.kt`: Set my own keeps the metadata; Clear mine restores the look-up.
- `debug/.../TestHooks.kt`: the second shorter length, `SHORTER_AGAIN_NO_JUMP`, `NO_BURST`.
- `scripts/smoke.sh`: `hook()` moved before the update test; a backup made on the previous build and restored unchanged after the update; the two C02 device checks.
- Tests: `BackupRestoreTest` (+1), `DurationsTest` (+3), `StableRewardsTest` (+3). Fixture `test-fixtures/b20/` (+ README).
- Docs: RELEASE_GATE (C01 seal and downgrade note), ROADMAP, DEVELOPMENT_LOG, handover; this report, phone steps, review prompt.

## 4. Tests and evidence
- GitHub Actions was blocked by account billing on `ab8b80e`; after the owner fixed it, both runs on `53b1d76` ran (attempt 4).
- **Local unit tests (plain JVM, no Android SDK here):** `DurationsTest` 29, `LengthsLookupTest` 10, `StableRewardsTest` 50 (two older migration tests that need Android-only classes left out locally), `BackupRestoreTest` C01 test 1: **90 run, 0 failures.** With build 194's `Length.kt` the C01 test fails with "contents don't match its seal"; with build 194's `RpgEngine.kt` both C02 regression tests fail. That proves the tests catch the defects.
- **Unit tests in CI:** **535, all PASS** (Build APK run 47286633513 on `53b1d76`, `testDebugUnitTest` then `assembleDebug`, both BUILD SUCCESSFUL; 528 before + 7 new).
- **Targeted emulator check (D32 RISKY):** smoke run **47286633577** on build 196, update from build **192**: **PASS, 0 failures** (`Crashes: 0`; every section B02b–B20 reports 0 failed checks; 321 OK checks, 34 in B20). Core set: install, update over 192 (`OK: update-over-previous-test-build`), startup, +1, backup and restore round trip with the same fingerprint. B20 includes the new C02 device checks `OK: a second, even shorter length does not jump the HP either` and `OK: the next hour is an ordinary hit, no burst of loot`. The restore of a backup made on the real build 192 app was `NOT RUN` (see C01).

## 5. Owner phone retest
`reports/B20-final-closeout_phone_steps.md` (short; visible behaviour changed for airing shows and Clear mine).

## 6. Open points
- Carry-forwards unchanged: B21 replay resets a title's boss run; web/connector show no lengths (B45).
- **B04b hero read-back production release blocker: UNRESOLVED.**

## 7. Backup, migration, rollback
- No Room or backup-format change (still v6 / 9). New optional key `found` inside `length` (left out when unset). Rollback = revert `ab8b80e` and `53b1d76`; nothing merged or deployed; real app and live Supabase untouched.

## 8. Review outcome (2026-12-04)
- **Independent final review: TECHNICALLY ACCEPTED, 9.7/10.** F01–F04 and C01–C03 resolved; no further implementation closeout. D32 gate passed (535 unit tests, 321 emulator checks).
- The build-192 sealed backup fixture is accepted as sufficient evidence for development acceptance. The **unexecuted previous-build device backup restore is carried forward to the Ultimate Bug Check** (RELEASE_GATE B20).
- Corrections from the review: the device restore was **NOT RUN**; **build-194 backup compatibility is NOT established** (build 194 wrote the count fields as explicit nulls, which newer builds no longer spell, so a build-194 backup with a length may be refused as "damaged"). The phone steps were corrected (restore only a build-192 backup). The test-build downgrade limit is accepted.
- ~~Owner phone check of build 196: OUTSTANDING.~~ **Update 2026-12-04: the owner's phone test of build 196 passed. B20 ACCEPTED (9.7/10); build 196 (`53b1d76`, script `05d8fbf`) = accepted development baseline.**
- B04b production release blocker: **UNRESOLVED**. Rates, tiers, claims, reward ids and approved decisions unchanged.
- **B21 only on the owner's explicit go.**

