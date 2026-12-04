# B19 closeout report: F01–F04 (review 8.8/10)

## 1. Scope, commit, build
- Fixes only the four review findings B19-F01 to B19-F04. Still **RISKY** (D32). No new saved field, Room still **v5**, backup format still **8**, no change to D60, D62, rewards, sync, the server or the connector. Design and supported sources unchanged.
- Branch `claude/project-thread-2u5nsl`. Reviewed build 183 (`8cea9ca`, app code `6d8a67c`) → closeout code **`0f092ff`**.
- **Hobbies Test build 185** (`649ff63`; same app code as `0f092ff`, only a debug test hook changed): https://github.com/enmaar/Hobby-Tracker/releases/tag/hobbies-test-185 · `Hobbies-Test.apk` · SHA-256 `b463af1306050bb3c40d838d8e81903f5427522c8c33a15b82c0a355cd51c4d7` · package `com.hobbies.tracker.test` · test key only. (Build 184 = `0f092ff`.)
- Files: `data/QuickAdd.kt`, `data/Repository.kt` (`quickAdd`), `net/LinkLookup.kt` (`HttpFetch`), `net/Metadata.kt` (transport), `ui/screens/QuickAddScreen.kt`, debug `TestHooks.kt`, `scripts/smoke.sh`; tests `QuickAddCloseoutTest.kt` (8 new), `QuickAddNetSafetyTest.kt` (6 new), `QuickAddRulesTest.kt` / `QuickAddWiringTest.kt` adapted to the new API (same checks, none removed or weakened).

## 2. Fixes
**F01 Draft metadata consistency** (`QuickAddRules.editTitle / pick / startLookup / applyLookup`)
- Editing the title after info arrived: when the new title no longer matches the info's title (`sameTitle`, so a case or punctuation fix keeps it), the info is removed from the draft (cover, external id, description: nothing of it is saved) and the card says so ("tap a match"). The old match stays under "Info from"; tapping it is the explicit confirmation to keep that info with the custom title. "Find cover & info" starts a fresh search.
- A look-up now has its own id (`lookId`). Editing the title, changing the type, or picking a match / No info stops a running look-up (state back from LOADING), and its late answer is dropped, so a draft can never stay "looking up". With repeated searches only the newest answer lands.
- A result for a typed title is used only when it matches that title; otherwise the matches are offered (new state `CHOOSE`) and none is used until one is tapped.

**F02 Duplicate confirmation integrity** (`DupAck`, `ackFor / acked / blocked / saveOf / saveProblem`, `Repository.quickAdd`)
- "Add it anyway" is no longer a free Boolean: it stores the draft key, its title, its info and the exact ids of the library matches plus the earlier drafts it repeats. It only counts while all of these are unchanged; late info that adds a match, a synced title, another title or a change of the selection clears the tick and Add waits again.
- The save carries the confirmed ids. Inside the one save transaction, before anything is written, `saveProblem` checks every title again: its duplicates in the library must be exactly the confirmed ones, and a repeat of an earlier title in the same save must be confirmed as a repeat. Any mismatch stops the whole save (nothing written: no silent merge, skip or partial save), the screen reloads the library and shows the new matches.

**F03 Complete lookup safety** (`HttpFetch`, `Metadata.search(..., net)`)
- The Quick add search by name (YouTube names, store pages, Goodreads fallback, "Find cover & info") now runs through `HttpFetch`, the same transport as the link look-ups: https only, default port, no user info, redirects only to the same host / https / default port without user info (at most 2), 8 s / 10 s timeouts, 1 MB limit (also refused up front from Content-Length). Redirect and size rules are now pure functions (`redirectTarget`, `readCapped`) and unit-tested.
- The normal Add search keeps its original transport (`Metadata.LegacyFetch`, unchanged behaviour); every source now goes through the injected transport, so nothing bypasses it.

**F04 Save and cancellation lifecycle** (`QuickSaveGate`, `QuickAddScreen`)
- One save at a time: the gate lets exactly one Add / "Add all" through; a second tap is refused even within the same frame. While saving, Cancel, the back arrow, system Back, edits, ticks and "Open it" do nothing; the button shows a spinner and "Saving…".
- The save runs on the app's scope, so turning the phone can't cut it; the result is kept in the session and ends the screen exactly once. Outcomes: Added (screen closes with the message), duplicates changed / restore running / an error (nothing saved, the drafts stay, Add can be tried again). The widget refresh after the commit can no longer turn a saved result into an error.
- Cancel before confirming ("Add N titles?" → Back, or Cancel) is final: nothing can be saved afterwards.

## 3. Tests
- **Unit tests:** 473, all PASS on CI (Build APK run 47154917231, `0f092ff`); 14 new, also run locally on a plain JVM first (46/46 Quick add tests PASS).
  - F01: edit after info arrived (info removed, offered, kept only by a tap), edit during a look-up (not stuck, late answer dropped, new search lands), repeated searches (only the newest lands; a non-matching result is offered, not used), No info (clears, stops a look-up).
  - F02: confirmation bound to draft, title and exact matches (synced duplicate, another draft, late info adding a same-source match), the in-transaction recheck (unconfirmed, other matches, removed match, repeats in one save), several selected drafts each with their own confirmation, unticking changes the repeat.
  - F03: redirects (other host, http, other port, user info, look-alike `host@evil`, other schemes, empty, too many hops), oversized answers refused at 1 MB + 1, the search by name uses the given transport for every kind of title, offline / too big / refused redirect never throw and keep the name, a cancelled look-up ends at once, Quick add wires `HttpFetch` everywhere.
  - F04: the save gate (one save, no cancel while saving, failure back to editing, done is final, cancel is final).
- **Targeted emulator check (RISKY gate):** smoke run **47161697928** on build 185 (`649ff63`): **PASS, 0 failures** (`Crashes: 0`, every section B02b–B19 0 failed). Includes the core set (install, **update from the accepted build 180**, startup, +1, backup and restore, format 8), 57 B19 checks (the 53 earlier ones plus: F01 on the real screen, a shared Steam link whose title is edited after "info found" shows "From Steam · tap a match"; F02 on the device, a duplicate added after "Add anyway" stops the whole save with nothing written, a repeat inside one save is refused without its own confirmation and saved with it), the live look-ups with the search by name now on `HttpFetch` (12/12 as expected), and the B04b sync checks including the quick-added title reaching the online profile.
  - The run before (47154917261 on build 184) had two failures. (1) The duplicate box on screen showed two rows because my new F02 device check had added a second title with the same name, which pushed "Add it anyway" below the fold. Fixed in the test hook only (its own title), not in the app. (2) In the B04b step, "replace online" reported a difference in the hero row on read-back, and the remaining sync checks of that step failed after it. It did not happen in the next run, nor in the three B19 runs before. The closeout changes no sync, hero or server code. I could not find the cause from the log. It is recorded here as not reproduced, and the release gate keeps the B04b replace check on the real save.
- Owner phone retest: `reports/B19-closeout_phone_steps.md` (pending).

## 4. Risks and limits
- The normal Add search keeps the old transport on purpose (accepted behaviour, outside these findings); it can move to `HttpFetch` later if wanted.
- When a confirmed duplicate is deleted or synced meanwhile, the save stops and asks again, even though adding would be harmless: chosen on purpose (the matches changed).
- Rollback: revert `0f092ff`; no data format change.
