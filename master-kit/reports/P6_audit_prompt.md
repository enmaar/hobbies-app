# ChatGPT Phase 6 end audit — prompt (DRAFT)

**Use:** the owner pastes this as the first message of a **fresh** ChatGPT chat at the end of Phase 6 (owner rule: new chat
+ handover only at phase end), with `CHATGPT_HANDOVER.md`, `P6_audit_summary.md`, `DEFERRED.md` and the P6-12 report
attached. Diff parts are sent afterwards, a few per message, only when ChatGPT asks for them or for the spot checks in
step 2. Draft written 2026-12-16 (`reports/P6-12_prep.md`, D483); **[REFRESH]** the batch range and attachments when
Phase 6 closes.

---

This is the end-of-phase audit for Phase 6 of my personal Android hobby app "Hobbies" (batches P6-01 to P6-12).
Phase 6 put a fantasy world on top of the reward layer of Phase 5: a story engine with readers and short cinematic
scenes, characters who talk and remember, a celebration reveal for the reward vault, a living village and regions,
a sanctuary and memorial for companions, a museum with a journal and permanent collections, a year in review, and
cosmetic ranks. Each batch was already reviewed on its own (two internal reviewers, and one ChatGPT review plus a fix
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
**[REFRESH]** paste the final INDEX table from the diff pack here.
