Review P4-07 (Auditable reward ledger and legacy migration, RISKY, gates G04/G05) for Hobbies v1.1.
- Repository: enmaar/hobbies-app. Branch: claude/project-thread-i7e0fe (from integration 5890bfa). Final code: b32681e = Hobbies Test 277.
- Report: master-kit/reports/P4-07.md.
- Owner-approved design (D139–D143): master-kit/reports/P4-07_design.md.
- The code diff is attached.
- Internal review (D110): round 1 gave 8.4 / 7.5 (the HIGH finding was the P4-02 settled check versus the new restore checkpoint) and was fixed. Round 2 gave 9.1 / 9.1, and the bounded follow-ups were applied.
- Final evidence: 965 unit tests run, 0 failed; emulator 867 OK, 0 failed, 0 crashes (smoke 48349326404), including 47 P4-07 device checks (the update over Hobbies Test 272 with the checkpoint equal to the old hero, the device Undo of a surprise, every settled and restore-checkpoint check, D142, format 13) and the core set, including the update over Hobbies Test 272 and the core set.

Please check:
1. D139/D140: is every change to gold, gold earned, gear pieces, freezes, packs, home, perks and stickers an entry in the SAME hero write (rewards, Undo corrections, sticker compensation, shop spends)? Are the three invariants right, and does drift book anything a legitimate path does? Can any reward be paid twice, or lost?
2. D141 legacy migration: the checkpoint equals the old hero's exact balances, claims and level, and nothing else changes. It must be idempotent, and the first update over build 272 must pay or flood nothing. The fold: 4,000 entries, 1,000 folded, SHA-256 chain. The ledger must be phone only (cloud row and fingerprint stripped). Backup format 13 must be refused by older apps, with v1–v12 seals unchanged. The hero file write must fail closed and be durable, keeping the old file.
3. D142: DEF-18 refund in the recap gold. DEF-19 is "finished within 60 s of being added" (please judge the 60 s grace). DEF-20: the restore/recovery mark is written after the save and cleared on rollback and recovery, and the first change drops old untagged celebrations. Does the P4-02 strict settled check now model this exactly, without being loosened?
4. D143/DEF-26: the audiobook replay counts the known book position, up to 2× the logged minutes, only for runs starting after the update (rule 5). Is this abusable, or unfair?
5. Failure handling: a failed save pays nothing, shows nothing and never crashes (shop, reward round, replay, recap).
6. Tests: failing-first evidence, executed CI and emulator counts versus static counts, and whether any device check can pass vacuously.

Apply D73 and the v1.1 safeguard: no acceptance with an open data-loss, corruption, update, restore, signing, privacy, security or financial failure. Give a score, findings by severity, and one of: accept / accept with fixes / closeout.
