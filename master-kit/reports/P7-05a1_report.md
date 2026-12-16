# P7-05a1 report: web look, Library, shelves, sessions, duplicate check, install/share

**Status:** READY FOR MERGE (LOW-RISK, D144; D342). Branch `claude/project-thread-kxdl07`. Web and test code only.
**Source:** Wave A of the parity audit (`reports/P7-05-06_parity_audit.md`, PR #108): rows T1, T2, T3, T4, T7 (read only),
T13, T14, T15 and the matching part of T22. Started 2026-12-15 23:50 UTC under the owner's "as automatic as you can"
instruction (23:20/23:21 UTC), via the coordinator.

## What changed (plain words)
- **Your phone's look on the web (T1):** accent colour, text size, card density, covers on/off, calm motion, your moment
  order, hidden moments and the start tab now come from the settings your phone syncs. Read only: the web never writes them.
  Smart order puts the "fits right now" moment first on the phone; the web shows your order until What now is ported (a2).
- **Library (T2-T4):** one search over every moment (accents ignored, tags and quotes included), filter chips for place
  (Someday, Caught up, Paused, Abandoned, Finished, Archived …), type, platform, tag and favourites, and the phone's five
  sort orders. A Someday, Paused, Caught up or Abandoned title has "↩ Up next" (end of its queue, never into a switched-off
  moment), through the existing safe write.
- **Sessions (T15):** each title's history in its Edit window, and "Sessions this week" (last 7 game days, 04:00 rule,
  the phone's time zone history). Read only.
- **Duplicate check (T13):** Add shows titles already in your library (the phone's matching rules); a second press adds
  anyway. Nothing is merged or skipped.
- **Install and share (T14):** a web app manifest (PNG + SVG icons) with a share target: sharing a title to the installed
  web app opens Add with the title filled in. Links in a share are removed, never fetched or stored. No service worker,
  no offline copy of your data.
- Tags are shown (pills, filter chips); editing them stays on the phone until a3 (sync-reviewed).

## Rules kept
No change to the phone app, its save format, the sync contract, IDs, the server or the connector (`supabase/`). The only
write is the existing item write (`saveItems` → `mergeWrite`, same shape as "Play this now").

## Evidence
- Shared cases `test-fixtures/p7-05a/web-cases.json` (12 look cases, 26 Library filters/sorts + platforms, 16 same-title,
  8 norm, 6 tag, 4 back-to-Up-next): phone `P705aFixtureTest` 4/4 green locally (gradle, final code); web
  `scripts/web-parity-check.mjs` PASS 97 checks (also share and session lines), chained from `progression-check.mjs`
  (CI's existing step, build.yml line 83; reviewers proved a failing case exits 1). CI on the PR head is the record.
- Stubbed-Supabase Playwright run of `web/` (Now, Library, Sessions, Edit, share prefill, LARGEST text at 1366×700):
  no page errors; dialog fits the screen.
- No emulator section: nothing in the phone app changed (core set runs with the PR's targeted smoke for the merge rule).

## Review (rule 19, LOW-RISK one round, D199)
Two fresh-context reviewers: **8.7** (9.2 once F1 fixed) and **9.3**. Fixes applied and checked on the final code:
- F1 (medium): larger text sizes pushed dialog buttons off-screen (zoom × vw/vh). Dialog and toast sizes now divide by
  `--zoom`; checked at LARGEST, 1366×700: the Edit dialog stays inside the screen.
- Android install needs raster icons: 192/512 PNG added; apple-touch-icon is the PNG.
- Fixture gaps: 3-letter main-title cases (catch a `>= 3` mutation) and three legacy nested-`ui` cases. The phone's
  lenient reader keeps `accent: "ROSE"` next to `density: 5` and reads `covers: "false"`; the web's first port dropped
  the whole object. `look.js fromLegacy` now reads the same way, proven by `P705aFixtureTest` (run with `--rerun`).
- Process note: Gradle does not see `test-fixtures/` as a test input, so a fixture-only change can leave the unit test
  "up to date" locally (and possibly from CI's cache). Local runs here use `--rerun`; DEFERRED asks for the fixture folder
  as a declared test input (`app/build.gradle.kts`, owner-merged).
- Deferred (DEFERRED.md "P7-05a1"): the Kobo switch stored as the text "true" (web `=== true` in both `look.js` and
  `places.js`, phone `booleanOrNull`; change both together), Smart-first order (a2), a share is lost when you sign in by
  email link first, trim() differences for control characters.
D319 R1-R6: both reviewers "checked, safe" / "not applicable" on every row (no restore path, one existing write, no
rewards, strict settings read, no new IDs, public titles only in fixtures).

## Owner steps
None needed for merge. When the web goes live (P7-13), try on the phone: Chrome › the web page › Install app; then share a
title from another app to Hobbies: Add opens with the title.

## Update 2026-12-16
`integration` moved on (P7-08 design, story prep, D341/D350-D355) and the registers conflicted; merged in (both sides kept,
D342 sits between D341 and D350). No code changed by the merge; the shared checks still pass (84 + 99).
