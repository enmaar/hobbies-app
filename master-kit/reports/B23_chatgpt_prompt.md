# ChatGPT review prompt: B23 (Phase 3, LOW-RISK)

Please review B23 "Scroll catcher outcome learning" as the independent reviewer (review policy D73: LOW-RISK = one round; accept, or accept with a short fix list I apply without another review). Classified LOW-RISK (D32): no Room change, no backup format change, no sync field, no reward change; the new pop-up history is a phone-only file. A targeted emulator run was still done.

Read: `master-kit/reports/B23.md` on branch `claude/project-thread-s0b970` in the public repository `enmaar/hobbies-app` (diff from the B22 head `7de5627`; Hobbies Test build 221), `reports/B23_design.md` (D78–D80), `reports/B23_phone_steps.md` and any phone screenshots the owner attaches.

Please check especially:
1. **History (D78):** `system/ScrollCatches.kt`, `data/ScrollLearning.kt` (`record`, `answer`, `prune`, `deleted`). Phone-only (not in Hobbies backups, sync or Android system backup rules), one record per pop-up id, nothing recorded while snoozed / pass / paused / permission off / driving / learning off, 180 days / 2,000.
2. **Outcome (D79):** `ScrollLearning.outcomes`: 15-minute window, timer overlap, late synced logs by their own time, latest catch wins on overlap, waiting and night out of the rate; wording "followed by", not "because of".
3. **Learning (D80):** `chooseStyle` and `ScrollCatches.plan`: manga default, best fit only when it differs, per part of day, minimum data, 1-in-5 / 4-in-5 / 9-in-10 rule; night exactly as before; car never; calm card unchanged otherwise (`InterceptActivity`, `BlockActivity`).
4. **Stats and controls:** `ui/screens/Stats.kt` card (denominator, insufficient-data state), `SettingsExtras.kt` switch and delete with confirmation.
5. Tests: 627 unit tests (21 new in `ScrollLearningTest`); targeted emulator run 47619808775 (report §5: B23 17/17 and the core set OK; one known harmless B21 exact-restore mismatch in the hero's not-yet-shown moments queue, see DEFERRED.md test tooling) with the update from Hobbies Test 218, the core set and the B23 device checks, including "history not in the backup" and "unchanged by a restore".

Return: score, defects (only data-loss, corruption, update, restore or signing risks get a closeout under D73; everything else goes to DEFERRED.md), and accept or accept with fixes.
