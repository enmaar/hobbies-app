# ChatGPT Phase 5 end audit — prompt (DRAFT)

**Use:** the owner pastes this as the first message of a **fresh** ChatGPT chat at the end of Phase 5 (owner rule: new chat
+ handover only at phase end), with `CHATGPT_HANDOVER.md`, `P5_audit_summary.md`, `DEFERRED.md` and the P5-15 report
attached. The diff parts are sent afterwards, a few per message, only when ChatGPT asks for them or for the spot checks
in step 2. **[REFRESH]** the batch range and attachments when Phase 5 closes.

---

This is the end-of-phase audit for Phase 5 of my personal Android hobby app "Hobbies" (batches P5-01 to P5-15 and the
picture route P5-PIC). Phase 5 added the reward and collection layer on top of the hobby tracker: story rails, saved
quests and raids, personal goals, first wins and a reward vault, a hero creator with pictures, a wardrobe, boss fights
per title, companions and a card book. Each batch was already reviewed on its own (two internal reviewers, and one
ChatGPT review plus a fix round for every batch that changed the save file). Please look at the phase **as a whole**:
how the batches fit together, not each batch again.

Attached: `CHATGPT_HANDOVER.md` (status and decisions), `P5_audit_summary.md` (batches, save formats 16 → 25, decisions,
evidence), `DEFERRED.md` (everything we chose to postpone) and the P5-15 report (final full test run, six shards on one commit). I can paste code
diffs in parts (index below); ask for the ones you want.

Please act as an independent senior Android engineer.

1. **Evidence:** is anything in Phase 5 marked done without real evidence (executed unit tests, emulator runs, phone tests)?
2. **Shared rules across batches:** about ten save-format steps landed in three days. Check where the batches meet: the
   restore/merge rules for each new hero section, the "…From" activation stamps, the ledger and folded ids, the reward
   vault versus every new reward source, and the picture ids used by the hero, wardrobe and companions.
   Spot checks I suggest: diff parts A-01 … A-04 (save file, backup, ledger, reward round) and one of B-02/B-03.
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
**[REFRESH]** paste the final INDEX table from the diff pack here.
