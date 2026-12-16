# P7-05c report: Claude connector parity (Wave A part)

**Status:** READY FOR CHATGPT REVIEW, OWNER MERGE (code under `supabase/`, D310). LOW-RISK by D144; tags and row ids
touch sync/IDs (rule 19). Branch `claude/project-thread-kxdl07`, together with P7-05a3 (same rules on the web). D342.
**Nothing is deployed:** the live connector changes only when the owner deploys it (P7-13 or an owner card).

## What changed (plain words)
- **Tags (T7):** Claude sees each title's tags, can filter by a tag, and can set tags with `update_item` / `add_item`
  (`{"tags": ["cozy", "short"]}`, `[]` clears). Stored as the phone's one text by the same rules as the web
  (`tags.ts` is an exact copy of `web/tags.js`, checked in CI by `scripts/web-parity-check.mjs`).
- **Library filters (T2):** `list_items` can filter by shelf (Someday, Paused, Abandoned, Caught up, Archived), by
  favourites and by tag.
- **Shorts setting (T20):** `update_settings` accepts `shortsBlock` (block YouTube Shorts and Reddit videos), which the
  phone already syncs.
- **Old rows without `id` (T23):** titles and sessions are read and changed by their row number, like the phone and the
  web (`withRowId` in `index.ts`, judged with the exact id texts the rows are read with). Before, Claude used `data.id`,
  so such a title could not be found or changed.
- `get_item` matches a title's sessions by text, so sessions whose `itemId` is text are listed too.

## Evidence
- `scripts/connector-check.mjs` (new, in CI through `progression-check.mjs` → `web-parity-check.mjs`): runs the real
  `index.ts` in node against a fake database that answers like `hobbies_write`. 15 checks PASS: tag/shelf/favourite
  filters; tags set on a title without `id` (one merge to row "3", `tags: "funny,cozy"`, no `id` change); clearing to
  ""; bad tags refused with nothing written; another client's list tags left alone; `shortsBlock` false and an unclear
  "on" refused; `log_progress` on a title without `id` is a replace with its change number (stores `id: 3`, the row's
  own number) plus a new session; a set-aside title stays unfound; sessions with a text `itemId` are listed. A broken
  expectation makes the CI step fail (checked).
- `scripts/web-parity-check.mjs` PASS 1,513 (includes the `tags.ts` copy check and the shared tag cases of a3, which the
  phone's `P705a3FixtureTest` runs on `Tags.kt`). The connector file loads (parse check).

## Review (rule 19: two internal reviewers at high effort + ChatGPT with P7-05a3)
Internal: **9.3** and **9.2**, no blocker. Fixes applied and checked by `connector-check.mjs`:
- yes/no fields accept only true/false (also "true"/"false", 1/0): before, "on" or "yes" for the Shorts blocker meant
  OFF. Applies to every yes/no field of the connector (favorite, settings).
- tags lists must hold words (no objects or numbers turned into "[object object]"); a tag filter must be one tag.
- `delete_item` and `list_sessions` match sessions by text too (counts and titles right for text `itemId`s).
- `tags.ts` starts with `// @ts-nocheck` like the other copies; corrected comment in `write()`; descriptions name tags
  limits and the Shorts blocker.
- Noted for the owner: a +1 or Finish (full replace) stores `id: <row number>` on a title that had none; a merge never does.

## ChatGPT closeout (review 7.8, F01-F07; commits 146ad53 + 99bce79)
What was fixed (plain words): an edit from Claude or the web now changes only what you changed, on the title as it was
first read (Claude) or last confirmed online (web, never the screen copy with a +1 still being saved), and only in the
same online profile (account and save history) it was planned on. A title deleted or replaced meanwhile is never written.
- **F01** connector: each request plans on the FIRST read of a title (later reads return that same copy until the request
  writes it); each call of a batch has its own Store. Duplicate answers no longer replace that copy (review round).
- **F02** web: `web/edit.js planEdit` builds the edit only from controls whose value changed between opening and Save
  (read from the real controls); dates and queue place follow only a real status or moment change. Save with no change
  writes nothing.
- **F03** web: the edit, demotions, moves, back-to-Up-next and the next pick after Finish use the confirmed title
  (`confirmedOf`); a pending +1 stays its own operation (one step, one session).
- **F04** connector: the save history is read before any record (one shared question per request); every write carries
  it. Web: Save, Delete, +1 and Finish carry the history they were planned on (`write(..., { epoch })`); if the page took a
  newer history over meanwhile nothing is sent, otherwise the database refuses it. Both dialogs also refuse at the click
  (other account, other history, title gone, "still loading").
- **F05** tests on the real disposable database (CI postgres:16), every result read back:
  `connector-db.test.mjs` 91 → **110** executed checks (19 new), new `p705a3-closeout-db.test.mjs` **24** checks (web
  editor, real `web/edit.js` + `web/profile.js` + `runOperation`; 4 "failing-first" twins run the old editor and show its
  bug). `connector-check.mjs` fake now stores merges onto the row as stored (16 checks).
- **F06** the phone's `id: null` gap is a release precondition (DEFERRED "P7-05a3", RELEASE_GATE P7-05a3/P7-05c).
- **F07** favourites filter: true/"true"/1 = only favourites; false/"false"/0/nothing = all titles; anything else refused.
  Every yes/no field of the connector accepts exactly these values.

Failing before / passing after (executed, local postgres 16): new connector checks on the old `index.ts` (d2bc527):
**7 FAIL** (F01 x3, F04 x3, F07); review-round checks on 146ad53: **4 web + 1 connector FAIL**; all pass on 99bce79.
Final run on 99bce79: connector-db 110/110, p705a3-closeout-db 24/24, sync-db 56/56, p406-ids-db 17/17,
p406-closeout-db 16/16, disposable-db 13 cases, hero-readback PASS, progression-check (84 case runs, 1,513 web parity,
16 connector), ids-check 300, `syncwrite`/`ids` copies identical. Browser run (stubbed backend): a tag edit sends only
`tags`, Save without changes sends nothing, no page errors. No phone code changed (phone fixture results stay valid).

Internal review (rule 19, high effort): round 1 **8.6** / **9.1** (web write bound only at the click, Finish dialog not
bound, next pick from the screen copy, duplicate answer, epoch question per read, "still loading" message) → all fixed in
99bce79 → final verification **9.3** / **9.3**, no blocker. Remaining low items in DEFERRED "P7-05a3".
R1 older data wins: no (only changed fields, first-read/confirmed base, old history refused) / R2 crash mid-save: n/a,
operations stay atomic / R3 paid twice: no (one step + one session in every race, duplicates write nothing) / R4 loose
import: strict yes/no, ids unchanged / R5 IDs: missing, null and text `id` kept exactly on edits; no re-key / R6
privacy: made-up data only.

## Owner steps
ChatGPT review, then merge (owner-merged: `supabase/`). Deploying the connector stays a separate owner step.
