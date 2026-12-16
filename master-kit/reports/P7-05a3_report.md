# P7-05a3 report: web tag editing and the row-number fallback (sync/IDs)

**Status:** READY FOR CHATGPT REVIEW (LOW-RISK by D144, but touches sync and IDs: rule 19 external review). Branch
`claude/project-thread-kxdl07`. Web and test code only (no `supabase/`, no phone code). D342.
**Source:** parity audit rows T7 (tag writing) and T23 (DEFERRED P4-06 closeout: old rows without `id`), plus T22 cases.

## What changed (plain words)
- **Tags (T7):** the Edit window has a Tags field (commas between tags) and the phone's starter chips. On Save the tags
  are written only when they changed, always as the phone's one text: lowercase, trimmed, no duplicates, at most 8 tags
  of 24 letters (`Tags.kt` rules, Kotlin's trim). "" clears; a title that never had tags and gets none keeps no field;
  tags another client stored as a list are left alone unless you type new ones. Two edits at once: the last one wins.
- **Old rows without `id` (T23):** a title or session row that has no `id` field, `id: null` or the number as text is
  now shown and changed by its row number, like the phone (which takes the id from the row key). Before, the web used
  `data.id`, so such a title was written to the key "undefined" and every edit, +1 or delete failed.
- **Edit window and the phone at the same time (review fix):** Save now puts only the fields you changed onto the
  newest version of the title, so a change the phone made while the window was open is no longer undone.

## How the writes look (for the reviewer)
- `web/rowid.js withRowId(kind, key, data, deleted, texts)` sets `data.id` to `rowNumber(...)` (the key, checked
  with the server's exact id texts) for live, readable title/session rows; set-aside rows are still never shown or
  written. Used in `profile.js` for the page's titles (`applyRow`) and for the last-read copy (`seenOf`: load, live,
  reread, write answers) and in `app.js opCall` for the newer title a conflict answer brings (no texts there: the server
  answers conflict/applied only for rows that pass `hobbies_row_ok`, so `data->>id` is the key exactly).
- Edits are merges: base (last read) and data both carry `id: n`, so a merge never sends `id`; a row without `id` online
  keeps none. A +1 or Finish is a full replace and writes `id: n` (equal to the key; the trigger and `hobbies_row_ok`
  accept it; the phone's own rows always carry it).
- `web/ids.js` and `web/syncwrite.js` are unchanged (both must stay identical to the connector's copies, CI lines 89/95).

## Evidence
- Shared cases `test-fixtures/p7-05a/web-cases-3.json` (generator `generate-3.mjs`): 12 encode (incl. U+001F, U+FEFF,
  U+2028/U+3000, NBSP), 15 withTags, 20 toggle, 16 row-id cases. Phone `P705a3FixtureTest` 2/2 green (`--rerun`, final
  code) on `Tags.encode/withTags/toggle`, `CloudRows.rowNumber/itemOf/logOf`. Web `scripts/web-parity-check.mjs` PASS
  1,512 (all batches). `P705aFixtureTest` 4/4 (tag normalize after the trim change).
- Browser run (stubbed Supabase): an id-less title is edited by its number (merge to row "3", tags "cozy,funny") and
  a +1 on it is a replace with `base_rev`; no page errors.

## Review (rule 19: two internal reviewers at high effort + one ChatGPT review)
Internal: **9.2** and **8.6** (9.3 expected once F1 fixed). Fixes applied and checked:
- F1 (high): `withRowId` was added to `web/ids.js`, which must equal the connector's `ids.ts` (CI diff would fail). Moved
  to the web-only `web/rowid.js`; `diff` of both copies is clean.
- Stale Edit window (medium, older than this batch, now also tags): fields not changed in the window are taken from the
  newest title at Save.
- Delete of a title with text `itemId` sessions: compared as text (`String`), like history and stats.
- Tag trim: Kotlin's `trim()` (keeps U+FEFF, removes U+001C-U+001F), with shared cases.
- Honest comment + DEFERRED: the phone can't decode a title with `id: null` or a session with `itemId: null`.
D319 R1-R6: R1 fixed (stale window) / R2 n/a / R3 safe (same operation id, conflict re-plan) / R4 safe / R5 safe (no
re-key; `id` written only equal to the key) / R6 safe (made-up data).

## Owner steps
ChatGPT review (pack in the project files: `p7-05a3/`). No phone test needed (web only; the live web updates at P7-13).
