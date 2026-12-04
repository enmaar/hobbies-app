# ChatGPT review prompt: B20 (Phase 3, RISKY)

Please review B20 "Duration, pace and stable boss HP" as the independent reviewer. It is RISKY (D32): a new optional field `Item.length`, Room v5 → v6, backup format 8 → 9, sync rows and hero state (boss runs). The owner approved the design D63–D65 (`reports/B20_design.md`) before it was finished.

Read: `master-kit/reports/B20.md` on branch `claude/project-thread-rto7xi` (diff from the accepted B19 baseline `eb26f4b` / docs `84581ee`; code `bc74b8e`, `6d08624`, `2eddc53`, tests `aa3b2fb`, checks `1863ed2`; Hobbies Test build 192 (190/191 same app code)), `reports/B20_design.md`, `reports/B20_phone_steps.md` and any phone screenshots the owner attaches.

Please check especially:
1. **Lengths (D63):** `data/Length.kt` `Durations.whole/left` (unknown is never 0, manual wins, cleared = unknown, stale after 180 days, ongoing shows, season / whole series / catch-up) and `LengthText`. No invented durations shown as facts?
2. **Sources:** `net/Lengths.kt` (IGDB time to beat with the owner's Twitch key, RAWG rough, AniList, TVmaze aired regular episodes, page counts LOW; no HowLongToBeat, no scraping). Keys only from the secrets store and only sent to their own service; confirm-first in `LengthCard.kt`; counts fill only empty fields.
3. **Stable boss HP (D64):** `RpgEngine.advanceRuns/boss`, `StableRewards.BossRun`. A new run must reproduce the old HP exactly; a length change must never restore HP, jump forward, change max HP, duplicate or remove loot (`drop:<id>:n`, `kill:<id>`, claimed ids). XP must not depend on lengths. Undo / corrections, completion, backup/restore and sync merge.
4. **Pace (D65):** `PaceRules.of/finishText/whyNoDate` (3 sessions on 3 days and 60 min in 28 days, inactive 14 days, paused / up next / finished, week-precision ranges, > 1 year, no division by zero, deterministic).
5. **Persistence:** `Db.kt` MIGRATION_5_6 + schema 6.json, `BackupFormat.CURRENT = 9` (v1–v8 still restore; older apps refuse v9), `CloudRows.itemKeys` + `length`, a title without a length written exactly as before.
6. **UI:** Home line only with a date, Detail "Length & pace" card, Library length filter with game lengths; calm (no pop-ups, no deadlines), D57 untouched.
7. Tests: 517 unit tests (37 new; 8 older version asserts moved 8 → 9 for the approved bump), targeted emulator run with the update from accepted build 187, the core set and the B20 device checks (report §5).
8. B04b hero read-back production release blocker stays open.

Return: score, defects (if any), short fix list / carry-forwards, and accept or closeout.
