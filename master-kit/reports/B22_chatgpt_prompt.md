# ChatGPT review prompt: B22 (Phase 3, RISKY)

Please review B22 "Tags, mood and adaptive What now?" as the independent reviewer (review policy D73). It is RISKY (D32): a new saved field on titles (Room 6 → 7), backup format 10 → 11 and a new known field in the online rows. No reward, XP, quest or loot change. The owner approved D74–D77 (`reports/B22_design.md`) before the build.

Read: `master-kit/reports/B22.md` on branch `claude/project-thread-a506g8` in the public repository `enmaar/hobbies-app` (diff from the B21 head `3f618bc`; Hobbies Test build 216), `reports/B22_design.md`, `reports/B22_phone_steps.md` and any phone screenshots the owner attaches.

Please check especially:
1. **Ranking (D75):** `data/WhatNow.kt`. Only current picks; deterministic; time / mood / momentum / almost done / gentle return as described; an asked mood really changes the pick; no forced variety; 1–2 honest reasons; reroll and the manual moment chips (`ui/screens/Sheets.kt`).
2. **Safety (D76):** the car is never suggested; hidden moments and set-aside titles never; night window (bedtime or 21:00 until 04:00) only Bedtime/Kobo; the opt-out gives exactly the old `Suggest.pick`; the same pick in the Continue bar, Quick Settings tile and Now widget.
3. **Tags (D74):** `data/Tags.kt`, `Repository.toggleTag` (inside the progress lock), `TagsCard.kt`, Library filter/search (`LibraryQuery`).
4. **Format (D77):** `Db.kt` `MIGRATION_6_7` + `app/schemas/.../7.json`; `BackupFormat.CURRENT = 11`, older formats restore, older apps refuse v11, seals unchanged without tags; `CloudRows` known field, and R1: a row whose `tags` isn't text stays readable and keeps it unchanged.
5. Tests: 606 unit tests (35 new in `WhatNowTest` and `TagsTest`, incl. the baseline vs new comparison table); targeted emulator run 47591592815 (0 failures, 456 checks, 21 B22) with the update from Hobbies Test 210, the core set and the B22 device checks (report §5).
6. **R2:** the B04b/B19 hero read-back mismatch was caused by the emulator's isolated test server breaking UTF-8 characters split across request chunks (report §3; `supabase/tests/http-body.mjs`, `542332e`). Please judge whether this explains the release blocker; the box stays open until you and the owner agree and the Ultimate Bug Check replace passes.

Return: score, defects (only data-loss, corruption, update, restore or signing risks get a closeout under D73; everything else goes to DEFERRED.md), and accept or closeout.
