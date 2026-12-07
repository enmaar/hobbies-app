Final review of the P4-02 closeout (RISKY). Your previous review: 8.8/10, closeout required (F01–F04 + minor). Only check those fixes; don't re-review accepted work.
Report: master-kit/reports/P4-02-closeout.md; diff 092235a..HEAD and evidence register attached. Branch claude/project-thread-y4tkau, final code 7cb744f = Hobbies Test 231.

1. F01: is the settled expectation now independent of the result (P402Expect from the pre-clean-up state and the rule inputs), with failing-first tests for wrong stash deletion and retention, and every other field strict?
2. F02: is source → backup file → exact restored state proven strictly on every core path (test_backup_checked; 6/6 source==file, 6/6 restored==source), with the queue clean-up handled deterministically and never excluded?
3. F03: are stale captures removed, is a fresh complete capture required (incl. the meta race), and does it fail closed?
4. F04: is the disposable-database isolation now positive (opt-in, local host, superuser, no Supabase schemas) with the read-back regression kept?
5. Minor: matrix wording, hook guard hardening and documented limits, G07 wording and C02 on P4-10.
Executed: Build APK 47851845903 green; emulator 47851846039 from Hobbies Test 230: 550 OK, 0 failed, 0 crashes. Static: 697 @Test methods. The device run only exercised the "retain" stash branch (motion not Full on the emulator); the handover branch is unit-tested.
Apply D73 and the v1.1 safeguard. Give a score and accept / accept with fixes / closeout. B04b real-save blocker and G01 stay OPEN until the owner accepts.
