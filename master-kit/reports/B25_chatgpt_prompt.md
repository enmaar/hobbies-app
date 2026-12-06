# ChatGPT review prompt: B25 (Phase 3, LOW-RISK, last batch of the phase)

Please review B25 "Release tracking and gentle notifications" as the independent reviewer (review policy D73: LOW-RISK = one round; accept, or accept with a short fix list I apply without another review). Classified LOW-RISK (D32): no Room change, no backup format change, no sync field, no reward change, a check never changes a title; the release state is a phone-only file. A targeted emulator run was still done. The owner approved D86–D90 **before** implementation.

Read: `master-kit/reports/B25.md` on branch `claude/project-thread-723rjv` in the public repository `enmaar/hobbies-app` (diff from the B24 docs head `b5a0b0a`; Hobbies Test build 227), `reports/B25_design.md` (D86–D90), `reports/B25_phone_steps.md` and any phone screenshots the owner attaches.

Please check especially:
1. **Sources (D86):** `net/ReleaseSources.kt`: AniList, TVmaze, MangaUpdates ("reported"), Steam / RAWG / IGDB dates with confirmed / estimated / TBA; failure mapping (offline, key, not found, odd answer); no scraping; Trakt not used (owner-approved).
2. **No spam, no duplicates (D87):** `data/Releases.kt` `evaluate` (silent baseline, only unseen releases, re-link baseline), `enqueue` (stable ids, notified ids), `digest` / `afterDigest` (once a day, chosen time 06:00–20:59, never quiet hours or driving, snooze kept, opt-out dropped), `system/ReleaseAlerts.kt` (ids remembered before posting).
3. **No accidental progression (D88):** a check only writes `files/releases.json`; the Caught up title is never moved, progressed, finished, logged or rewarded.
4. **Graceful states and scope (D89, D90):** status lines / Releases groups, phone-only store (not in backups, sync or Android backup rules), Hobbies Test without background checks, scheduling (12-h worker, digest alarm, restart / time-zone reschedule).
5. Tests: 679 unit tests all pass (30 new: simulated release, changed / cancelled date, duplicate answer, expired / missing key, offline, time zone + quiet hours, caught-up title, opt-out, snooze); targeted emulator run (report §5) with the update from Hobbies Test 226, the core set and the B25 device checks, including "release state not in the backup" and "unchanged by a restore".

Return: score, defects (only data-loss, corruption, update, restore or signing risks get a closeout under D73; everything else goes to DEFERRED.md), and accept or accept with fixes.
