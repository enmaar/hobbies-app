Review P4-14b (favourite hobby +20 % and the Cozy switch; backup format 15) for Hobbies v1.1.
- Repository: enmaar/hobbies-app. Branch: claude/project-thread-otv9xx (from integration fea7634), PR #31. Final code: 48fe738 = Hobbies Test 381; later commits are docs only (Hobbies Test 382 = same app code).
- Report: master-kit/reports/P4-14b.md. Owner-approved design (D158): master-kit/reports/P4-14b_design.md. Owner choices: D157. Deferred items: master-kit/DEFERRED.md (section "P4-14b").
- Why you review it: RISKY under D144 (new backup format 15 and new fields in the saved hero, which is also synced as one cloud row), so rule 19 asks for one external review. No spending, no server change.
- The code diff is attached (app code first, tests and scripts in a second part).
- Internal review (D110): round 1 A 7.6 / B 7.0 -> one fix round -> round 2 A 9.2 / B 9.1 (report §4).
- Final evidence: report §6 (1170 JVM tests, targeted emulator runs with the core set, the update from a build without P4-14b, fail-closed and read-only device checks).

Please check:
1. Save format: do the new fields (favs, looks, modes) leave a hero without marks byte-identical to before? Does every older backup (v1-v14) restore exactly, and does an older app refuse a v15 file before it changes anything?
2. Rewards: can a favourite pick or a Cozy switch ever change XP already booked, pay something twice, or take something away? Is the pick booked after pending minutes at the old rate, inside one locked round?
3. Cozy days: can switching Cozy on, toggling it many times, changing time zone or setting the phone clock back forgive a day that was already settled? Do switched-off days count again from the next game day?
4. Safety: is the automatic backup before the first mark really fail-closed (no mark written if it fails)? Are read-only heroes and a running restore blocked?
5. Sync: does the hero row carry the marks, and can an older online hero or an older upload wipe them?
6. Tests: any vacuous unit or device checks? Static versus executed evidence. Is anything deferred that should block?

B-F6 (a statistic, goldEarned) is not fixed in this batch: the owner moved it to later (AC 9, D158 amendment).

Apply D73 and the v1.1 safeguard: no acceptance with an open data-loss, corruption, update, restore, signing, privacy or security failure. Give a score, findings by severity, and one of: accept / accept with fixes / closeout.
