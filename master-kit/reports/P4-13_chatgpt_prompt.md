Review P4-13a (production-capable generation queue and money core; gates G07, G08, G10) for Hobbies v1.1.
- Repository: enmaar/hobbies-app. Branch: claude/project-thread-3g1qic (from integration 29d7393). Final code: dc28c0a = Hobbies Test 354.
- Report: master-kit/reports/P4-13.md. Owner-approved design (D154): master-kit/reports/P4-13_design.md. Deferred items: master-kit/DEFERRED.md (section "P4-13a" and rows re-dated in this batch).
- Why you review it: RISKY under D144 (library.db migration v1 -> v2; a loss-free upgrade of the lab money journal), and it adds job IDs, logical keys and the money journal's product side, so rule 21 asks for one external review. No spending: mock providers only.
- The code diff is attached.
- Internal review (D110): 8.2 / 8.5 -> fixes -> 8.4 / 9.1 (both rounds used) -> owner allowed one more bounded fix -> verified 9.4 / 9.3 (report §4).
- Final evidence: report §6 (1137 JVM tests, finance p4-13 29/29 and every older suite on CI Postgres, targeted emulator run with the core set and the library v1 -> v2 update from Hobbies Test 346).

Please check:
1. Money: can one logical key, one job or one restored/second phone ever pay twice (two workers, retry, late picture, held try, owner dispose, cancel, re-plan with a new job ID, try 2 while try 1 is uncertain)? Is "test build never charges" and "PRIVATE never leaves the phone" enforced in the journal itself, not only in the runner?
2. Queue state machine (GenQueue.kt): record before send, no blind retry of an uncertain try, at most two paid tries then the owner, nothing earned ever dropped, stale results of another save history never attached, delivered pictures re-attached after an exact restore of the same save.
3. Migration and data safety: library.db v1 -> v2 is additive and keeps every picture row; jobs are device-only (not in backups, format stays 14); A-L6 never leaves an entitlement without its picture and never replaces accepted bytes.
4. Wire format 1 and the golden fixtures (C08): strict, versioned, the same keys on the phone and the gateway; results only for the jobs asked.
5. Journal upgrade (finance/upgrade.mjs + lab action): loss-free (chain, rows, balances, intents, attempts), idempotent, identical to a fresh install; the €8 / €10 (at €9 committed = cap minus margin) / raise / 80 % / 100 % notices.
6. Real-app impact: queue off in the real app, page/route/hooks Hobbies Test only, no XP or reward written by generation, no spoiler in texts.
7. Tests: any vacuous unit, Node or device checks? Static counts versus executed counts. Is anything deferred that should block?

Apply D73 and the v1.1 safeguard: no acceptance with an open data-loss, corruption, update, restore, signing, privacy, security or financial failure. Give a score, findings by severity, and one of: accept / accept with fixes / closeout.
