# ChatGPT review prompt: B19 (Phase 3, RISKY)

Please review B19 "Quick add and metadata enrichment" as the independent reviewer. It is RISKY (D32) because it creates titles in the save (which then back up and sync). It adds no new field, no Room migration (still v5), no backup-format change (still 8) and no reward change.

Read: `master-kit/reports/B19.md` on branch `claude/project-thread-2u5nsl` (diff from the accepted B18 baseline `11dc41b` / docs `db7f4d4`; code `6d8a67c`, script fixes `0ee0c4b`, `8cea9ca`; Hobbies Test build 183), `reports/B19_phone_steps.md` and any phone screenshots the owner attaches.

Please check especially:
1. **Link safety:** `net/ShareLinks.kt` `classify/parse` (http(s) only, no userinfo/odd port/IP/localhost, exact hosts or real subdomains, numeric or fixed-shape ids, other schemes as "broken link", text and link caps). No link is ever opened.
2. **Look-ups:** `net/LinkLookup.kt` (`HttpFetch`: https only, timeouts, 1 MB cap, redirects only to the same host; fixed service addresses built from validated ids; never throws; honest notes; no secrets or logging). Live answers in report §5 come from the real services on the emulator, not from mocks.
3. **Late answers and cancel:** `QuickAddRules.applyLookup` (revision check, typed title never replaced), `QuickAddScreen` (`session.open`, 15 s limit). Can a late answer overwrite newer input or create a title after Cancel?
4. **Saving:** `Repository.quickAdd` (one `ops.exclusive` transaction, duplicate re-check against the whole library right before writing, EditGate during restore, `applyMeta` with the person's title kept) and `QuickAddRules.place` (Now / Up next / Someday; D60 and D62 respected; Someday never a pick; old pick moved to the front of Up next with progress untouched).
5. **Duplicates:** `QuickAddRules.duplicates/sameTitle/repeatsInBatch` across every place (current, Up next, Someday, Paused, Abandoned, Finished); Add blocked until "Add it anyway"; never a silent merge.
6. **Entry points:** share (`SEND`, `SEND_MULTIPLE`; multi-line text without links still goes to "Paste a list"), the Quick add launcher shortcut and the home-screen "+" (`QuickActions.kt`, Settings).
7. **Honest limits** (report §8): YouTube / store pages depend on the name search; IMDb movies, PlayStation and some books need a typed title; public keyless services may change.
8. Tests: 459 unit tests (32 new), targeted emulator run with the update from the accepted build 180, the core set, B19 UI checks, offline, shortcut, sync and backup/restore (report §5).

Return: score, defects (if any), short fix list / carry-forwards, and accept or closeout.
