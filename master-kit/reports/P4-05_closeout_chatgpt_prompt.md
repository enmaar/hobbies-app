Review the P4-05 CLOSEOUT (Release tracking reliability, RISKY, gate G03) for Hobbies v1.1. This is the follow-up to your review of 849fe76 / Hobbies Test 256 (8.2/10, CLOSEOUT REQUIRED, corrections 1–7). Repository enmaar/hobbies-app, branch claude/project-thread-uzae9q. Final app code 984b7ee; final commit tested 7a2f0b4 = Hobbies Test 259. Report: master-kit/reports/P4-05_closeout.md; the code diff 849fe76..7a2f0b4 and the failing-first logs are attached. Internal review (D110): round 1 8.7 / 9.0 -> fixes -> round 2 9.1 / 9.1 (lower 9.1 governs). Owner phone test of 256 passed.

Please check only whether each correction is resolved on the final code:
1. Restore overtaking a check (blocker): reconcile, answer commits, digest clean-up/claim and driving retry apply only under the store lock while the restore generation still holds (data/ReleaseCore.kt, data/RestoreEpoch.kt); network waits stay outside. Do the P405RaceTest cases (suspend after reading save A, restore B, resume A) and the device closeout lines prove B's links, switch, queue and digest survive?
2. Pending releases tied to their title (PendingRelease.key, belongs, withWatch); reused id + snooze/unsnooze + digest; type change keeps switch and snooze.
3. TVmaze season revisions: ids tvmaze:ID:sSeE; [10,1]->[10,2]->[11,2]->[11,3] announces S2 E2 and S2 E3 once each; same-link re-pick keeps its high; a different link gets a silent baseline.
4. Unknown game state (Steam release_date {}, RAWG/IGDB without date evidence) and untrusted first answers never set the baseline or move the high.
5. Leave/return between checks and delayed answers across global or per-title off/on stay silent; the next genuinely new release alerts.
6. Honest B25 / mixed digest lines without a number claim; serialized first publication vs claim; persistence before notification; B25 NOTIFIED=2 kept.
7. D122 off-case and the static count (28).
Also: the upgrade from build 251 with populated B25 state (report section 2), executed counts (unit 862 run / 0 failed; emulator 794 OK / 0 FAILED / 0 crashes, update from 251), and the deferred low items.

Apply D73 and the v1.1 safeguard. Give a score, findings by severity, and accept / accept with fixes / closeout. G03 and P7-12/C09 stay open for their physical proof.
