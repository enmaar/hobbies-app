# P5-02b numbers follow-up: sized quests, busy day, sized raid, goal pay (D291)

**Status:** ChatGPT review 8.0 → CLOSEOUT (F01–F07) done and verified internally (A **9.3**, B **9.2**); targeted emulator run on the final code **green** (P5-02n 8/8 + core set, head b4190cf, Hobbies Test 469). Waits for the owner's phone check and merge. **Owner GO:** 2026-12-15 00:04 UTC ("Yes start it").
**Numbers card:** "Balanced", 2026-12-15 00:11 UTC = **D291** (one combined card with P5-03a's first win and combos).
**Branch:** `claude/project-thread-bls999` from `integration`. **Risk:** LOW-RISK (no backup format, no migration, no new
saved fields). **Sync/IDs/save format: yes** — it activates the goal reward claim ids designed in D180 (`goal:<hex>`,
`goal:<hex>:<monday>`) and writes new values into existing saved fields (`DayAssign.rule`/`WeekAssign.rule` = 2, slot tier
`busy`), so per rule 19 it gets the two internal reviewers **and one external ChatGPT review**; owner-merged.

## What changed

| Area | Files | What |
|---|---|---|
| Sizes | `rpg/QuestSizes.kt` (new) | typical day = median of the hobby's active days in the 28 before (≥ 4 days, else today's size); tier scale, floor, cap; raid = 75 % of the typical week, 3–10 h; `BALANCED` = the owner's numbers |
| Quests | `rpg/QuestBook.kt` | `SIZED` rule 2 for today only (missed earlier days keep rule 1 and 25 gold); slots normal / easy / hard; pay by size (`goldOf`); wording from the target (`sizedText`); swap keeps the slot's size; `busyDay` / `busyPossible`; a busy slot turns the bonus off; sized raid for the current week only |
| Engine | `rpg/RpgEngine.kt`, `rpg/RpgStore.kt` | history passed to `fix`; `Quest.gold`, `Hero.questBusyOpen`; goal events in the reward round; `questAction(busy = true)` under the same save-token guard |
| Goals | `rpg/GoalBook.kt` | `PAYS = true`; 40 gold + 1 shard once; ≥ 60 min logged for it since the version start; ≤ 2 paid per RPG week (claims already made use the room first, also one no longer earned); custom never; only goals created from `PAY_FROM` (2026-12-15 00:00 UTC) |
| UI | `ui/screens/Hero.kt`, `ui/screens/GoalsUi.kt` | size and pay under each quest ("Hard · 45 gold"), "Busy day" action, goal pay line |
| Tests | `rpg/P502NumbersTest.kt` (new, 13), `rpg/P502bTest.kt` (3 updated to D291 sizes/pay), `rpg/sim/QuestNumbersSimTest.kt` (new) | see below |
| Device | `debug/.../P502bHooks.kt` (`pull-sized`, `busy`, new output lines), `scripts/smoke.sh` section `P5-02n` | sized day, pay by size, busy day, restart |

## Rule 5 (old history never pays again or is taken away)

Saved days keep their saved slots, sizes and pay forever: a day saved under rule 1 pays 25 per quest (`goldOf`), only a day
planned from the update on (today) is sized. Raid weeks keep their saved targets; only the week being planned now is
sized. Goals made before the card never pay (`PAY_FROM`), claim ids are paid once and never removed.

## Tests

- Unit: full suite green locally on the final code (`./gradlew testDebugUnitTest`, 1,446 tests, 0 failures). The three P5-02b tests that pinned D182's
  "today's sizes and 25 gold" now pin D291's numbers (one-hobby day pays 30; the three-hobby and N1 days log the hard
  quest's size); their intent (pay once, bonus needs three, the next day is planned again) is unchanged.
- Simulator (`HOBBIES_SIM=1`, 5 seeds × 8 profiles, 1 year each; behaviour drawn without knowing the quests, so completion
  is a floor). Balanced vs today, quest gold per week: ordinary 172 / 205, five hobbies 259 / 357, busy one-hobby 95 / 107,
  high volume 546 / 572, long games 105 / 119. Normal quests stay as doable as today; the hard one is done about 1 day in
  10 for an ordinary player. Raid: one-hobby and fast-audio players go from 0 % to ~40 % of weeks; heavy players stay at
  100 %; ordinary 90 % → 73 %. P5-03a's first win + combos add ~63–105 and ~0–268 gold a week (most for multi-hobby days).
- Targeted emulator: `[smoke][smoke-only:P5-02n]` (core set + this section) — result in the PR.

## Owner phone steps (short, D165)

Only what the emulator can't show: how the sizes feel on your real history. On the Hobbies Test build from this PR:
1. Hero → Daily quests: the next day after 04:00, check the three quests read like a normal, an easy and a hard day for you
   (e.g. "Read 5 chapters …", "Normal · 30 gold").
2. If a day looks too much: tap **Busy day: make today's quests easy** and check they become small.

## Deferred / known limits

- A day already planned before the update stays on the fixed sizes until the next day (by design, rule 5).
- Goals made on Hobbies Test before 2026-12-15 00:00 UTC never pay (by design).

## Internal review round 1 (two fresh reviewers, rule 19)

A 8.7 / B 8.8, no blockers (no double pay, no retro pay, no re-keying, no save-format change, no privacy leak; the three
edited P502bTest tests judged a legitimate update). Fixed on the final code:
- Quest progress bar was hidden on saved days → bar always shown; size/pay line only on sized days (`Hero.questsSized`).
- Easy floor 0.34 gave 2 manga chapters → exactly 1/3 (1 chapter), with a test.
- Raid card cut half hours ("5h" for 5h30) → "5h 30m".
- Busy day reset progress on slots already easy → easy slots are left unchanged (with a test).
- Weekly goals sorted in another unit than once-goals → both by time in ms; paused weekly goals earn nothing while paused.
- A goal claim whose goal is missing from this copy now uses room in every week (the cap can only pay less).
- Quest wording: decimals in `Locale.ROOT`; times like "1 h 15 min"; header uses the saved rule.
- Tests: replace test can't pass silently and checks the size; swap after busy keeps busy pay; a day saved on the old rule
  pays 25 through a full round and is never resized. Smoke: `pull-sized` counts from now; guard for zero hobbies.
- Removed a stray `scripts/__pycache__` file from the branch; `__pycache__/` in `.gitignore`.

## Final verification (round 2)

Both reviewers re-checked the fix commit on fresh context: A **9.2**, B **9.3**, accept. Their one remaining point (a
paused weekly goal could pay a paused week after resuming) was fixed right after: resuming a weekly goal moves its count
start to the resume (`GoalBook.resume(g, now)`, with a test). The other note (unknown-goal claims lower the cap) is safe
(pays only less) and is in `DEFERRED.md`.

## ChatGPT closeout (review 8.0, 2026-12-15 08:37 UTC)

| Finding | Disposition |
|---|---|
| F01 HIGH raid median must include quiet weeks | **Fixed.** `QuestSizes.raidMinutes` takes the median of all 4 weeks (quiet weeks = 0), no minimum of active weeks; the simulator uses the same function. A first sized week with no history = the 3-hour floor (P502bTest raid test pins 180, intent unchanged). |
| F02 HIGH cap by earning week vs payout week | **Owner card D292 "Only this week counts".** Goals pay only in the current RPG week (weekly goals judged for the current week only; once-goals in the week they were done), so no week ever pays more than 2. Full-round test. |
| F03 MED rounding past the caps | **Fixed.** After rounding to a whole step the target is held at the last step under the cap (hard manga 7, hard bedtime 2); a test sweeps every hobby, tier and typical day. |
| F04 MED minimum on logged work | **Fixed.** Weekly goals need ≥ 60 minutes actually logged that week (and their own target); a 30-minute goal with 70 minutes logged pays, with 50 it doesn't. |
| F05 MED resume drops pre-pause progress | **Fixed without new fields.** Resume moves the count start to the start of the current week (this week's progress kept); only the current week is ever judged (D292), so a paused week can't pay later. Goals screen says so. |
| F06 MED reclassify as RISKY + full-round tests + evidence | **Tests added:** goal paid once across rounds, a reload and re-restoring an older copy; done goals can't be edited, raise keeps / lower restarts; mixed once + weekly + custom goals pay at most 2 in a week and fresh room next week; a week genuinely saved by the old app keeps 6 h and rule 1. **Label:** stays LOW-RISK under D144 (RISKY = new backup format, migration, signing, release; none here, no new fields, no format bump), but it already follows the stricter path: two internal rounds, one ChatGPT review, owner phone check, owner merge (no auto-merge). Final targeted emulator + core set evidence on the final commit in the PR. |
| F07 LOW busy day and easy progress | **Owner card D293 "Leave easy quests as they are"** (documented exception to D291). |

Unit tests: full suite 1,448, 0 failures (local, final code). Simulator re-run with the final sizes: Balanced quest gold per week ordinary 172, five hobbies 259, busy one-hobby 95, high 546; raid won ordinary 73 %, one-hobby 10–44 %.

