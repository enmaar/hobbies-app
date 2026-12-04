# ChatGPT final check — B12-C01 and B13-C01

Please confirm the two remaining B12/B13 defects and the testing safeguard are fixed, and give the final acceptance for B12 and B13.

Read the section "Final targeted closeout" at the end of `master-kit/reports/B12-B14-closeout.md` on branch `claude/project-thread-e01iqn` (final commit `cab06d9`, Hobbies Test build 157; diff from `6fe09dd`: `832e65a` B12-C01, `b76580a` B13-C01, `cab06d9` dump_ui safeguard).

Check:
1. B12-C01: `Motion.nightOrDriving` / `Motion.celebrationNow` / `Motion.celebration(..., nightOrDriving)` in `Fx.kt` and the wait loop in `MainActivity.kt`; test `UiPrefsTest.nightAndDrivingWinOverRemoveAnimations`.
2. B13-C01: `ProgressView.bySeason` used for this season, last season, next episode and whole series; test `ProgressViewTest.aGapInTheSeasonCountsIsUsedByPositionEverywhere` ("8,?,12").
3. `dump_ui` in `scripts/smoke.sh` fails explicitly without a valid dump.
4. Evidence: 339 unit tests, emulator run 46851995709 PASS (0 failed).

Return: final scores for B12 and B13, and accept or not.
