# Hotspot refactor: stop merge collisions in shared files (D390)

**Risk:** LOW-RISK (tooling and Hobbies Test-only code; no save format, sync, IDs, migration, signing or release).
**Sync/IDs/save format:** no. **App behaviour:** unchanged (the real app only gets `SettingsRoutes` reformatted).
**Why:** parallel builds kept conflicting on the same few lines (TestHooks.kt's one long null check and dispatch,
`SettingsRoutes`' one-line lists, the 4,900-line `smoke.sh`), and `handle()` in TestHooks.kt had reached the JVM
method-size limit.

## What changed

| File | Change | Equivalence |
|---|---|---|
| `app/src/debug/.../backup/TestHooks.kt` | The 47 hooks of the old `if` chain that only delegated (`test_progress`, `test_b17` … `test_p512`; `test_security` and `test_sync` stay inline where they were) are now lines of `steps` (in the same order); `handle()` reads them up front (`named`) and runs them where the old `if` chain was. The early-return check uses `named.isEmpty()` plus the remaining inline hooks. The three own-path hooks (`test_p605p/606p/607p`) are lines of `solo`, run by one `soloHook()` (the old three identical functions), checked in the same order before anything else. | Same extras, same order, same start-up wait (incl. `test_p406 cold_insert`), same output file. The script that built it asserted that the removed null checks equal the registry entries (47). |
| `app/src/main/.../SettingsRoutes.kt` | `keys` and `testOnly` one entry per line. | Same elements, same order. |
| `scripts/smoke.sh` → `scripts/smoke-sections/` | The 67 `if smoke_want "<section>"; then … fi` blocks moved verbatim to `NNNN-<section>.sh` (step 10, `9000-Screenshots.sh` last); `smoke.sh` sources them in name order. | Inlining the files back gives the old script line for line (blank lines aside): 4,798 = 4,798 non-blank lines, identical. Section list and all three shard lists identical to before. |
| `scripts/smoke-select.sh` | `smoke_sections` reads the files; new `smoke_layout_check` (one section per file, named like it, none twice, none in `smoke.sh`, valid bash, Screenshots last), run once by `smoke_select` and by the self-test (+7 checks: 2 that must pass, 5 that must stop, incl. a `.sh` file without its number, which would never run). | Self-test: 0 failures. |
| `.gitattributes` | `merge=union` for `DEVELOPMENT_LOG.md` only (lines are added at the end). Not `DECISIONS.md`: its rows are sometimes edited or renumbered, and a clash between two branches taking the same D-number must keep showing up as a conflict (review finding). Not `DEFERRED.md`/`EXECUTION_ORDER.md` either: their rows are edited, and union would keep an edited row twice. | Checked in a scratch repo: two branches appending at the end merge with both lines kept. Applies to local merges (a thread merging `integration` in); GitHub's own mergeable check may still report such a conflict. |
| `master-kit/TESTING.md`, `scripts/smoke-sections/README.md` | How to add a smoke section now. | Docs. |

## How an open PR catches up (merge `integration` in, D311)

- **TestHooks.kt conflict:** take integration's version, then add the PR's hook as one line: in `steps`
  (`"test_xxx" to { app, arg, out -> XxxHooks.step(app, arg, out) },`) if it should run with other hooks in one
  broadcast, else in `solo` (own path, like the village). Remove the PR's `val xxx = intent.getStringExtra(...)`,
  its `xxx == null &&` and its `if (xxx != null)` lines.
- **SettingsRoutes conflict:** take integration's version and add the PR's key as its own line in `keys` (and
  `testOnly` if Hobbies Test only).
- **smoke.sh conflict:** take integration's `smoke.sh`, then put the PR's own `if smoke_want "<id>"; then … fi` block
  in a new file `scripts/smoke-sections/NNNN-<id>.sh` (next free number below 9000; first two lines as in the other
  files). Edits the PR made to an existing section go into that section's file. Run
  `bash scripts/smoke-select.sh --self-test`.

## Evidence

- Local (cloud session with the Android SDK): `./gradlew compileDebugKotlin testDebugUnitTest` passed;
  `scripts/smoke-select.sh --self-test` 0 failures; `.claude/hooks/test_hooks.py` 97/97; `check-test-hooks.sh` clean;
  `auto-merge-check.py --self-test` OK.
- CI (`Build APK`) and the targeted emulator run on the PR head: see the PR's checks (sections B17, P4-SAFE,
  P6-06p, P6-07p, P5-11: the private-step, `test_p406 cold_insert`, two `solo` and a registry hook path, plus the
  core set).

## Review (D110, one round for LOW-RISK, D199)

Two fresh-context reviewers: **9.3 / 9.3**, both ACCEPT WITH MINOR FOLLOW-UP, no behaviour change found, R1-R5 not
applicable, R6 safe. Fixed in the follow-up commit: the hook count (47, not 49) and the self-test count in this report;
`merge=union` narrowed to `DEVELOPMENT_LOG.md` (DECISIONS rows are sometimes edited or renumbered, and a D-number clash
must stay a visible conflict); the layout check now also stops on a `.sh` file not named `NNNN-<section>.sh`.

## Emulator runs

- `30b9e03e` and `f521d3f6` (sections B17, P4-SAFE, P6-06p, P6-07p, P5-11; runs 49759686121, 49760657791): B17,
  P6-06p, P5-11, P6-07p and the core set green; **P4-SAFE failed 2 checks both times**, the same way: its
  "widget data unchanged" fingerprint (`P415Hooks` `channels`: the widget's full item/log snapshot) changed between two
  reads taken seconds apart, also when nothing private was written (the "control undone" check), so something else is
  still changing titles or sessions in the background. In this selection P4-SAFE runs right after P5-11, whose last steps
  restore a backup and do a +1. The hook dispatch can't cause it: `test_p415` reaches the same `P415Hooks.step` call
  with the same argument. Section order and content are unchanged too (rebuilt script identical). The same pairing
  exists on `integration` (both sections in shard 3 since P5-11 was added), so it is reported for the phase-end full
  run, not fixed here.
- Final run: the same paths without the P5-11 → P4-SAFE pairing: B17 (private step), P4-15 (registry hook
  `test_p415`), P4-SAFE (`test_p406` and `test_p415` after a quiet start), P6-06p and P6-07p (`solo` hooks).
