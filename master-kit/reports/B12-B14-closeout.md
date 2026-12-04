# B12–B14 closeout report

**Date:** 2026-12-02 · **Branch:** `claude/project-thread-e01iqn` · **Review that asked for it:** B12 9.1 (RISKY, closeout), B13 9.3 (RISKY, closeout), B14 9.6 (LOW-RISK, accepted with minor fixes).
**Final commit:** `6fe09dd` = **Hobbies Test build 156** (app code identical to `f159df3`; `823d416` fixed a test's enum reference that stopped build 153 at compile time, and `95cf3c3` pins an older break-day streak test to its own day: it used the calendar date while the streak counts from the 04:00 game day, so it failed only between midnight and 04:00; same assertions; `6fe09dd` hardens two older smoke checks, see below) (https://github.com/enmaar/Hobby-Tracker/releases/tag/hobbies-test-156).
Closeout commits: `d41fbe7` (B12 + B13 sync, motion, cards), `e589ff5` (B13 progress labels), `f159df3` (B14 timer bar art, `[smoke]`), `823d416`, `95cf3c3` and `6fe09dd` (test and smoke-script fixes only).
No production, Supabase, Room, ID, reward or backup-format change. `main` untouched.

## B12 + B13 — settings sync overwrite (required)
- **Reproduced first** (local PostgreSQL with the real `hobbies_write` functions, `supabase/tests/sync-db.test.mjs`): with the look stored as one nested `ui` object, device A changing density and device B changing accent ended with only `{accent: ROSE}` — A's change was lost.
- **Fix:** every choice is its own top-level prefs field: `ui.density`, `ui.textSize`, `ui.covers`, `ui.motion`, `ui.holo`, `ui.accent`, `ui.startTab`, `ui.homeOrder`, `ui.momentOrder`, `ui.hidden.<MOMENT>` (one per moment), 15 fields, always written with explicit values so a **reset to default travels** too. The server already merges prefs field by field, so no server change. Incoming fields change only what they name (`UiPrefs.fromSyncFields`); a legacy nested `ui` is still read when no `ui.*` field exists. Older clients keep fields they don't know.
- **Evidence:** sync-db **53/53 PASS** locally (5 new: reproduction, appearance + appearance, appearance + Home order + hidden from three writers with unrelated settings unchanged, reset to default, older client keeps the `ui.*` fields). Kotlin `SyncEngineDbTest` (CI): two phones change different looks → both stay; look + Home order on two phones → both stay and a reset to default reaches the other phone; an older client changing another setting keeps the look. `UiPrefsTest`: one top-level field per choice and no nested object; incoming fields change only what they name. `AppearanceBackupTest`: Home order and hidden moments restore exactly; titles and settings unchanged. Smoke: "one settings field per choice (15), no nested ui object".

## B12 — restricted motion (required)
- One rule, `Motion.celebration(...)`: under **Reduced/Off, Android Remove animations, night or driving** there is no full-screen celebration, no confetti and no fanfare. Night/driving wait (as before); Reduced/Off show a still top card (tap or 5 s closes, no sound). Holo stickers move only at Full motion, and test/preview tilt overrides are ignored when motion is restricted.
- Rewards are untouched: the card only changes how a moment is shown; nothing is replayed or paid twice. Broader motion polish stays with B16.
- Evidence: `UiPrefsTest.bigMomentsAreCalmUnderEveryRestriction`; smoke motion checks.

## B12 — responsive cards (required)
- **Normal** cards measure their width: when the +1 (and open-app) buttons don't fit next to the text at the current text size, the bar and buttons move to their own row under the cover (wrapping if needed), so they are always reachable.
- **Large** cards without artwork (covers off or no picture) use a 96 dp header instead of the 200 dp art area.
- Evidence: smoke Large/Normal +1 checks; phone retest steps 1–2.

## B13 — progress clarity (required, display only)
- The season bar is labelled **"This season (S2): …"** and the series figure **"Whole series: W of T episodes · P%"**, so they can't be confused.
- Incomplete season lists keep their positions (a missing season is unknown, never shifts others); the series total is shown only when every season is known, otherwise "N episodes watched · total unknown" or "total unknown".
- **Zero vs unknown** is one rule for every kind: not started = 0%, unknown length = no percentage.
- The progression engine is not changed. Evidence: `ProgressViewTest` (3 new tests + updated texts).

## B14 — minor fix (no second review)
- The running-timer bar follows the **Cover artwork** choice (emoji badge when off), like the pick bar.

## Documentation corrections
- `extras.ui` holds an explicit empty object `{}` when everything is default (it is not omitted).
- Rollback wording: Android won't install an older build over a newer one in place, so downgrade is not promised; rollback = reset the look, or a clean test install of an earlier build plus a backup restore.
- D53, D54 wording corrected; D55 approved; D56 approved with clarification (left out of Hobbies JSON backups and sync, but Android's own system backup may keep it); **D57 (owner, permanent):** edge-to-edge scrolling on Home and Hero is intentional — recorded in `DECISIONS.md`, `CLAUDE.md` (Style 11) and `UI_UX_SPEC.md`.

## RISKY checks on the corrected code
- Unit tests (CI, build 156): **337 unit tests pass** (Build APK run 46787216740, `testDebugUnitTest` before anything is built); sync-db 53/53 locally
- Targeted emulator run on `6fe09dd`: **PASS, 0 failed checks in every batch section** (run 46787216733, attempt 2; attempt 1 was cancelled by GitHub at the 45-minute limit after its emulator step stalled, no logs kept) (core set: install, update from build 155 to this build, startup, +1, backup/restore round trip; plus the B12–B14 checks and the new sync-field check).
- Earlier final evidence (build 152, run 46769591319) is not re-run for obsolete builds, as the review asked.

## Older checks hardened (no app change; please confirm)
- **FairPenaltyTest.breakDaysKeepTheStreak** (B03b era) used the calendar date for its logs while the streak counts from the 04:00 game day, so it failed between midnight and 04:00. It is now pinned to its own day (`asOf`); same assertions.
- **Smoke `dump_ui`**: a failed screen dump left the previous screen's file in place; run 46783895200 read a stale Hero screen as "the class picker is not shown". The old dump is now removed first and the dump retried.
- **Smoke B03a "migration kept the old XP and level"**: the fixture's last log is 2026-11-30, and the old engine's XP depends on the run date (the old Flame Keeper streak bonus ended on 2026-12-02: 12721 became 12168; later missed days lower it, never below the level-16 floor 12000). The check now asserts level 16 kept and an old-rules XP in 12000–12721; the exact before == after value on this same fixture stays in `StableRewardsTest` (pinned time). Run 46783895200 had only these two failures; all B12–B14 checks passed there.

## Carry-forwards
- **B15:** clipped Hero navigation and its accessibility.
- **B16:** animation and celebration polish beyond the calm rule.
- **B46:** widgets and notifications switch to the new progress wording.
- **Hosted staging:** cross-device UI-preference sync on a real staging project (added to RELEASE_GATE).
- **Before release:** a human TalkBack pass.

## Owner phone retest
`reports/B12-B14_closeout_phone_steps.md` (10 short steps, only the changed behaviour and the backup round trip).

35 B12–B14 device checks passed, including "one settings field per choice (15), no nested ui object"; B02b–B05a sections all 0 failed.

**Owner phone retest:** PASSED 2026-12-02 on Hobbies Test build 156 (all 10 closeout steps).

## Final targeted closeout (2026-12-02, after review B12 9.5 / B13 9.4)
**Final commit:** `cab06d9` = **Hobbies Test build 157** (https://github.com/enmaar/Hobby-Tracker/releases/tag/hobbies-test-157). Commits: `832e65a` (B12-C01), `b76580a` (B13-C01), `cab06d9` (smoke safeguard, `[smoke]`). D53 now APPROVED.
- **B12-C01 (combined motion restrictions):** `Motion.level()` reports OFF when Android's Remove animations is on, which hid night/driving from the celebration decision (QUIET instead of WAIT). Night or driving is now passed separately (`Motion.nightOrDriving`, `Motion.celebrationNow`) and decides first, for every Appearance choice and situation level. Daytime quiet behaviour and rewards unchanged. Test: `UiPrefsTest.nightAndDrivingWinOverRemoveAnimations`.
- **B13-C01 (incomplete season counts):** `ProgressView` now uses one position-preserving list (`ProgressView.bySeason`) for this season, the last season, the next episode, "all caught up" and the whole-series line; it no longer reads `episodesThisSeason`/`seasonCounts`. "8,?,12": S2 = length unknown (no fill, next episode stays in S2), S3 = 12 episodes, S3 E12 = all caught up; an unknown-length final season never ends on its own. Test: `ProgressViewTest.aGapInTheSeasonCountsIsUsedByPositionEverywhere` (exact strings). Display only; the progression engine is unchanged.
- **Testing safeguard:** `dump_ui` fails the run explicitly (`FAILED: no valid screen dump …`, counted) when 3 bounded attempts give no valid hierarchy XML, and leaves the file empty, so a missing dump can never satisfy a check.
- **Release gate:** exact XP preservation for the B03a migration kept as a gate item; Remove animations + night/driving added.
- **Evidence:** 339 unit tests pass (Build APK run 46851995681); emulator run 46851995709 PASS, 0 failed checks in every section, update from build 156, core set included.
- **Phone retest:** only the B13 text change is visible, and only for a series whose season list has a gap; optional quick check in the reply. B12-C01 cannot be reproduced safely on a phone in the daytime and is covered by the unit test.
