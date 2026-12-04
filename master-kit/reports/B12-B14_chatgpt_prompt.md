# ChatGPT review prompt — B12 + B13 + B14 (Phase 2 combined group)

Please review B12, B13 and B14 as the independent reviewer, with a separate verdict and score for each batch. Process (D46): B12 and B13 are RISKY (the look, Home order and hidden moments are part of backups and sync); B14 is LOW-RISK (one review: accept, or accept with a short fix list Claude applies without a second review).

Read: `master-kit/reports/B12-B14.md` on branch `claude/project-thread-e01iqn` (diff from B11 final `ab48098`; commits B12 `ed66bdf`, B13 `c74b895`, B14 `803461c` + `a0ea51c`), the owner's phone screenshots (checklist in `reports/B12-B14_phone_screenshot_checklist.md`), `master-kit/DECISIONS.md` (D53–D56 proposed).

Please check especially:
1. **B12 persistence (RISKY):** `UiPrefs.kt`, `BackupFormat.kt` (`extras.ui`), `RestoreEngine.kt`, `AndroidSync.kt` (prefs field `ui`), `AppearanceBackupTest`. Older backups keep their seal and restore safely? Anything that could change a save, a seal or another setting?
2. **B12 look:** the three card layouts (`HomeCards.kt`) in the screenshots: distinct, readable, +1 and the other actions reachable in every size, long titles and missing covers handled? Motion/holo respect Android's Remove animations, night and driving (`Fx.kt`, `HoloSticker.kt`)?
3. **B13:** `HomeOrder.kt` never changes titles, queues or the one-active-title rule; hidden moments stay in Library/search and are left out of Continue (D55); drag + accessible alternatives in `SettingsHome.kt`; `ProgressView.kt` rules (season vs series, unknown vs zero, game playtime, current vs next) and `ProgressViewTest`.
4. **B14:** the Continue bar can no longer cover content (opaque backing + reserved space in `MainActivity.kt`, solid surface in `ContinueBarUi.kt`), size 64/48 dp, collapse/hide/per-screen choices, redundancy rule on Home, timer always reachable, keyboard/large text/landscape (`ContinueBar.kt`, `ContinueBarRulesTest`). Bar choices are phone-only (D56): OK?
5. Emulator evidence (report §4): RISKY checks per batch and the core set (install, update over the previous build, startup, +1, backup/restore round trip).
6. Decisions D53–D56 and the carry-forwards (§6).

Return per batch: score, defects (if any), short fix list / carry-forwards, and accept or closeout.
