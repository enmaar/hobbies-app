# P7-05b report: web Wave B (Undo, corrections, your own length, safe top-of-Up-next add)

**Status:** ChatGPT review 7.8 (closeout required) -> **closeout F01-F05 done and verified (A 9.1 / B 9.4)** (LOW-RISK, D144;
touches sync, so rule 19's ChatGPT review applies; closeout below, D469). Branch
`claude/project-thread-qumxx3`. Web code, phone *test* code, fixtures and database tests only: no phone app code, no
server, migration or connector change, no save format change (also after the closeout: the Undo protection uses the
existing `hobbies_write` contract). The PR is **owner-merged**: it adds a database test under
`supabase/tests/` (path rule in `scripts/auto-merge-check.py`).
**Source:** Wave B of the parity audit (`reports/P7-05-06_parity_audit.md`): rows T6 (edit), T10, T11, T12 and the rest
of T22 (B45-T01). Decisions D465-D468.

## What changed (plain words)
- **Undo after a +1 (T10, D466):** the message after a +1 on the web has an Undo button. It undoes that +1 the phone's
  way: only if nothing changed the title since (a newer +1, finish or move elsewhere wins and nothing is undone), only
  for 5 minutes, and the session is removed online in the same request. A retried Undo counts once.
- **Corrections (T11, D468):** typing a new chapter, episode, hours or percent in Edit now saves as one correction
  operation, like the phone's: planned on the title as it is online and set there (the latest correction wins); other
  edited fields stay a plain merge, so newer changes to other fields are kept.
- **Your own length (T6, D468):** Edit has "Your own length" (hours, minutes) and, when you have one, "Clear mine",
  with the phone's rules: a look-up never replaces your length, and "Clear mine" brings the look-up back. The web never
  writes a length the phone can't read, and never edits one it can't read.
- **Add at the top of Up next (T12, D467):** two web pages adding a title at the top in the same seconds no longer end
  up in the same place: the second one notices and plans again.
- **Hosted test server (D280 / D465):** not made yet: no free hosted project slot right now; the owner asked to wait
  until one is free. Everything here is proven on the throwaway test database.

## Rules kept
Rule 5/6: no reward is worked out on the web; rewards still come from the sessions on the phone, which reads the
deleted session exactly as after its own Undo (`SyncEngine` pull of a deleted session, `Surprises.revokeUndone`), and
the web never touches the hero. Rule 4: no row is re-keyed; new operation ids `web:undo:`, `web:set:`, `web:length:`.
An old row without its own `id` field is never written back as a witness (it would not go back unchanged).

## Evidence (final code)
- Shared cases `test-fixtures/p7-05b/cases.json` (made by `generate.mjs` from `web/opsb.js`, synthetic titles).
  **Checked by the phone's REAL code (`P705bFixtureTest`): 49 cases** = the original **36** (Undo 9, correction 4, own
  length 7, Clear mine 3, length shapes 13) + **13 correction-number cases** added in the closeout (F05;
  `progressShapeIsSafe`). **Web-only: 4 top-place cases** (53 in all) (the phone has no top insert of this kind; checked by `web-parity-check.mjs` and on
  the database). Phone code used: `ProgressRules.undo`, `ProgressFields.applyTo` as `OpReplay` SET,
  `LengthEstimate.manual`/`clearManual`, `CloudRows.itemOf`: **5/5 tests green** locally (`./gradlew testDebugUnitTest
  --tests P705bFixtureTest`, after the closeout). The web runs all cases in `scripts/web-parity-check.mjs`: 1,593 checks
  green (1,562 before the closeout).
- Real database (`supabase/tests/p705b-db.test.mjs`, chained from `p705a3-closeout-db.test.mjs` so the existing CI
  step runs it): **21/21** before the closeout, **37/37** after it (closeout section) on a local throwaway PostgreSQL 16 with the repo's migrations: Undo (applied once after a lost
  answer, newer +1 wins, unrelated note kept, session deleted elsewhere, finished elsewhere, 5-minute window, tombstone
  the phone sees), correction (latest wins, merge of other fields, retried once, deleted title not revived, retry with a
  moved old pick keeps the phone's newer +1), own length (look-up arriving meanwhile kept, Clear mine, unreadable length
  never edited), top add (two pages, empty queue, old row never a witness, deleted front plans again, witness
  byte-identical), expired sign-in, offline reconnect, profile replaced.
- No regression: `p705a3-closeout-db` 24/24, `sync-db` 56/56, `p406-ids-db` 17/17, `p406-closeout-db` 16/16,
  `connector-db` green, progression / day rules / eligibility / ids / syncwrite checks green. CI on the PR head is the
  evidence of record.

## Reviews (rule 19, two fresh-context reviewers, high effort)
Round 1: **A 8.6, B 9.1.** Taken: (M1, A) a retried correction that also moves the old current pick could send that
title's older values over a newer change elsewhere: merge bases now taken once per save (also fixed in the existing
`finish()` promotion, same pattern); (L2, A) a correction from an old title missing a field wrote `null` the phone can't
read: phone defaults now; (L1/L2) the witness rewrote old rows: only exact rows are witnesses, test checks byte-identical
text; (L3, B) a deleted front title failed the add: now planned again; (L1/L3) Undo now reads the session again before
sending; hollow test assertions replaced; editor failure restores moved titles on screen; D-rows and this report.
Deferred: connector/phone witness (B17 partly open), the same-instant delete race, lost-answer wording, Undo button time,
connector Undo/SET/length (DEFERRED "P7-05b").
Round 2 (verification on the final code, same reviewers): **A 9.3, B 9.3**, accept. Every round-1 finding fixed or
honestly deferred; both re-ran the parity check (1,562), the DB test (21/21) and their own reproductions. B's one new
point (a private project name in the D465 row) was reworded; the phone fixture test was re-run on the final cases.

## ChatGPT closeout (owner relay 2026-12-16 11:19 UTC: 7.8, closeout required; D469)
Only F01-F05 fixed; existing behaviour and sync protections kept; no server change; hosted staging still deferred (D465).
- **F01 Clear mine on the length as it is online now.** `planEditOp`: when the online length is not your own any more
  (another page or the phone cleared it, a look-up may have arrived since), "Clear mine" changes nothing: alone it is
  refused ("already cleared on another device"), with other edits those are saved and the online length is kept.
- **F02 A new title stays in its profile and account.** `createTitle(make, { epoch, still })`: the save history and
  account of the ask are bound to every try (sent with that epoch, so the database refuses after a replacement; refused
  before sending when the page's reload took a newer one, or the account changed). `addTitle` now works out the
  switched-off moment, the pick, the status and the queue place inside `make()`, on the titles as last confirmed online.
- **F03 Undo fails closed and is checked atomically.** `reread` now says whether the row was read; a failed read means no
  Undo (the message offers Undo again). In the Undo request itself the session is first written back exactly as last read
  with its change number (`replace` + `base_rev`, the existing compare-and-set) and then deleted, in the same atomic
  `hobbies_write` call: a session deleted or changed anywhere after the read makes the check fail and **nothing** is
  written (`logchanged`). So the current server contract gives the atomic protection; no server change was needed. A
  session the page can't hold exactly (fixed-up id, a whole number beyond 2^53: new `roundTrips` check in `exact`) is
  refused ("only on your phone").
- **F04 Editor failure shows only confirmed live titles.** `restoreConfirmed`: after a failed operation save, each title
  goes back to its confirmed copy only when that copy is live in the same profile; a deleted or never-confirmed title
  leaves the screen; after a profile replacement (or during a reload) the screen is left to that read.
- **F05 Retries and reads.** `loadAll` reports whether every page was read; a retry after an incomplete read is refused.
  Live rows are handled one at a time in arrival order. A title row that comes back with a newer change number but the
  same content (someone's top-of-queue witness) marks the queue stale, and the next add reads the whole profile first, so
  a witness arriving before its new title can't lead to a shared place. A correction the phone couldn't read back (Int
  beyond 32 bits, not whole, not a number, a time beyond 2^53) is refused (`progressOk`, checked against the phone's
  decoding with 13 shared cases).
- **F06 (non-blocking):** Undo button 8 s, kept in DEFERRED (minimal UI change not taken, to keep this closeout to
  F01-F05).
- **Remaining serialization limits (documented, DEFERRED "P7-05b closeout"):** only a *top* add has a witness; two adds
  at the *end* of Up next at the same time can still share a place (D60: shown in a stable order by `addedAt`, nothing
  lost). The phone and the Claude connector write no witness, so their top adds can still meet a web top add in the same
  place. An old front row the page can't write back unchanged is never a witness (no protection for that add). The
  stale-queue signal is missed when the witness row was also really edited before this page reads it again (then the
  add may still share a place until the new title's own live row arrives; D60 order, nothing lost). A live row whose read
  never answers holds the later live rows until a reload. The full
  fix is server-side queue serialization (the database picking the front place for a top add under its existing
  per-profile lock, the same `min - 1` rule as its demotion step, so D60 stays): carried forward, needs owner approval
  (server change, rule 8).
- **Evidence (failing first, then green):**
  - Database `p705b-db.test.mjs`: 16 new checks; on the OLD web code **12 failed** (F03 x4, F01 x3, F02 x2, F05 x3) and
    the 25 others passed; on the new code **37/37**, plus one check added after verification (a first add right after an incomplete earlier read): **38/38**. The 4 that passed first are coverage of behaviour that was already
    right (session deleted in the same request; live order; pick changed or removed during a retry).
  - Real browser `p705b-browser.test.mjs` (new; the real page in Chromium, only the Supabase library replaced by a
    stand-in that passes calls to the isolated database, every other request refused): **8/8 failed on the old code,
    8/8 pass** on the new code (after verification fix M1: the profile-replacement case first passed on the old code
    and raced a short-lived message; it now waits for the final message, checks the message history and puts the
    restored title in another moment, and was re-recorded failing first; 3 runs in a row green): Undo with an unreadable session, session deleted just before the Undo request, editor
    save after a deletion and after a profile replacement (screen and message), Clear mine after another device cleared,
    top add after an incomplete read, profile replaced between a clash and the retry, witness arriving live first. It
    found one real bug in the first closeout draft (a Supabase query has no `.catch`), fixed before review. Added to
    `build.yml` (Playwright 1.63.0, Chromium).
  - Unchanged and green: `p705a3-closeout-db` 24/24, `sync-db` 56/56, `p406-ids-db` 17/17, `p406-closeout-db` 16/16,
    `connector-db` (199 calls), parity 1,593 + connector 16, syncwrite 96, ids 300, eligibility 172, day rules, phone
    fixtures 5/5.

## Closeout verification (D110, same two fresh-context reviewers, high effort)
**A 9.1** (accept with a short fix list), **B 8.6** (one bounded correction). Both confirmed F01-F05 fixed on the final
code and the F03 claim (atomic session check inside the existing `hobbies_write` contract, no server change). Taken: M1
(both: the profile-replacement browser test did not discriminate and was flaky; fixed and re-recorded), A L1 (an add
after an incomplete earlier read now reads everything first: `!p.complete`), A L3 (the UNSURE Undo message no longer
points to the phone, whose Undo only covers its own +1), report wording (49 / 4 / 53), browser test header, D469 row
order. Deferred (DEFERRED "P7-05b closeout"): B L1 plain number fields (totals) not range-checked (pre-existing), B L2
a stale Clear mine still removes a NEWER own length typed elsewhere, B L3 a never-answering live read holds later live
rows, B L4 the stale-queue signal gap (documented above).
Final check of these corrections (B, fresh context): **9.4**, accept (browser test 6 runs green; the replacement case fails
on the old web code; no loop from `!p.complete`). Governing score **A 9.1 / B 9.4**. Non-blocking nit: no direct test of
a first add right after an incomplete earlier read (one-line condition).

## Owner
- ChatGPT review (sync): pack in the project files `p7-05b/`.
- Merge the PR (owner-merged path). No phone test needed (web only, no phone app change).
