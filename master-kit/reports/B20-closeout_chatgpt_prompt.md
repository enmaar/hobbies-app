# ChatGPT review prompt: B20 closeout (F01–F04, RISKY)

Please review the B20 closeout as the independent reviewer. It fixes only your findings B20-F01 to F04 from the 8.5/10 review of build 192, plus the requested RELEASE_GATE note. Room v6, backup format 9, D57, D60, D62, D63–D65 and every stable reward id are unchanged; no new provider, no economy balancing.

Read: `master-kit/reports/B20-closeout.md` on branch `claude/project-thread-rto7xi` (diff `1863ed2..20cf230`; code `9150c08`, test expectation `20cf230`; Hobbies Test build 194), `reports/B20-closeout_phone_steps.md` and any phone screenshots the owner attaches.

Please check:
1. **F01:** `LengthFound.applyTo` changes only `length`; looked-up counts live in `LengthEstimate.episodes/planned/episodeMinutes/chapters` and are read only by `Durations`/`PaceRules`/Library. `Rpg.tier` back to `totalMinutes` (B03a). XP (`legacyMinutes`, `Stable.credited`) never reads a length. Test `StableRewardsTest.f01_*`.
2. **F02:** `RpgEngine.parts/progressIn/advanceRuns`, `BossRun` (unit, denominator, progress, anchor, rest). Progress arriving with a denominator change is counted under the old denominator first; equal-minute denominator changes are not progress; an estimate below playtime keeps the boss's previous remaining work (else 15 %, the old game-guess headroom), so later progress hits without a loot burst. Max HP, `drop:`/`kill:` ids and claims unchanged; old 190–192 runs restart safely. Is any economy rule introduced? Tests `f02_*` plus the earlier `b20_*`.
3. **F03:** manual whole-series length in every time-left line; AniList planned vs aired; catch-up only to aired content; Library = `Durations.whole` for all types.
4. **F04:** no date without a known length; timer sessions add no invented units (manga personal speed removed); catch-up dates for airing shows ("Caught up …"); history/inactivity/paused unchanged.
5. RELEASE_GATE B20: older-phone compatibility of the boss-run map; B04b blocker still open.
6. Evidence: 528 unit tests; targeted emulator run 47217461494 (update from build 192, core set, B20 checks incl. the 2-hour scenario).

Return: score, defects (if any), short fix list / carry-forwards, and accept or closeout.
