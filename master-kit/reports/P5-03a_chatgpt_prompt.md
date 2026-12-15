# P5-03a ChatGPT implementation review (IDs and save format; one round)

Paste into a fresh ChatGPT chat in the "Hobbies APK" project, with the PR diff link https://github.com/enmaar/hobbies-app/pull/62/files .

> Please review the P5-03a pull request of the public repo enmaar/hobbies-app (branch `claude/project-thread-1sllq0`, stacked
> on P5-02b). Batch P5-03a: the day's first win (`first:<gameDay>`, inside the 3-a-day surprise cap, after an owed pity
> chest), a quiet combo (`combo2:/combo3:<gameDay>`, outside the cap), display-only streak tiers 3/7/30, and backup format 18.
> First wins and combos switch on from 04:00 of the next game day after a checked safety copy (`DayWins.activate`; amounts D291). Design:
> `master-kit/reports/P5-03_design.md` (D184–D188); report `master-kit/reports/P5-03a.md`. Code: `rpg/DayWins.kt`,
> `rpg/Surprises.kt` (rollOne, revokeUndone), `rpg/StableRewards.kt` (rollSurprises), `rpg/RewardRound.kt` (pay),
> `rpg/Ledger.kt`, `backup/BackupFormat.kt`.
> Please focus on: (1) can a first win or combo be paid twice, paid before `winsFrom`, or change amount across Undo/redo,
> a cross-04:00 redo, a late log, a time-zone change or a restore? (2) Is `rollOne` unchanged when there is no first win,
> and is the cap order right? (3) Does Undo of surprises still behave exactly as before? (4) Can a format-18 backup lose
> or change the new fields; do older apps refuse it before changing anything; are the new ids stable?
> Evidence: see the report (unit suite, targeted emulator run, two internal reviews).
> Score 0–10 (9.0+ = accept). Only data-loss, corruption, update, restore or ID risks are blocking; the rest is "deferred".
