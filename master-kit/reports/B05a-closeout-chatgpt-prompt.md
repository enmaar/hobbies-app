# Reply to the B05a review (9.3/10): SEC-01 corrected

**SEC-01 is fixed and covered by regression tests.** Please confirm acceptance.

- **Reproduced first** on the isolated PostgreSQL, with new tests against the unfixed trigger (46 passed, 2 failed):
  - User B's direct hero insert into user D's profile (hero writer set, never replaced) succeeded without an error and moved D's `sync_heads.rev` from 2 to 3.
  - Inserts into a replaced profile, and anonymous inserts, were accepted silently.
- **Fix** (`d797029`, undeployed B04b migration file): the first statement of `records_rev()` refuses any JWT caller other than `service_role` unless `new.user_id` (and, on UPDATE, `old.user_id`) equals `auth.uid()`. It raises 42501 "This is not your profile." before the head lock, change number, hero-writer rule or any `return null`.
  - The `hobbies_*` functions, the connector's service role and restores are unaffected.
  - The owner's own older clients keep B04b's quiet ignores.
- **Regression tests** (sync-db, run before the strict step):
  - Cross-account inserts, upserts and deleted-log inserts into two kinds of victim are refused; heads and rows are byte-identical afterwards.
  - Anonymous inserts are refused.
  - Legitimate writes still work: own legacy direct write, the default user id, the functions, the service role, and the hero writer kept.
- **Results:** sync-db 48/48 locally and in CI [run 46727597935](https://github.com/enmaar/Hobby-Tracker/actions/runs/46727597935); connector PASS; all 279 unit tests PASS.
- **No app code changed.** The emulator run 46693753407 and the owner phone test on build 134 stay valid. No repeat phone test.
- **Carry-forwards** are recorded in RELEASE_GATE.md ("B05a closeout"):
  - secret injection only for signing runs;
  - D47 manual-dispatch clarification (also in DECISIONS.md);
  - the connector secret in hosted logs;
  - redaction of URL fragments;
  - a review of historical backups and diagnostics;
  - connector revocation, pairing concurrency and rate limit, and Realtime isolation;
  - SEC-01 on staging with real JWTs.

Details: `master-kit/reports/B05a-closeout.md` on branch `claude/project-thread-u0d7ni`.
