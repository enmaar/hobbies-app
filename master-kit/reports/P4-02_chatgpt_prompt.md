Review P4-02 (Test harness and exact restore timing, RISKY) for Hobbies v1.1. Repository enmaar/hobbies-app, branch claude/project-thread-y4tkau (from integration fe3c7d4). Report: master-kit/reports/P4-02.md; design (owner-approved, D98): master-kit/reports/P4-02_design.md; evidence: master-kit/evidence/EVIDENCE.md; the diff is attached.

Please check:
1. DEF-43: does scripts/check-test-hooks.sh reliably prevent the nested-type-through-value-alias compile slip without rewriting correct hooks?
2. DEF-44: does the afterCommit/beforeRelease seam read the exact restored save inside the restore guard, is it behaviour-neutral for the real app, and is the separate settled check strict (no weakened comparison; the "queue aside" fallback was removed)?
3. Are the direct Room v2→v7 test (emulator + JVM static) and the backup format 1–11 exact restore and newer-format refusal sufficient for AM-06 checks 1–3 and AM-07?
4. Is the strict synthetic hero read-back (20 chunk patterns, failing-first) adequate as test-path coverage, while the B04b real-save blocker stays OPEN?
5. Are the fixtures, hash pinning and evidence register sound under C01/C08? Is the C09 background proposal acceptable as a proposal (nothing enabled)?
6. Is static vs executed evidence reported honestly (the unit-test count is static; emulator run 47818740829: 526 OK, 0 failed, 0 crashes)?

Apply D73 and the v1.1 safeguard (no acceptance with an open data-loss, corruption, update, restore, signing, privacy or financial failure). Give a score, findings by severity, and accept / accept with fixes / closeout. G01 stays OPEN until the owner accepts.
