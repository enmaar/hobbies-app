# ChatGPT Phase 6 end audit — prompt

**Use:** the owner pastes this as the first message of a **fresh** ChatGPT chat at the end of Phase 6 (owner rule: new chat
+ handover only at phase end), with `CHATGPT_HANDOVER.md`, `P6_audit_summary.md`, `DEFERRED.md` and the P6-12 report
attached. Diff parts are sent afterwards, a few per message, only when ChatGPT asks for them or for the spot checks in
step 2. Refreshed 2026-12-19 by P6-12b on `integration` `632cc27b`.

---

This is the end-of-phase audit for Phase 6 of my personal Android hobby app "Hobbies" (batches P6-01 to P6-12).
Phase 6 put a fantasy world on top of the reward layer of Phase 5: a story engine with readers and short cinematic
scenes, characters who talk and remember, a celebration reveal for the reward vault, a living village and regions,
a sanctuary and memorial for companions, a museum with a journal and permanent collections, a year in review, and
cosmetic ranks. Media-specific cards (save formats 30–31, switched off) were added alongside. Each batch was already reviewed on its own (two internal reviewers, and one ChatGPT review plus a fix
round for every batch that changed the save file, IDs or sync). Please look at the phase **as a whole**: how the
batches fit together and with Phase 5, not each batch again.

Attached: `CHATGPT_HANDOVER.md` (status and decisions), `P6_audit_summary.md` (batches, save formats, seams,
decisions, evidence), `DEFERRED.md` (everything we chose to postpone) and the P6-12 report (final full test run on one
commit, the seam table, the owner's phone session). I can paste code diffs in parts (index below); ask for the ones
you want.

Please act as an independent senior Android engineer.

1. **Evidence:** is anything in Phase 6 marked done without real evidence (executed unit tests, emulator runs, phone
   tests)? Several Phase 6 parts started as Hobbies Test-only proofs; check that every proof that became a real feature
   has real-feature evidence, and that a retired proof check is covered by its product check.
2. **Seams with Phase 5 (integration rows I03–I09, I12–I14):** the world, museum and story screens must **read** the
   save, never pay rewards by themselves (no walking rewards, no regrant when a scene is drawn, a reveal shows once and
   claims nothing). Check the story canon/spoiler frontier against the readers and the character talk, the vault reveal
   against the vault, unlock events against regions and monuments, and the year review against private habit data.
   Spot checks I suggest: diff parts A (shared contracts changed in Phase 6) and one each of B (story) and D (museum,
   celebration, year review).
3. **Recurring-findings checklist (D319).** Answer **each item** with "checked, safe because …" (name the code or
   test) or "finding: …", for the phase as a whole:

| # | Ask |
|---|---|
| R1 | **Older data wins?** Can restoring an old backup, an online copy, an old-format file or a late/offline log overwrite newer data, lower a counter/ID floor/`…From` stamp, or bring back something deleted? Check in-app restore, sync pull and the first run after update. |
| R2 | **Crash mid-save?** If the app dies between any two writes, is every file either old or new (never half), and do two related files stay consistent? Does a write race a restore? |
| R3 | **Paid or approved twice?** Can a reward, XP, loot, refund or money approval be paid/spent twice (retry, double tap, restore, sync, fold, undo-redo), or taken away from old history? |
| R4 | **Loose import?** Is every imported file, backup, pack or server answer checked strictly (version, size, type, hashes, required fields, unknown values) and refused whole, with the save untouched, when it fails? |
| R5 | **IDs stable?** No re-keying of existing item/log IDs; new IDs follow the existing grammar, survive restore/sync, and never collide across devices. |
| R6 | **Privacy/secrets?** No key, token, real save, personal data or private wording in logs, error texts, backups, reports, fixtures or commits. |

4. **Calm and battery:** does anything in the world, reveal or talk screens draw, animate or pop up while driving, at
   bedtime, with reduced motion or with battery saver on? Does an idle or hidden world stop drawing frames?
5. **Blocking risks:** any open risk of data loss, corruption, a failed update or restore, signing, privacy, security
   or AI spending that should block Phase 7?
6. **Deferred items:** which `DEFERRED.md` entries from Phase 6 must be done **before Phase 7** starts, and which can wait?
7. **Checklist upkeep:** should a row of R1–R6 be added, merged or retired based on what you saw?

Answer with: a verdict (PHASE 6 ACCEPTED / ACCEPTED WITH CONDITIONS / NOT ACCEPTED), a score out of 10, the R1–R6
answers, a short ranked list of findings (severity, batch, why, what to do) and the list of deferred items to do before
Phase 7. Keep it short and concrete.

**Diff parts available** (main code only; tests are listed, not diffed). Phase 6 files are shown **whole** (diffed from
the Phase 4 sign-off, because many landed before the Phase 5 end), every other file shows only its Phase 6 changes:
A = shared contracts changed in Phase 6 (save, backup, ledger, reward round); B = story engine, readers, scenes, talk;
C = world, village, regions, sanctuary; D = celebration, museum, collections, year review, ranks; E = other Phase 6 main
code; F = web/server changes (Phase 7 parity work); G = anything else (early Phase 7, skim only).
Head `632cc27b`. Early Phase 7 work on the same branch shows up in A (format 33 / Room v8 from P7-08), E, F and G: not
Phase 6 scope.

| File | Bytes | Contents (P4 = whole since the Phase 4 sign-off, P5 = Phase 6 changes only) |
|---|---|---|
| A-save-contract-part01.txt | 52,741 | app/schemas/com.hobbies.tracker.data.AppDatabase/8.json [P5]; backup/BackupFormat.kt [P5]; backup/Backups.kt [P5]; backup/RestoreEngine.kt [P5]; data/Ids.kt [P5]; rpg/Cards.kt [P5]; rpg/HeroBook.kt [P5]; rpg/Ledger.kt [P5]; rpg/RewardRound.kt [P5] |
| A-save-contract-part02.txt | 29,951 | rpg/RpgEngine.kt [P5]; rpg/RpgStore.kt [P5]; rpg/StableRewards.kt [P5] |
| A-save-contract-part03.txt | 45,458 | story/Story.kt [P5]; story/StoryBackup.kt [P5]; story/StoryDb.kt [P5] |
| B-story-part01.txt | 49,108 | story/Cinematic.kt [P4]; story/DraftCheck.kt [P4]; story/Memories.kt [P4]; story/MemoriesProof.kt [P5]; story/MemoryTombstones.kt [P5] |
| B-story-part02.txt | 47,133 | story/MockWriter.kt [P4]; story/PaidStoryWriter.kt [P5]; story/Reader.kt [P4]; story/ReaderList.kt [P4]; story/ReaderMarks.kt [P4] |
| B-story-part03.txt | 55,007 | story/SameScene.kt [P5]; story/SceneEvents.kt [P4]; story/SceneTexts.kt [P4]; story/SceneTriggers.kt [P4]; story/StoryDesk.kt [P4]; story/StoryEngine.kt [P4] |
| B-story-part04.txt | 47,656 | story/StoryInputs.kt [P5]; story/StoryModel.kt [P5]; story/StoryPlanner.kt [P4]; story/StoryRules.kt [P5]; story/StoryShadow.kt [P4]; story/StorySwitch.kt [P5]; story/StoryTries.kt [P5] |
| B-story-part05.txt | 31,407 | story/Talk.kt [P4]; story/TalkBank.kt [P4]; story/TalkLive.kt [P4] |
| C-world-part01.txt | 51,459 | app/src/main/assets/world/catalog.json [P4]; rpg/SanctuaryFromSave.kt [P4]; rpg/SanctuaryLayout.kt [P4]; rpg/SanctuaryScene.kt [P4] |
| C-world-part02.txt | 52,152 | rpg/VillageMapScene.kt [P4]; rpg/VillageMotion.kt [P4] |
| C-world-part03.txt | 48,818 | rpg/VillageScene.kt [P4]; world/Regions.kt [P4] |
| C-world-part04.txt | 11,169 | world/World.kt [P4] |
| D-museum-rewards-part01.txt | 50,484 | app/src/main/assets/collections/catalog.json [P4]; data/YearReview.kt [P4]; museum/Collections.kt [P4]; museum/CollectionsPreview.kt [P4] |
| D-museum-rewards-part02.txt | 52,537 | museum/Galleries.kt [P4]; museum/HistoryIndex.kt [P4]; museum/JournalExport.kt [P4]; museum/Museum.kt [P4]; museum/MuseumDemo.kt [P4]; rpg/Ascension.kt [P4]; rpg/AscensionRanks.kt [P4]; rpg/CardPackStore.kt [P5] |
| D-museum-rewards-part03.txt | 49,711 | rpg/Celebrate.kt [P4]; rpg/Celebration.kt [P4]; rpg/CollectionBook.kt [P5]; rpg/Companions.kt [P5]; rpg/Encounters.kt [P5]; rpg/HeroArtAssets.kt [P5]; rpg/HeroIdentity.kt [P5]; rpg/HeroSections.kt [P5] |
| D-museum-rewards-part04.txt | 44,026 | rpg/MediaCards.kt [P5] |
| D-museum-rewards-part05.txt | 25,515 | rpg/MediaLists.kt [P5]; rpg/MediaShelf.kt [P5]; rpg/RevealSteps.kt [P4]; rpg/SceneMotion.kt [P5]; rpg/Wardrobe.kt [P5] |
| E-other-p6-part01.txt | 33,170 | HobbiesApp.kt [P5]; MainActivity.kt [P5]; cloud/CloudRows.kt [P5]; cloud/CloudSync.kt [P5]; cloud/HeroView.kt [P5]; cloud/HttpRemote.kt [P5] |
| E-other-p6-part02.txt | 54,851 | cloud/SyncEngine.kt [P5] (piece 1/2) |
| E-other-p6-part03.txt | 49,748 | cloud/SyncEngine.kt [P5] (piece 2/2); data/Completions.kt [P5]; data/Db.kt [P5]; data/DbMigrationCopy.kt [P5]; data/Model.kt [P5]; data/Repository.kt [P5]; data/Stats.kt [P5]; data/Wellbeing.kt [P5]; generation/CardArt.kt [P5] |
| E-other-p6-part04.txt | 40,441 | generation/GenGateway.kt [P5]; generation/GenWire.kt [P5]; generation/Generation.kt [P5]; generation/HeroCreator.kt [P5]; generation/HttpGenGateway.kt [P5]; generation/MediaJobs.kt [P5] |
| E-other-p6-part05.txt | 27,696 | generation/MediaListJobs.kt [P5] |
| E-other-p6-part06.txt | 37,365 | generation/TextQueue.kt [P5] |
| E-other-p6-part07.txt | 47,010 | generation/TextWire.kt [P5]; rituals/RitualEngine.kt [P4]; rituals/RitualSim.kt [P4]; rituals/RitualStore.kt [P4] |
| E-other-p6-part08.txt | 48,154 | rituals/Rituals.kt [P4]; system/BlockerSwitch.kt [P5]; system/LockScreen.kt [P5]; system/Notifier.kt [P5]; system/QuickActions.kt [P5]; widget/HobbyWidget.kt [P5]; widget/MoreWidgets.kt [P5]; widget/WidgetData.kt [P5] |
| F-web-server-part01.txt | 46,804 | finance/app-gateway.mjs [P5]; finance/gateway.mjs [P5]; finance/lab-p5-picb.mjs [P5]; finance/openai-text.mjs [P5]; finance/png.mjs [P5]; finance/product.mjs [P5] |
| F-web-server-part02.txt | 41,866 | finance/recipes.mjs [P5]; finance/routes.json [P5]; finance/tests/p4-13.test.mjs [P5]; finance/tests/p5-picb.test.mjs [P5] |
| F-web-server-part03.txt | 75,212 | finance/tests/p5-picb2.test.mjs [P5] |
| F-web-server-part04.txt | 18,026 | finance/tests/p6-01b.test.mjs [P5] |
| F-web-server-part05.txt | 51,686 | supabase/deploy-later/20261217120000_p704b_hero_guards.sql [P5] (piece 1/1) |
| F-web-server-part06.txt | 1,351 | supabase/deploy-later/20261217120100_p704b_wire2.sql [P5] (piece 1/1) |
| F-web-server-part07.txt | 54,520 | supabase/functions/hobbies-mcp/fame.ts [P5]; supabase/functions/hobbies-mcp/ids.ts [P5]; supabase/functions/hobbies-mcp/index.ts [P5]; supabase/functions/hobbies-mcp/lengths.ts [P5]; supabase/functions/hobbies-mcp/look.ts [P5]; supabase/functions/hobbies-mcp/places.ts [P5]; supabase/functions/hobbies-mcp/stats.ts [P5] |
| F-web-server-part08.txt | 25,048 | supabase/functions/hobbies-mcp/whatnow.ts [P5]; supabase/functions/pictures-gateway/index.ts [P5]; supabase/tests/connector-db.test.mjs [P5]; supabase/tests/hero-readback.test.mjs [P5]; supabase/tests/p406-closeout-db.test.mjs [P5] |
| F-web-server-part09.txt | 50,325 | supabase/tests/p704b-db.test.mjs [P5]; supabase/tests/test-server.mjs [P5] |
| F-web-server-part10.txt | 27,657 | web/app.js [P5]; web/fame.js [P5]; web/ids.js [P5]; web/index.html [P5]; web/signin.js [P5]; web/style.css [P5] |
| G-early-p7-part01.txt | 41,758 | discovery/Discover.kt [P5]; importx/ImportCommit.kt [P5]; importx/ImportPlan.kt [P5]; importx/Imports.kt [P5]; importx/Portable.kt [P5] |
