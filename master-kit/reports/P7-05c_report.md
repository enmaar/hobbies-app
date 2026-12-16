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
- Node simulation of the connector against a fake database (`/tmp`, not kept): tag/shelf/favourite filters; tags set on a
  title without `id` (merge to row "3" with `tags: "funny,cozy"`, no `id` sent); clearing to ""; a wrong tags value is
  refused; `shortsBlock: false` is a prefs merge; `log_progress` on a title without `id` is a replace with its change
  number and a new session.
- `scripts/web-parity-check.mjs` PASS 1,513 (includes the `tags.ts` copy check and the shared tag cases of a3, which the
  phone's `P705a3FixtureTest` runs on `Tags.kt`). The connector file loads (parse check).

## Review
Reviewed together with P7-05a3 by ChatGPT (pack `p7-05a3/`). Internal: see the P7-05a3 report; the connector part
mirrors it (same `withRowId` rule, same tag rules file).

## Owner steps
ChatGPT review, then merge (owner-merged: `supabase/`). Deploying the connector stays a separate owner step.
