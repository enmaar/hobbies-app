# ChatGPT Phase 5 end audit — prompt

**Use:** the owner pastes this as the first message of a **fresh** ChatGPT chat at the end of Phase 5 (owner rule: new chat
+ handover only at phase end), with `CHATGPT_HANDOVER.md`, `P5_audit_summary.md`, `DEFERRED.md` and the P5-15 report
attached. The diff parts are sent afterwards, a few per message, only when ChatGPT asks for them or for the spot checks
in step 2.

---

This is the end-of-phase audit for Phase 5 of my personal Android hobby app "Hobbies" (batches P5-01 to P5-15 and the
picture route P5-PIC). Phase 5 added the reward and collection layer on top of the hobby tracker: story rails, saved
quests and raids, personal goals, first wins and a reward vault, a hero creator with pictures, a wardrobe, boss fights
per title, companions and a card book. Each batch was already reviewed on its own (two internal reviewers, and one
ChatGPT review plus a fix round for every batch that changed the save file). Please look at the phase **as a whole**:
how the batches fit together, not each batch again.

Attached: `CHATGPT_HANDOVER.md` (status and decisions), `P5_audit_summary.md` (batches, save formats 16 → 26, decisions,
evidence), `DEFERRED.md` (everything we chose to postpone) and the P5-15 report (final full test run, six shards on one commit). I can paste code
diffs in parts (index below); ask for the ones you want.

Please act as an independent senior Android engineer.

1. **Evidence:** is anything in Phase 5 marked done without real evidence (executed unit tests, emulator runs, phone tests)?
2. **Shared rules across batches:** eleven save-format steps (16 → 26) landed in three days. Check where the batches meet: the
   restore/merge rules for each new hero section, the "…From" activation stamps, the ledger and folded ids, the reward
   vault versus every new reward source, and the picture ids used by the hero, wardrobe and companions.
   Spot checks I suggest: diff parts A-save-contract-part01 … part05 (save file, backup, cards, ledger, reward round)
   and B-reward-features-part02 (card packs). The final full test run also found one start-up crash added by an early
   Phase 6 batch (a test clock kept as Compose state in `QuietHours`); its fix is in F-other-main-part02 — please check it.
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

4. **Blocking risks:** any open risk of data loss, corruption, a failed update or restore, signing, privacy, security or
   AI spending that should block Phase 6?
5. **Deferred items:** which `DEFERRED.md` entries from Phase 5 must be done **before Phase 6** starts, and which can wait?
6. **Checklist upkeep:** should a row of R1–R6 be added, merged or retired based on what you saw?

Answer with: a verdict (PHASE 5 ACCEPTED / ACCEPTED WITH CONDITIONS / NOT ACCEPTED), a score out of 10, the R1–R6
answers, a short ranked list of findings (severity, batch, why, what to do) and the list of deferred items to do before
Phase 6. Keep it short and concrete.

**Diff parts available** (main code only, from the Phase 4 sign-off to the end of Phase 5; tests are listed, not diffed):
A = save file, backup and restore, ids, ledger, reward round; B = Phase 5 reward engines; C = picture route and spending
checks; D = web version (incl. early P7-05 parity); E = P5-02a; F = other main code (sign-in link fix D340, early P7-09a
hardening, P7-03, widgets); G = early Phase 6/7 Hobbies Test-only proofs (not Phase 5 scope; skim only).
Parts on commit `b0466a69` (the final full run; full list per part in `diffs/INDEX.md`):

| Part | KB | First files |
|---|---|---|
| A-save-contract-part01 | 55 | 1.json, BackupFormat.kt, Backups.kt, FolderBackup.kt +2 more |
| A-save-contract-part02 | 25 | BackedUp.kt, Libraries.kt, LibraryDb.kt, PictureLibrary.kt |
| A-save-contract-part03 | 50 | Cards.kt, HeroBook.kt |
| A-save-contract-part04 | 54 | Ledger.kt, RewardRound.kt, RpgEngine.kt, RpgModel.kt |
| A-save-contract-part05 | 51 | RpgStore.kt |
| A-save-contract-part06 | 31 | StableRewards.kt, StoryBackup.kt, StoryDb.kt, backup_rules.xml +5 more |
| G-proofs-p6-p7-part01 | 52 | YearReview.kt, RitualEngine.kt, RitualSim.kt |
| G-proofs-p6-p7-part02 | 48 | RitualStore.kt, Rituals.kt, RevealSteps.kt, SanctuaryLayout.kt |
| G-proofs-p6-p7-part03 | 29 | SanctuaryScene.kt |
| G-proofs-p6-p7-part04 | 50 | VillageMapScene.kt, VillageMotion.kt |
| G-proofs-p6-p7-part05 | 49 | VillageScene.kt, Cinematic.kt |
| G-proofs-p6-p7-part06 | 50 | DraftCheck.kt, Memories.kt, MockWriter.kt, ReaderList.kt +3 more |
| G-proofs-p6-p7-part07 | 44 | StoryPlanner.kt, Talk.kt, TalkBank.kt, TalkLive.kt +1 more |
| B-reward-features-part01 | 52 | CompletionInbox.kt, Model.kt, Prefs.kt, Progress.kt +12 more |
| B-reward-features-part02 | 52 | CardPackStore.kt, CardPacks.kt |
| B-reward-features-part03 | 39 | CardShelf.kt, Celebrate.kt, Celebration.kt, CompanionArt.kt |
| B-reward-features-part04 | 35 | CompanionPainter.kt, CompanionRig.kt |
| B-reward-features-part05 | 49 | Companions.kt, Crafting.kt |
| B-reward-features-part06 | 50 | DayWins.kt, Encounters.kt, Expeditions.kt, GameMaster.kt |
| B-reward-features-part07 | 42 | GoalBook.kt, HeroArt.kt, HeroIdentity.kt |
| B-reward-features-part08 | 44 | IdentityAnchor.kt, LifeConfirm.kt, LivingScene.kt, MarkGuard.kt +2 more |
| B-reward-features-part09 | 41 | QuestBook.kt, QuestSizes.kt, Runs.kt, Stickers.kt +1 more |
| B-reward-features-part10 | 48 | Vault.kt, Wardrobe.kt, WardrobeKeys.kt |
| B-reward-features-part11 | 38 | Reader.kt, ReaderMarks.kt, SceneEvents.kt, Story.kt +2 more |
| B-reward-features-part12 | 37 | StoryRules.kt, StoryShadow.kt |
| C-pictures-money-part01 | 52 | GenGateway.kt, GenQueue.kt, GenStore.kt, Generation.kt +1 more |
| C-pictures-money-part02 | 33 | HeroPack.kt, HttpGenGateway.kt, IdentityJobs.kt |
| C-pictures-money-part03 | 55 | PaidImport.kt, PaidPack.kt |
| C-pictures-money-part04 | 51 | WardrobeJobs.kt, Workshop.kt, app-gateway.mjs, package-lock.json +4 more |
| C-pictures-money-part05 | 5 | 1) |
| C-pictures-money-part06 | 9 | 1) |
| C-pictures-money-part07 | 40 | lab-p4-10.mjs, lab-p5-picb.mjs, openai-images.mjs, png.mjs +4 more |
| C-pictures-money-part08 | 31 | p5-pic.test.mjs |
| C-pictures-money-part09 | 53 | p5-picb.test.mjs |
| C-pictures-money-part10 | 34 | upgrade.mjs, verify.mjs, hero-pack.py, config.toml +1 more |
| C-pictures-money-part11 | 41 | index.ts, tags.ts, deno.json, index.ts +2 more |
| C-pictures-money-part12 | 47 | connector-db.test.mjs, p705a3-closeout-db.test.mjs |
| C-pictures-money-part13 | 22 | p705b-browser.test.mjs |
| C-pictures-money-part14 | 43 | p705b-db.test.mjs |
| D-web-claude-part01 | 46 | 2) |
| D-web-claude-part02 | 55 | 2), edit.js, history.js, icon.svg +4 more |
| D-web-claude-part03 | 54 | look.js, manifest.webmanifest, opsb.js, profile.js +2 more |
| D-web-claude-part04 | 22 | style.css, tags.js, whatnow.js |
| F-other-main-part01 | 53 | HobbiesApp.kt, MainActivity.kt, CloudAuth.kt, CloudRows.kt +6 more |
| F-other-main-part02 | 47 | CrashLog.kt, MihonTarget.kt, Notifier.kt, QuickActions.kt +7 more |
| F-other-main-part03 | 45 | HobbyWidget.kt, MoreWidgets.kt, WidgetData.kt, WidgetLookActivity.kt |
| F-other-main-part04 | 26 | WidgetLooks.kt, WidgetStyles.kt, WidgetUi.kt, WidgetWording.kt |
| F-other-main-part05 | 35 | paid-pack.py |
| E-p5-02a-part01 | 19 | Prefs.kt, RewardBarPrefs.kt, NextReward.kt |
