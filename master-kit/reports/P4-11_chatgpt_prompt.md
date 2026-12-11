Review P4-11 (Permanent asset manifest and full offline library, gate G08 design stage) for Hobbies v1.1.
- Repository: enmaar/hobbies-app. Branch: claude/project-thread-kxhrds (from integration 1efcdaf). Final code: 8d105ac = Hobbies Test 333.
- Report: master-kit/reports/P4-11.md. Owner-approved design (D152): master-kit/reports/P4-11_design.md.
- Why you review it: label LOW-RISK under D144 (own new database, no migration of existing data, backup format stays 13), but it creates a new kind of permanent ID (asset IDs + owner refs), so rule 21 asks for one external review.
- The code diff is attached.
- Internal review (D110): 9.1 / 9.0 (accept with fixes); all fixes applied in 8d105ac (wrong bytes quarantined, cleanup on any error, network errors never FAILED, redaction, folder fsync, unique quarantine names, source grammar, manifest formatVersion 1).
- Final evidence: see report §6 (CI unit tests, targeted emulator run `[smoke][smoke-only:P4-11]` with the core set).

Please check:
1. Data safety of the download path: is a version ever READY without verified bytes (length, SHA-256, real type, pixel size), at any crash point? Does restart recovery always end in a consistent state? Is the only delete really limited to unfinished staging files?
2. No eviction / no orphan: can any path lose an owned picture's row or owners, or replace accepted bytes (immutability: conflict refused, READY never downloaded again)?
3. Asset ID and manifest contract (C08 / I11): ID, ref and source grammar (strings only, JS-safe), key `<assetId>@<version>`, formatVersion 1 fail-closed. Good enough as the base for P4-12 (backup) and P4-13 (generation queue)?
4. Low space (1 GB reserve, D152), stale deliveries after a restore (quarantine), and what P4-12 must add (A-L3 in DEFERRED.md).
5. Real-app impact: the library is opened lazily, left out of Android's own backup, and the page, route, lab pictures and hooks are Hobbies Test only.
6. Tests: are any unit or device checks vacuous? Static counts versus executed counts.

Apply D73 and the v1.1 safeguard: no acceptance with an open data-loss, corruption, update, restore, signing, privacy, security or financial failure. Give a score, findings by severity, and one of: accept / accept with fixes / closeout.
