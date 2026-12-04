# ChatGPT closeout review prompt — B12 + B13 (B14 already accepted)

Please do the closeout review of **B12 and B13** (both RISKY). B14 was accepted at 9.6; its two minor fixes are applied and need no second review.

Read `master-kit/reports/B12-B14-closeout.md` on branch `claude/project-thread-e01iqn` (final commit `6fe09dd`, Hobbies Test build 156; closeout commits `d41fbe7`, `e589ff5`, `f159df3`, plus test/smoke-only `823d416`, `95cf3c3`, `6fe09dd`; diff from `f0faa00`).

Please check:
1. **Sync overwrite:** reproduced first (`supabase/tests/sync-db.test.mjs`), then fixed with one top-level `ui.*` prefs field per choice (`UiPrefs.toSyncFields/fromSyncFields`, `AndroidSync.kt`). Concurrent appearance/appearance and appearance/Home changes both survive; resets to default travel; unrelated settings and older clients are unaffected (`SyncEngineDbTest`, `UiPrefsTest`, `AppearanceBackupTest`).
2. **Restricted motion:** `Motion.celebration` in `Fx.kt`, `BigMomentOverlay`/`QuietMoment` in `Celebrate.kt`, `Confetti`, `HoloSticker` (override tilt ignored when restricted). Rewards unchanged.
3. **Responsive cards:** Normal card stacking in `HomeCards.kt`; Large card without artwork.
4. **B13 progress:** `ProgressView.kt` season vs whole-series labels, incomplete/unknown season counts, zero vs unknown; `ProgressViewTest`. Display only.
5. Docs: `extras.ui` explicit `{}`, rollback wording, D53–D57 in `DECISIONS.md` (D57 edge-to-edge is a permanent owner decision, not a defect).
6. RISKY evidence on the corrected code (report, "RISKY checks"), and the three hardened older checks (report, "Older checks hardened"): is the B03a smoke range an acceptable equivalent?

Return per batch (B12, B13): score, any real defect, carry-forwards, and accept or not.
