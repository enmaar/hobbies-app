# ChatGPT Phase 7 end audit — prompt (DRAFT)

**Use:** the owner pastes this as the first message of a **fresh** ChatGPT chat at the end of Phase 7 (owner rule: new chat
+ handover only at phase end), with `CHATGPT_HANDOVER.md`, `P7_audit_summary.md`, `DEFERRED.md` and `P7-11_open_items.md`
attached. Diff parts are sent afterwards, a few per message, only when ChatGPT asks for them or for the spot checks in
step 2. Draft written 2026-12-18 (D752); **[REFRESH]** the batch range, attachments and the INDEX table when Phase 7 closes.
This is the Phase 7 phase-end audit, not the P7-12 release review (that one gets its own prompt with the Bug Check report).

---

This is the end-of-phase audit for Phase 7 of my personal Android hobby app "Hobbies" (batches P7-01 to P7-10, plus the
P7-11 traceability work). Phase 7 made the app ready for everyday use and for its first real release: a Discover page,
gentle rituals, Open in Mihon, hero sync rules between phone, web and Claude, many web and Claude features, new widget
looks, importing my old reading/watch history as quiet history, and a security, privacy, accessibility and speed pass.
Much of it was built early, during Phases 5 and 6. Each batch was already reviewed on its own (two internal reviewers,
and one ChatGPT review plus a fix round for every batch that changed the save file, IDs or sync). Please look at the
phase **as a whole** and at whether it is ready for the final Ultimate Bug Check.

Attached: `CHATGPT_HANDOVER.md` (status and decisions), `P7_audit_summary.md` (batches, save formats, seams, decisions,
evidence), `DEFERRED.md` (everything we chose to postpone) and `P7-11_open_items.md` (gates, release blockers, owner
checks). I can paste code diffs in parts (index below); ask for the ones you want.

Please act as an independent senior Android and web engineer.

1. **Evidence:** is anything in Phase 7 marked done without real evidence (executed unit tests, emulator runs, database
   tests on a disposable Postgres, phone tests)? Server code is **not deployed yet**: check that nothing claims live proof.
2. **Seams and contracts:** the phone is the only writer of the hero (web and Claude only read it); a phone never
   overwrites a newer cloud hero format; imported history stays dormant and pays nothing until new progress is logged;
   Discover and rituals never pay rewards and stay calm in the car and at bedtime; web and Claude answers match the phone's
   rules (copy checks). Spot checks I suggest: diff parts A (save contract), B (hero sync), D (import) and one of C (server).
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

4. **Release readiness:** list what must still be true before the Ultimate Bug Check can start (deploy order of the
   server steps, staging, the hero read-back on a copy of my real save, the one-time reinstall because of the new signing
   key). Is any of it missing from `P7-11_open_items.md`?
5. **Blocking risks:** any open risk of data loss, corruption, a failed update or restore, signing, privacy, security
   or AI spending that should block the release?
6. **Deferred items:** which `DEFERRED.md` entries must be done **before the release**, and which can wait?
7. **Checklist upkeep:** should a row of R1–R6 be added, merged or retired based on what you saw?

Answer with: a verdict (PHASE 7 ACCEPTED / ACCEPTED WITH CONDITIONS / NOT ACCEPTED), a score out of 10, the R1–R6
answers, a short ranked list of findings (severity, batch, why, what to do) and the list of deferred items to do before
the release. Keep it short and concrete.

**Diff parts available** (main code only; tests are listed, not diffed): A = shared save contract changed in Phase 7
(Room v8, backup 33); B = hero sync phone half; C = server drafts, connector and website (nothing deployed); D = history
import and export; E = Discover, rituals, widgets; F = hardening (system, data); G = money paths (all switched off);
H = anything else (skim). `[P4]` = file shown whole since the Phase 4 sign-off, `[P5]` = since the Phase 5 pack,
`[P6]` = Phase 7 changes only. **[REFRESH]** paste the final INDEX table from the diff pack here.
