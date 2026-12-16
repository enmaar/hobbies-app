# P7-05a3 F06 — phone reading of rows with an empty id (D455)

**Batch:** follow-up to the P7-05a3/c ChatGPT closeout, finding F06 (release precondition in `RELEASE_GATE.md`).
**Risk:** LOW-RISK by D144 (no backup format, migration, signing or release). **Touches sync reading**, so: two internal
reviewers + one external ChatGPT review (rule 19). No save-format, backup-format, ID-scheme or server change.
**Branch:** `claude/project-thread-0uowck` (from `integration` `df7bbc1`).

## Problem (F06)
The web and Claude read a title or session row by its key. A web edit is a merge onto the stored row, so a row stored
with `"id": null` keeps it. The phone decoded the row's data into `Item`/`LogEntry`, whose `id` is a non-null number,
so such a title or session was **unreadable** on the phone (counted and retried forever, "Use my online profile"
refused). A session with `"itemId": null` had the same decode failure.

## Change
- `cloud/CloudRows.kt`: `withoutNullId` drops only a JSON-null `id` before decoding in `itemOf` and `logOf`; the row is
  then read by its key (the existing `.copy(id = id)`). A wrong or differently spelled `id` is unchanged: `rowNumber`
  still sets it aside before any decode. `id` stays a known field, so it never goes to `extra`. The phone's own writes
  are unchanged: a full replace writes its own `id` (heals the row), a merge never sends `id` (`CloudRows.changed`).
- `CloudRows.sessionWithoutTitle`: a live session with `itemId` missing or JSON null. It is **never decoded with a
  made-up title** (`LogEntry.itemId` is required; a stand-in number would flow into fingerprints, held-back deletes and
  same-number checks). The normal sync already set such a session aside (`logOf` null → `bad`); `asideIn` too.
- `cloud/SyncEngine.kt` `recoverOnline`: such a session is now set aside like a row with an unusual number, instead of
  refusing the whole recovery ("A session online can't be read"). The finishing note says "(or a session without a title)".
- `P705a3FixtureTest`: the `phoneNull` exception is gone. Titles and sessions with `"id": null` must now read with the
  same id as the web. The only remaining difference is explicit: a session without a title is set aside on the phone
  (asserted), and listed by the web under "a deleted title".

## Evidence (executed)
- New `cloud/F06NullIdTest.kt` (after the review round: 4 decode + 7 sync-engine checks; first version below): 4 decode checks + 4 sync-engine checks on the isolated test database (title edited
  online with `id: null` is taken and later phone edits still merge; new title with `id: null` taken; titleless session
  set aside, never taken or deleted, twice; "Use my online profile" brings the null-id title and sets the titleless
  session aside, then a normal sync is Done).
- Without the fix (CloudRows/SyncEngine reverted, tests kept): 6 of 8 `F06NullIdTest` checks and `rowIdsAgree` FAIL.
  The two that pass without it are the already-existing normal-sync set-aside behaviour.
- Full unit suite locally with the database tests on (`HOBBIES_TEST_PG` local PostgreSQL 16): **2157 tests, 0 failures,
  0 skipped** (after the review round: **2160, 0 failures, 0 skipped**). CI `Build APK` and the targeted emulator run (`[smoke-only:B04b]`, sync section) are the evidence of record
  (PR checks).

## Internal reviews (rule 19, fresh context, high effort)
- Reviewer A **9.4 ACCEPT** (mutation runs: without the decode fix 7 of 10 checks fail; without the recovery change the
  recovery test fails; `ids-check` 300 cases pass). Two Low findings that existed before (collision check on raw JSON,
  no note for a titleless session on a never-sent local number): `DEFERRED.md` "P7-05a3 F06 review leftovers".
- Reviewer B **9.1 ACCEPT WITH MINOR FOLLOW-UP** (server `hobbies_row_ok` run on all 16 fixture rows: agrees; web parity
  1513 + 16 checks pass; probes: no resend after a null-id pull, merges keep the stored null). Fixed in the review round:
  **F1** a web delete after a null-id pull kept a false "deleted elsewhere" recovery copy (the stored base held `id: null`,
  the phone's title its number): `SyncEngine` now reads that base by its key before comparing; new test fails without it.
  **F2/F3/F4** wording (merge sends the stored base's `id` back unchanged; "Replace my online profile" does replace a
  titleless session, as any orphan; DEFERRED entry names the set-aside choice). **F5** tests added: stored id stays null
  after a phone merge and nothing is resent; +1 heals a null-id title with its own number; a null-id session is pulled
  once and not resent; the web-delete case. `F06NullIdTest` now 11 checks.
- LOW-RISK: one review round (D199); the fixes are bounded and were verified by the new tests on the final code.

## ChatGPT review (owner, 2026-12-16 11:20 UTC): **9.3/10 ACCEPT** (governing internal score 9.1)
- F06 technically **closed**. Setting sessions with a missing or null `itemId` aside (instead of decoding them) is
  explicitly accepted as meeting the release precondition; no Room migration or placeholder id needed.
- R1-R6 pass in scope; no new critical/high finding; no further code closeout or ChatGPT round.
- A-F1 and A-F2 stay deferred; **A-F2 must be handled before the final D44 release verification** (DEFERRED).
- Optional hardening, done as tests only (`F06NullIdTest` now 13): a genuine unsent change is still kept in a recovery
  copy when the web deletes a title after a null-id pull; a titleless session whose title is named later is taken on
  the next sync.
- Remaining: CI build + targeted emulator/core run green on the PR head; the RELEASE_GATE F06 line is ticked in the next
  register update after this PR is integrated. No owner phone checkpoint applies (LOW-RISK, no visible change; Hobbies
  Test has no online profile). No production deployment authorized.

## Not changed / limits
- The server, web and connector are untouched; the shared fixture `web-cases-3.json` is unchanged.
- A titleless session stays online and set aside on every phone (it has no title to count towards). Only a web/Claude
  write could create one; none of them writes `itemId: null` today.
- Emulator: Hobbies Test has no online profile, so this path is proven by the database tests; the emulator run is the
  core set + the sync section B04b (regression). B04b alone (`[smoke-only:B04b]`) failed twice in its hero checks
  ("Hero before: seed 0", online hero missing): in a targeted run the earlier sections that set up the hero (B03a,
  B03b, B04a) are skipped, so B04b starts from a hero it doesn't expect. The run is repeated with those sections
  (`[smoke-only:B03a,B03b,B04a,B04b]`): B03a, B03b and **B04b passed (0 failures)** twice (runs 49783397673, 49784874194);
  **B04a failed one check twice**, "P4-02 settled: after the screen's clean-up, exactly the expected settled save"
  (`SETTLED_PENDING=1->0`, hero differs only in `pending`). That is the restore/settle path for the hero's waiting
  moments, which this change does not touch (diff: `cloud/` decode + recovery only; Hobbies Test has no online profile);
  reported to the coordinator as an integration issue of B04a in targeted runs. The run of record for this PR is the
  core set + B03a, B03b, B04b (`[smoke-only:B03a,B03b,B04b]`).

## Recurring-findings checklist (D319), implementer's notes
R1 no older data can win: nothing new is written; reading a null-id row by its key is what the server does. R2 no new
writes. R3 no rewards touched (sessions set aside are never taken, so never paid). R4 decode stays strict except the one
JSON-null field; wrong ids still set aside. R5 no re-keying; stored ids never rewritten by a merge. R6 made-up titles only.
