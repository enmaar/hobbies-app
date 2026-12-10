# ChatGPT check prompt: P4-09b recovered-request count fix (paste into the Hobbies APK project chat)

You asked for one bounded fix: in `fin._approval_usage`, for a standing approval an existing attempt suppresses the
recovered job's request count only when that attempt counts in the same approval window; lifetime counting stays for
non-standing approvals; plus one failing-first PostgreSQL case.

- Corrected commit `5eba707` (branch `claude/project-thread-ttzlme`, enmaar/hobbies-app; later commits docs only).
  Report `master-kit/reports/P4-09b_closeout.md` §11.
- Change: one clause in `fin._approval_usage` (`finance/journal.sql`): `and (not ap.standing or m.win = p_win)` in the
  attempt check for recovered charges. Used by `reserve` (current month) and `mark_sending` (the attempt's month).
- Test: last test in `finance/tests/closeout.test.mjs`. One-request monthly approval; A released last month; A's
  recovered charge (7¢) this month → this month 7¢ and one request; B deferred (request count) three times, no attempt,
  no provider call; A's charge booked once; rebuild equals live.
- Executed: failing first on the previous code (`expected "7|1", got "7|0"`); all finance tests green (closeout 44),
  restart 1+1, hooks 97/97, checker 58/58. Internal 9.5 / 9.4 accept (extra cases: same month = 1 request, non-standing
  unchanged, Brussels month boundary). No app code, no emulator. Owner AC4 pending, G07 OPEN.

Output: score, verdict, and only bounded corrective instructions if something is not fixed.
