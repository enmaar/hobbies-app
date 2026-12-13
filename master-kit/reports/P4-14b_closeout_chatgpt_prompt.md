Re-review the P4-14b closeout (your review of 48fe738: 8.0, CLOSEOUT REQUIRED, F01-F05) for Hobbies v1.1.
- Repository: enmaar/hobbies-app, branch claude/project-thread-otv9xx, PR #31. Failing-first tests: 45f127b. Fixes: eab57f4 = Hobbies Test 383. Later commits are docs only.
- Report: master-kit/reports/P4-14b.md §9 (closeout table and evidence); §2 rows 5b, 6 and 8 are reworded to say what was executed on a device, simulated, or unit-only (F05).
- Two diffs are attached: code (app main, debug hooks, smoke script) and tests.
- Internal verification (two fresh reviewers): 9.2 / 9.2, accept. Both re-ran the 6 failing-first tests on the old and new commit. Their low items are in master-kit/DEFERRED.md ("P4-14b ChatGPT closeout").

Evidence: the 6 new tests failed on 45f127b and pass on eab57f4. CI on eab57f4: 1178 unit tests, 0 failed, 0 skipped. Targeted emulator run green, including a real format-15 restore on the device (marks, class and the whole hero exactly equal).

Please check only the closeout:
1. F01: is the mark bound to the restore generation it started on, at every step (before the copy, before the round, inside the locked save)?
2. F02: can a clock set back followed by a new time zone still move a Cozy mark's game day? Do the tests go through the real zone-adoption path in both directions?
3. F03: is the hero acknowledged only for what was sent, including the conflict retry?
4. F04: does a +1 during a mark now land after the mark's save, with no deadlock from running that reward round inside the progress lock?
5. F05: is the format-15 restore on the device real and exact, and is the evidence wording now accurate?

B-F6 stays deferred (owner, D158 amendment). Apply D73 and the v1.1 safeguard. Give a score, any remaining findings by severity, and one of: accept / accept with fixes / closeout.
