# ChatGPT verification prompt: P4-09b closeout (paste into the Hobbies APK project chat)

You reviewed P4-09b (financial journal, mock only) at 7.8/10, CLOSEOUT REQUIRED. This is the bounded closeout.
Verify only your corrections, on the corrected commit, against the executed evidence below. Do not re-review the
rest of P4-09b. Under D73 a score of 9.0+ accepts, never with an open critical financial, privacy or security failure.

- Repository: enmaar/hobbies-app, branch `claude/project-thread-ttzlme`, corrected commit `e4f6e76` (then `f8d6e26`, a test-timing fix only, and docs
  commits), base `integration` `9a1eab7`. Report: `master-kit/reports/P4-09b_closeout.md` (sections 1-7).
- Read: `finance/journal.sql`, `finance/gateway.mjs`, `finance/reconcile.mjs`, `finance/verify.mjs`,
  `finance/install.mjs`, `finance/tests/closeout.test.mjs` (23 cases), `scripts/lab-workflow-check.mjs`,
  `scripts/lab-workflow-decode.py`.
- Your required cases map to closeout tests: 5¢ settled + lone 2¢ credit with other spending; two workers with one
  uncertain send; a send between export and database loss; a disconnect between reconciliation rollback and freeze;
  a genuinely delayed answer; spent/reserved/held compared separately in the rebuild.
- Executed: every finance test file green (12, 6, 10, 15, 7, 9, 9, 23, 4, restart 1+1), hooks 97/97, checker
  self-test 58/58; failing first 13/13 on the merged code, 7/7 and 3/3 for the two internal rounds.
- Internal verification (two fresh reviewers per round): 8.4/8.3 -> 8.8/8.5 -> 8.8/8.6; then the owner-approved
  bounded checker fix (top-level env/defaults in lab.yml, report §6) verified at 9.4.
- Owner-approval enforcement with Claude's real credentials: report §5.
- Wire v1 and the four ID kinds unchanged. Owner AC4 pending, G07 OPEN.

Output: score, verdict (ACCEPT / ACCEPT WITH FOLLOW-UP / BLOCK), per-correction table (fixed / not fixed + evidence),
and only bounded corrective instructions if something is not fixed.
