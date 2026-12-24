# Forgotten timer (fresh-eyes idea 5), D984-D987

**Owner pick:** 2026-12-24 11:16 UTC, idea 5 "yes, i like it". Builds on D966 (bug hunt, PR #306: over 6 h asks, over 24 h never saved as measured).
**Risk:** LOW-RISK (no Room schema, backup format, sync, IDs or rewards; the saved session is the normal timer session).

## What it does
- **3 h quiet check (D984):** the timer note quietly becomes "🎮 Still playing <title>?" (no sound; "reading", "watching", "listening to" for other kinds) with *Still playing* / *Stop* (Stop opens the app: one tap). *Still playing* brings the normal note back and checks again 3 h later. The alarm is inexact (roughly on time, later on a dozing phone) and wakes once more at 6 h so the D966 note replaces the quiet one.
- **At Stop (D985):** more than 4 h since the start or the last *Still playing* (the quiet note went unanswered for an hour) -> the question first (also from the notification and when starting another timer). A normal 3-4 h session is saved as before.
- **"Save about X" (D986):** one tap for the likely length: until the last *Still playing*, else your usual session for this title, else 2 h for a game. Shown only when clearly shorter.
- *Keep running* in the question counts as *Still playing* (not past 6 h, and not when the question came from starting another timer: then the next Start asks again).

## Where
- `data/TimerNudge.kt` (pure rules + phone-only memory `timer_nudge`); `system/Services.kt` `Timer.needsCheck/armNudge/nudge/stillPlaying`; `system/Receivers.kt` (TIMER_NUDGE, TIMER_SURE, re-arm after restart); `system/Notifier.kt` `timerStill`; `ui/AppState.kt` (check + about, `keepTimerRunning`); `ui/TimerCheckDialog.kt` ("Save about X").
- Hobbies Test: hook `test_tnudge` (`TimerNudgeHooks.kt`), smoke section `TNUDGE`.

## Review (D110, LOW-RISK: one round)
- Reviewer A 8.6, reviewer B 8.6; fix check 9.2. Fixed on the final code: Stop asks after 4 h, not 3 (A1); the quiet note's Stop opens the app in one tap (A1); the verb follows the kind (A2); a note posted for a timer that stopped or changed meanwhile is put right (A3, B4); a nudge for an older timer re-arms the current one (A4); stop, cancel and "stop without saving" clear the alarm and the tap memory (A5); the tap memory writes off the main thread (`apply`) and the check is guarded (A6, B5); "roughly" wording (A7); a tap past 6 h remembers nothing, so the "about" offer survives (B1); *Keep running* from the start-another-timer question no longer unlocks a silent full save (B2); a last wake at 6 h brings the D966 note (B3); the test hook waits up to 2 s for the note (B6); "at least 10 min shorter" now matches the code (B7). After the fix check: a "Still playing" tap between 3 and 6 h no longer delays the 6-hour note.
- Final-code review (fresh reviewer) 9.2: fixed its points too (alarm set again at app start, wording, smoke waits for the question).
- Left for the owner: the 4 h Stop threshold is Claude's pick and easy to move.

## Evidence
- Unit tests: `TimerNudgeTest` (7), `BugHuntChoicesTest` source check updated to the shared `Timer.needsCheck` (same rule, one place). Full local suite on the final code 3,036 tests (after integration with idea 8), 0 failures.
- Emulator: `[smoke][smoke-only:TNUDGE]`: see the PR.

## R1-R6
R1 phone-only tap memory, keyed by the timer's start (an older timer's tap never counts); R2 the session save is the existing locked Stop; R3 no money/rewards change; R4 nothing imported; R5 no new IDs; R6 made-up titles only, nothing leaves the phone.
