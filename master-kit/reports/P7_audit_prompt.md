# ChatGPT Phase 7 end audit — prompt

**Use:** the owner pastes this as the first message of a **fresh** ChatGPT chat at the end of Phase 7 (owner rule: new chat
+ handover only at phase end), with `CHATGPT_HANDOVER.md`, `P7_audit_summary.md`, `DEFERRED.md` and `P7-11_open_items.md`
attached. Diff parts are sent afterwards, a few per message, only when ChatGPT asks for them or for the spot checks in
step 2. `STORY_CHAPTERS_SIDE_BY_SIDE.pdf` is a private file (owner's project files `p7-audit/private/`, never in this repo).
Draft written 2026-12-18 (D752), final 2026-12-19 (D781) on `integration` `0707fc08`.
This is the Phase 7 phase-end audit, not the P7-12 release review (that one comes after Phase 8, with the Bug Check report).

---

This is the end-of-phase audit for Phase 7 of my personal Android hobby app "Hobbies" (batches P7-01 to P7-09, plus the
P7-11 traceability work; P7-10 polish was not built and moves into Phase 8). Phase 7 made the app ready for everyday use and for its first real release: a Discover page,
gentle rituals, Open in Mihon, hero sync rules between phone, web and Claude, many web and Claude features, new widget
looks, importing my old reading/watch history as quiet history, and a security, privacy, accessibility and speed pass.
Much of it was built early, during Phases 5 and 6. Each batch was already reviewed on its own (two internal reviewers,
and one ChatGPT review plus a fix round for every batch that changed the save file, IDs or sync). Please look at the
phase **as a whole**. Our agreed order: this audit and my Phase 7 sign-off, then Phase 8 (a look-only UI overhaul in two
waves, no save or sync changes), then the Ultimate Bug Check, then launch. So please **do not** give release or deploy
steps now; tell me only what must stay true through Phase 8 so the later Bug Check can start.

Attached: `CHATGPT_HANDOVER.md` (status and decisions), `P7_audit_summary.md` (batches, save formats, seams, decisions,
evidence), `DEFERRED.md` (everything we chose to postpone) and `P7-11_open_items.md` (gates, release blockers, owner
checks), plus `STORY_CHAPTERS_SIDE_BY_SIDE.pdf` (story chapters, original next to converted; for question 8). I can paste code diffs in parts (index below); ask for the ones you want.

Please act as an independent senior Android and web engineer.

1. **Evidence:** is anything in Phase 7 marked done without real evidence (executed unit tests, emulator runs, database
   tests on a disposable Postgres, phone tests)? Server code is **not deployed yet**: check that nothing claims live proof.
2. **Seams and contracts:** the phone is the only writer of the hero (web and Claude only read it); a phone never
   overwrites a newer cloud hero format; imported history stays dormant and pays nothing until new progress is logged;
   Discover and rituals never pay rewards and stay calm in the car and at bedtime; web and Claude answers match the phone's
   rules (copy checks). Spot checks I suggest: diff parts A (save contract), B (hero sync), D (import) and one of C (server).
3. **Recurring-findings checklist (D319, R1–R7).** Answer **each item** with "checked, safe because …" (name the code or
   test) or "finding: …", for the phase as a whole:

| # | Ask |
|---|---|
| R1 | **Older data wins?** Can restoring an old backup, an online copy, an old-format file or a late/offline log overwrite newer data, lower a counter/ID floor/`…From` stamp, or bring back something deleted? Check in-app restore, sync pull and the first run after update. |
| R2 | **Crash mid-save?** If the app dies between any two writes, is every file either old or new (never half), and do two related files stay consistent? Does a write race a restore? |
| R3 | **Paid or approved twice?** Can a reward, XP, loot, refund or money approval be paid/spent twice (retry, double tap, restore, sync, fold, undo-redo), or taken away from old history? |
| R4 | **Loose import?** Is every imported file, backup, pack or server answer checked strictly (version, size, type, hashes, required fields, unknown values) and refused whole, with the save untouched, when it fails? |
| R5 | **IDs stable?** No re-keying of existing item/log IDs; new IDs follow the existing grammar, survive restore/sync, and never collide across devices. |
| R6 | **Privacy/secrets?** No key, token, real save, personal data or private wording in logs, error texts, backups, reports, fixtures or commits. |
| R7 | **Stale calculation / concurrent action?** Can a round, job or screen that read data *before* another action (Undo, a newer round, a confirm, a restore, an online copy) save *after* it and undo that action? Check both orders of every pair of writers, a newer read that changes nothing, and a genuine Undo/redo (e.g. Claude's Undo code vs a later phone edit). |

4. **Phase 8 guard rails:** Phase 8 changes only the look. Which Phase 7 contracts or tests must Phase 8 never break
   (name them), and is anything in `P7-11_open_items.md` missing or wrong? No release or deploy steps, please.
5. **Blocking risks:** any open risk of data loss, corruption, a failed update or restore, signing, privacy, security
   or AI spending that should block the release?
6. **Deferred items:** which `DEFERRED.md` entries must be done **before the Ultimate Bug Check**, and which can wait?
7. **Checklist upkeep:** should a row of R1–R7 be added, merged or retired based on what you saw?
8. **Story chapters, original vs converted (my extra ask).** `STORY_CHAPTERS_SIDE_BY_SIDE.pdf` shows complete chapters
   side by side: (A) the hand-written sample story, prose chapter next to its panel script; (B) the real AI story-writer
   pilot, its prose next to its own panel version; (C) one scene turned into manhwa pictures. Made-up world only; the writer
   and pictures stay switched off. Does each converted version stay faithful to its original (no new facts, no spoilers,
   no lost or changed key moments, speakers right)? Name any chapter that drifts and what the writer rules should add.

Answer with: a verdict (PHASE 7 ACCEPTED / ACCEPTED WITH CONDITIONS / NOT ACCEPTED), a score out of 10, the R1–R7
answers, a short ranked list of findings (severity, batch, why, what to do) and the list of deferred items to do before
the Ultimate Bug Check. Keep it short and concrete.

**Diff parts available** (main code only; tests are listed, not diffed): A = shared save contract changed in Phase 7
(Room v8, backup 33); B = hero sync phone half; C = server drafts, connector and website (nothing deployed); D = history
import and export; E = Discover, rituals, widgets; F = hardening (system, data); G = money paths (all switched off);
H = anything else (skim). `[P4]` = file shown whole since the Phase 4 sign-off, `[P5]` = since the Phase 5 pack,
`[P6]` = Phase 7 changes only. Head `0707fc08`; bases: Phase 4 sign-off `6e456803`, Phase 5 pack `b0466a69`, Phase 6
pack `632cc27b`. UI screens, smoke scripts and tests are not diffed (ask for any file).

| File | Bytes | Contents ([P4] whole since the Phase 4 sign-off, [P5] since the Phase 5 pack, [P6] Phase 7 changes only) |
|---|---|---|
| A-save-contract-part01.txt | 11,390 | backup/Backups.kt [P6]; backup/RestoreEngine.kt [P6]; data/DbMigrationCopy.kt [P4]; rpg/RpgStore.kt [P6] |
| B-hero-sync-part01.txt | 46,851 | cloud/AndroidSync.kt [P4]; cloud/CloudAuth.kt [P4]; cloud/CloudRows.kt [P4]; cloud/CloudSync.kt [P4]; cloud/HeroToday.kt [P4] |
| B-hero-sync-part02.txt | 52,843 | cloud/HeroView.kt [P4]; cloud/HeroViewSections.kt [P4]; cloud/HttpRemote.kt [P4]; cloud/LoginLink.kt [P4] |
| B-hero-sync-part03.txt | 4,700 | cloud/RowSpec.kt [P4] |
| B-hero-sync-part04.txt | 54,899 | cloud/SyncEngine.kt [P4] (piece 1/2) |
| B-hero-sync-part05.txt | 43,542 | cloud/SyncEngine.kt [P4] (piece 2/2); sync/Listen.kt [P4]; sync/Sync.kt [P4] |
| C-server-part01.txt | 20,321 | supabase/deploy-later/20261217120000_p704b_hero_guards.sql [P5] (piece 1/3) |
| C-server-part02.txt | 20,303 | supabase/deploy-later/20261217120000_p704b_hero_guards.sql [P5] (piece 2/3) |
| C-server-part03.txt | 14,191 | supabase/deploy-later/20261217120000_p704b_hero_guards.sql [P5] (piece 3/3) |
| C-server-part04.txt | 1,396 | supabase/deploy-later/20261217120100_p704b_wire2.sql [P5] (piece 1/1) |
| C-server-part05.txt | 55,229 | supabase/functions/hobbies-mcp/fame.ts [P5]; supabase/functions/hobbies-mcp/herotext.ts [P5]; supabase/functions/hobbies-mcp/herotools.ts [P5]; supabase/functions/hobbies-mcp/heroview.ts [P5]; supabase/functions/hobbies-mcp/ids.ts [P5] |
| C-server-part06.txt | 40,923 | supabase/functions/hobbies-mcp/index.ts [P5] |
| C-server-part07.txt | 54,335 | supabase/functions/hobbies-mcp/lengths.ts [P5]; supabase/functions/hobbies-mcp/look.ts [P5]; supabase/functions/hobbies-mcp/opsb.ts [P5]; supabase/functions/hobbies-mcp/places.ts [P5]; supabase/functions/hobbies-mcp/stats.ts [P5] |
| C-server-part08.txt | 50,743 | supabase/functions/hobbies-mcp/whatnow.ts [P5]; supabase/functions/pictures-gateway/index.ts [P5]; web/app.js [P5]; web/fame.js [P5] |
| C-server-part09.txt | 50,776 | web/hero.js [P5]; web/herotext.js [P5]; web/heroview.js [P5]; web/ids.js [P5]; web/index.html [P5]; web/opsb.js [P5]; web/profile.js [P5]; web/signin.js [P5] |
| C-server-part10.txt | 5,065 | web/style.css [P5] |
| D-import-export-part01.txt | 36,799 | importx/AssetPack.kt [P4]; importx/Csv.kt [P4]; importx/ImportCommit.kt [P4]; importx/ImportFiles.kt [P4]; importx/ImportPlan.kt [P4] |
| D-import-export-part02.txt | 53,860 | importx/Imports.kt [P4]; importx/Portable.kt [P4]; importx/Sources.kt [P4] |
| D-import-export-part03.txt | 21,636 | importx/SteamLive.kt [P4]; importx/StrictRead.kt [P4]; importx/TinyXml.kt [P4] |
| E-everyday-part01.txt | 52,185 | discovery/Discover.kt [P4]; discovery/DiscoverAi.kt [P4]; discovery/DiscoverWorker.kt [P4]; discovery/Discovery.kt [P4]; discovery/DiscoverySources.kt [P4] |
| E-everyday-part02.txt | 32,555 | discovery/DiscoveryStore.kt [P4]; rituals/RitualEngine.kt [P4]; rituals/RitualSim.kt [P4]; rituals/RitualStore.kt [P4] |
| E-everyday-part03.txt | 49,713 | rituals/Rituals.kt [P4]; widget/HeroSceneWidget.kt [P4]; widget/HeroWidget.kt [P4]; widget/HobbyWidget.kt [P4] |
| E-everyday-part04.txt | 44,732 | widget/MoreWidgets.kt [P4]; widget/WidgetData.kt [P4]; widget/WidgetLookActivity.kt [P4] |
| E-everyday-part05.txt | 26,161 | widget/WidgetLooks.kt [P4]; widget/WidgetStyles.kt [P4]; widget/WidgetUi.kt [P4]; widget/WidgetWording.kt [P4] |
| F-hardening-part01.txt | 9,335 | HobbiesApp.kt [P6]; data/Repository.kt [P6]; system/Redact.kt [P4] |
| G-money-part01.txt | 16,070 | generation/Generation.kt [P6]; generation/HeroCreator.kt [P6]; generation/HttpGenGateway.kt [P6]; generation/MediaListJobs.kt [P6]; finance/routes.json [P6] |
| H-other-part01.txt | 14,036 | fitness/FitnessApp.kt [P6]; fitness/Presence.kt [P6]; rpg/HeroIdRefs.kt [P6] |
