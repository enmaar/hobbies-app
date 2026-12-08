Review P4-04 (Metadata, connected apps and honest recommendation ranking, RISKY) for Hobbies v1.1. Repository enmaar/hobbies-app, branch claude/project-thread-y9hwmq (from integration 6555ae3), final code 6014b40 = Hobbies Test 249. Report: master-kit/reports/P4-04.md; owner-approved design (D111–D117): master-kit/reports/P4-04_design.md; the code diff is attached. Internal review (D110): three rounds plus a verification, final 9.4 / 9.2.

Please check:
1. D112 (DEF-22): can an ambiguous title ever be saved without the person's tap (share, paste, Find cover & info, edit, type change, look-up race, offline re-search, the save transaction, the background fill-in Repository.enrich)? Is QuickAddRules.differentWorks (same source + different ids = different works except Google Books; else creators; else years) the right balance between wrong auto-picks and needless questions?
2. D114/D113: is the Twitch secret now only in POST bodies everywhere (Lengths and ReleaseSources), never in an address, log or text? Is the Check key wording honest? Is every title search on HttpFetch?
3. D115: do look-up counts only fill in where you entered none; no claim for ongoing shows or LOW/missing game lengths; nothing reward-related reads it (rule 5)?
4. D116: does a re-created scroll card replay exactly its first suggestion without recording twice; is the ineligible/night fallback right; is the in-memory trace harmless?
5. D117: are future logs left out of every period view in scope (Week/Month/Year/All, week view and goal, Sunday and monthly recaps, bars, heatmap)? Is deferring the TODAY line (it feeds streak/daily goal) acceptable?
6. D111: overview status rules and the fold behaviour.
7. Tests: failing-first per sub-scope and per correction round, executed unit counts vs static, the emulator run (update from Test 244, P4-04 checks incl. CARD_REPLAYED_SAME, core set). Are the three changed LinkLookupTest assertions justified by D112, not weakened?

Apply D73 and the v1.1 safeguard (no acceptance with an open data-loss, corruption, update, restore, signing, privacy, security or financial failure). Give a score, findings by severity, and accept / accept with fixes / closeout.
