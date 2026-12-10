# ChatGPT verification prompt: P4-09b, fourth verification (paste into the Hobbies APK project chat)

You verified P4-09b a third time at 8.9/10, BLOCK (late-refusal correction closed), with three attribution
corrections: enforce the approval's current limits before sending an existing reservation (counted once); job-name
syntax in `resolve_charge`; a direct test of the destination-ceiling freeze. Verify only those, on the corrected commit,
against the executed evidence. Under D73 9.0+ accepts, never with an open critical financial, privacy or security failure.

- Repository enmaar/hobbies-app, branch `claude/project-thread-ttzlme`, corrected commit `05bef46` (later commits are
  docs only). Report: `master-kit/reports/P4-09b_closeout.md` §10.
- Read: `finance/journal.sql` (`_approval_usage`, `reserve`, `mark_sending`, `resolve_charge`),
  `finance/tests/closeout.test.mjs` (43 cases; the newest are at the end).
- Your required tests: 15¢ approval, earlier 11¢ reservation for job B, 7¢ recovered charge attributed to job A → zero
  sends for B and the 7¢ kept; the within-limit case; empty, whitespace-only and malformed job names on an unkeyed charge
  (provider stays blocked, call count unchanged) and both valid choices; a recovered charge moved onto a child account
  above its ceiling (child frozen, parent counts it once, rebuild agrees).
- Also: the request limit is re-checked too, and a retry over it waits without using up attempts.
- Executed: all finance test files green (12, 6, 10, 15, 7, 9, 9, 43, 4, restart 1+1), hooks 97/97, checker 58/58;
  failing first on the previous code. Internal: 9.3 / 9.0 accept, follow-ups applied. No app code, no emulator run.
  Owner AC4 pending, G07 OPEN.

Output: score, verdict (ACCEPT / ACCEPT WITH FOLLOW-UP / BLOCK), per-correction table with evidence, and only bounded
corrective instructions if something is not fixed.
