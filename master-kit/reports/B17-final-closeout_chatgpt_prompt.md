# ChatGPT review prompt: B17 final closeout (RISKY)

Please do the final independent review of B17. Your review of build 168 scored 9.0/10 and asked for four fixes, B17-C01 … C04.

Read `master-kit/reports/B17-final-closeout.md` on branch `claude/project-thread-rtqoeg` (diff `1f1d1d5..e59e642`, Hobbies Test build 169). The owner's phone and visual checks already passed; no screenshots are needed.

Please check:
1. **C01** `SyncEngine.settlePromotion` (same pick online and here → nothing overwritten) and the two `SyncEngineDbTest.b17_c01_*` tests (on hold / finished before the sync; local and online converge).
2. **C02** `RecapFlow.close` (save + completion check first, generation re-checked between steps) and `Repository.rate/promoteNext` with `restoreGen`/`finishedAt`; tests `c02_*`.
3. **C03** `MainActivity` keyed on pending rewards **and** waiting recaps, `RecapRewards.needsSettle`; test `c03_*`.
4. **C04** `BossDefeated` watches the asked title, `CompletionRules.askNow`; test `c04_*`.
5. That D60, backup format 7, reward formulas and accepted behaviour are unchanged, and the results: 402 unit tests, DB suites, emulator gate 191/191.

Return: score, any real defects, carry-forwards, and accept or not.
