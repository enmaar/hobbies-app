# World switch-on prep report (P6-05 / P6-06+07 follow-up)

**Status:** BUILT 2026-12-18. Branch `claude/project-thread-osu3s7` (after P6-06+07, PR #229, merges).
**Authorization:** owner "nani moto" 2026-12-18 13:05 UTC + coordinator start ("next ready save-free roadmap batch", block
D670-D679). Picks under D198: **D670, D671, D672** (D673-D679 unused).
**Risk (D144):** LOW-RISK. No backup format, migration, signing or release; no save, sync, ID or reward change. Everything
stays read only and derived at view time. One internal review round (D199), targeted emulator run.
**Gates:** G06 and G22 stay OPEN. The world is still on the **Hobbies Test only** (`WorldLive.live`). This batch closes two
DEFERRED rows that had to be fixed before the real app switches the world on.

## What it does
- **Regions remember earlier finishes (D670; DEFERRED P6-06+07 A-F4).** A region's finished count now also counts titles with a
  kept B21 completion record (`Runs.history`), not only titles that are Finished right now. A replay (the old run's record is
  final) or a deleted title no longer locks a region again. An Undo or a status correction away from Finished (the record is
  withdrawn at the next reward round) still takes the count back. Each title
  counts once, under its current moment (or the record's moment if the title is gone).
- **Home's village preview is one flat picture (D671; DEFERRED P6-05 memory row).** The still Home frame is drawn once into one
  view-sized bitmap. The map layers (about 20 MB at 1080 px) are dropped straight after, instead of staying in memory while
  Home is shown. The frame is unchanged: home camera, no selection, no crowd.
- **Sanctuary filters start clear on a switch (D672; verifier low).** Going between the proof's demo list and the live list clears
  the search, family and status filters.
- Hook clean-ups: `test_p606` drops the fixed `ROWS` count (the doc comment now lists `SANCT_ROWS`/`SAVE_ROWS`/`SAVE_MATCH`);
  `test_p605 get` adds `PREVIEW_FLAT`.

## Acceptance
| Check | Evidence |
|---|---|
| Earlier finishes keep regions open; Undo doesn't | `RegionsTest.liveFactsRememberEarlierFinishes` (replay, deleted title under two moments, finished-now-and-in-history counted once, withdrawn record, moved title) |
| The old rule still holds without history | same test (no records = only Finished now) + `liveFactsComeFromTheSave` |
| Nothing written | `RegionsTest.liveRegionsDriverWritesNothing`, `SanctuaryFromSaveTest` static check (unchanged, green) |
| Home preview kept as one picture | smoke `P6-05`: `PREVIEW_FLAT` == `PREVIEW_BUILDS` after the preview is switched on |
| Live regions on the device still match the save | smoke `P6-06` `SAVE_MATCH` (the hook and the screen pass the same history) |

Unit tests: 2,717, 0 failed (local `./gradlew testDebugUnitTest`). Hook guard OK. Targeted emulator run:
`[smoke][smoke-only:P6-05,P6-06]` on the PR head (CI is the evidence of record).

## Review
Two fresh-context reviewers, one round (D199): **9.3 / 9.3**, no HIGH or MED. Applied: newest record's moment for a gone title
(code matched its comment the wrong way round), realistic replay fixture (`final`), D670 wording (replay, not any re-read),
`crew` rebuild key only for the preview. Other lows in DEFERRED "World switch-on prep".

## Owner steps
None now. The world stays in Hobbies Test until the owner's look approval (G06/G22).
