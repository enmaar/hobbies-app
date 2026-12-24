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
- `data/QuietTitles.kt`: pure rules (`check`, `asked`, `swap`) + phone-only memory (SharedPreferences `quiet_titles`).
- `data/Repository.kt`: `swapPick` (one edit-gated, progress-locked step).
- `ui/AppState.kt`: `Prompt.StillInto`, `checkQuiet`, `keepQuiet`, `swapQuiet`; `ui/screens/Sheets.kt`: the dialog; `MainActivity.kt`: the Home trigger.
- Hobbies Test: hook `test_quiet` (`QuietHooks.kt`), smoke section `QUIET` (`scripts/smoke-sections/0880-QUIET.sh`).

## Evidence
- Unit tests: `QuietTitlesTest` (11 cases: first run, thresholds, fresh clock for a resumed pick, once per stretch and per day, set-aside/switched-off/non-picks, swap order and progress, swap refusal, memory JSON). Full local suite 3,007 tests, 0 failures.
- Emulator: targeted run `[smoke][smoke-only:QUIET]` (core set + QUIET): see the PR.

## Recurring-findings checklist (R1-R6)
- R1 older data wins: the memory is phone-only and only remembers dates; a restore or sync changes items, the next check simply re-reads them.
- R2 crash mid-save: Swap is one Room transaction under the progress lock; the memory is one `commit()`.
- R3 paid twice: no money, no rewards.
- R4 loose import: nothing imported.
- R5 ID stability: no new IDs; items keep theirs.
- R6 privacy: no titles or dates leave the phone; made-up titles only in tests.
