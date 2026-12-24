# Start hobbies from the big Home button (D970-D973)

Owner picks 1, 9 and 10 of the fresh-eyes top 10 (2026-12-24), plus the gaming timer on the button. **LOW-RISK**: no
save format, migration, sync, ID, signing or release change. Sync/IDs/save format: no.

## What changed
- **D970 Start first, log after.** Home's resting dock for a Mihon or Nuvio title: big "▶ Read in Mihon" / "▶ Watch in
  Nuvio" (opens the app as before, `AppLinks.open`), "+1" in the box beside it (hold = amount), the focus card keeps its
  timer. Back in Hobbies (1 min to 8 h later) the linked apps sync first (max 6 s wait, sync itself never cancelled),
  then either "✓ Already counted: …" (Trakt or AniList moved it) or the "How far did you get?" dialog (+1, +2, Other
  amount, Not yet). Each answer is the normal `addAmount` (one save, one Undo lane). The trip note lives in the private
  `start_first` preferences file (not in `backup_rules.xml` / `data_extraction_rules.xml`, not in the Hobbies backup).
- **D971 Game timer on the button.** Steam Deck / Big screen: "▶ Start playing" starts the session timer; while it runs
  the same button shows the live time and Save (`AppState.stopTimer` → `Timer.stop`). The resting dock stays only for the
  focus game's own session; any other running timer keeps the normal timer bar.
- **D972 "Done by 22:54".** `DoneBy` (pure): anime/series pick with a next episode, `episodeMinutes` or the type's usual
  length. Classic Home cards and the skin focus card; at bedtime joined to the tonight line.
- **D973 Up next shows 3.** `UpNextFold.split` (pure): Up next titles past the first 3 of their moment's queue fold under
  "Later (n)" in the full Library list and in Mythic Library's Up next shelf (strips and grid).

## Trakt / Nuvio on the TV (owner question)
NuvioTV (official Android TV app, `NuvioMedia/NuvioTV`) scrobbles every playback to every connected tracking service
(`TraktScrobbleService`; watched at ~80 %). Hobbies already reads Trakt (`Sync.kt`, `Trakt.sync`): a show moves only when
Trakt is ahead, so no double counting with a +1. Owner steps (given in the thread): connect Trakt in Nuvio on the TV
(and phone), Trakt profile public. Free Trakt accounts are limited to one connected community app.

## Review round 1 (two fresh reviewers, 8.6 and 8.4) and fixes
- F1 (both): an answer to "How far?" could add on top of a Trakt update that landed while the question was open. Fixed:
  the answer is checked again (`StartFirst.stillAsked`); only the app that matters syncs first (`Sync.syncAll(only=)`).
- F2 (B): the card's own Open skipped the new flow. Fixed: `openExternal` sends the current Mihon/Nuvio pick through
  `startFirst`. (A) game button spoken names now match the timer elsewhere.
- Trip note armed only when Hobbies leaves within 15 s of the tap (Mihon/Nuvio that couldn't start never asks later);
  the wait runs on the app scope. Progress compared by numbers, not by words with totals.
- Done by uses the looked-up episode length and refreshes when the screen comes back; fold only for the queue in queue
  order; 48 dp and spoken "Show n more Up next titles"; the Open/Play button no longer has a long-press; steady digits.
- START-FIRST now also proves the way back (LAST = ASKED / COUNTED), an unarmed note, and the game button (start, time on
  the button, no second Stop, tap saves). Deferred: none blocking.

## Evidence
- Unit tests: `StartFirstTest` (rules, Done by, fold). Local Gradle can't reach Maven Central in this session: CI is the
  evidence of record.
- Emulator: new section `START-FIRST` (dock, How far → +1 saves exactly one chapter, no question without a trip, no
  question and nothing added when already moved); `W1-B1B` and `P1-SKIN` updated for the new dock (the Mihon title's dock
  opens Mihon; the timer is the panel's). Targeted run: `[smoke][smoke-only:START-FIRST,W1-B1B|P1-SKIN]`.
- Round 1 CI: Build APK 51575474979 green (unit tests), smoke 51575475052 green (both parts).
- Not covered on the emulator: Done by (clock-dependent; unit tests), the fold on screen (unit tests).
