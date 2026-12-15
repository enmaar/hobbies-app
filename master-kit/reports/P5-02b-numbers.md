# P5-02b numbers follow-up: sized quests, busy day, sized raid, goal pay (D291)

**Status:** BUILT, waiting for reviews and the targeted emulator run. **Owner GO:** 2026-12-15 00:04 UTC ("Yes start it").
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

- Unit: full suite green locally (`./gradlew testDebugUnitTest`, 1,445 tests). The three P5-02b tests that pinned D182's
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
