Review P4-03 (Tracker eligibility and reversible Kobo deactivation, RISKY) for Hobbies v1.1. Repository enmaar/hobbies-app, branch claude/project-thread-n0mqnx (from integration 87d6409). Report: master-kit/reports/P4-03.md; design (owner-approved 17:33 UTC, D100–D104): master-kit/reports/P4-03_design.md; the diff is attached.

Please check:
1. D101: is the archive / exact restore (MomentSwitch.reconcile) lossless and idempotent: no delete, no id change, no log, queue order and progress kept, the former pick back as the pick, and "the switch wins" (start-up + collector settle, refused during a restore) without races with the restore guard or the edit gate?
2. D100: is "off by default, also on update" implemented consistently (UiPrefs default, sync field ui.momentOn.KOBO, a missing field = off on phone, web and connector)?
3. D102/D103: is there really one eligibility rule (outMoments / WhatNow.suggestable) for Home, Continue bar, What now (smart and plain), widgets, quick actions, week goal, adds, moves and replay; does DEF-27 (honest empty state) and DEF-29 (plain What now == Continue bar) hold?
4. Rewards: can archiving or restoring change XP, quests, golden days, loot or claimed ids (rule 5)?
5. D104 / C08: are the web and connector refusals correct, is ARCHIVED never writable by them, and is the old-client behaviour (archived shown as Paused, re-archived by the phone) acceptable? No live deploy (D85).
6. Tests: the shared cases (phone, web, connector), connector database checks, unit tests and the emulator run (update from Test 231, P4-03 checks, core set). Are the two changed older tests (B13 HomeOrderTest from kobo = true; one more ui.* sync field) justified and not weakened? Is static vs executed evidence reported honestly?

Apply D73 and the v1.1 safeguard (no acceptance with an open data-loss, corruption, update, restore, signing, privacy or financial failure). Give a score, findings by severity, and accept / accept with fixes / closeout.
