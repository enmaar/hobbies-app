# "Still into it?" (fresh-eyes idea 8), D980-D983

**Owner pick:** 2026-12-24 11:16 UTC, idea 8 "yes love it" (thread "Add forgotten-timer check and quiet-title nudge").
**Risk:** LOW-RISK (no Room schema, backup format, sync, IDs, rewards or web/Claude change). One review round (rule 29).

## What it does
- On Home, a moment after it opens, the app may ask about the current pick with the longest quiet stretch:
  "💭 Still into <title>? No progress for N days. That's fine. Your progress stays saved, whatever you pick."
  - **Keep it**: nothing changes; asked again only after new progress and a new quiet stretch.
  - **Swap for <first Up next title>** (only when there is one): that title becomes the pick; the quiet one waits at the end of Up next with its progress.
  - **Rest it in Someday**: the normal Someday move (then the usual "what next?" card).
- Quiet = 14 days without progress (Quick, Kobo, Bedtime), 21 days (Car, Steam Deck, Big screen).
- At most one question a day; never in quiet hours (21:00-04:00), while driving, over another question or a finish recap; never for switched-off moments or set-aside titles.

## Where
- `data/QuietTitles.kt`: pure rules (`check`, `asked`, `swap`, `canAsk`, `lastLogs`) + phone-only memory (SharedPreferences `quiet_titles`).
- `data/Repository.kt`: `swapPick` (one edit-gated, progress-locked step).
- `ui/AppState.kt`: `Prompt.StillInto`, `checkQuiet`, `keepQuiet`, `swapQuiet`; `ui/screens/Sheets.kt`: the dialog; `MainActivity.kt`: the Home trigger.
- Hobbies Test: hook `test_quiet` (`QuietHooks.kt`), smoke section `QUIET` (`scripts/smoke-sections/0880-QUIET.sh`).

## Review (rule 29: LOW-RISK, one round)
Two independent reviewers on c16c8b6: **A 9.0**, **B 8.0**. Fixes applied in the follow-up commit and covered by tests:
- B1 a logged session (minutes only, e.g. the car audiobook) counts as activity (`lastLogs`); B2 never about a title whose timer runs;
  B3 the buttons answer only after 0.7 s (no stray Home tap); A1 Swap leaves exactly one pick (an older client's second pick steps to Up next);
  A6/B5 Swap only while the named title is still first in Up next; A4/B8 reads off the main thread, nothing once asked today, memory written only when changed;
  A5 still on Home when it shows (`canAsk`, B6 unit-tested); A2/B4 the emulator run keeps the question off in every other section (`no_backup/quiet-titles-off`, set in `media_auto_off`), QUIET lifts it and leaves "asked today".
- Fix verification on 3b5b866: **9.2** (reviewer B's findings all fixed); its one should-fix (closing the question by a stray tap in the first moment) applied too.
- Deferred (DEFERRED "Quiet titles"): rotation loses an open question (A3), a later recap can stack (B7), first-run edge cases (B9).

## Evidence
- Unit tests: `QuietTitlesTest` (16 cases: first run, thresholds, fresh clock for a resumed pick, once per stretch and per day, set-aside/switched-off/non-picks, swap order and progress, swap refusal, memory JSON). Full local suite 3,012 tests, 0 failures.
- Emulator: targeted run `[smoke][smoke-only:QUIET]` (core set + QUIET): see the PR.

## Recurring-findings checklist (R1-R6)
- R1 older data wins: the memory is phone-only and only remembers dates; a restore or sync changes items, the next check simply re-reads them.
- R2 crash mid-save: Swap is one Room transaction under the progress lock; the memory is one `commit()`.
- R3 paid twice: no money, no rewards.
- R4 loose import: nothing imported.
- R5 ID stability: no new IDs; items keep theirs.
- R6 privacy: no titles or dates leave the phone; made-up titles only in tests.
