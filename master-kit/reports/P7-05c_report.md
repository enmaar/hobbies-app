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

## Owner steps
ChatGPT review, then merge (owner-merged: `supabase/`). Deploying the connector stays a separate owner step.
