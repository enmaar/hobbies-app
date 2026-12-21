# P8-W1-B1a Sanctuary Home (Phase 8, master slice B1a, LOW-RISK, look only, D788)

**Authorization:** owner card "Approve Sanctuary Home" 2026-12-20 17:07 UTC (thread "Plan the Floating Sanctuary redesign"; look card `card1_sanctuary_home.png`, plan doc "Floating Sanctuary implementation plan"). Final art direction: Floating Sanctuary (A) + Chronicle of Battles (B) + Celestial Observatory (C), owner 2026-12-20. This slice only; B2a (hit feedback) needs its own approval.
**Risk:** LOW-RISK. No saved field, preference, ID, migration, backup, sync, money, reward, eligibility, Undo or timing change. Every value shown comes from existing state (`rememberHomeBoss`, the snapshot, Settings).

## What changed
1. **Window to the world** (`HomeWindow.kt`): the existing valley sky for the time of day (dawn/day/dusk/night) through the owner's painted window frame (art request R1, delivered 2026-12-20: arch, ivy, lantern, violet cloth on the sill; bundled 1440×720 WebP with a transparent centre). Full-bleed, behind the status bar (D57) with a soft shade only behind the status icons. 2:1 at full width (205 dp at 411 dp), smaller for 1.3× text, 360 dp and Compact/Large; **no window** at ≥ 1.8× text, in landscape and on short phones (under 660 dp of app height, e.g. 360 × 640: the boss strip keeps its place above the dock). Decorative (hidden from TalkBack). Empty sill (no figure). Art slots: `home/sanctuary_view_<sky>.webp` (R2, not delivered) replaces the sky; without the frame (or a frame without transparency, D318) a plain drawn arch is drawn. Decoded once off the main thread and kept for the process (no flash on return).
2. **Today + "1/2 moments ›"**: the fraction (same `momentsToday`/daily goal) is a chip and the one tap target for today's details: streak + tier, safe-until / day reset, freeze used, all-time hobby time ("all time"). The scrolling comparison stays visible. TalkBack reads "N of M moments done today" once (button, details shown/hidden).
3. **Boss on the first view** (`HomeBossStrip`, `BossUi.kt`): portrait, creature name (without the title), tier stars + name + kind, real "2,400 / 6,000 HP" (grouped digits, tabular), a labelled coral #FF989B bar, the stage line ("(preview)" kept). **Inside the top pick's panel** when the Home boss is that title's boss (item ids compared; any density), else **its own strip right under the panel** labelled "Boss · <real title> (<moment>)". Unknown length: the honest "Length unknown · won on the finish", no bar. No boss: no slot. Tap = the same `BossOverview`. The old slim row after the moments is gone (no second boss). No hit animation (B2a).
4. **Boss art slot** (art request R3, delivered 2026-12-20): `assets/boss/boss_<kind>_<1..4>.webp`, first kind Ink Wyrm (pristine, damaged, critical, defeated), refused without transparency (D318), decoded at half size off the main thread. Order: owner's paid import → bundled → Hobbies Test lab mock → title cover with damage tint. Other 23 kinds keep the fallback.
5. **"Other moments" with "What now?" beside it** (same sheet; it stands alone when Home shows one moment). The due ritual card sits just above this row (same item, no empty gap). Rows, dock, Up next and every handler unchanged.

## Deviations (stated for the Art Director)
- Window ≈ 18–20 % of a 411×915 dp screen (not 22 %): the frame keeps its 2:1 painted shape; "Today" sits just under the sill, not over it, so the words never sit on the bright lantern light.
- Boss strip is stacked under the title in every width (reference A's side-by-side only fits short titles); one layout = no squeezed long titles.
- Window collapses at ≥ 1.8× text (brief: shrink first, then collapse).
- The empty-day encouragement lines ("Today is saved. Nice.", "Swap a scroll for a story today.") are gone with the always-visible line; the details keep every fact.
- Before a fight exists (encounters off) the name reads "<tier> boss" and TalkBack never says "Boss Boss".

## Evidence
- Unit tests: full `testDebugUnitTest` green locally on the final code (new `P8SanctuaryHomeTest`: window size rules incl. collapse, frame 2:1 rule, source labels, grouped HP, spoken line, unknown length, art slot names).
- Emulator: targeted run `[smoke-only:W1-SANCT,W1-HOME,W1-B1A,P5-07a,P5-02a,B12-B14]` on the head (run id in the PR; code = Hobbies Test 1289, commit 22d8585). New section **W1-SANCT**: a made-up manga with a real Ink Wyrm fight (Hobbies Test hook `test_p8home`, real +1 and reward round), strip on the first view and above the dock (measured from the same dump), real HP and stage in the strip's spoken line, fraction opens the details, What now? on the Other moments row, strip opens the boss view, landscape keeps Today and a +1; cleanup gives the Quick pick back. Adjusted: P5-07a (no scroll), W1-HOME and P5-02a (What now? may be just below the first view; "Today" proves Home), B12-B14 (start-tab check uses "Today").
- Pictures: capture part H (`scripts/p8-capture.sh`, before Hobbies Test 1281, after Hobbies Test 1289), plus after-only H-wyrm, H-today-details, H-wyrm-view, H-wyrm-360t200, H-land.

## Reviews (D110 / D199, LOW-RISK = 1 round)
Two fresh-context reviewers: A 9.1, B 8.8 (no data, sync, ID, privacy or signing risk). Fix list applied: frame and sky kept between visits (no flash, no re-decode; `hasFrame` once per process), refused/failed frame falls back to the drawn arch, half-size boss decode, lifted portrait plane with a soft warm glow (dark ink separates), no window at ≥ 1.8× text, no "Boss Boss", hook `clean` restores the Quick pick after app restarts and removes the made-up fight, smoke compares the strip with the dock's measured top and prints which variant showed, W1-HOME/P5-02a/B12 anchors made layout-proof, boss name on the 18 sp section style, 8 dp rhythm, stronger status-bar shade. R1–R6: not affected (no data paths in main code). Verification of the fix round by a fresh reviewer: 9.0 (all must-fix items fixed; its last small findings also fixed in 1657424: full-size Ink Wyrm in the boss view, sky follows the time of day while Home stays open, a refused frame is remembered, the hook puts the old Quick pick at the queue head, a 24 px dock margin in the smoke check). First emulator run (320 × 640 CI phone, on 1286) found the strip 10 px under the dock and two script swipes with fixed coordinates: fixed in 22d8585 (no window under 660 dp app height; swipes follow the screen size; landscape +1 may be one scroll down on a 320 dp tall screen). The capture script now clears a system "isn't responding" dialog before each picture (it covered the first after-set).

## Deferred
- Large density with a banner can push the in-panel boss below the dock (reachable by normal scrolling; "where practical").
- Status-bar legibility checked on the captured sky only; dawn/day check on the phone.
- The due ritual card now sits after Welcome/next reward/Habits/village (still above Other moments).

## Round 2 (Art Director round 1 = ADJUST 7.6; owner card "Approve round 2 fixes" 2026-12-20 21:25 UTC)
Look only, same PR. No saved data, preference, rule, progression or reward change; top pick, order, timer, Home boss, identity and HP come from the same sources.
- **F07/F11 one boss picture**: one loader per (title id, creature kind, stage, size, import revision): the owner's paid import, else the bundled painting, else the title's cover with the damage tint; a neutral tile while it loads. The Hobbies Test lab mock (lantern figure) no longer appears as a boss portrait (it stays on the lab pages). The first frame is a cached match only: a bundled painting is shown at once only when the kind is known to have no paid picture, a kind known to have no art starts on the cover. Never another boss's picture.
- **F02/F01 sizes**: window base 17 % of screen height, ×0.75 (text > 1.0), ×0.6 (text > 1.3), ×0.85 (≤ 360 dp), ×0.88 Compact, ×0.8 Large, floor 88, capped at 42 % of the width with the frame. Drawn (status bar 24 dp): 411 dp 172, 360×800 139, Compact 160, Large 148, 1.3× 140; collapse unchanged (≥ 1.8×, landscape, < 660 dp). Focus panel 12/8 dp gaps, cover 76×104, actions 2 dp lower gap; Home spacing 10 dp.
- **F03/F09 strip**: a row (76 dp portrait, 56 dp at text > 1.3×): name, then "Title · Moment" (no "Boss ·"), HP + tier, bar, stage; at big text name, HP and its bar come first. HP never truncated. Empty HP track slightly clearer (0x33 white). Dock: a running title may use 2 lines (compact dock 1).
- **F08**: opening today's details folds the window away (not saved), so the timer dock and the boss stay put. The chip moves up when the window folds (taste item for the Art Director).
- **F10**: order = window/Today, focus, boss, due ritual + Other moments/What now, the other moments, hidden row, then the optional cards (Welcome back, next reward, Habits, village). P6-10 described Welcome back "under What now"; it still is, now after the moments (F10 asks for this order; Welcome back is off by default).
- **F04**: lore "A Elite-sized" shows as "An Elite-sized" (display only, `loreArticle`; saved text unchanged).
- **F05/F06**: still open (R2 sky views, 23 more boss kinds × 4).
- Hobbies Test hook `test_p8home oni`: a second made-up manga with a Paper Oni fight (no art: cover fallback) for the identity-switch evidence; `clean` removes both.
- Reviews (LOW-RISK, 1 round): A 9.3, B 9.2; minor fixes applied (no painting-to-paid swap, known-missing art starts on the cover, bundled cache 8, HP bar beside HP at big text, capture script stops timers and never presses Back after a missed tap).
- Deferred: at 1.5× text the window draws 117 dp (below the 1.3× band; no window from 1.8×).

## Round 3 (Art Director round 2 = ADJUST 8.2; owner card "Approve round 3 fixes" 2026-12-20 22:58 UTC)
Code 2c73a24 = Hobbies Test 1295. LOW-RISK, presentation only (no save, sync, IDs, progression, boss choice, Undo or timer change).
- F13: the Home progress line is plain text, so the position and "Next" change together after +1 (the rolling number lagged: "33 · next 35").
- F15: series focus card: "S2 · Episode 3 of 8", "Next · S2 E4", "1 of 2 tonight", one bar; the whole series and season caption stay on the title page. TalkBack still hears the full words.
- F01/F08: the Sanctuary window folds while a timer runs on phones 360 dp wide or less (resting sizes unchanged).
- F14: the boss view dialog has no window animation when the motion level is Off (app Motion Off or Android "Remove animations"); Full, Reduced, car and bedtime keep the short system fade; battery saver doesn't change the motion level.
- Capture: exact car Up next (inside the safe area, destination "Now & up next" checked, fingerprint before/after), Add next + Back (fingerprint), +1/Undo twice (fingerprint), unknown-length boss, empty Home (no hero = no boss slot), 360 dp Today open/closed with timers, 1.3x/2x with the Wyrm, motion matrix with Android scales saved and restored.
- Reviews (1 round, LOW-RISK): 8.0 / 8.6 on the first diff; all findings that could give false evidence or leave state behind were fixed (car-queue check needed a queue-only marker, car mode was not cleared after a restart, +1 +1 Undo Undo left a net +1, empty fingerprints counted as equal) plus TalkBack full words; the rest is in DEFERRED.
- Registered only: F16 (What now), F17 (Undo lane, B2a).

## B1b Home visual fidelity pass (owner card "Approve B1b look" 2026-12-21 04:06 UTC = D789)
Final code 1bd0d12 = Hobbies Test 1302. LOW-RISK, presentation only: no saved data, preference, rule, sync, IDs, reward or progression change. Light check per D790 (build + unit tests + capture of the changed screen).
- Tokens: warm Sanctuary planes and ink app-wide (one shared set, so tabs never flash), default accent lavender #CE9AF5 (stored by name, so no saved value moves); all text pairs AA (lowest Faint on Sheet 6.5:1; dark text on every accent 7.9:1 or more).
- Type: bundled Lora (SIL OFL 1.1, unchanged variable font, licence in `assets/licenses/lora_ofl.txt`) for "Today" (31 sp bold) and "Other moments" (21 sp semibold); focus title 22 sp bold sans, row title 17.5, progress 15.5, meta 13, dock 19.
- Focus panel: cover 64x88, mark + title + app button, one progress line ("Chapter 42 of 200 · Next 43"; shows keep two short lines), a track without caption (unknown length is spoken and on the title page), Up next under the title. Measured on 1299 (411 dp, same synthetic save): 241 -> 165 dp (-32%).
- Boss in panel: no visible "Boss of this title" (TalkBack still says "of this title"); 20 sp name, gold stars, real HP; a separate strip keeps its title and moment.
- Resting dock [Timer] [+1 unit] [More]: bound to the focus title by id (`AppState.homeFocusItemId`, `ContinueBar.restDock`); names the title once the panel scrolls away; the panel keeps its own +1 and timer whenever the dock is off, hidden for today, one line, cramped (1.3x text, landscape), under the keyboard, or Bedtime is done for tonight (moon bar kept). Running dock unchanged apart from the Save type.
- Rows: full-width title, position, then "Up next · title ›" with +1 and ⋮ on the same 48 dp line; hairline separators; no row track.
- Tabs on the canvas with one hairline and a softer lavender pill; a see-through shade under the status bar only once Home scrolls (D57 kept).
- Reviews (LOW-RISK, 1 round): A 8.8, B 9.2. Fixed: bedtime moon bar (A1), timer edge Outline + TalkBack title (B1/B2), unknown length spoken once (A7/B3), named +1 label on two lines (B4), capture tap_safe (A8), smoke label (B6), new smoke section W1-B1B (A2). Others in DEFERRED (P8-B1b rows).
- Last wider targeted run (c7aec3a, before D790): W1-B1B, W1-HOME, B12-B14, P5-07a, P5-02a, P6-05, P6-10, P7-02 green; W1-SANCT "What now beside Other moments" failed at 320 dp (heading wrapped; fixed to 21 sp in 8f396b6); W1-B1A "Up next opens Now & up next" failed once on the 320x640 emulator while the 411 dp captures open the queue from both the panel and a row: re-checked in the full run after the redesigns (DEFERRED).

## B1b Round 2 (Art Director B1b = ADJUST 8.1; owner card "Approve Round 2 look" 2026-12-21 09:53 UTC = D791)

- F01 the resting dock names the focus title as soon as its real on-screen bounds are under the status bar + 12 dp shade, cut by the list edge or gone (`CardInfo.onTitleSeen`, `AppState.focusTitleReadable`); TalkBack text unchanged. F02 rows: +1 and ⋮ beside the current title and progress, Up next / Add next at full width under them. F03 portrait 84 dp free-standing, art scaled to its painted edges, static light; unknown-length HP bar on Home (amends D788). F04 matching Timer / More boxes, outlined icons, soft plane in the existing margin. F05 "· % unknown" dropped from Home rows. F06 one-line menu text.
- Measured on 1310: one-line rows unchanged (129 dp pitch), wrapping titles 151 dp; boss block 88 -> 100 dp.
- Reviewers 9.0 / 8.8 (LOW-RISK, one round); all findings fixed (readable reset on entry, progress wraps at big text, capture verifies the dock label from a Hobbies Test log line, ANR guard on the focused system window only, daytime clock for row shots, fixture cleanup).
- Evidence (D790 light check): unit tests; W1-SANCT + W1-B1B green on 642ac76 and on the merge 19f76ef; capture run 37 on Hobbies Test 1310 (F01 label verified on 4 shots). Missing: the long-title row taps (last row vs the capture's dock margin; fixed in the script), covered by R3-car-queue and R4-plus-other. Undo fingerprint (F17) unchanged, deferred to B2a.
- Merged D801 (PR 281, title-own bosses and pets) on the owner's ask 2026-12-21 11:11 UTC: final build Hobbies Test 1316 (19f76ef).
- AD package: /mnt/project-files/phase8/sanctuary/b1b_r2/ (3 ZIPs + PASTE).

## Owner phone check (short, D165)
1. Home at a glance: window, Today, your pick, the boss with HP. Does it feel right on the S23 Ultra? (30 sec)
2. Tap "1/2 moments" → details open; tap again → closed. (10 sec)
3. Tap the boss → the boss view; Back. (10 sec)

## B2a: hit reaction and feedback lane (D792, LOW-RISK, look only)

Owner card "Approve B2a look" 2026-12-21 12:37 UTC (look card 6). Hobbies Test 1319 (code e76fd948).

- **Hit** (Home boss strip, Full motion only): local light 0-120 ms, recoil 80-250 ms, ghost HP draining 100-380 ms, "−N HP" figure 100-650 ms. Plays only for a +1 saved on this phone a moment ago while Home shows, on the very fight the strip shows (title, run, segment) and only when its HP went down. Never on Undo, the first look, another boss, a Bedtime title, night, car, Motion Reduced/Off or Android's Remove animations. `BossHit.plays`, `P8B2aHitTest`.
- **Lane** (the app's snackbar, above the dock): line 1 what was saved ("+1 ch · title → Ch 37/120"; "Saved. Goodnight." at bedtime/night; "Saved." while driving), line 2 "−N HP · boss" only when the existing engine shows a real drop of that fight (worked out before/after, at most 400 ms, else line 1 only). Undo ≥ 48 dp, Long duration. Other messages keep their text and colour in the same lane. A newer +1 replaces the older lane at once.
- **Rows over the focus panel on return from Library** (AD closeout item 3): Home rows slide for order changes only once Home has settled (700 ms after its data). To confirm on the capture recording R3-car-queue.
- **F17** (+1 then Undo leaves saved differences): reported, not changed. Code reading: Undo restores the title's changed fields and deletes the log; the sync outbox gets an UNDO operation (or the queued +1 is taken out); the reward round keeps its roll for a redo; a milestone note from the +1 is not taken back. The capture run writes the exact parts and hero fields that differ (`F17,...` lines in the measurements).
- **Reviews** (one round, LOW-RISK): A 8.9, B 8.7 before fixes; all findings fixed except the 700 ms settle heuristic (A7/B6: kept, checked on the recording). Unit tests 2,908 / 0 failures.
