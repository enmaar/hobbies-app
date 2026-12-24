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
  the answer is checked again (`StartFirst.stillAsked`); only the app that matters synced first (`Sync.syncAll(only=)`;
  taken out again, see "Sync change taken out").
- F2 (B): the card's own Open skipped the new flow. Fixed: `openExternal` sends the current Mihon/Nuvio pick through
  `startFirst`. (A) game button spoken names now match the timer elsewhere.
- Trip note armed only when Hobbies leaves within 15 s of the tap (Mihon/Nuvio that couldn't start never asks later);
  the wait runs on the app scope. Progress compared by numbers, not by words with totals.
- Done by uses the looked-up episode length and refreshes when the screen comes back; fold only for the queue in queue
  order; 48 dp and spoken "Show n more Up next titles"; the Open/Play button no longer has a long-press; steady digits.
- START-FIRST now also proves the way back (LAST = ASKED / COUNTED), an unarmed note, and the game button (start, time on
  the button, no second Stop, tap saves). Deferred: none blocking.

## Evidence
- Unit tests: `StartFirstTest` (rules, Done by, fold). Run locally and in CI (`Build APK`, the evidence
  of record).
- Emulator: new section `START-FIRST` (dock, How far → +1 saves exactly one chapter, no question without a trip, no
  question and nothing added when already moved); `W1-B1B` and `P1-SKIN` updated for the new dock (the Mihon title's dock
  opens Mihon; the timer is the panel's). Targeted run: `[smoke][smoke-only:START-FIRST,W1-B1B|P1-SKIN]`.
- Round 1 CI: Build APK 51575474979 green (unit tests), smoke 51575475052 green (both parts).
- Not covered on the emulator: Done by (clock-dependent; unit tests), the fold on screen (unit tests).

## D974 follow-up: Mihon opens your manga and taps Resume (LOW-RISK)
- Owner (2026-12-24): the big button opened Mihon on its "pinned" page. Cause: the scroll catcher was greyed out by
  Android's restricted settings (apps installed from a file), so Mihon fell back to a search of all sources.
- `MihonOpener` step 3: after the manga is tapped, tap Mihon's Resume/Start button (exact `action_resume`/`action_start`
  label in en/nl/de/fr/es/it/pt-BR, text only, lower right only, at most 6 s, then stop). Nothing on screen is stored.
- Helper off: the big Mihon button shows "Open your exact manga?" with the three steps (try the switch once, App info ›
  ⋮ › Allow restricted settings, switch on) and buttons for Accessibility and App info; "Open Mihon" opens as before,
  "Don't ask again" also remembers that (phone-only prefs, not in backups). No trip is noted while it shows; coming back
  with the helper on opens the manga.
- Reviews: A 9.1, B 9.0 (accepted; LOW-RISK fix list applied without another round): steps reordered for Android 13+,
  note gives way when the helper is on, plain "Open Mihon", full word table and button-spot unit tests, emulator checks
  "Don't ask again". Deferred: none blocking (the note also shows when Mihon isn't installed; harmless).
- Evidence: `MihonOpenerTest`; START-FIRST 1b (note shown, no trip, Don't ask again remembered, clear resets).
  Resume tap itself needs Mihon, so it is an owner phone step: helper on › big Quick button › Mihon opens the manga and
  starts the reader; an all-read manga is left on its page.

## Sync change taken out (owner card, 2026-12-24 18:45 UTC)
- The PR body wrongly said "Sync/IDs/save format: no" while `Sync.kt` had a small `only` filter. The merge check refused
  it (sync work needs a ChatGPT review). The owner chose to take the change out instead of a ChatGPT review.
- `Sync.kt` is now identical to `integration`; coming back calls the existing full sync. Accepted cost: with several
  linked apps, Trakt can finish after the 6 s wait, so the question may appear for an episode Trakt already saw. The
  answer is still checked against the title's progress when given (`stillAsked`).
- Verification of that change (reviewers 8.8 and 8.7) found one real hole: "Other amount" checked the title when the
  sheet opened, not when the amount was chosen, so a late Trakt could be counted twice. Fixed: the sheet remembers the
  question and the amount goes through the same check; a second quick tap on an answer does nothing. New emulator check:
  START-FIRST 4b (late sync while the sheet is open adds nothing on top).
- Final check of that fix: 9.2 and 9.2. Their one-line guard against a second quick tap in the amount sheet is in too, and
  4b first proves the sheet is open.
- Deferred (low): the check and the save are two steps, so a sync landing in the split second between them is not seen
  (a plain +1 has the same gap).
