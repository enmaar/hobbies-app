# P7-05b report: web Wave B (Undo, corrections, your own length, safe top-of-Up-next add)

**Status:** READY FOR REVIEW (LOW-RISK, D144; touches sync, so rule 19's ChatGPT review applies). Branch
`claude/project-thread-qumxx3`. Web code, phone *test* code, fixtures and database tests only: no phone app code, no
server, migration or connector change, no save format change. The PR is **owner-merged**: it adds a database test under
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
- Shared cases `test-fixtures/p7-05b/cases.json` (40 cases, made by `generate.mjs` from `web/opsb.js`, synthetic
  titles): Undo (9), correction (4), own length (7), Clear mine (3), length shapes (13), top place (4). The phone's REAL
  code runs them in `P705bFixtureTest` (`ProgressRules.undo`, `ProgressFields.applyTo` as `OpReplay` SET,
  `LengthEstimate.manual`/`clearManual`, `CloudRows.itemOf`): 4/4 tests green locally (`./gradlew testDebugUnitTest
  --tests P705bFixtureTest`, 11:04 UTC). The web runs them in `scripts/web-parity-check.mjs`: 1,562 checks green.
- Real database (`supabase/tests/p705b-db.test.mjs`, chained from `p705a3-closeout-db.test.mjs` so the existing CI
  step runs it): **21/21** on a local throwaway PostgreSQL 16 with the repo's migrations: Undo (applied once after a lost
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

## Owner
- ChatGPT review (sync): pack in the project files `p7-05b/`.
- Merge the PR (owner-merged path). No phone test needed (web only, no phone app change).
