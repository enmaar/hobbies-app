# P7-05a2 report: web What now, Continue, Smart order, lengths and hobby-time stats

**Status:** READY FOR MERGE (LOW-RISK, D144; D342). PR #125, branch `claude/project-thread-kxdl07`. Web and test code only.
**Source:** Wave A of the parity audit (`reports/P7-05-06_parity_audit.md`): rows T6 (show only), T8, T9 (Continue),
T16 (hobby time), the T2 length filter/sort and the matching part of T22. Follows P7-05a1 (PR #114).

## What changed (plain words)
- **What now? (T8):** a button on Now opens the phone's What now: your current picks ranked for right now, with the
  phone's reasons, and optional "how much time" and "mood" chips that are never saved. With Smart What now off in the
  phone's settings it shows only the simple pick, like the phone (DEF-29). Hidden and switched-off moments and the car
  are never suggested.
- **Continue bar and Smart order (T9):** the phone's one-tap pick shows as a Continue bar (hidden when that moment is
  already first), and Smart Home order puts that moment first, as on the phone.
- **Lengths (T6, show only):** time left on cards and the length block in Edit, in the phone's words and by meaning
  ("This season", "Whole series", "Catch up to the latest episode", "Played longer than the estimate"), so catch-up time
  on a show still airing is never shown as time to finish it (C03). Editing a length stays on the phone (Wave B).
- **Library:** length filter chips (short, medium, long, unknown) and the Length sort.
- **Stats (T16):** a Stats tab with hobby time per week, month, year or all time (timed vs estimated), time per
  moment, top titles, best moment and highlights. Scrolling time and pop-up counts stay phone-only.

## Rules kept
No change to the phone app, its save format, sync, IDs, the server or the connector (`supabase/`). No new writes: the
only writes reachable from the new buttons are the existing +1 (`plusOne`, opId and double-tap guard). The web never
writes `length` or any other new field.

## Evidence
- Shared cases `test-fixtures/p7-05a/web-cases-2.json` (made by `generate-2.mjs` + `generate-2-worlds.mjs`, made-up
  titles): a main world plus 7 boundary worlds: 1,445 web checks in total (`scripts/web-parity-check.mjs`, chained from
  `progression-check.mjs`), the same cases on the phone's real code in `P705a2FixtureTest` (3/3 green, `--rerun`, final
  code). Covers night from bedtime or 21:00 until 04:00, the clock order's hour edges, weekday/weekend habit weights,
  the 60-day window, the "usually" threshold of 3, set-aside and lowest-id picks, time-fit and tired step edges, idle
  7/14 days, "3 left"/85 %, stale lengths (179/180/180+ days), ranges, past the estimate, LengthText lines, calendar
  days at 23:30/00:30/03:30, both summer-time switches, Sundays, top-5 and tie rules, "%.1f" rounding (1.45 → 1.5).
- Mutation check (in /tmp): 33 one-line changes to the three ports; all but one equivalent change (`planned >= aired`
  in `whole`, same result when equal) now fail the shared cases.
- Stubbed-Supabase Playwright run of `web/` (Now, What now with Smart on and off, Stats, Library by length): no page errors.
- No emulator section: nothing in the phone app changed (core set runs with the PR's targeted smoke for the merge rule).

## Review (rule 19, LOW-RISK one round, D199)
Two fresh-context reviewers: **9.2** and **8.8** (9.2 once fixed). Fixes applied and checked on the final code:
- Fixture coverage (both, medium): many branch edges were not pinned (mutants passed). Added the boundary worlds above;
  the phone agrees on every case.
- Smart What now off (medium): the web dialog ranked anyway; now it shows only the simple pick, like `Sheets.kt`.
- Length meaning (low-medium): the web showed one "X left"; now the phone's `LengthText.of` lines (ported as
  `lengths.js lines`, checked on both sides).
- Stats strings (low): the phone's time line was compared with itself; the fixture now holds the line text.
- Stats speed (low): one day lookup per session per render (cache in `stats.js`; the shared `dayrules.js` is unchanged);
  `Math.min(...)` over all sessions replaced by a reduce; a malformed id sorts as text instead of breaking the page.
- Deferred (DEFERRED.md "P7-05a2"): shared moment order/`setAside` helpers instead of copies; the web reads a badly
  shaped `length` more leniently than the phone (display only); a phone season 0 or lower would throw in
  `WhatNow.almostDone` / `Progress.fraction` (`take(-1)`), phone code, not this batch.
D319 R1-R6: both reviewers "checked, safe" / "not applicable" on every row (show-only, no new persistence, the existing
+1 only, no imports, no new IDs, synthetic fixture data).

## Owner steps
None needed for merge. When the web goes live (P7-13): open Now › What now? and the Stats tab once on a computer.
