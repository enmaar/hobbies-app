# Forgotten timer (fresh-eyes idea 5), D984-D987

**Owner pick:** 2026-12-24 11:16 UTC, idea 5 "yes, i like it". Builds on D966 (bug hunt, PR #306: over 6 h asks, over 24 h never saved as measured).
**Risk:** LOW-RISK (no Room schema, backup format, sync, IDs or rewards; the saved session is the normal timer session).

## What it does
- **3 h quiet check (D984):** the timer note quietly becomes "🎮 Still playing <title>?" (no sound) with *Still playing* / *Stop*. *Still playing* brings the normal note back and checks again 3 h later. Over 6 h the D966 note shows instead.
- **At Stop (D985):** more than 3 h since the start or the last *Still playing* -> the question first (also from the notification and when starting another timer).
- **"Save about X" (D986):** one tap for the likely length: until the last *Still playing*, else your usual session for this title, else 2 h for a game. Shown only when clearly shorter.
- *Keep running* in the question counts as *Still playing*.

## Where
- `data/TimerNudge.kt` (pure rules + phone-only memory `timer_nudge`); `system/Services.kt` `Timer.needsCheck/armNudge/nudge/stillPlaying`; `system/Receivers.kt` (TIMER_NUDGE, TIMER_SURE, re-arm after restart); `system/Notifier.kt` `timerStill`; `ui/AppState.kt` (check + about, `keepTimerRunning`); `ui/TimerCheckDialog.kt` ("Save about X").
- Hobbies Test: hook `test_tnudge` (`TimerNudgeHooks.kt`), smoke section `TNUDGE`.

## Evidence
- Unit tests: `TimerNudgeTest` (6), `BugHuntChoicesTest` source check updated to the shared `Timer.needsCheck` (same rule, one place). Full local suite 3,028 tests, 0 failures.
- Emulator: `[smoke][smoke-only:TNUDGE]`: see the PR.

## R1-R6
R1 phone-only tap memory, keyed by the timer's start (an older timer's tap never counts); R2 the session save is the existing locked Stop; R3 no money/rewards change; R4 nothing imported; R5 no new IDs; R6 made-up titles only, nothing leaves the phone.
