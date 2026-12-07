# Requirements register

28 original proposals (O01–O28, verbatim) and 45 grouped audit requirements (A01–A45), 73 in total. On 2026-11-30 the owner replaced B02–B10 with B02a–B05a (see ROADMAP.md); each affected requirement keeps its original batch list and gets a "Revised batches" line, so nothing is dropped. All original proposals are covered. Where the proposed implementation differs, DECISIONS.md retains the conflict and requires approval. Update status and evidence per requirement; batch acceptance alone is not evidence that every mapped requirement is satisfied.

## O01 — Original idea (verbatim)
Smooth finish. When I finish a book, game or show, show one "Boss defeated" screen with the loot. The next item from that moment's Up next queue is already started as the new boss. If the queue is empty, offer one tap to add something. At bedtime, just say "Saved. Goodnight" and start nothing.
**Batches:** B17 | **Status:** ACCEPTED (B17, 2026-12-02, 9.8/10, build 169) | **Evidence:** reports/B17.md §4–§5, B17-closeout.md, B17-final-closeout.md (one finish transaction + promotion, atomic online; recoverable Boss defeated screen with earned loot; one-tap Add; bedtime "Saved. Goodnight." + next-day recap and promotion; D60)

## O02 — Original idea (verbatim)
Smarter scroll pop-up. Remember the time of each pop-up and whether I actually read, watched or logged progress in the next 15 minutes. Use that to pick the best suggestion and time. Show me the success rate in Stats.
**Batches:** B23 | **Status:** ACCEPTED (B23, 2026-12-06, 9.3/10, final build 223) | **Evidence:** reports/B23.md (phone-only pop-up history D78, outcome within 15 minutes derived from logs D79, learning manga vs best fit per part of day + Stats card with denominator D80; ScrollLearningTest, emulator test_b23)

## O03 — Original idea (verbatim)
Smarter "What now?" and weekly recap. Learn when I usually do each hobby and which titles I finish or stall on. "What now?" suggests the best fit for right now. The Sunday recap shows highlights, my best moment of the week and one small goal for next week. All data stays on my phone and in my own sync.
**Batches:** B22, B24 | **Status:** ACCEPTED (B22 What now part ACCEPTED 2026-12-06, 9.4/10, build 218; B24 Sunday recap ACCEPTED 2026-12-06, 9.4/10, build 226) | **Evidence:** reports/B22.md (adaptive What now: habit, time, mood, momentum, almost done, gentle return, reasons; local only); reports/B24.md (Sunday recap: highlights, best moment, one optional small goal kept only on the phone)

## O04 — Original idea (verbatim)
Web version. Bring the holo stickers (one big book), the painted hero scene and the Continue button to the website, and keep it in sync with the phone.
**Batches:** B33, B45 | **Status:** NOT STARTED | **Evidence:** Pending

## O05 — Original idea (verbatim)
Smooth everyday animations. Opening an item grows its card smoothly into the detail screen. Add soft screen transitions, a gentle fade or slide for lists, smooth progress bars and the predictive back gesture. Keep everything short (under 300 ms), never slow, and off when Android's "Remove animations" is on.
**Batches:** B16, B33 | **Status:** IN PROGRESS | **Evidence:** B16 ACCEPTED 2026-12-02 (≤ 300 ms transitions, list moves, smooth bars, predictive back, off with Remove animations; reports/B15-B16.md). **Remaining (B33):** the card growing into the detail screen as a true shared-element transition

## O06 — Original idea (verbatim)
More fun moments. A level-up with my painted Monk glowing, the house visibly upgrading (old house fades into the new one), and a new weapon flying into his fist. Visual only, and calm at night and in the car.
**Batches:** B16 | **Status:** ACCEPTED 2026-12-02 (B16 9.2/10) | **Evidence:** build 162, reports/B15-B16.md

## O07 — Original idea (verbatim)
Display settings. A new "Appearance" section in Settings: card size (Compact, Normal or Large), text size, show or hide cover art, animations (Full, Reduced or Off), holo shine strength (Off, Soft or Full), a few cozy accent colours, and which tab opens first. Show a live preview, and save the choices in the backup and sync.
**Batches:** B02, B11, B12 | **Status:** IN PROGRESS | **Evidence:** B02b part ACCEPTED (extras for appearance); B12 ACCEPTED 2026-12-02 (9.8/10): Settings › Appearance with live preview, reset, backup (extras.ui) and sync (prefs.ui) — reports/B12-B14.md, review pending
**Revised batches (2026-11-30):** B02b, B11, B12 (original mapping kept above for traceability)

## O08 — Original idea (verbatim)
Widget themes. Pick from a few widget looks (for example Cozy dark, Glass, Minimal, Cover art) and sizes, chosen when adding the widget or in Settings.
**Batches:** B46 | **Status:** NOT STARTED | **Evidence:** Pending

## O09 — Original idea (verbatim)
Hero-only widget. A small widget with just my painted Monk and his house, with the sky following the time of day. Tapping it opens the Hero tab.
**Batches:** B46 | **Status:** NOT STARTED | **Evidence:** Pending

## O10 — Original idea (verbatim)
Daily first-win boost. My first log of the day gives a small bonus (extra XP or gold) and a short "First win!" moment. It fits within the daily limit of 3 surprises and stays calm at night and in the car.
**Batches:** B31 | **Status:** NOT STARTED | **Evidence:** B03a groundwork: daily cap of 3 incl. pity (reports/B03a.md)

## O11 — Original idea (verbatim)
Trophy room. A collection screen with every defeated boss as a cover, with the finish date, time spent and loot, sorted by date or type. Tapping one shows its story.
**Batches:** B38, B39 | **Status:** NOT STARTED | **Evidence:** Pending

## O12 — Original idea (verbatim)
Home screen order. Drag the moments into the order I like, and hide ones I don't use. The Continue bar still shows the best pick for right now.
**Batches:** B13 | **Status:** IN PROGRESS | **Evidence:** B13 ACCEPTED 2026-12-02 (9.8/10): drag/move order, Smart vs Your order, hide/show; Continue still picks the best visible moment — reports/B12-B14.md, review pending

## O13 — Original idea (verbatim)
Ratings and notes. After finishing something, give it 1 to 5 stars, a short note and an optional favourite quote. Show them in the Trophy room.
**Batches:** B17, B21, B38 | **Status:** IN PROGRESS (B17 part ACCEPTED 2026-12-02; remaining scope in B21 and B38; B21 part ACCEPTED 2026-12-05, 9.6/10, build 210; Trophy Room in B38) | **Evidence:** reports/B21.md (Caught up shelf for running titles, no false completion, history of every finish with its stars, note and quote), reports/B17.md (stars 1–5, note ≤ 140, quote ≤ 280 on the title; skippable, editable in Detail; synced + backed up; Trophy Room display in B38)

## O14 — Original idea (verbatim)
Time estimates. Show how long a game, book or season takes (HowLongToBeat-style for games, length for books and shows) and my expected finish date at my current pace. Use it for boss HP too.
**Batches:** B20 | **Status:** ACCEPTED (B20 9.7/10, owner phone check of build 196 passed) | **Evidence:** reports/B20.md: lengths with source and confidence for every type (IGDB time to beat with the owner's key, RAWG rough, AniList, TVmaze, page counts; no HowLongToBeat scraping), manual override always wins, confirm-first look-ups, time left by meaning, pace and week-precision finish range, boss HP sized by game lengths with stable runs (D63–D65)

## O15 — Original idea (verbatim)
New episodes and releases. Notify me when a new episode or chapter of something I follow comes out (using Trakt and AniList), and when a wishlist game releases. Respect quiet hours.
**Batches:** B25 | **Status:** ACCEPTED (B25, 9.2/10 with fixes F01–F04, 2026-12-06; final build 228) | **Evidence:** reports/B25.md (AniList anime, TVmaze series instead of Trakt for dates (D86, owner-approved), MangaUpdates manga "reported", Steam / RAWG / IGDB wishlist games; opt-in; one daily digest outside quiet hours and driving; snooze; per-title switch; caught-up titles never moved automatically)

## O16 — Original idea (verbatim)
Wishlist and backlog. A separate "Someday" list apart from Up next, with search, filters (type, length, mood, platform) and a one-tap "move to Up next".
**Batches:** B18 (mood filter: B22) | **Status:** IN PROGRESS (B18 part ACCEPTED 2026-12-03, 9.9/10, build 180; the mood/tag filter ACCEPTED in B22 2026-12-06, 9.4/10, build 218) | **Evidence:** reports/B18.md + B18-closeout.md + B18-final-closeout.md + B18-C03.md (Someday shelf apart from Up next, one-tap "→ Up next", global search, filters type/length/platform/favourites/place)

## O17 — Original idea (verbatim)
Quick add from anywhere. Share a link from Steam, YouTube, a store page, Goodreads or AniList to Hobbies, and it fills in the item automatically. Also a "+" home-screen shortcut.
**Batches:** B19 | **Status:** ACCEPTED 2026-12-03 (9.8/10, build 187; the owner phone retest was not confirmed and is carried into RELEASE_GATE B19) | **Evidence:** reports/B19.md + B19-closeout.md + B19-final-closeout.md

## O18 — Original idea (verbatim)
Year in review and goals. Set yearly goals (for example 20 books, 10 games) with a progress ring, and a beautiful shareable "My year in hobbies" summary in December.
**Batches:** B42 | **Status:** NOT STARTED | **Evidence:** Pending

## O19 — Original idea (verbatim)
Moods and tags. Tag items (cozy, intense, short, comfort rewatch) and let "What now?" ask "What's your mood?" with one tap.
**Batches:** B22 | **Status:** ACCEPTED 2026-12-06 (9.4/10, build 218; owner phone test passed) | **Evidence:** reports/B22.md (tags on titles D74, mood chips D75, Library tag filter)

## O20 — Original idea (verbatim)
Import and export. Import my history from Goodreads, MyAnimeList, Letterboxd or Steam, and export everything to a file, so my data is always mine.
**Batches:** B02, B47 | **Status:** IN PROGRESS | **Evidence:** B02b part implemented: "Save a copy to a file…" exports everything (titles, history, hero, settings) as a sealed v3 file (reports/B02b.md). Imports from other services: B47.
**Revised batches (2026-11-30):** B02b, B47 (original mapping kept above for traceability)

## O21 — Original idea (verbatim)
Always one step away. Show a small "next reward" bar everywhere: "2 chapters to the next loot", "1 episode to level 13". Near-misses keep you going for one more chapter.
**Batches:** B26, B28 | **Status:** NOT STARTED | **Evidence:** Pending

## O22 — Original idea (verbatim)
Seasons. A 6 to 8 week season with a theme (e.g. "Winter of Spira"), its own reward track, a limited sticker set and a season title. Progress on the track only comes from real hobby time. At the end, the season goes into the Trophy room.
**Batches:** B43 | **Status:** NOT STARTED | **Evidence:** Pending

## O23 — Original idea (verbatim)
Quest chains and story. Small story chapters for my Monk that unlock as I finish things: "The Monk leaves his hut…". Every finished book or game reveals the next page, with the painted art.
**Batches:** B28, B29, B40 | **Status:** NOT STARTED | **Evidence:** Pending

## O24 — Original idea (verbatim)
Prestige. At max level, I can "ascend": the level resets, my Monk gets a permanent star, aura or title, and rewards get slightly better. It gives the long game a goal.
**Batches:** B26, B44 | **Status:** NOT STARTED | **Evidence:** Pending

## O25 — Original idea (verbatim)
Companion pet. A small creature that lives in the house, grows when I'm active and gets sleepy (not sad) when I'm not. It can go out to find small gifts while I'm busy with my hobbies.
**Batches:** B41 | **Status:** NOT STARTED | **Evidence:** Pending

## O26 — Original idea (verbatim)
Crafting and upgrades. Turn duplicate stickers and spare loot into upgrade materials, for example to upgrade a weapon by +1 or reroll a sticker. Duplicates then always feel useful.
**Batches:** B32 | **Status:** NOT STARTED | **Evidence:** Pending

## O27 — Original idea (verbatim)
Bestiary of bosses. Each type of boss (books, games, anime) has a family with its own look. Defeating 5 of a family unlocks a title and a bonus, like "Slayer of 5 RPGs".
**Batches:** B30, B38 | **Status:** NOT STARTED | **Evidence:** Pending

## O28 — Original idea (verbatim)
Combos and streak tiers. Doing 2 or 3 different moments in a day gives a combo bonus. Streaks unlock visible tiers (bronze, silver, gold flame) that show on the widget.
**Batches:** B26, B31, B46 | **Status:** NOT STARTED | **Evidence:** B03a groundwork: freeze-protected days shared by all streak displays (reports/B03a.md)

## A01 — Audit recommendation
Independent technical review, evidence, baseline, feature inventory, small batches, no rewrite and final reconciliation.
**Batches:** B01, B10, B49 | **Status:** IN PROGRESS | **Evidence:** B01 accepted 2026-11-30 (reports/B01.md); B02a ACCEPTED 2026-11-30: release gate and Hobbies Test (reports/B02a.md, reports/B02a-followup.md)
**Revised batches (2026-11-30):** B01, B02a, B49 (original mapping kept above for traceability)

## A02 — Audit recommendation
Complete portable backup including preferences, exact restore distinct from sync merge, rotating recovery copies, validation and restore drills.
**Batches:** B02, B47 | **Status:** IN PROGRESS (B02b part ACCEPTED 2026-11-30: owner phone test build 101 + independent review 9.7/10; B47 open) | **Evidence:** reports/B02b.md, reports/B02b-followup.md and reports/B02b-closeout.md: v3 format with settings and seal, consistent snapshots, exact staged restore with commit point, rollback and recovery, checked generations on the phone and in a folder (new files only, content-checked pruning), 43 backup unit tests (94 in total) + emulator restore/recovery drill PASS (builds 94–101). Real Google Drive folder on a phone not yet verified (carried forward, ROADMAP.md). Restore drills as a routine: B47.
**Revised batches (2026-11-30):** B02b, B47 (original mapping kept above for traceability)

## A03 — Audit recommendation
Globally unique IDs, legacy mapping, tombstones, conflict-safe sync and operation-level reconciliation.
**Batches:** B03, B04 | **Status:** IN PROGRESS (B04a ACCEPTED; B04b part ready for review) | **Evidence:** B04a: imported IDs and later local IDs tested, operation IDs for timer/notification/Claude retries, no re-keying (reports/B04a.md §2, §6; test b04a_26). Tombstones and conflict-safe sync: B04b. B04b: durable operation records (phone and server), outbox, per-profile change numbers, tombstones with explicit undelete, field merge, one pick per moment on the server, staged atomic replace, tested on an isolated database (reports/B04b.md §3–§7, §13); not deployed. Closeout: operation ids scoped to the save history (stale answers never acknowledged), D44 pause instead of partial sends, sessions only after their title, undone rows never put back by a pull, legacy direct writes gated after a replacement, guarded rollback (reports/B04b-closeout.md §1)
**Revised batches (2026-11-30):** B04a, B04b (original mapping kept above for traceability)

## A04 — Audit recommendation
Unified activity contract across manual, timers, widgets, Android/web, AI and integrations; atomic/idempotent logging; e-book +5% discrepancy and queue parity.
**Batches:** B05, B45 | **Status:** IN PROGRESS (B04a ready for review) | **Evidence:** B04a: one progression contract (reports/B04a.md §3), e-book +5% = 20 min everywhere, distinct-moment goal, finish/queue parity, atomic title+log, duplicate/Undo safeguards, 61 shared golden cases run on phone, web and Claude in CI (§5); widgets and integrations use the same phone path
**Revised batches (2026-11-30):** B04a, B45 (original mapping kept above for traceability)

## A05 — Audit recommendation
Reward ledger and consistent undo, stable XP and historical claims, explicit corrections and import policy.
**Batches:** B06, B08 | **Status:** IN PROGRESS (B03a ready for review) | **Evidence:** B03a: stable XP book, level floor, corrections/undo/delete policy, claimed IDs kept, level-floor note D30 (reports/B03a.md §6.3, B03a-followup.md; tests t06–t08, c07); ledger deferred (D20); import policy B04a; B04a: Undo never overwrites a newer change, undo/redo never rerolls (reports/B04a.md §6–§7)
**Revised batches (2026-11-30):** B03a, B04a (original mapping kept above for traceability)

## A06 — Audit recommendation
Consistent calendar/game-day/bedtime definitions, DST, historical quest snapshots, surprise cap vs pity, recoverable penalties.
**Batches:** B07, B08, B31 | **Status:** IN PROGRESS (B03a ready for review) | **Evidence:** B03a: fixed quest sets and golden days, cap of 3 incl. pity with owed pity (reports/B03a.md §6.4–6.5, tests t09–t15; undo/redo one roll, pending rewards at migration, boundary tests c02, c05, c06 in B03a-followup.md); B03b: one day rule, DST, travel and shared phone/web/Claude cases (reports/B03b.md §3–§8), ACCEPTED 2026-12-01 (review 9.8/10)
**Revised batches (2026-11-30):** B03b, B03a, B31 (original mapping kept above for traceability)

## A07 — Audit recommendation
Hero sync numeric regression, clear historic error vs current success, privacy-safe diagnostics, scoped AI access, pairing rate limiting, credential masking and secret hygiene.
**Batches:** B04, B09 | **Status:** ACCEPTED for Phase 1 (B04b accepted 9.8/10; B05a accepted 2026-12-01, 9.8/10, SEC-01 fixed; remaining staging/deploy checks tracked in RELEASE_GATE) | **Evidence:** B05a (reports/B05a.md): secret hygiene (production key only in CI secrets, fail-closed signing, pinned certificate, CI fail-closed step); privacy-safe diagnostics (error texts redacted by system/Redact.kt, RedactTest; status sends no car Bluetooth name; emulator "B05a secrets and logs"); credential masking (RAWG key shown as dots and moved out of Google device backup, PrivacyRulesTest); scoped AI access (connector user filter always applied, encoded queries, secret format check; every hobbies_* function refuses another account and anon, sync-db "B05a" x4); pairing (analysis §5.6; rate limit tracked in RELEASE_GATE). B04b: hero 64-bit seed never through JS numbers and kept digit for digit through the server and back (sync-db "34", SyncEngineDbTest b04b_6, HeroSyncTest, emulator); last good sync shown apart from the latest error; unreadable rows counted, shown and retried (b04b_rowsThatCantBeReadAreCountedAndFetchedAgain); hero written by the web refused with a visible note (reports/B04b.md §6, §13). Privacy, AI scope, pairing limits and credentials: B05a
**Revised batches (2026-11-30):** B04b, B05a (original mapping kept above for traceability)

## A08 — Audit recommendation
CI gates, legacy save fixtures, migration and regression tests, performance/battery/accessibility measurement, safe releases, domain-focused refactor.
**Batches:** B10, B48, B49 | **Status:** IN PROGRESS | **Evidence:** B02a ACCEPTED 2026-11-30: CI test gate proven by failing-test probe; package, certificate and test-app manifest checks; fixture save; emulator smoke and update test (reports/B02a-followup.md). P4-02 (ACCEPTED 2026-12-07, 9.6/10, Hobbies Test 231): pinned synthetic fixtures, evidence register (evidence/EVIDENCE.md), direct Room 2→7 and backup 1–11 legacy tests, strict exact + settled restore checks, hook guard (reports/P4-02.md)
**Revised batches (2026-11-30):** B02a, B48, B49 (original mapping kept above for traceability)

## A09 — Audit recommendation
Preserve cozy visual identity, existing palette, selective fantasy typography and ornament, readable contrast, spacing, 48dp controls and accessible design.
**Batches:** B11, B12 | **Status:** IN PROGRESS | **Evidence:** B11 ACCEPTED; B12: accents keep AA contrast, 48 dp choice chips (reports/B12-B14.md)

## A10 — Audit recommendation
Compact/Normal/Large home cards, adjustable content density, hero art remains on Hero, contextual moment ordering/visibility and sensible defaults.
**Batches:** B12, B13 | **Status:** IN PROGRESS | **Evidence:** B12 Compact/Normal/Large cards, B13 contextual order and visibility, defaults = classic look (reports/B12-B14.md); closeout 2026-12-02: buttons stack when narrow, small Large header without art (reports/B12-B14-closeout.md)

## A11 — Audit recommendation
Progress clarity: current season vs series, unknown vs zero, time and completion estimates, stable boss HP.
**Batches:** B13, B20 | **Status:** ACCEPTED (B20 9.7/10, owner phone check of build 196 passed) | **Evidence:** B13 ProgressView: season vs series, unknown vs zero, playtime for unknown games (reports/B12-B14.md); closeout: "This season (S2)" vs "Whole series" labels, incomplete season counts never invent a total (reports/B12-B14-closeout.md); B20: time and completion estimates, unknown never 0, pace with honest "not enough history", stable boss HP per run (D64; no HP back, no duplicate loot) (reports/B20.md)

## A12 — Audit recommendation
Compact, non-overlapping, optional Continue bar, redundant-card avoidance, timer accessibility and persistent one-tap actions.
**Batches:** B14 | **Status:** IN PROGRESS | **Evidence:** B14 ACCEPTED 2026-12-02 (9.6/10): solid non-overlapping 64/48 dp bar, collapse, hide for today, per-screen, redundancy rule, timer always reachable (reports/B12-B14.md), review pending

## A13 — Audit recommendation
Discoverable Hero features and collection destination, settings gear proposal, preserve existing destinations, six moments and art; settings categorized in B11.
**Batches:** B15, B33 | **Status:** IN PROGRESS | **Evidence:** B15 build 158: Hero tiles with counts, sticker book visible, break secondary; D58 keeps the Settings tab (reports/B15-B16.md)

## A14 — Audit recommendation
Short shared transitions, card-to-detail, list and progress motion, predictive back, rare skippable celebrations, house/weapon/level visuals, optional audio/haptics, motion/quiet/car safeguards.
**Batches:** B16 | **Status:** ACCEPTED 2026-12-02 (B16 9.2/10) | **Evidence:** build 162, reports/B15-B16.md

## A15 — Audit recommendation
Single completion/loot screen, optional later rating, queue promotion without launch, bedtime safe behavior; no duplicate claims.
**Batches:** B17 | **Status:** ACCEPTED (B17, 2026-12-02, 9.8/10, build 169) | **Evidence:** reports/B17.md + B17-closeout.md + B17-final-closeout.md (single loot screen, optional later rating, promotion without launch, bedtime-safe, claim IDs unchanged, rewards shown once)

## A16 — Audit recommendation
Global library search, grid/list, favorites, tags/filters, actionable queue vs someday, paused/abandoned distinction, reread/replay and caught-up status.
**Batches:** B18, B21 | **Status:** IN PROGRESS (B18 part ACCEPTED 2026-12-03, 9.9/10, build 180; reread/replay and caught-up ACCEPTED in B21 2026-12-05, 9.6/10, build 210; tags ACCEPTED in B22 2026-12-06, 9.4/10) | **Evidence:** reports/B21.md (Caught up, replay runs, immutable completion records, retention), reports/B18.md + closeouts (global search, List/Compact/Cover grid, favourites, filters and sorts, Someday vs actionable queue, Paused vs Abandoned, accessible drag reorder)

## A17 — Audit recommendation
Share-link metadata and quick add, safe manual fallback; interoperable import/export and preview/dedupe.
**Batches:** B19, B47 | **Status:** IN PROGRESS (B19 part ACCEPTED 2026-12-03, 9.8/10, build 187; import/export B47) | **Evidence:** reports/B19.md + B19-closeout.md + B19-final-closeout.md

## A18 — Audit recommendation
Contextual recommendation with time/mood/energy proxy (optional, self-reported), explain suggestions, learn time and outcomes, retain instant action and local privacy.
**Batches:** B22, B23 | **Status:** ACCEPTED (B22 part ACCEPTED 2026-12-06, 9.4/10, build 218; B23 outcome learning ACCEPTED 2026-12-06, 9.3/10, final build 223) | **Evidence:** reports/B22.md (time/mood/Tired chips, reasons, instant pick, opt-out, nothing stored); reports/B23.md (learns which suggestion and part of day work from pop-up outcomes, phone-only, honest "followed by" wording)

## A19 — Audit recommendation
Honest measured/estimated wellbeing metrics, heatmaps and stats hierarchy, weekly/monthly/yearly review, goals and unified journal.
**Batches:** B24, B39, B42 | **Status:** IN PROGRESS (B24 part ACCEPTED 2026-12-06, 9.4/10, build 226; journal B39, yearly B42) | **Evidence:** reports/B24.md (timed vs estimated hobby time, measured-only scrolling, no causal claims, period switch, labelled accessible heatmap, weekly/monthly recaps)

## A20 — Audit recommendation
Opt-in confirmed/estimated release tracking, no notification overload, quiet hours.
**Batches:** B25 | **Status:** ACCEPTED (B25, 9.2/10 with fixes F01–F04, 2026-12-06; final build 228) | **Evidence:** reports/B25.md (off by default; confirmed / estimated / no date yet / reported labels; at most one digest a day, stable release ids, silent first check; stale / offline / key / not-found states in the app only)

## A21 — Audit recommendation
Actual economy and XP simulations, longer-lasting meaningful progression, ascension without lifetime reset, no paid loot or excess currencies.
**Batches:** B26, B44 | **Status:** NOT STARTED | **Evidence:** Pending

## A22 — Audit recommendation
Positive reinforcement, optional Cozy/Adventure/Challenge with reversible penalties, forgiving weekly consistency option, no permanent punishment or forced variety.
**Batches:** B26, B31 | **Status:** IN PROGRESS (B03a part ready for review) | **Evidence:** B03a: freezes protect only later days and the visible streak; wrongly spent freezes given back once (D29 option B; B03a-followup.md; t04, c04)

## A23 — Audit recommendation
Visible hero evolution, class-specific equipment previews, retain older cosmetic appearances, optional stances/aura, long-term gold/gear milestones.
**Batches:** B27, B44 | **Status:** NOT STARTED | **Evidence:** Pending

## A24 — Audit recommendation
House upgrade goals, cosmetic upgrades and trophy displays, library/gallery/garden/observatory or equivalent features without maintenance.
**Batches:** B27, B28, B41 | **Status:** NOT STARTED | **Evidence:** Pending

## A25 — Audit recommendation
Truthful next milestone, player-created goals, adaptive quests, easy/adventure/epic, replace/skip, no required daily chores.
**Batches:** B28, B29 | **Status:** NOT STARTED | **Evidence:** Pending

## A26 — Audit recommendation
Titles remain bosses, family art and tiers, milestone bosses, completion compendium, optional variety effects only if any hobby remains viable; no manual combat.
**Batches:** B30 | **Status:** NOT STARTED | **Evidence:** Pending

## A27 — Audit recommendation
First win, variety combo, visible streak tiers and consistent daily reward eligibility.
**Batches:** B31 | **Status:** IN PROGRESS (B03a part ready for review) | **Evidence:** B03a: consistent daily reward eligibility (cap incl. pity, surprises rolled once); first win, combo, tiers → B31

## A28 — Audit recommendation
Duplicate gold/refund reconciliation, crafting and deterministic missing-card paths, no extra currency by default, protect rare achievement eligibility.
**Batches:** B32, B36 | **Status:** NOT STARTED | **Evidence:** Pending

## A29 — Audit recommendation
One premium sticker book with franchise views, filters, full screen, consistent ornate artwork, rarity-specific shape/foil/colors, tilt/touch fallback and accessible presentation.
**Batches:** B33 | **Status:** NOT STARTED | **Evidence:** Pending

## A30 — Audit recommendation
Acquisition history, reward source/odds transparency, accurate legacy unknown dates, preserve ownership and current drop rules until approved.
**Batches:** B34 | **Status:** NOT STARTED | **Evidence:** Pending

## A31 — Audit recommendation
Favorites and display cabinet, spoiler-safe silhouettes and opt-in reveal, notification/widget safety.
**Batches:** B35 | **Status:** NOT STARTED | **Evidence:** Pending

## A32 — Audit recommendation
Importable ZIP collection packs with stable IDs, versioning, spoiler metadata, safe validation and backup/sync.
**Batches:** B37 | **Status:** NOT STARTED | **Evidence:** Pending

## A33 — Audit recommendation
Trophy Room merged with Hall of Fame, completion cover/date/time/loot/rating/note/quote, favorite media museum, history and replay records.
**Batches:** B38, B39 | **Status:** NOT STARTED | **Evidence:** Pending

## A34 — Audit recommendation
Illustrated Monk story and world map, regions, reusable guardian art, progression through existing hobbies not new chores.
**Batches:** B40 | **Status:** NOT STARTED | **Evidence:** Pending

## A35 — Audit recommendation
Companion pet, optional evolution and gifts, sleepy rather than sad, personalized home as a memory gallery.
**Batches:** B41 | **Status:** NOT STARTED | **Evidence:** Pending

## A36 — Audit recommendation
Annual goals, meaningful yearly recap with privacy-conscious share, actual vs estimated statistics.
**Batches:** B42 | **Status:** NOT STARTED | **Evidence:** Pending

## A37 — Audit recommendation
Optional 6–8 week themed seasons with archived/replayable rewards and no permanently missable content.
**Batches:** B43 | **Status:** NOT STARTED | **Evidence:** Pending

## A38 — Audit recommendation
Web painted hero, holo book, Continue, parity for progress/finish and applicable features; responsive and accessible.
**Batches:** B45 | **Status:** NOT STARTED | **Evidence:** Pending

## A39 — Audit recommendation
Widget themes, hero-only scene, time-of-day sky, compact sizes, per-widget configuration, update/memory budgets.
**Batches:** B46 | **Status:** NOT STARTED | **Evidence:** Pending

## A40 — Audit recommendation
Profile artwork, startup, background services, scroll detection, sync, battery, storage and large histories; one-handed and accessibility tests.
**Batches:** B48 | **Status:** NOT STARTED | **Evidence:** Pending

## A41 — Audit recommendation
Final consumer experience: durable memories, emotional attachment and long-term motivation; assess all dimensions without unsupported scores or runtime claims.
**Batches:** B49 | **Status:** NOT STARTED | **Evidence:** Pending

## A42 — Audit recommendation
Hobby mastery: expose existing hobby-specific attributes as mastery progress, titles and milestones; avoid duplicate progression systems.
**Batches:** B26, B30 | **Status:** NOT STARTED | **Evidence:** Pending

## A43 — Audit recommendation
Weekly consistency option, no punishment for life interruptions; retain daily streak option and recovery.
**Batches:** B07, B26 | **Status:** IN PROGRESS | **Evidence:** B03b: the rule change never shrinks an earned streak and keeps freezes and break days (reports/B03b.md §5–§6; n07–n10); optional weekly consistency measure stays with B26
**Revised batches (2026-11-30):** B03b, B26 (original mapping kept above for traceability)

## A44 — Audit recommendation
Fast interactions: one-tap log/continue, find title within three interactions, open collection within two, timer start/stop within two, immediate undo; measure startup goal under two seconds on representative modern device, not a guarantee.
**Batches:** B11, B13, B15, B48 | **Status:** IN PROGRESS | **Evidence:** B11 ACCEPTED (two-tap settings); B13 one-tap +1 on every card size and in the Continue bar (reports/B12-B14.md); B15 sticker book in 2 taps (Hero tile) or 1 deep link (reports/B15-B16.md)

## A45 — Audit recommendation
Respect personal-use scope, existing integrations and artwork; if distributing publicly verify IP/licensing, provider terms and privacy disclosures separately.
**Batches:** B01, B09, B48, B49 | **Status:** IN PROGRESS | **Evidence:** B01 accepted 2026-11-30; owner decision Q6: personal use only, public release out of scope. B05a: signing continuity kept (same production certificate, pinned in CI; key moved to secrets without changing identity); historical credential exposure assessed (reports/B05a.md §6); public distribution would need the history decision there first. B05a ACCEPTED 2026-12-01 (9.8/10), D47–D49 approved; still IN PROGRESS for B48/B49
**Revised batches (2026-11-30):** B01, B05a, B48, B49 (original mapping kept above for traceability)

## v1.1 destinations (2026-12-07)
All 73 requirements (O01–O28, A01–A45) keep their text, batches, status and evidence above. Their Master Kit v1.1 destinations are listed in [v1.1/CROSSWALK.csv](v1.1/CROSSWALK.csv) (kind `requirement`). Status and evidence keep being updated here; the batch that delivers them is authorized only through [EXECUTION_ORDER.md](EXECUTION_ORDER.md).
