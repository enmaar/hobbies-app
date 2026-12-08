Final review of the P4-03 closeout (Tracker eligibility and reversible Kobo deactivation, RISKY; review round 2 of 2 under D73: please only check that F01–F08 are fixed). Repository enmaar/hobbies-app, branch claude/project-thread-n0mqnx. Closeout report: master-kit/reports/P4-03_closeout.md (round 1: reports/P4-03.md). The diff against the round-1 code is attached.

Owner decision during the closeout: backup format 12 (D109), so Hobbies Test 231–237 refuse new backups.

Please check, per finding:
- F01: MomentSwitchCoordinator: switch change and settle under the edit gate and the one existing lock, the switch read inside the transaction, tickets against stale taps, no nested lock; the 6 tests (restore vs toggle, rapid ON/OFF/ON, sync vs settle, interrupted transition).
- F02: the original former pick keeps ARCHIVED_PICK; existing-pick exception and queue order kept; failing-first tests.
- F03: complete profile (recoverOnline) without the field = off, partial older updates never reset an explicit choice; no policy change.
- F04: scroll catcher, stale What now chip, widgets during the transition, shortcuts, pickOrNull guarantee; DEF-27/29 on the real entry functions with fixed inputs.
- F05: the reward round on the settled view; real RewardRound tests (toggles, fixed and new-day quests, golden days, old-client pick, undo/redo, restore).
- F06: final effective connector records; no promotion on finish in a switched-off moment (phone, web, connector, queued outbox finish); both shelf names.
- F07: format 12 refusal by format-11 readers; v1–v11 restore exactly.
- F08: exact restore checks with the switch from the captured settings; Kobo-off (non-empty archive) and Kobo-on files each restored onto a phone in the other state; hand-written golden reconcile answers.
- Evidence: unit tests, shared cases, connector checks and the final emulator run on the final code; static vs executed reported honestly.

Apply D73 and the v1.1 safeguard. Give a score, any remaining finding by severity, and accept / accept with fixes.
