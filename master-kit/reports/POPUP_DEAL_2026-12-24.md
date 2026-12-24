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

## Internal review (rule 19, LOW-RISK: one round)
Reviewer A 8.5, reviewer B 8.7 on f4c90f3; no data-loss, corruption, update, restore, signing, privacy or money finding.
Fixed in round 1:
- "Done" one tap only, and `ScrollDeals.keep` checks the deal again under a lock: already logged elsewhere = minutes only,
  no second +1; deal over = nothing; free minutes only when the +1 really saved a new log.
- While driving the deal waits (NONE: the calm car card); a deal whose title can't be suggested any more is dropped
  (`ScrollDeals.eligible`); the deal check never throws (NONE on error, so the pop-up still shows).
- Classic look (the real app's look): the story line with "Done by" on every card (best fit and the deal card too); the
  dark backdrop drawn at once while the card loads.
- Swipe detector keyed on `Unit` with `rememberUpdatedState` (no restart on recomposition).
- Hooks/smoke: the card step switches learning off (always the manga, no 1-in-5 chance), the deal title is picked by the
  card's own eligibility rules, +1s spaced past the double-tap window; new checks for driving, Done saving exactly one +1,
  Done after a +1 elsewhere, a second Done, and the done-by text.
- Wording: "not in the Hobbies backup or sync" (Android's own device backup copies the settings file, like the snooze;
  a restored deal is dropped by the 3 h limit).
Kept as is (minor, noted): the deal card isn't a recorded catch (the catcher's `caught` counter still counts it);
"Done by" is read when the card is drawn; "Something else" steps forward only (wraps, so every title is reachable);
the device card checks are skipped when the emulator clock is past bedtime (the deal rules themselves run with an
explicit day/night in the hook).
Verification (fresh reviewer on the final code): 9.2; its one new minor (a finished step was dropped before being counted) fixed: a kept step now counts before the eligibility drop.
Second verification 9.0: its one new item (Done just past bedtime silently skipped the +1; the hook depended on the clock) fixed: at night Done logs the +1 once and gives no minutes; the hook passes day explicitly.
Full local unit suite green after the fixes.
