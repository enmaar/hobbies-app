Final narrow check of P4-14b: your re-review of eab57f4 (8.8) left F01-R and F03-R. Nothing else changed.
- Repository: enmaar/hobbies-app, branch claude/project-thread-otv9xx, PR #31. Failing-first tests: d8f69b3. Fixes: 3e1dbbb. Later commits are docs only.
- Report: master-kit/reports/P4-14b.md §10 (reachability, fixes, evidence, internal verification). Deferred items: master-kit/DEFERRED.md ("P4-14b ChatGPT re-review").
- Two diffs are attached: code first, tests second.

Both items were reachable, so both were fixed with failing-first tests (5 tests failed on d8f69b3 and pass on 3e1dbbb). The full suite runs 1184 tests with 0 failed (CI). The targeted emulator run on the final code is in §10. Internal verification: 9.2 / 9.0, accept.

Please check only:
1. F01-R: a mark started before a hero replacement from the online profile (recovery, another phone's hero) can no longer land on the new hero: MarkGuard token checked at the round's start and inside its locked save.
2. F03-R: "Replace my online profile" acknowledges exactly the staged hero; "Recover" leaves the hero pending (sent once more at the next sync); the ordinary upload acknowledges exactly the payload it sent.
3. Are the two low follow-ups in §10 (an unneeded "hero-not-sent" copy if another phone takes the hero right after a recovery; a mark landing on the old hero just before heroLost overwrites it) acceptable as deferred items?

B-F6 stays owner-deferred. Give a score and one of: accept / accept with fixes / closeout.
