# Scroll pop-up: deal, swipe and "done by" (D1000-D1003), 2026-12-24

Owner picks from the fresh-eyes review (2026-12-24 11:16 UTC): idea 2 (deal, 5 min not 15), idea 3 (swipe), idea 9 on the pop-up.
**Risk: LOW-RISK** (no backup format, migration, signing or release). **Sync/IDs/save format: no**: the deal is two keys in
this phone's settings that `PortableSettings` leaves out (like the pop-up's snooze); `scroll_catches.json` (phone-only) gets
one more answer name, `DEAL`, read by older apps as any other string.

## What changed
- `data/ScrollDeal.kt` (pure): verdict NONE / ASK / GRANT / DROP, 5 free minutes, 3 h expiry, never at night, never a game.
- `system/ScrollDeals.kt`: the deal in settings; the catcher (`Scroll.kt`) grants the free minutes with a toast and no card.
- `ui/InterceptActivity.kt`: the deal button, the "Your deal" card (Done / Read it now / Drop the deal), swipe through
  the current picks, "Something else" steps to the next title; the classic look moved into `ClassicCard` (same actions).
- `ui/ScrollCardLook.kt`: `swipeTitles`, `doneBy`, `swipeHint`; `MythicCatchCard` takes the deal and the swipe.
- Prefs `deal_item` / `deal_at`. Answer `DEAL` counts as choosing a hobby in the week line.

## Evidence
- Unit: `PopupDealTest` (verdicts, expiry, night, 5 minutes, labels, week line, swipe order and filters, done-by in 12/24 h).
  Source tripwires updated for the moved classic card (`BugHuntNightTest`, `P709eTest`) and the two new library readers
  (`P708SaveTest`: one title by id, no rewards).
- Emulator: section `POPUP` (`[smoke][smoke-only:POPUP]`), through the real store, logs and +1, then the real card by day.

## Not changed
The Shorts blocker card, Home (other build), What now.
