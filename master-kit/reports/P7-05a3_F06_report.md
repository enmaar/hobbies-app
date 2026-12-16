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
- New `cloud/F06NullIdTest.kt`: 4 decode checks + 4 sync-engine checks on the isolated test database (title edited
  online with `id: null` is taken and later phone edits still merge; new title with `id: null` taken; titleless session
  set aside, never taken or deleted, twice; "Use my online profile" brings the null-id title and sets the titleless
  session aside, then a normal sync is Done).
- Without the fix (CloudRows/SyncEngine reverted, tests kept): 6 of 8 `F06NullIdTest` checks and `rowIdsAgree` FAIL.
  The two that pass without it are the already-existing normal-sync set-aside behaviour.
- Full unit suite locally with the database tests on (`HOBBIES_TEST_PG` local PostgreSQL 16): **2157 tests, 0 failures,
  0 skipped**. CI `Build APK` and the targeted emulator run (`[smoke-only:B04b]`, sync section) are the evidence of record
  (PR checks).

## Not changed / limits
- The server, web and connector are untouched; the shared fixture `web-cases-3.json` is unchanged.
- A titleless session stays online and set aside on every phone (it has no title to count towards). Only a web/Claude
  write could create one; none of them writes `itemId: null` today.
- Emulator: Hobbies Test has no online profile, so this path is proven by the database tests; the emulator run is the
  core set + the sync section (regression).

## Recurring-findings checklist (D319), implementer's notes
R1 no older data can win: nothing new is written; reading a null-id row by its key is what the server does. R2 no new
writes. R3 no rewards touched (sessions set aside are never taken, so never paid). R4 decode stays strict except the one
JSON-null field; wrong ids still set aside. R5 no re-keying; stored ids never rewritten by a merge. R6 made-up titles only.
