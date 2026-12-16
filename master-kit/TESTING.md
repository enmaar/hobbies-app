# Testing and release gates

Before each approved batch: verify current commit/branch, clean or documented working tree, accepted dependencies, relevant code paths, save format and non-secret settings; take verified restorable backup (use sanitized fixtures); record baseline build/test results and screenshots where relevant. Check rollback before migrating. Never copy a live save to shared logs, deploy schemas to production, install over live app or uninstall/reset it without explicit approval.

## Common acceptance matrix
- Unit: pure progress and rewards, date/time, queues, eligibility, idempotency, numeric serialization; add regression for each bug.
- Persistence: migration from legacy fixtures; restore round-trip, exact counts/relationships/hero balances and ownership, settings, failure atomicity; test offline and retry.
- Sync: concurrent edits, duplicate delivery, ordering, tombstones, reconnect, conflicting purchases, multiple sources and web parity; isolated staging only.
- UX: screenshots at phone widths, font scale/TalkBack, clear actions, no overlaps, no unnecessary steps; motion modes, quiet hours and car mode.
- Integration: manual taps, timer, widgets, web, AI and linked apps as relevant; never require live credentials in CI; use mocks/test accounts with owner approval.
- Performance: measure startup, jank, memory/bitmap, large library and history, background battery/network; compare baseline and report device/build/tools.
- Security: no keys/logs/private data in export, diagnostics or repo; validate input/ZIPs, access scope, RLS, pairing limits and destructive actions.
- Build: use repository's Gradle wrapper and documented version variables, run relevant unit tests and assemble test APK (e.g. `./gradlew testDebugUnitTest assembleDebug` if supported; verify tasks before executing). Run emulator smoke workflow when available. Record exact command, exit code, device, build variant, artifact path/hash and signing/install compatibility. Debug/test variant should not silently overwrite production or connect to live backend.

## Gates
1. Preflight: owner approves plan and risks; backups verified and dependencies accepted.
2. Implementation: scoped diff and regression coverage; no unrelated edits.
3. Evidence: exact pass/fail/skipped/not-run results (never infer). A build is not a test pass.
4. Manual: owner checks test APK on phone using safe test profile/install approach. Record observed results, screenshots and defects.
5. Independent review for B02–B10, B17 and (historical list) B26, B32/B36, B43–B45, B47–B49; since v1.1 (2026-12-07): every RISKY or DESIGN batch and other risky changes. After P4-03 acceptance (D110 / AM-09): LOW-RISK and DESIGN batches by at least two internal fresh-context reviewer subagents; RISKY batches by that internal verification plus one external ChatGPT review (root CLAUDE.md rule 19). Block on critical/high unresolved findings; plan remediation.
6. Acceptance: owner approves; update register/roadmap/log. Only then proceed. Production release is separate explicit approval with recovery plan.

Rollback: prefer forward-compatible repair for migrated data. Reverting code alone may be unsafe after schema change. Verify backup, old/new version compatibility and exact restoration on fixtures before any live action. Never claim lossless operation solely from static inspection.

## Additions after B01 (owner-approved 2026-11-30)
- **Merge = release.** Every push to `main` publishes the APK that the phone's update button installs. The build workflow runs the unit tests first; a failing test stops the build and nothing is published.
- **Pre-merge testing:** every push to a `claude/**` branch runs the unit tests and the build checks (`build.yml`). The emulator smoke test (`smoke.yml`, about 20 minutes) runs only when asked: put `[smoke]` in the commit message, or start it by hand.
- **CI speed-up (2026-12-16):** `gradle-cache.yml` compiles on `integration` (on each push and every 6 hours) so branch runs restore a warm Gradle cache instead of starting empty; `build.yml` compiles in the background while the script/database checks run and reuses that compile in the build step (one job-wide version number); `smoke.yml` compiles the debug APK in the background while the emulator downloads and boots, then runs the unchanged Room schema check and `smoke.sh`. No check, test or smoke section was removed (`scripts/ci-gradle-bg.sh`, `scripts/check-room-schemas.sh`).
- **Test rhythm during a batch (owner decision, 2026-11-30; superseded by the permanent testing policy below where they conflict):** run the emulator smoke test once at the end of a batch, before it is reported ready, and also right after risky data changes (backup, restore, migrations, sync, rewards). Not after every small fix. Unit tests still run on every push. Take screenshots only when a batch changes the UI. A batch is never reported ready without a green smoke run on its final code.
- **High-risk changes always get the emulator test** (`[smoke]` on the commit that makes them, plus the final run): backups and restore, rewards and the hero, synchronization (online profile and linked apps), database migrations, and anything that prepares a production release. Low-risk changes (texts, layout, docs, small UI fixes) rely on unit tests until the batch-end run. Branch protection is not available on this private repository's plan, so "do not merge while a check is red" is a rule in the root `CLAUDE.md`.
- **Hobbies Test:** the debug build is a separate app (`com.hobbies.tracker.test`, name "Hobbies Test", amber icon with a red band). Own database and storage, no online profile, no update button, no background reminders, linked-app syncs or daily backups. Use it for all manual testing. Load synthetic data with Settings › "Restore from a backup" and `test-fixtures/synthetic-save-v2.json`.
- **Signing:** the build checks that the real APK has the same signing certificate as the APK already published; a different key fails the build.
- **Approval levels:** see ROADMAP.md, "Approval levels".

## Permanent testing policy (D32, amended by the owner 2026-12-01)
Supersedes all earlier conflicting testing instructions (including the 2026-11-30 wording).
- Classify every implementation batch as **RISKY** or **LOW-RISK** (in its report).
  - **RISKY:** batches that affect save data, backup/restore, migrations, synchronization, updates, releases or signing.
  - **LOW-RISK:** all other batches.
- Run the unit tests on every change.
- RISKY batches get **one targeted emulator check** at the end of each batch, on its final code.
- LOW-RISK batches may be grouped in sets of 3–5, with **one combined targeted emulator check** at the end of the group.
- Every targeted emulator run includes the relevant batch checks plus the short **core set**: (1) installation, (2) update over the previous build, (3) app startup, (4) a +1 action, (5) a backup and restore round trip.
- Unreliable emulator taps are fixed or replaced by reliable equivalent checks (for example the Hobbies Test-only test hooks); redundant flaky actions are removed instead of re-running them. Meaningful regression coverage is kept.
- If a closeout changes no application code, the last successful emulator evidence stays valid and is not re-run.
- **Ultimate Bug Check** before any production release (see `master-kit/RELEASE_GATE.md`): all unit tests, the full emulator regression suite, every earlier batch's phone checklist, an upgrade from the current real app using an isolated copy of the owner's real save (never connected to live sync), verification of migration, progression, inventories, rewards, backups, restore, sync and signing, a final owner phone test, and the owner's explicit approval.
- All existing backup, save-data protection, documentation and owner-approval safeguards stay in force.
- How: the emulator check is `smoke.yml` (`scripts/smoke.sh`), started with `[smoke]` in the commit message or by hand. "At the end of a group" means on the final commit of the last batch in the group. The core set lives in the script: update test (step 0), startup (Hero tab, No hero yet, First adventure), backup round trip (B02b) and a +1 (B03b in a full run, "Core +1" in a targeted run).
- **Targeted runs (D145, owner 2026-12-09).** A batch's run is targeted: `[smoke][smoke-only:P4-07,B17]` runs the core set plus only the named sections (names = first word of each section title; `bash scripts/smoke-select.sh --self-test` lists and checks them). Include the batch's own section and every earlier section whose code the batch changed. Each new batch adds its device checks as its own section: a new file `scripts/smoke-sections/NNNN-<batch id>.sh` holding `if smoke_want "<batch id>"; then step "<batch id> …" … fi` (D390, see that folder's README; shared helpers go in the helper block of `smoke.sh` above "Hero tab"). The **full** run (`[smoke]` with no list) is required at each phase end and in the Ultimate Bug Check. Since D164 it runs as **parallel shards** on one commit (three; **six since D435**, 2026-12-16, because about 96 minutes of sections no longer fit three 33-minute jobs; `smoke.yml` reads the count from `SMOKE_SHARDS`) (lists in `scripts/smoke-select.sh`; a section named in no list runs in the last shard; the self-test proves every section runs exactly once and keeps P4-02's counted sections together). Shard 1 always starts its update test from Hobbies Test 228 (Phase 3 → 4); the other shards from the newest earlier build or `[smoke-from:…]`. Shards without B03b run the "Core +1" step. A new batch may add its section name to a shard list to keep the shards balanced (about 16-18 minutes of sections each; `scripts/smoke-times.py` measures them from CI logs). A targeted run's report says TARGETED and lists the sections it ran. The update test (core 2) starts from the newest earlier Hobbies Test; `[smoke-from:hobbies-test-NNN]` picks an older one (for example 272 to repeat the first-ledger P4-07 update; from 284 on the older build already has the ledger and the run checks it is kept exactly).

## Known testing improvements
- **Flaky Monk selection step — replaced in the B03b closeout (2026-12-01):** the first hero is now made through the `test_create_hero` hook (the same call as "Begin the adventure") after checking the class picker is shown, and the shop freeze through `test_buy_freeze`. Earlier note, kept for history: the first-adventure step logs "Could not find: Monk", then "Begin the adventure" and "Stickers", because the class card is off screen or still animating. It is not counted as a pass or a fail today. Improve it by scrolling to the card and waiting for it before tapping, so the step can become a real check. Never weaken or remove existing checks to work around it.

## Screenshots for visual review (B11)
`screens.yml` (`scripts/screens.sh`) runs only with `[screens]` (before + after) or `[screens-before]` in the commit message, or by hand. It installs the "before" Hobbies Test build (`BEFORE_TAG`) and this commit's published test build on a 1080×2400 emulator, restores the synthetic save, makes a hero through the test hook and captures Home, Hero and every Settings page, also at 320 dp width and 1.5×/2.0× text. Results are published as a pre-release `b11-screens-<run>` with `B11_screenshots.zip` (artifacts can't be downloaded from Claude's sandbox). It is visual evidence, not a regression test; it lists what it could not capture.

## v1.1 additions (owner-approved 2026-12-07; D32 above unchanged)
- **DESIGN class:** read-only batches (P4-01, P4-08, P7-11 and the AM-01 child P4-09a): no code, fixtures, builds, tests or spending; output is a reviewed proposal.
- **Evidence:** static counts (for example `@Test` annotations) are reported separately from executed test results with their run id. Unavailable checks are recorded as unavailable, never as passed.
- **Acceptance safeguard (AM-05):** no acceptance with an open critical financial, privacy or security failure, whatever the score.
- **Legacy recovery (AM-06):** synthetic Room 2 → candidate migration, backup v2 → candidate restore, ordinary Hobbies Test update and the D71 reinstall are four separate checks.
- Cross-system checks per batch follow the private kit's `TESTING_AND_ACCEPTANCE.md` (hash in [v1.1/MANIFEST.tsv](v1.1/MANIFEST.tsv)).
