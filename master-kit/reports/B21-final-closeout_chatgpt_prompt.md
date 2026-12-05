# ChatGPT review prompt: B21 final closeout (Phase 3, RISKY)

Please review the B21 final closeout as the independent reviewer. Your review of build 209 (`bd12ffb`) scored 9.2/10 and asked for fixes C01–C03 plus two documentation corrections only.

Read: `master-kit/reports/B21-final-closeout.md` on branch `claude/project-thread-a4qk4t` of the public repository `enmaar/hobbies-app` (final closeout commit `558efa3`; Hobbies Test build 210), plus `reports/B21-final-closeout_phone_steps.md` and any owner phone notes.

Please check:
1. **C01:** `Runs.holdsSync` (linked-app reports wait while a replay is pending, also after a restart; checked in `Repository.recordSync` and `Runs.gate`); `Repository.snapshotNow` reads titles, logs and REPLAY records in one transaction; `Runs.reconcile` never commits while the snapshot still shows the finished run. Tests `c01_*`.
2. **C02:** `CompletionRules.keep` (question-specific validity and retention; Caught up uses `CaughtUp.atLatest` incl. look-up counts, ignores declined finish questions; finish questions dropped for good when a look-up says ongoing). Tests `c02_*`.
3. **C03 / D72:** `Runs.goalOf` → `Goal(goal, unit, best)` from `knownSize` (own and look-up totals, no guesses) and the furthest run ever (`TitleRuns.best`); games: at least half the known length (owner decision D72). D68 option A, 90 % threshold, rates and ids unchanged. Tests `c03_*`.
4. Docs: phone checklist placeholder (filled in `ddbda7d`), RELEASE_GATE Caught up web/connector wording, new C01 release-candidate check.
5. Evidence: unit tests and the targeted emulator run (report §3), including **one unexplained exact-restore failure in attempt 1 that passed in attempt 2** (§3, §4): please say whether it blocks acceptance. B04b release blocker and D71 safeguards remain; connector guard not deployed.

Return: score, defects (if any), carry-forwards, and accept or another closeout.
