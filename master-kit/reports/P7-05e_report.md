# P7-05e report: Undo, corrections and own length for Claude; "Log time" on the web

**Status:** ACCEPTED 2026-12-19 (ChatGPT 8.3 BLOCK -> closeout F01-F05 (D760) -> external closeout **ACCEPT 9.5**; internal 9.2/9.1, fix checks 9.4 and 9.3). Owner-merged PR #257. LOW-RISK by D144 (no backup format, migration,
signing or release). D755-D759. Source: parity audit rows T6, T10, T11, T25 (Claude side) and T25 (web), DEFERRED row
"P7-05b (2026-12-16)". The web's own Undo, correction and length were done in P7-05b (#161, D465-D469); this batch gives
Claude the same rules. **One PR, owner-merged** (it touches `supabase/` and `.github/`). **Nothing is deployed:** the live
connector and web page change only with the P7-13 deploy (owner step).

## What changed (plain words)
- **Claude can undo its own +1 (T10, D755).** `log_progress` now answers an *undo code*. `undo_progress` with that code
  takes the session back within 5 minutes, the phone's way (`ProgressRules.undo`): the progress goes back only if nothing
  changed it since (a newer +1, a correction, finished or moved: it stays), and the session is checked and removed in the
  same database request. A second Undo does nothing. Only Claude's own sessions; a session another device changed after
  Claude logged it stays. The code is signed with a key derived from the server's own key, names the session (number,
  time, minutes, units) and the fields that +1 changed (before and after), and is tied to the user through the signature
  (the account id is not readable in it). A changed, made-up or other user's code is refused.
- **Claude's progress changes are corrections (T11, D756).** `update_item` with any progress number now works like the
  phone's and the web's correction (`OpReplay` SET, `web/opsb.js`): all progress numbers of the title are set as asked,
  also over a +1 made elsewhere meanwhile (latest correction wins), other fields changed elsewhere stay, a number the
  phone can't hold is refused, and an optional `operation_id` makes a retry count once (known by the request as asked).
  Plain edits (title, note, rating, tags, status...) stay plain merges, unchanged.
- **Claude can set your own length (T6, D757).** `update_item` `ownLength` (minutes, 1 to 120000) is the phone's
  `LengthEstimate.manual` (the look-up is remembered); `ownLength: null` is "Clear mine" (back to the look-up). A raw
  `length` is never written; a length the phone couldn't read is never edited here.
- **Web "⏱ Log time" (T25, D758).** Next to +1 on each moment's current pick: how long (1 to 1440 minutes) and how far
  (chapters / episodes / percent, default the usual step); for games only the time (hours played go up by it). It is
  the same +1 session with the typed time that Claude's `log_progress minutes` already writes (`ProgressRules.plus` with
  reported minutes, kind PLUS), with the same Undo. It is not a phone timer session (TIMER = measured time, phone only;
  the honest wellbeing numbers (B24) count only those).
- The connector now uses an exact copy of the web's operation module (`supabase/functions/hobbies-mcp/opsb.ts`, copy
  check in `scripts/web-parity-check.mjs`), whose rules run the phone's shared cases (`test-fixtures/p7-05b`,
  `P705bFixtureTest`). No phone code, database schema, server function, migration, save or backup format change; no
  item or session number is re-keyed (rule 4). New operation ids: `claude-undo:<session>`, `claude:set:<uuid>`.
- Rewards: the phone works rewards out from the sessions that are there; a removed session is handled as after the
  phone's own Undo (`SyncEngine` pull of a deleted session, `RewardRound` / `Surprises.revokeUndone`), as for the web
  Undo (D466). A typed web session pays like a Claude session with minutes did before (1440 minutes max, already allowed).

## Evidence (executed, throwaway PostgreSQL 16 with the repo's migrations, made-up users)
- `supabase/tests/p705e-db.test.mjs` (new, in `build.yml`): **38 PASS / 0 FAIL**, the REAL connector against the REAL
  `hobbies_write`: Undo exact (manga, first +1 start time, e-book time left, series season end, game hours), retried
  Undo once, newer +1 / hold / correction wins, 5-minute window from the session's own time, clock a little behind,
  forged / unsigned / other user's code, session removed or edited elsewhere (before and between read and write),
  another device's session, conflict retry then Undo, operation-id namespace, duplicate `log_progress` gives no code;
  corrections over a concurrent +1 (rating/note elsewhere kept), unstorable number, operation_id retry after a real +1
  (duplicate) and reuse for another request (refused), correction + new pick in one step, no log, plain edit unchanged;
  own length set / clear / nothing to clear / bad values (0, 120001, 1.5, true, [5], "1e3", raw `length`) / unreadable
  length untouched / look-up arriving meanwhile kept.
- `supabase/tests/p705b-browser.test.mjs` (real page in Chromium, isolated database): **10 PASS** incl. 2 new: Log time
  45 min + 2 chapters = one PLUS session (45 min, 2 units) and its Undo; a game 90 min = +1.5 h, 0 and 1441 refused.
- Unchanged and green: `connector-db` (199 calls), `sync-db` 56/0, `p406-ids-db` 17/0, `p406-closeout-db` 16/0,
  `p705a3-closeout-db` 38, `p705b-db` 38; `web-parity-check` 1668 PASS (incl. the new copy check), `connector-check` 36,
  progression / syncwrite / ids / eligibility / day-rules checks PASS. No phone code changed: no Gradle or emulator run
  needed (D32: no application code of the phone changed). CI `Build APK` on the head commit is the evidence of record.

## Review (rule 19: two fresh-context reviewers + fix check; sync → ChatGPT pack)
Round 1: **A 9.2 / B 9.1** (ACCEPT WITH MINOR FOLLOW-UP; no data-loss, double-pay or forgery risk). Fixes (D759):
correction retry known by the request as asked (was: by values read from the title → "different request" after a +1
elsewhere, F1); undo ids in their own namespace (F2); account id only in the signature (F3); session minutes/units in
the code (A3); strict `ownLength` (F5); clock-skew and message nits; 8 new checks (F4). Fix check **9.4 ACCEPT**.
- R1 older data wins: Undo only via threeWay on the signed after values + session compare-and-set; save history on
  every write (U7, U9, U13, U14, U18, U20). R2 crash mid-save: one atomic request each (U13, S4). R3 paid twice: fixed
  undo id, no second code on a duplicate (U3, U16); phone revokes like its own Undo. R4 loose input: signed code checked
  strictly, fail closed; strict numbers (U11, S2, L4). R5 IDs: none re-keyed; separate namespace (U19). R6 privacy:
  key never leaves the server, no account id in codes, made-up test data (U17). R7 stale: re-planned on the newer title
  in both orders (U14, U18, S1, L6).
- Deferred (DEFERRED "P7-05e"): (the plain-merge retry case was fixed in the ChatGPT closeout, F01); no browser test for a
  profile replaced while the Log time dialog is open (same code path as Finish); duplicate answers show the first call's
  title summary; Undo of a title corrected back to the same values proceeds (same value rule as the phone).

## ChatGPT closeout (8.3 BLOCK, F01-F05, D760; no schema or server contract change)
Failing first (recorded before the fixes): 5 database checks FAIL (F01 x2, F03, F04, F05) and 2 browser checks FAIL (F02 x2).
- **F01** `update_item` with an explicit `operation_id` is always one operation known by the request as asked, also when
  the progress asked already equals the title's (progress named in it = a correction); its retry is a duplicate and
  never puts an older note back. Without an id, plain edits stay merges.
- **F02** Web +1 (plain and timed): every conflict retry checks the newer title again: set aside meanwhile, or (timed) its
  type changed = nothing logged, with a message.
- **F03** The undo code binds the session's exact operation id (as SHA-256; the caller's text never shows): `claude:A`
  changed to `claude:B` is refused.
- **F04** A refused request with an explicit id asks the database's own operation check first (a write that can only
  conflict, as in `log_progress`): an applied clear retried = duplicate success, a newer own length set elsewhere stays,
  a genuinely new clear with nothing to clear still refuses.
- **F05** Only `null` clears `ownLength` (`""` and `"clear"` are refused).
- Plus a reverse-order check: Undo first, then a +1 planned before it arrives late: refused by compare-and-set.
Evidence: `p705e-db` **48 PASS / 0 FAIL** (+10), `p705b-browser` **12 PASS** (+2), connector-db, sync-db 56/0, p406 17/0
and 16/0, p705a3 38, p705b 38, web-parity-check 1668 (opsb copies unchanged), connector-check 36.

## Owner steps
1. ChatGPT review of this PR (pack in the project files `p7-05e/`).
2. Merge the PR (owner-merged: `supabase/`, `.github/`).
3. Later, P7-13: deploy the connector (with `SUPABASE_SERVICE_ROLE_KEY` set, as today) and the web page.
