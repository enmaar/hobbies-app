# ChatGPT review prompt: B24 (Phase 3, LOW-RISK)

Please review B24 "Statistics, recaps and measured wellbeing" as the independent reviewer (review policy D73: LOW-RISK = one round; accept, or accept with a short fix list I apply without another review). Classified LOW-RISK (D32): no Room change, no backup format change, no sync field, no reward change; the optional weekly goal is a phone-only file. A targeted emulator run was still done.

Read: `master-kit/reports/B24.md` on branch `claude/project-thread-d3pm07` in the public repository `enmaar/hobbies-app` (diff from the B23 head `402c472`; Hobbies Test build 225), `reports/B24_design.md` (D81–D84), `reports/B24_phone_steps.md` and any phone screenshots the owner attaches.

Please check especially:
1. **Honest numbers (D81):** `data/Wellbeing.kt` (`hobbyTime`, `timeLine`, `scrollLine`, `weeklyText`), `system/Scroll.kt` `ScrollTime.minutesBetween`; the `caught × 10 min` estimate removed from `data/Weekly.kt`, Stats, Weekly recap and the notification; no causal wording left (Home, Stats, Fame share card, achievement descriptions with unchanged ids/targets).
2. **Stats hierarchy (D82):** `ui/screens/Stats.kt` period switch, summary, breakdown + top titles, heatmap labels / legend / content descriptions, refresh every minute and on log content changes (the deferred B23 item).
3. **Sunday recap (D83):** `system/Services.kt` `WeeklyRecap` (Sunday 19:00 via `nextRecapAt`, silent at night / driving), `ui/screens/Week.kt`, best moment / highlights / goal suggestion and results (never punishing), `system/WeekGoals.kt` (phone-only, atomic, not in backups or Android backup rules).
4. Tests: unit tests all pass (16 new in `WellbeingTest`: known totals, DST, empty week, 74 pop-ups vs no estimate, no usage access, multiple moments, recap scheduling, share subtitle, accessible chart text, achievements); targeted emulator run 47639415089 (report §5: B24 20/20 and the core set OK; one known harmless B21 exact-restore mismatch in the hero's `pending` queue only, see DEFERRED.md test tooling) with the update from Hobbies Test 223, the core set and the B24 device checks, including "goal not in the backup" and "unchanged by a restore".

Return: score, defects (only data-loss, corruption, update, restore or signing risks get a closeout under D73; everything else goes to DEFERRED.md), and accept or accept with fixes.
