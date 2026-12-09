# Hobbies — ChatGPT handover (source of truth for a new chat)

**Last updated:** 2026-12-06 (**PHASE 3 COMPLETE**: B25 ACCEPTED 9.2/10 with fixes F01–F04 (LOW-RISK, owner phone test passed); final build 228 (`1a310c4`, branch `claude/project-thread-723rjv`) = accepted development baseline in the public repository `enmaar/hobbies-app`. B17–B25 all accepted. **Next: the owner's Phase 4–7 roadmap rethink** (see section 9 and `reports/PHASE3_CLOSEOUT.md`); B26 is not started. Unchanged: nothing merged or deployed; the B04b hero read-back blocker stays open until the owner's approval and the Ultimate Bug Check replay on the isolated real save; D71 (new public-repo key); D85 (connector + B04b server changes deploy with the first real release); review policy D73; deferred register `DEFERRED.md`; design decisions are approved before implementation.)
**Your role in this chat:** independent reviewer and batch-prompt writer for the "Hobbies Ultimate Master Development Kit". Claude is the lead developer. The owner (Enmaar) decides and approves. When this file and an older chat disagree, this file wins. When this file and the repository docs disagree, the repository docs win (they are updated with each batch); please point out the difference.

Repository: `enmaar/hobbies-app` (**public** since 2026-12-04, D71; the old private `enmaar/Hobby-Tracker` is no longer developed). Kit docs live in `master-kit/` on the latest batch branch (today `claude/project-thread-723rjv`, B25, accepted; Phase 3 complete): `CLAUDE.md`, `ROADMAP.md`, `DECISIONS.md`, `REQUIREMENTS.md`, `TESTING.md`, `RELEASE_GATE.md`, `DEVELOPMENT_LOG.md`, `prompts/Bxx.md`, `reports/Bxx.md`. The root `CLAUDE.md` holds the 10 permanent rules.

---

## 1. What the app is

Hobbies is a personal Android hobby tracker (Kotlin, Jetpack Compose, Room, Glance widgets), with a web version and a Supabase online profile plus a Claude connector. Its purpose is to replace mindless scrolling with real hobbies. It is for personal use only (no public release, Q6/D17).

- **Six moments, one current title each, plus an ordered Up next queue:** In the car (audiobook), Quick moments (manga), Kobo reading (e-book), Steam Deck (RPG at home), Big screen (unplayed shelf game), Bedtime (1–2 anime or series episodes).
- Detailed progress per type, +1 buttons, a session timer, linked-app syncs (Steam, PSN, AniList, Trakt, audiobook player), "What now?", scroll catcher, widgets, streaks and stats.
- **RPG layer:** a painted Monk hero, house and time-of-day backgrounds, XP and levels, gold, gear, a holo sticker book, quests, bosses (titles are bosses), surprises and streak freezes. Rewards are derived from real hobby history and paid once per stable event ID.
- **Look:** dark and cozy, big cover art, soft glowing accents. Calm in the car and at bedtime (no distracting pop-ups).
- Data lives on the phone, with backups (daily folder copies, manual backups) and an optional online profile.

## 2. Roadmap and where we are

49 batches in 7 phases: Phase 0 (B01), Phase 1 technical foundation, Phase 2 premium UI/UX (B11–B16), Phase 3 hobby tracker (B17–B25), Phase 4 RPG progression (B26–B32), Phase 5 collectibles (B33–B37), Phase 6 personal fantasy world (B38–B44), Phase 7 ecosystem (B45–B49).

After B01 the owner replaced the original B02–B10 with a **revised Phase 1** (Q2): B02a, B02b, B03a, B03b, B04a, B04b, B05a. Nothing was dropped; old dependencies map as B02→B02b, B03→B04a, B04→B04b, B05→B04a, B06→B03a+B04a, B07→B03b, B08→B03a, B09→B05a, B10→B02a. B11 and everything later start after B05a. Deferred but tracked: B03 (globally unique IDs), B04 (operation-level hero merge, before B45), B06 (full reward ledger, before B32/B34/B36).

| Batch | Topic | Status | Final score / evidence |
|---|---|---|---|
| B01 | Baseline and independent audit (read-only) | ACCEPTED 2026-11-30, with amendments Q1–Q6 | reports/B01.md |
| B02a | Safety net: tests gate releases, separate Hobbies Test app, signing secret | ACCEPTED 2026-11-30 | 9.5/10, build 86 |
| B02b | Exact backup and restore (backup v3, one-step restore, dated folder copies, preview) | ACCEPTED 2026-11-30 | 9.7/10, owner phone test build 101 |
| B03a | Stable rewards (frozen inputs, pity carried forward, forward-only freezes, prospective XP bonuses) | ACCEPTED 2026-12-01 | 9.7/10 (after a 9.0 correction round), phone tests builds 107 + 109, final build 110, 139 tests |
| B03b | One day rule (game day 04:00, calendar day, quiet hours, bedtime) | ACCEPTED 2026-12-01 | 9.8/10, 173 tests, emulator run 66, phone test build 112, final build 114 |
| B04a | Same progress rules on phone, web and Claude; atomic logging and Undo; ID tests | ACCEPTED 2026-12-01 | 9.8/10, 207 tests, emulator run 69, phone test build 115, final build 117 |
| B04b | Reliable, recoverable sync (RISKY) | **ACCEPTED** 2026-12-01 (owner phone check passed) | 9.8/10, 273 unit tests + isolated DB suites, phone test build 127, final build 133, reports/B04b.md + B04b-closeout.md |
| B05a | Security and privacy (RISKY): fail-closed signing from secrets, pinned certificate, key file out of the repo, RAWG key out of device backups, redacted error texts, authorization tests | **ACCEPTED** 2026-12-01 | 9.8/10 (after a 9.3 round: SEC-01 fixed), 279 unit tests, sync-db 48/48, emulator run 46693753407, owner phone test build 134 PASS, reports/B05a.md + B05a-closeout.md |
| **Phase 1 (B01–B05a)** | | **COMPLETE** 2026-12-01 | |
| B11 | Design system (tokens + shared components) and categorized Settings (overview + 9 pages); URL-fragment redaction | **ACCEPTED** 2026-12-01 with 4 small fixes (applied, no second review) | 9.2/10 (LOW-RISK, one review), 287 unit tests, emulator run 46746050363 PASS, review build 144, final build 145, reports/B11.md + B11-closeout.md |
| B12 | Appearance (card sizes, text size, covers, motion, holo, accents, start tab; live preview, reset; backup extras.ui + sync prefs.ui) | **ACCEPTED** 2026-12-02 (9.8/10; reviews 9.1 → 9.5 → 9.8; final build 157, 339 unit tests, emulator run 46851995709 PASS; owner phone retest build 156 PASS) | reports/B12-B14.md + B12-B14-closeout.md; before the closeout: 328 unit tests; emulator run 46762347748 (B12 end) + final 46769591319 PASS; build 152 |
| B13 | Home & moments (Smart vs your order, drag + Move actions, hide/show; ProgressView) | **ACCEPTED** 2026-12-02 (9.8/10; reviews 9.3 → 9.4 → 9.8; final build 157) | reports/B12-B14.md + B12-B14-closeout.md; run 46764053819 (B13 end) + final run PASS |
| B14 | Continue bar (solid, own space, 64/48 dp, one line, Hide for today, per-screen, redundancy, timer) | **ACCEPTED** 2026-12-02 with minor fixes (9.6/10; fixes in final build 157) | reports/B12-B14.md; fixes in closeout build 156; final run 46769591319 PASS, 0 failures |
| B15 | Hero and primary navigation (Hero tiles with counts instead of the clipped chip row, break as a secondary action, big-text tab bar; tabs kept, D58) | **ACCEPTED** 2026-12-02 with test corrections (9.5/10) | reports/B15-B16.md, owner phone test build 161 PASS, final build 162, 355 unit tests, emulator run 46899661045 PASS |
| B16 | Motion and celebration polish (≤ 300 ms transitions, predictive back, list moves, weapon flight, level glow, house crossfade, optional sound/buzz) | **ACCEPTED** 2026-12-02 with fixes F01–F03 + house per upgrade (9.2/10) | reports/B15-B16.md §10, final build 162 |
| **Phase 2 (B11–B16)** | | **COMPLETE** 2026-12-02 | |
| B17 | Consolidated completion and queue flow (one finish transaction + D60 promotion, atomic online; recoverable Boss defeated recap; Bedtime "Saved. Goodnight." + next-day recap; ratings, notes, quotes; backup format 7) | **ACCEPTED** 2026-12-02 (9.8/10; RISKY; reviews 8.0 → 9.0 → 9.8) | reports/B17.md + B17-closeout.md + B17-final-closeout.md; final build 169 (`e59e642`) = accepted development baseline; 402 unit tests, emulator 191/191, DB suites; owner phone check OK |
| B18 | Library search and Someday backlog (global search across all six moments, place chips, filters/sort, List / Compact / Cover grid, favourites, Someday shelf apart from Up next with one-tap → Up next, Paused vs Abandoned, accessible drag reorder; Room v5 `shelf` + `favorite`, backup format 8; Someday/Abandoned not actionable on phone, web and Claude) | **ACCEPTED** 2026-12-03 (9.9/10; RISKY; reviews 8.8 → 9.3 → 9.4 → 9.9) | reports/B18.md + B18-closeout.md + B18-final-closeout.md + B18-C03.md; build 180 (`11dc41b`) = accepted development baseline (app code = build 178); 427 unit tests, emulator run 47071197838 PASS 0 failures (update 175→178), sync-db 55/55, connector suite; owner phone check OK |
| B19 | Quick add and metadata enrichment (share links from Steam, YouTube, AniList/MAL, Goodreads, IMDb, stores; preview with source; duplicate check; manual fallback; + shortcut; no new fields) | **ACCEPTED** 2026-12-03 (9.8/10; RISKY; reviews 8.8 → 9.3 → 9.8) | reports/B19.md + B19-closeout.md + B19-final-closeout.md; build 187 (`eb26f4b`) = accepted development baseline; 480 unit tests, emulator run 47179366565 PASS; owner phone retests **not confirmed** (moved to RELEASE_GATE B19) |
| B20 | Duration, pace and stable boss HP (item length with source/confidence, IGDB/RAWG/AniList/TVmaze/page counts, manual override, pace and finish range, stable boss HP runs; Room v6, backup format 9; D63–D65) | **ACCEPTED** 2026-12-04 (9.7/10; RISKY; reviews 8.5 → 9.2 → 9.7; owner phone test of build 196 passed) | reports/B20.md + B20-closeout.md + B20-final-closeout.md, branch `claude/project-thread-rto7xi`, Hobbies Test build 196 |
| B21 | Ongoing titles, replay and personal history (Caught up, replay runs, completion history; D66–D70, D72) | **ACCEPTED** 2026-12-05, 9.6/10 (RISKY; reviews 8.3 → 9.2 → 9.6; owner phone retest of build 210 passed; restore diagnostic condition closed: reports/B21-acceptance.md) | build 210 (`558efa3`) |
| B22 | Tags, mood and adaptive What now? (tags on titles + Library tag filter, time/mood chips with reasons and reroll, same smart pick in Continue bar/tile/widget, car never, night only Bedtime/Kobo, opt-out; Room v7, backup format 11; D74–D77) | **ACCEPTED** 2026-12-06, 9.4/10 (RISKY; one review round, no closeout under D73; owner phone test of build 216 passed 2026-12-06) | reports/B22.md; build 218 (`542332e`) = latest CI-verified baseline (app code = build 216 `f18f19b`); 606 unit tests; emulator run 47591592815 PASS (456 checks, 0 failures); F01–F03 in DEFERRED.md |
| B23 | Scroll catcher outcome learning (phone-only pop-up history, "followed by a hobby within 15 minutes" derived from logs incl. linked-app SYNC reports, learning manga vs best fit per part of day, Stats card with denominator, opt-out + delete; no Room, backup, sync or reward change; D78–D80) | **ACCEPTED** 2026-12-06, 9.3/10 (LOW-RISK; one review round, fixes F01–F04 applied without a second review; owner phone test passed) | reports/B23.md; build 223 (`1d64b3d`) |
| B24 | Statistics, recaps and measured wellbeing (timed vs estimated hobby time, scrolling only as Android measured it, no "saved" / causal claims, Week/Month/Year/All switch with top titles, labelled accessible heatmap, Sunday recap with best moment, highlights and an optional phone-only goal; no Room, backup, sync or reward change; D81–D84) | **ACCEPTED** 2026-12-06, 9.4/10 (LOW-RISK; one review round, fixes F01–F03 applied without a second review; owner phone test passed) | reports/B24.md; build 226 (`dce270b`) |
| B25 | Release tracking and gentle notifications (opt-in New releases: AniList anime, TVmaze series, MangaUpdates manga "reported", Steam/RAWG/IGDB games; confirmed / estimated / no date labels; silent first baseline, stable release ids, one daily digest at a chosen time, never at night or while driving, 7-day snooze; Releases screen + title row; Caught up never moved automatically; phone-only `files/releases.json`; D86–D90) | **ACCEPTED** 2026-12-06, 9.2/10 (LOW-RISK; one review round, fixes F01–F04 applied without a second review; owner phone test of build 227 passed; emulator 480/480) | reports/B25.md; final build 228 (`1a310c4`) = accepted baseline |
| **Phase 3 (B17–B25)** | | **COMPLETE** 2026-12-06 | reports/PHASE3_CLOSEOUT.md |
| B26–B49 | Later batches (Phases 4–7) | NOT STARTED — roadmap rethink first | — |

**Branches:** each batch has its own `claude/project-thread-*` branch built on the previous one. **Nothing has been merged into `main`**, so the owner's real app still runs the pre-kit production build. Each push to a batch branch publishes a numbered "Hobbies Test" pre-release (`hobbies-test-<n>`).

## 3. Decisions (one line each)

Kit defaults D01–D19 are recommendations until the owner approves them for a batch. Owner-approved or accepted entries:

- **Q1** Short root `CLAUDE.md` with permanent rules plus a link to the kit.
- **Q2** Revised Phase 1 (B02a–B05a) replaces B02–B10.
- **Q3 / D04** Class and perk bonuses apply only from now on; earned XP is kept; no duplicate rewards.
- **Q4 / D05** Pity rewards carry forward to the next eligible day, never above the daily cap of 3.
- **Q5** Bought streak freezes protect only future days; freezes wrongly spent on old days are restored once.
- **Q6 / D17** No public release; personal use only.
- **D01** Keep the dark cozy look, the six moments and all planned visual and RPG features.
- **D15** Defer mass ID migration; add ID tests (done in B04a).
- **D19** Test builds are the separate app "Hobbies Test" (`com.hobbies.tracker.test`) with no real online profile.
- **D20** Keep derived rewards; store stable inputs and outcomes instead of a full ledger for now.
- **D21** The phone is the only writer of the hero; web and Claude only read it.
- **D22** Merging into `main` is a production release, only on the owner's explicit "merge".
- **D23** Light approval for low-risk visual batches; full independent review for data, migration, sync, security and reward changes. (Procedure amended by D110 after P4-03 acceptance, see section 7 item 6.)
- **D24** The old single backup file (build 86 and earlier) is kept, still restorable, deleted only by an explicit owner action.
- **D25** Folder backups stay daily, 7 checked generations; manual and pre-operation safety copies kept.
- **D26** After a restore, online sync stays held until B04b provides safe reconciliation.
- **D27** Faster test rhythm (superseded by D32).
- **D28** B02b accepted; real Google Drive folder check carried forward; B04b reconciliation required before any release.
- **D29** (option B) Freezes spent on past missed days by the old rules are given back once as new freezes (`comp:freeze:b03a`), once per save history.
- **D30** Level floor: corrections and undo may lower XP but never below the start of the highest level reached; the Hero screen explains it.
- **D31** Stable reward inputs live in the hero (`RpgState.stable`); backup v4; undo + redo of the same title reuses the first roll (tier, golden flag, gold).
- **D32** (amended 2026-12-01) Permanent testing policy, see section 4.
- **D33** One day rule: calendar day for history/stats; game day 04:00–04:00 local time for streak, goal, freezes, quests, surprise cap, pity, golden days and RPG weeks; explicit switch-over; cross-day redo within 60 min reuses the roll; backup v5.
- **D34** On web and in Claude, finishing a title starts the first Up next title of that moment, except Bedtime; the phone only suggests.
- **D35** (B04a implementation choice, reviewed with B04a) Progression contract: logs record real progress; e-book 20 min per +5%; log kinds TIMER/SYNC/PLUS; invalid amounts refused; old logs never recalculated.
- **D36–D45** (B04b, APPROVED with B04b; D44 revised by the owner):
  - D36 no automatic merge of two save histories (keep offline / replace online / use online);
  - D37 "use online" makes this phone the hero writer, after a safety backup;
  - D38 the latest typed progress correction wins (progress fields only);
  - D39 deletion wins over an edit, unsent changes go to a recovery copy with a note;
  - D40 operation records and tombstones are kept forever;
  - D41 web and Claude game-day zone = the hero's zone history (fallback: the zone the phone reported);
  - D42 backup format 6;
  - D43 after recovery or replacement, new IDs continue in the next block of 1e9;
  - D44 an offline session whose title was deleted online keeps its progress online, with a note;
  - D45 "use online" discards this phone's unsent changes (kept in the safety backup).
- **D46** (owner, permanent) The development process in section 7.
- **D57** (owner, PERMANENT 2026-12-02): edge-to-edge scrolling on Home and Hero is intentional; content may scroll behind the status bar; never add an opaque status-bar background or change the insets, and don't report it as a defect.
- **D58** (owner, APPROVED 2026-12-02): keep the tabs Home / Hero / Library / Stats / Settings; no Collection tab for now (sticker book = Hero tile, deep link `hero/stickers`); revisit in B33.
- **D60** (B17, APPROVED 2026-12-02, revises D34): finishing a title promotes the first Up next title of that moment to current pick on phone, web and Claude alike; never at Bedtime (the next show becomes the pick when the next-day recap is closed); never autoplay or open an app.
- **D62** (B18, APPROVED by the reviewer and the owner 2026-12-03): Someday and Abandoned are shelves of ON_HOLD (`Item.shelf` SOMEDAY / ABANDONED; null or "" = Paused), not new statuses; old On hold = Paused; favourites = `Item.favorite`; both in backups (format 8) and sync, cleared as "" / false. Changing a moment keeps the shelf; every client clears a stale shelf when a title leaves On hold, and an explicit On hold is Paused; Someday/Abandoned take no +1, session, new timer or app launch.
- **D66–D70** (B21, APPROVED 2026-12-04, option A): Caught up shelf; replay = new run with immutable completion records in the hero; repeat loot with the same rates under run ids, kill only at ≥ 90 % logged in the run; history kept on delete; no Room migration, backup format 10. **D72** (2026-12-05): replay goal = known totals (incl. look-up counts) or the furthest run ever; games at least half their known length. **D73** (2026-12-05): review policy (section 7). **D71**: public repository and new production key.
- **D78–D80** (B23, APPROVED by the owner 2026-12-06, accepted 9.3/10): D78 pop-up history in the phone-only file `files/scroll_catches.json` (not in Hobbies backups, sync or Android system backup; 180 days / 2,000; nothing recorded while snoozed, passed, paused, without permission, driving or opted out); D79 outcome = a +1, timer, finish or linked-app progress report in the 15 minutes after a pop-up, derived every time, latest pop-up wins, waiting and night out of the rate; D80 daytime learning manga vs best fit per part of day (min 5 each, 1-in-5 / 4-in-5 / 9-in-10), Stats card with denominator and insufficient-data state, Settings opt-out (wins always) and delete.
- **D81–D84** (B24, APPROVED by the owner 2026-12-06, accepted 9.4/10): D81 honest numbers (timed vs estimated, measured-only scrolling, catch×10 estimate and causal wording removed, achievement descriptions only); D82 period switch, breakdown + top titles, labelled accessible heatmap, refresh every minute / on log change; D83 Sunday recap with best moment, highlights, optional goal in the phone-only `files/week_goal.json`, silent at night / driving; D84 no Room, backup, sync or reward change.
- **D85** (owner, 2026-12-06): the Claude connector changes (B17–B21) and the B04b server changes deploy **with the first real release**, in the B04b order; nothing is deployed before.
- **D86–D90** (B25, APPROVED by the owner 2026-12-06 before implementation, accepted 9.2/10): D86 sources (AniList, TVmaze, MangaUpdates "reported", Steam/RAWG/IGDB; Trakt not used for dates), automatic link from the title's own id, else "Find release info" with confirmation; D87 off by default, follows Caught up + running shows/manga + Someday/Up next games, per-title switch, one daily digest (default 18:00, 06:00–20:59), never quiet hours or driving, 7-day snooze, stable ids, silent baseline, date changes in-app only; D88 no automatic move out of Caught up; D89 Settings › Notifications, Releases screen, title row, stale/offline/key/unsupported states; D90 phone-only `files/releases.json`, no Room / backup / sync / reward change, web and Claude unchanged, Hobbies Test runs no background check.
- **D74–D77** (B22, APPROVED by the owner 2026-12-05, accepted 9.4/10 on 2026-12-06): D74 tags on titles (`Item.tags`, Room 6→7) + Library tag filter; D75 What now ranks the current picks (habit, time, mood, momentum, almost done, gentle return) with optional time/mood chips (not saved), reasons and "Another idea"; D76 the same ranker for the Continue bar, Quick Settings tile and Now widget, car never suggested, at night only Bedtime/Kobo, hidden moments left out, opt-out "Smart What now?" in look prefs; D77 Room v7, backup format 11, `tags` a known row field, no Supabase change.
- **D61** (B17, ACCEPTED with B17 2026-12-02): Boss defeated recaps are derived from the library (one per `itemId:finishedAt`) in a phone-only file (not in backups or sync); old, pre-update or restored completions are recorded without a recap; ratings, notes and quotes live on the title, travel with backups and sync, and never change rewards. Backups are format 7 since the B17 closeout.
- **D59** (B16, APPROVED 2026-12-02): celebration sound and buzz are phone-only switches (not in backups or sync); sound on, buzz on by default; never at night, in the car or for a quiet card; no sound on a silent phone.
- **D53–D56** (B12–B14, ALL APPROVED 2026-12-02): D53, D54 (incl. B12-C01: night/driving always win), D55, D56 WITH CLARIFICATION (bar choices are left out of Hobbies JSON backups and sync; Android's own system backup may keep them). D53 look/order/hidden = one `UiPrefs` in backup `extras.ui` (explicit `{}` when default) and sync as top-level `ui.*` prefs fields (no format bump); D54 in-app Motion only calms, accents never change moment colors; D55 hidden moments are left out of Continue; D56 Continue bar choices phone-only, steps aside on Home when the top card is the same moment, timer always shows.
- **D50–D52** (B11, APPROVED 2026-12-01): D50 Appearance and Home & moments Settings pages appear with B12/B13's first settings (no empty pages); D51 no tab bar on Settings pages, Back returns to the overview, deep links `settings/<page>`; D52 the Design system page is a Hobbies Test-only review tool (the real app refuses its route).
- **D47–D49** (B05a, APPROVED 2026-12-01, including the D47 clarification: manual runs and `[signing-check]` pushes are signing runs): D47 production signing only from secrets, fail closed, pinned certificate, dev branches unsigned unless `[signing-check]`; D48 keep the repo private and don't rewrite history (old key and password are in it), identity unchanged; D49 RAWG key in the secrets store, redacted error texts, no car Bluetooth name in the status.

## 4. Testing policy (D32, amended 2026-12-01) and the release gate

- Every implementation batch is classified in its report. **RISKY** means it touches save data, backup/restore, migrations, sync, updates, releases or signing. **LOW-RISK** means everything else.
- Unit tests run on every change (CI on every push).
- **RISKY:** one targeted emulator check at the end of the batch, on its final code.
- **LOW-RISK:** grouped in sets of 3–5, with one combined targeted emulator check at the end of the group.
- Each targeted run = the batch's own checks + the **core set**: install, update over the previous build, startup, a +1, and a backup/restore round trip.
- Flaky taps are fixed or replaced by reliable checks (Hobbies Test-only test hooks), not re-run. If a closeout changes no app code, the last emulator evidence stays valid.
- The emulator check is `smoke.yml` (`scripts/smoke.sh`), started with `[smoke]` in a commit message. Docs-only commits use `[skip ci]`.

**Ultimate Bug Check** (`master-kit/RELEASE_GATE.md`), required before **any** production release: all unit tests; the full emulator regression suite; every earlier batch's phone checklist on Hobbies Test from the release commit; an upgrade from the current real app using an isolated copy of the owner's real save (restored into Hobbies Test, never connected to live sync); verification of migration, progression, inventories, rewards, backup/restore, sync and signing; a final owner phone test; and the owner's explicit "merge". Each accepted batch adds its own checklist lines to that file.

## 5. Standing rules (do not repeat these in every prompt)

1. **Never merge into `main`** without the owner's explicit "merge". A merge publishes the APK that the phone's update button installs.
2. **No production changes** without the owner's approval: no live Supabase schema, functions or data, no website or connector deploys.
3. **Hobbies Test isolation:** all testing on Hobbies Test (separate package, own test key, no online profile, no update button, no background backups/reminders). Never install a test build over the real app; never reset or uninstall the real app. Sync tests use an isolated throwaway database only.
4. **One batch at a time.** Each batch needs accepted dependencies and the owner's explicit OK before the next starts. Never run future batches automatically.
5. **Owner approval** for every acceptance, decision and release. A ChatGPT acceptance is a review verdict; the owner confirms it.
6. **Data safety:** never re-key existing item or log IDs; rewards are paid once per stable event ID and changes apply only from a "from" timestamp; Room changes need a version bump, migration and exported schema; backup format bumps make older builds refuse newer files.
7. **Signing and secrets:** never create a new production signing key (the single owner-approved exception is D71, the new public repository's key); Hobbies Test only uses its test key; never put passwords, keys, tokens or personal data in reports, logs or commits.
8. **Style:** keep the dark cozy look, the six moments, the painted hero art and calm behaviour in the car and at bedtime.
9. **Deliverables per batch:** `reports/Bxx.md` (template), owner phone steps when there is a test APK, updated ROADMAP / REQUIREMENTS / DECISIONS / DEVELOPMENT_LOG, and a short ChatGPT review prompt.

## 6. Open carry-forwards and production release blockers

**Before any production release (all must pass in the Ultimate Bug Check):**
- B04b's server parts must be deployed in this order, each with the owner's approval: migration `20261201120000_b04b_reliable_sync.sql` → Claude connector + website → phone app → strict step `deploy-later/20261201130000_b04b_strict.sql` only after every client is updated. Check once on a Supabase branch or staging project first (real PostgREST and hosted auth were only imitated in tests; Realtime is not covered).
- Until then, a phone with the B04b build that meets the old live profile says "The online profile needs its B04b update first" and keeps everything on the phone.
- All B04a-review blockers are implemented in B04b and must be re-checked: durable operation IDs, unknown log fields kept, concurrent retries applied once, atomic progress across clients, remote writes during local transactions, one current pick per moment across clients, rewards/claims/inventory reconciled together, time-zone history across clients, safe post-restore sync, new-device recovery, cursors and tombstones, isolated database tests.
- Hero-less switch-over moment (`dayRuleAt`) in backups: fixed in B04a, verify in the gate.
- **Real Google Drive folder backup** has never been verified on a phone (only fake folders in unit tests). Verify on the owner's phone before releasing backup features.
- Earlier connector changes (B03b game day, B04a progression) are not deployed either; they ship with the B04b deploy.
- **B04b / B19 hero read-back mismatch:** probable cause found in B22 and accepted by the independent reviewer (2026-12-06): the emulator's isolated test server broke UTF-8 characters split across request chunks (fixed `542332e`). The blocker stays open until the owner approves and the Ultimate Bug Check replace on the isolated copy of the real save passes.
- **B22 (RELEASE_GATE "B22"):** format 11 refused by older apps; Room 6 → 7 on the real-save copy with all titles, logs and ids unchanged.

- **B05a (RELEASE_GATE "B05a — Security and privacy" and "B05a closeout"):** SEC-01 re-checked on staging with real JWTs; secret injection only for signing runs; the connector secret out of hosted logs (the fix must stop continuing exposure of usable secrets); review of older backups and diagnostics; connector revocation, pairing concurrency and Realtime isolation; deploy the hardened connector and pairing function with the B04b deploy; on staging: real-JWT authorization of every `hobbies_*` function, Security Advisor, Auth redirect URLs, edge-function logs (Claude link secret in the path), a decision on a pairing rate limit; the repository stays private (D48).

**Later:** (all non-blocking items are consolidated in `master-kit/DEFERRED.md`, the one deferred register, D73)
- B04b noted one emulator round-trip mismatch (run 78) that did not repeat; the check is kept strict and now prints which part changed.
- **B12–B14 review carry-forwards:** B15 clipped Hero navigation + accessibility; B16 motion polish; B46 widget/notification wording; hosted-staging cross-device UI-pref sync; human TalkBack before release.
- **B12–B14:** widgets/notifications still use the older progress texts (B46); the web keeps and syncs the look and Home order but doesn't apply them yet; drag, rotation and TalkBack checked on the owner's phone.
- **B15 (done):** navigation at very large text: Hero tiles wrap, tab icons grow, labels stay one line (B11 cap).
- **B15–B16 carry-forwards:** B33: revisit the Collection tab (D58) and build the true shared-element card → detail transition (remaining part of O05). Release gate: human TalkBack (Hero tiles, break dialog, tabs), predictive Back on a real phone, celebration restrictions (night/car/silent), low-end rendering.
- **B17 carry-forwards:** connector (`hobbies-mcp`) B17 changes not deployed (ship with the owner-approved connector deploy); web has no Boss defeated screen (B45); a brand-new title inserted at the top of Up next on the web in the same seconds isn't CAS-detected (result stays D60-consistent); restored untagged pending moments can still show after a restore (pre-existing); sticker refund not in recap gold; backfilled Claude finishes may get a recap; O13 rest in B21 (history) and B38 (Trophy Room). Release gate: RELEASE_GATE "B17" incl. the closeout lines (Room 3→4 on the real-save copy, no recap flood, Bedtime next-day promotion, format 7 refused by older apps).
- **B18 carry-forwards:** mood filter → B22 (with moods/tags); real game lengths → B20 (games are "length unknown" until then); replay / caught-up → B21; web Library view and full web parity → B45; connector (`hobbies-mcp`) B18 changes (shelf, favourite, normalisation, set-aside guard, C03 retry check) not deployed (ship with the owner-approved connector deploy). Release gate: RELEASE_GATE "B18" (Room 4→5 on the real-save copy, old On hold = Paused, format 8 refused by older apps, no promotion from Someday/Abandoned, the older-client limitations: release phone + web together and deploy the connector).
- **B21 carry-forwards:** Claude connector Caught up guard not deployed (owner approval); web parity B45, Trophy Room B38; everything non-blocking in `DEFERRED.md`. Release gate: RELEASE_GATE "B21".
- **B25 carry-forwards:** web and Claude release view → B45; real-device background check, digest and driving retry → RELEASE_GATE B25; seven review items (high-water marks, recheck queue vs progress, stale queue after re-enable, RAWG/IGDB platform/region, stale/error grouping, links after restoring another save, real-device check) in `DEFERRED.md`.
- **B19 carry-forwards:** web share target → B45; import/export → B47. **Unresolved production release blocker:** the B04b hero read-back mismatch in CI run 47154917261 (RELEASE_GATE B19). The B19 owner phone retests were not confirmed; they are part of the release gate.
- **Connected apps** page: organize each service and its setup instructions better (B11 review; a later UI batch).
- **TalkBack:** an actual TalkBack check by a person before any production release (in RELEASE_GATE).
- UI batches: visual review screenshots come from the owner's phone in Hobbies Test (owner, 2026-12-01); Claude gives a short screenshot checklist instead of capturing emulator screenshots.
- Deferred: B03 (global IDs), B04 (hero merge, before B45), B06 (full ledger, before B32/B34/B36).

## 7. Review process (owner, D46, permanent; also in the root CLAUDE.md)

1. **Shorter prompts.** The permanent rules above stay in force through the repo docs. Batch prompts only list what is new or specific to the batch.
2. **Review policy (owner, 2026-12-05, D73; replaces the 9.5 rule).** Accept at **9.0 or higher** unless a finding is a data-loss, corruption, update, restore or signing risk; only such a finding (or a missing required check) gets a closeout. Every other finding goes to `master-kit/DEFERRED.md` (the one deferred register). **At most 2 review rounds** per batch.
3. **LOW-RISK batches** get one review round only: accept, or accept with a short list of fixes that Claude applies without a second review.
4. **Owner phone tests** happen once per batch. They repeat in a closeout only when visible behaviour or save/sync logic changed.
5. **Fresh chats.** The owner starts a new ChatGPT chat at each new phase with this handover file. Treat it as the source of truth.
6. **Fast plan 2.0 (D110 / AM-09, effective after P4-03 acceptance; supersedes items 2–3 where they differ).** LOW-RISK and DESIGN batches are reviewed internally by at least two fresh-context reviewer subagents (both ≥ 9.0, lower governs, at most two internal rounds) and may get delegated technical acceptance. RISKY batches: internal verification, then **one** external ChatGPT implementation review. ChatGPT also does **one audit at each phase end** (sampled implementations; reconcile requirements, gates, registers, acceptance cases, deferred findings); P7-11, the Ultimate Bug Check and final release verification are never sampled. Owner stops and all safeguards: root CLAUDE.md rule 19.

Typical cycle: ChatGPT writes the batch prompt → owner gives it to Claude → Claude implements on a new branch, tests, writes the report, phone steps and a review prompt → owner phone test → ChatGPT review (score, defects, carry-forwards) → acceptance or one closeout → owner confirms → next batch. (After P4-03 acceptance, item 6 applies: internal reviewer subagents first, ChatGPT once per RISKY batch and at each phase end.)

## 8. How to update this file

- Claude updates this file at the end of each accepted batch (or when the owner asks): the status table in section 2, new decisions in section 3, carry-forwards and blockers in section 6, and the "Last updated" line.
- Keep it short (2–4 pages). Move details into the repo docs and point to them instead of copying them here.
- Never put secrets, passwords, keys or personal data in this file.
- The owner uploads the newest version as the first message of each new ChatGPT chat.
- ChatGPT: if you notice something here that conflicts with a report or repo doc, say so in your review so it can be corrected.

## 9. Phase 3 complete — what comes next (2026-12-06)

- Phases 0–3 are complete (B01–B05a, B11–B16, B17–B25). Nothing is merged into `main`; the owner's real app still runs the pre-kit production build.
- **Next is a roadmap rethink, not B26.** The owner wants the reviewer to redo the roadmap from Phase 4 on, keeping or adapting Phases 5–7, using the owner's new ideas (the idea pack `OWNER_IDEAS.md`), the deferred register `DEFERRED.md` and the Phase 3 closeout summary `reports/PHASE3_CLOSEOUT.md`.
- The rethink must keep the standing rules (section 5), the open release blockers (section 6) and the Ultimate Bug Check. A first production release (with D85's server deploy and the D71 reinstall) is a batch of its own whenever the owner wants it.

## 10. Master Kit v1.1 adopted (2026-12-07)
- The roadmap rethink produced **Master Kit v1.1** (Phases 4–7, P4-01 … P7-13), kept in the owner's private Drive. **P4-01** (read-only reconciliation) was reviewed 9.2/10, its supplement 9.7/10, and **accepted on 2026-12-07**. The owner then authorized a docs-only incorporation: [v1.1/](v1.1/README.md) (index, amendments AM-01…AM-06, hash manifest) and [EXECUTION_ORDER.md](EXECUTION_ORDER.md) (the only live status register).
- Work branch: **`integration`** (from build 228). `main` untouched until the final release (FQ01).
- B26–B49 are historical (do not execute). Sections 2 and 9 above describe the pre-v1.1 state and are kept as history.
- ~~G01 still OPEN / P4-02 not started~~ (superseded below).
- **P4-02 (test harness and exact restore timing, RISKY) ACCEPTED 2026-12-07** at 9.6/10 after one closeout (8.8 → F01–F04). Baseline **Hobbies Test 231 (`7cb744f`)**. Delivered: hook compile guard, exact restore read inside the restore guard plus a strict settled check, source == backup == restored on every core path, direct Room 2→7 and backup 1–11 legacy tests, strict synthetic hero read-back on a positively isolated database, pinned fixtures, evidence register `evidence/EVIDENCE.md`. **G01 CLOSED.** D98 (P4-02 design), **D99 Fast plan (AM-08) now effective**: grouped LOW-RISK batches and up to three parallel authorized batches (root CLAUDE.md rule 18).
- **P4-08 (global visual identity and design system, DESIGN) ACCEPTED 2026-12-07** at 9.3/10 with fixes F1–F6 (one round). Concepts A Cozy Night+, B Gilded Chronicle, C Lantern Diorama, H Obsidian Cinema (owner brainstorm); boards private. **D105** provisional direction: A for everyday screens, C's HD-2D tested for Hero/world in P4-10, painted 2D fallback. **D106** switchable UI themes (3–4, A default), one art identity; themes never regenerate art; persisted theme = RISKY (backup/sync). **D107** small hideable world strip on Home (A10 scoped exception). **D108** P4-10 rubric approved (stage 1 ≤18 OpenAI images; stage 2 separately). **G06 OPEN.**
- Carry-forwards: full-motion stash handover on a device (Ultimate Bug Check); dedicated disposable database for future read-back tests. **B04b real-save blocker OPEN.** Next: P4-03 / other batches only on separate owner authorization.
- **P4-03 (tracker eligibility and reversible Kobo deactivation, RISKY) ACCEPTED 2026-12-08** at 9.3/10 (8.3 → closeout F01–F08 → final 9.3 with bounded fixes F06-R/F08-R/F03-R/F05-R). App `fb55600`, Hobbies Test 242–244 (owner phone test of 244 passed). Five moments on by default, Kobo switchable in Settings, archive never deletes or re-keys, the switch wins everywhere (phone, web, connector, sync, rewards), shared eligibility cases, backup format 12 (D109). D100–D104, D109. **G02 OPEN** for its remaining stages. **D110 / AM-09 Fast plan 2.0 now effective** (section 7 item 6).
- **P4-04 (metadata, connected apps and honest ranking, RISKY) ACCEPTED 2026-12-08** (external review 8.4 on build 249 → closeout corrections 1–4 verified internally 9.3 / 9.2). App `f90ca97`, Hobbies Test 251 (owner phone test passed). D111–D117: Connected apps overview, name look-ups never pick silently (pending question stays until chosen), one safe transport, optional IGDB key in the body only, honest "Only N left", re-created scroll cards replay their catch, no future records in period numbers; saved titles and own numbers never overwritten by look-ups. G02 OPEN. Deferred rows "P4-04 …" in DEFERRED.md.
- **P4-05 (release tracking reliability, RISKY) ACCEPTED 2026-12-09** (external 8.2 → closeout → external 8.8 → round 2 verified internally 9.1 / 8.9; owner accepted on internal evidence). App `af1e6bb`, Hobbies Test 262 (owner phone test passed). D118–D124: high-water marks (series by season + episode), queue rechecked before the digest, fresh start after off/on or leaving a list, honest game date scope, one problem rule, release memory follows the right save; every release change and title action tied to the restore generation and its own title; B25 counts never repeated (D124). releases.json phone-only, version 3. G03 OPEN (physical background/digest/driving proof, P7-12/C09).
- **P4-06 (stable IDs and operation contracts, RISKY) ACCEPTED 2026-12-09** (external 7.8 → closeout corrections 1–6 verified internally; owner accepted on internal evidence). App `210f3b5`, Hobbies Test 272 (owner phone test passed). D125–D130: legacy ids kept, safe-number bands (phone / legacy web / new web random), create clash retried never merged, text ids for new kinds, wire contract 1 + wireMin, one hero writer; set-aside rows are never misread or overwritten (server status `aside`). Server migration undeployed (D85); deploy precondition in DEFERRED. G04 OPEN.
- Section 6 release blockers remain; v1.1 release additions are at the end of RELEASE_GATE.md.
