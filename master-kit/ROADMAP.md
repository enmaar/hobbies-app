# Living roadmap — 49 batches (B01–B25 history; B26–B49 SUPERSEDED)

> **2026-12-07 (owner):** B26–B49 are SUPERSEDED by Master Kit v1.1 (P4-01 … P7-13); their requirements and acceptance cases are carried over ([v1.1/CROSSWALK.csv](v1.1/CROSSWALK.csv), [v1.1/ACCEPTANCE_CASES.md](v1.1/ACCEPTANCE_CASES.md)). This file is now history: the live status of future work is only in [EXECUTION_ORDER.md](EXECUTION_ORDER.md). Rows below are unchanged.

Status values: NOT STARTED / IN PROGRESS / BLOCKED / READY FOR REVIEW / ACCEPTED / DEFERRED (owner-approved) / SUPERSEDED (owner-approved, replaced by the listed batches; requirements carried over). Every acceptance needs evidence and owner sign-off. Do not advance merely because code exists.

## Phase 0 — Preparation
| Batch | Title | Dependencies | Status | Evidence / owner approval |
|---|---|---|---|---|
| B01 | Baseline and independent audit | None | ACCEPTED | reports/B01.md; owner approved with amendments 2026-11-30 (independent review by ChatGPT) |

## Phase 1 (revised 2026-11-30, owner-approved after B01) — Technical foundation
Replaces B02–B10 below. Run in this order. Data, sync, reward and security batches keep the full gate with independent review.
| Batch | Title | Dependencies | Status | Evidence / owner approval |
|---|---|---|---|---|
| B02a | Development safety net: tests gate releases, separate Hobbies Test app, signing secret migration | B01 | ACCEPTED (owner + independent review, 2026-11-30) | reports/B02a.md, reports/B02a-followup.md |
| B02b | Exact backup and restore (backup v3 with settings, one-step exact restore, dated cloud-drive copies, preview) | B02a | ACCEPTED (owner phone test on Hobbies Test build 101 + independent review 9.7/10, 2026-11-30; not merged) | reports/B02b.md, reports/B02b-followup.md, reports/B02b-closeout.md |
| B03a | Stable rewards: frozen past inputs, pity carried forward, forward-only purchased freezes, prospective class/perk XP | B02b | ACCEPTED 2026-12-01 (owner phone tests builds 107 and 109; independent review 9.7/10; branch claude/project-thread-1u05pa, not merged) | reports/B03a.md, reports/B03a-followup.md, reports/B03a-closeout.md |
| B03b | One day rule: game day, calendar day, quiet hours and bedtime in one module for phone, web and Claude | B03a | ACCEPTED 2026-12-01 (independent review 9.8/10; 173 unit tests; targeted emulator run 66 on build 114 PASS; owner phone test build 112 PASS; branch claude/project-thread-3mbg5c, not merged) | reports/B03b.md, reports/B03b-closeout.md |
| B04a | Same rules everywhere: golden fixtures for +1/timer/finish/queue, web parity fixes, atomic logging and undo, ID tests | B03b | ACCEPTED 2026-12-01 (independent review 9.8/10; 207 unit tests; targeted emulator run 69 on build 117 PASS; owner phone test build 115 PASS; branch claude/project-thread-0pwp7a, not merged) | reports/B04a.md, reports/B04a-closeout.md |
| B04b | Sync reliability and safe cloud recovery (owner-expanded scope 2026-12-01: durable operation IDs, server-side progress, outbox, cursors/tombstones, hero sync, post-restore reconciliation, new-device recovery; plus the original sync-visibility items) | B04a | ACCEPTED 2026-12-01 (independent review 9.8/10, no further closeout review; owner phone check passed 2026-12-01) (RISKY; D36–D43, D45 approved, D44 revised; branch claude/project-thread-6vvmnc, final build 133; reports/B04b.md, reports/B04b-closeout.md; staging deferred to the release gate) | Owner + independent review, 2026-12-01 |
| B05a | Security and privacy review (RLS, connector scope, status payload, credential masking) | B04b | ACCEPTED 2026-12-01 (independent review 9.8/10; SEC-01 verified fixed; D47–D49 approved; reports/B05a.md + B05a-closeout.md; owner phone test build 134 PASS). Phase 1 complete | Owner, 2026-12-01 |

**Dependency mapping for later phases:** where a later batch lists B02–B10 as a dependency, read it as its replacement: B02 → B02b; B03 → B04a; B04 → B04b; B05 → B04a; B06 → B03a, B04a; B07 → B03b; B08 → B03a; B09 → B05a; B10 → B02a. B11 and all later batches therefore start after B05a.

**Deferred, still tracked (reconsider when the condition happens):**
- B03 globally unique IDs / legacy mapping: reconsider if a second phone, a new web or Claude writer of logs, public release, or any observed ID collision appears. Tests for imported IDs, concurrent creation, restore and auto-increment behaviour are done earlier in B04a.
- B04 operation-level merge of hero state: reconsider before B45 (full web RPG) or if a second device must write the hero.
- B06 full reward ledger: reconsider before B32/B34/B36 (crafting, acquisition history, fair completion), or if B03a cannot make rewards stable without it.

## Phase 1 — Technical foundation (original plan, superseded)
| Batch | Title | Dependencies | Status | Evidence / owner approval |
|---|---|---|---|---|
| B02 | Versioned backup, restore and recovery | B01 | SUPERSEDED | → B02b (owner-approved 2026-11-30) |
| B03 | Stable record and event identifiers | B02 | DEFERRED | → ID tests in B04a; full scheme deferred (owner-approved 2026-11-30) |
| B04 | Conflict-safe synchronization | B03 | SUPERSEDED | → B04b (scoped); rest deferred (owner-approved 2026-11-30) |
| B05 | Unified progress and reward transaction contract | B03, B04 | SUPERSEDED | → B04a (owner-approved 2026-11-30) |
| B06 | Undo, reward ledger and corrections | B05 | SUPERSEDED | → B03a + B04a; full ledger deferred (owner-approved 2026-11-30) |
| B07 | Calendar, game-day and quiet-hours rules | B05 | SUPERSEDED | → B03b (owner-approved 2026-11-30) |
| B08 | Stable XP, historical quests and reward cap | B06, B07 | SUPERSEDED | → B03a (owner-approved 2026-11-30) |
| B09 | Security, privacy and permission hardening | B04 | SUPERSEDED | → B05a (+ signing in B02a) (owner-approved 2026-11-30) |
| B10 | Regression harness and safe release gates | B02, B03, B04, B05, B06, B07, B08, B09 | SUPERSEDED | → B02a + fixtures in B02b/B04a; perf baseline in B48 (owner-approved 2026-11-30) |

## Phase 2 — Premium UI/UX
| Batch | Title | Dependencies | Status | Evidence / owner approval |
|---|---|---|---|---|
| B11 | Design system and categorized Settings | B10 | ACCEPTED 2026-12-01 (independent review 9.2/10, accepted with 4 fixes, applied in reports/B11-closeout.md; D50–D52 approved; LOW-RISK; branch claude/project-thread-4h6wkv, final Hobbies Test build 145) | Owner, 2026-12-01 |
| B12 | Appearance and card density | B11 | **ACCEPTED** 2026-12-02 (9.8/10, RISKY; final build 157) | reports/B12-B14.md + B12-B14-closeout.md |
| B13 | Home order and progress clarity | B12 | **ACCEPTED** 2026-12-02 (9.8/10, RISKY; final build 157) | reports/B12-B14.md + B12-B14-closeout.md |
| B14 | Continue bar and session controls | B12, B13 | **ACCEPTED** 2026-12-02 with minor fixes (9.6/10, LOW-RISK; final build 157) | reports/B12-B14.md + B12-B14-closeout.md |
| B15 | Hero and primary navigation | B11, B14 | ACCEPTED 2026-12-02 (9.5/10, final build 162) | reports/B15-B16.md |
| B16 | Motion and celebration polish | B12, B15 | ACCEPTED 2026-12-02 (9.2/10, final build 162) | reports/B15-B16.md |

## Phase 3 — Ultimate hobby tracker
| Batch | Title | Dependencies | Status | Evidence / owner approval |
|---|---|---|---|---|
| B17 | Consolidated completion and queue flow | B05, B06, B07, B16 | **ACCEPTED** 2026-12-02 (9.8/10; RISKY; reviews 8.0 → 9.0 → 9.8; final build 169 = accepted development baseline) | reports/B17.md, reports/B17-closeout.md, reports/B17-final-closeout.md |
| B18 | Library search and Someday backlog | B13, B17 | **ACCEPTED** 2026-12-03 (9.9/10; RISKY; reviews 8.8 → 9.3 → 9.4 → 9.9; build 180 = accepted development baseline) | reports/B18.md, reports/B18-closeout.md, reports/B18-final-closeout.md, reports/B18-C03.md |
| B19 | Quick add and metadata enrichment | B18 | **ACCEPTED** 2026-12-03 (9.8/10; RISKY; reviews 8.8 → 9.3 → 9.8; build 187 (`eb26f4b`) = accepted development baseline; owner phone tests of B19 (build 183 steps, build 185 retest, optional build 187 retest) not confirmed by the owner; carried into RELEASE_GATE B19; B04b hero read-back = UNRESOLVED PRODUCTION RELEASE BLOCKER) | reports/B19.md, reports/B19_phone_steps.md, reports/B19-closeout.md, reports/B19-final-closeout.md |
| B20 | Duration, pace and stable boss HP | B05, B17, B18 | ACCEPTED 9.7/10 (2026-12-04; owner phone check of build 196 passed; build 196 = accepted baseline) (RISKY; reviews 8.5 → 9.2 → 9.7/10; D63–D65 approved by the owner 2026-12-03) | reports/B20.md + B20-closeout.md + B20-final-closeout.md (Hobbies Test build 196) |
| B21 | Ongoing titles, replay and personal history | B17, B20 | ACCEPTED 2026-12-05 (9.6/10; build 210 = accepted baseline; owner phone retest passed; acceptance condition closed in reports/B21-acceptance.md) (RISKY) | Accepted |
| B22 | Tags, mood and adaptive What Now? | B18, B20, B21 | ACCEPTED 2026-12-06, 9.4/10 (RISKY; D74–D77; build 218 `542332e` = latest CI-verified baseline, app code = build 216; 606 unit tests; emulator 47591592815 PASS; owner phone test of build 216 passed 2026-12-06; F01–F03 deferred; reports/B22.md) | Accepted |
| B23 | Scroll catcher outcome learning | B22, B07 | **ACCEPTED** 2026-12-06 (9.3/10, accepted with fixes F01–F04, LOW-RISK, one review round; owner phone test passed; final build 223 = accepted baseline) | reports/B23.md, reports/B23_design.md |
| B24 | Statistics, recaps and measured wellbeing | B23, B20 | **ACCEPTED** 2026-12-06 (9.4/10, accepted with fixes F01–F03, LOW-RISK, one review round; owner phone test passed; final build 226 = accepted baseline) | reports/B24.md, reports/B24_design.md |
| B25 | Release tracking and gentle notifications | B21, B22 | **ACCEPTED** 2026-12-06 (9.2/10, accepted with fixes F01–F04, LOW-RISK, one review round; D86–D90 approved by the owner before implementation; owner phone test of build 227 passed; emulator 480/480 on build 227; fixes `1a310c4` = final build 228 = accepted baseline). **Phase 3 COMPLETE** 2026-12-06 | reports/B25.md, reports/B25_design.md, reports/PHASE3_CLOSEOUT.md |

## Phase 4 — RPG progression
| Batch | Title | Dependencies | Status | Evidence / owner approval |
|---|---|---|---|---|
| B26 | Progression economy and difficulty design | B08, B20 | NOT STARTED | Pending |
| B27 | Equipment gallery and cosmetic wardrobe | B26, B16 | NOT STARTED | Pending |
| B28 | Next milestones and personal quests | B26, B20 | NOT STARTED | Pending |
| B29 | Adaptive quest and raid refinement | B28, B22, B08 | NOT STARTED | Pending |
| B30 | Milestone bosses and bestiary | B20, B21, B26 | NOT STARTED | Pending |
| B31 | First-win, combos and streak tiers | B07, B08, B26, B29 | NOT STARTED | Pending |
| B32 | Crafting and reward economy controls | B06, B26, B27 | NOT STARTED | Pending |

## Phase 5 — Ultimate collectibles
| Batch | Title | Dependencies | Status | Evidence / owner approval |
|---|---|---|---|---|
| B33 | Premium sticker book and collection navigation | B15, B16 | NOT STARTED | Pending |
| B34 | Acquisition history and reward transparency | B06, B33 | NOT STARTED | Pending |
| B35 | Collection favorites and spoiler protection | B33, B34 | NOT STARTED | Pending |
| B36 | Fair collection completion | B34, B32 | NOT STARTED | Pending |
| B37 | Importable collectible content packs | B35, B36 | NOT STARTED | Pending |

## Phase 6 — Personal fantasy world
| Batch | Title | Dependencies | Status | Evidence / owner approval |
|---|---|---|---|---|
| B38 | Unified Trophy Room and Hall of Fame | B17, B21, B30, B34 | NOT STARTED | Pending |
| B39 | Adventure journal and personal museum | B38, B34 | NOT STARTED | Pending |
| B40 | Illustrated Monk story and adventure map | B28, B30, B38 | NOT STARTED | Pending |
| B41 | Companion pet and home customization | B27, B40 | NOT STARTED | Pending |
| B42 | Yearly goals and annual review | B24, B38, B39 | NOT STARTED | Pending |
| B43 | Replayable themed seasons | B28, B36, B38, B40 | NOT STARTED | Pending |
| B44 | Endgame cosmetics and optional ascension | B26, B27, B40, B43 | NOT STARTED | Pending |

## Phase 7 — Complete ecosystem
| Batch | Title | Dependencies | Status | Evidence / owner approval |
|---|---|---|---|---|
| B45 | Web feature parity and responsive experience | B04, B05, B17, B33, B38, B40, B44 | NOT STARTED | Pending |
| B46 | Widget themes and scene-only widget | B12, B14, B31, B41 | NOT STARTED | Pending |
| B47 | Portable import and export | B02, B03, B05, B21, B39 | NOT STARTED | Pending |
| B48 | Performance, accessibility and battery hardening | B45, B46, B47 | NOT STARTED | Pending |
| B49 | Final reconciliation, regression and product audit | B01, B02, B03, B04, B05, B06, B07, B08, B09, B10, B11, B12, B13, B14, B15, B16, B17, B18, B19, B20, B21, B22, B23, B24, B25, B26, B27, B28, B29, B30, B31, B32, B33, B34, B35, B36, B37, B38, B39, B40, B41, B42, B43, B44, B45, B46, B47, B48 | NOT STARTED | Pending |

## Testing policy (permanent; D32, amended by the owner 2026-12-01)
RISKY = batches affecting save data, backup/restore, migrations, synchronization, updates, releases or signing; LOW-RISK = all others. Unit tests on every change. RISKY: one targeted emulator check at the end of each batch. LOW-RISK: grouped in sets of 3–5 with one combined targeted emulator check per group. Every targeted run = the batch's checks + the core set (install, update over the previous build, startup, +1, backup/restore round trip). Flaky taps are fixed or replaced, not re-run. No re-run when a closeout changes no app code. Before any production release: the **Ultimate Bug Check** (`RELEASE_GATE.md`). Supersedes all earlier conflicting testing rules. Details: TESTING.md. B03a: RISKY. B03b: RISKY.

## Approval levels (owner-approved 2026-11-30)
- **Full gate** (report, tests, test APK, owner check, independent review): data, backup/restore, migration, sync, security, reward/economy batches.
- **Light gate** (screenshots from Hobbies Test plus owner OK; independent review optional): low-risk visual and UI batches that do not change data formats, sync or rewards.
- **Release:** merging into main publishes the APK to the phone. Only on the owner's explicit "merge".

## Carried-forward safeguards (from the B02a acceptance, 2026-11-30)
**B02b:** block restoring Hobbies Test backups into the real app; Hobbies Test must never overwrite real backup files; exact restore instead of merging hero state; protection against incomplete and damaged backups.
**B05a:** move the existing production keystore into CI secrets; remove the plain-text signing fallback only after a verified secret-signed build; fail safely when required signing secrets are missing; keep production signing and secrets out of development workflows where possible; review repository history for exposed signing credentials without changing the production signing identity.
**B04b (from the B02b review, 2026-11-30):** safe post-restore cloud reconciliation: after a restore, replace the online profile with the restored save exactly (deleted records, activity logs, settings, hero state, remote changes, conflict resolution, sync cursors), then lift the hold set by B02b. Until then the hold stays. **Required scope, confirmed by the B02b closeout review:** this reconciliation must be finished and tested before any "replace the online profile" behaviour reaches the real app. Until B04b the real app ships no such option: after a restore it simply stops syncing with the online profile (the online profile is never changed) and says so.
**B05a (from the B02b review, 2026-11-30):** the RAWG key sits in the main settings store, which Android's own Google backup includes in the real app; move it (and any other sensitive setting) to the excluded secrets store or exclude it, and verify the Android backup rules.
**Google Drive device check (carried forward at B02b acceptance, 2026-11-30):** folder backups to a real Google Drive folder (new files only, read back before pruning, pruning only this app's checked copies) were tested only with a fake folder in unit tests (`f06`–`f09`), never with a real Google Drive folder on a phone. Verify on the owner's phone with Hobbies Test in the next batch that ships a test APK (B03a owner checks), and before any production release of backup features.
**B04b (from the B03a correction review, 2026-11-30):** the phone already keeps its own stable records when a remote hero arrives (B03a), but B04b must cover and test: StableRewards across sync and restore, older-vs-newer hero conflicts, claimed IDs, the freeze compensation and stable outcomes, restore onto a new device, and web compatibility with the RPG data (web only reads the hero).
**B04b (from the B03a closeout review, 2026-12-01):** remote claim and reward-state consistency. A claimed ID that arrives from a remote hero must never suppress a reward that is missing locally: claims, gold, inventory (gear, stickers), freeze tokens and the stable records are reconciled together, never claims alone. (Today the phone unites claims in `RewardRound.mergeRemote`; B04b must make this safe as a whole.) Backup v4 compatibility safeguards and the post-restore sync hold stay in force.
**B03b (from the B03a closeout review, 2026-12-01) — addressed in B03b, pending review (reports/B03b.md §7):** undo/redo across the 04:00 game-day boundary. An undo before 04:00 and the redo after it is not matched to the first roll (replays match per title and game day), so it can roll once more. Decide and test this together with the one day rule.
**B04a (from B03b, 2026-12-01):** the web and Claude "today" figure counts logs, the phone's daily goal counts distinct moments; align them with the B04a parity fixtures. The shared day-rule cases (`test-fixtures/b03b/day-rules.json`) stay in CI.
**Connector deploy (from B03b, 2026-12-01):** `supabase/functions/hobbies-mcp` now reports the game day; it is not deployed. Deploying needs the owner's explicit approval (no live Supabase changes without it).
**B04a (from the B03b closeout review, 2026-12-01):** complete progression and session-attribution parity across phone, web and Claude (on top of the logs-vs-moments count difference above).
**B04b (from the B03b closeout review, 2026-12-01):** synchronize the stable reward records and the time-zone history (`stable.zones`, `dayRule`, `dayRuleAt`) safely; new-device recovery and remote conflict handling; safe post-restore online-profile reconciliation.
**B05a (from the B03b closeout review, 2026-12-01):** the existing signing and sensitive-data security requirements stay in B05a.
**Production release gate (from the B03b acceptance, 2026-12-01, mandatory):** the hero-less switch-over moment (`Settings.dayRuleAt`) is not in backups. Fix this compatibility item before any production release, preferably in the next backup or synchronization change (B04a if it fits, otherwise B04b). **Fixed in B04a, pending review** (backup `extras.dayRuleAt`, format stays 5; reports/B04a.md §7); verify in the Ultimate Bug Check.
**B04a items above (logs-vs-moments, progression parity) — addressed in B04a, pending review** (reports/B04a.md §3–§5).
**B04b (from B04a, 2026-12-01):** (1) no distributed atomicity: two clients changing the same title at once are not reconciled (last write wins); (2) the phone's cloud pull is not under the progress lock; (3) Claude's `operation_id` lives in the log's data: the phone must keep unknown log fields when it re-uploads a log, or a later retry is not recognised; (4) phone operation IDs are remembered in memory only; (5) deploying the B04a web version and connector needs the owner's approval.
**B04b — mandatory carry-forwards from the B04a review (2026-12-01; production release blockers, not B04a scope):** (all implemented in B04b and tested on an isolated database, pending review: reports/B04b.md §13; deployment of the migration, web and connector still needs the owner's approval)
- Durable operation identifiers that survive the app being closed and restarted (today the phone remembers them in memory; the timer and Undo notes and the log table cover the known cases).
- Keep Claude's `operation_id` and any other unknown log fields when the phone synchronizes logs.
- Concurrent retries of the same remote operation (two identical Claude requests at the same moment).
- Atomic, conflict-safe progress updates across phone, web and Claude.
- Remote writes arriving while a local progress transaction runs (the cloud pull is not under the progress lock).
- One current pick per moment enforced across clients, not only on each client.
- Stable reward state, claimed IDs and inventory reconciled together.
- Time-zone history consistent across clients, including the daily goal after travel.
- Safe synchronization after a restore (post-restore hold until then).
- New-device recovery.
- Sync cursors, tombstones and remote deletions.
- Real database integration tests in an isolated environment (Room and an isolated Supabase), not only fake stores.
- All B02b, B03a and B03b safeguards stay in force.
**Production release gate (D32 amendment, 2026-12-01):** the Ultimate Bug Check in `RELEASE_GATE.md` is required before any production release. All existing release blockers stay.
**UI/UX Phase 2 (from the B03a emulator checks):** the Continue bar can cover the Hero screen tabs and lower buttons on small screens; fix with B14 (Continue bar) or the UI/UX polish batches.
**B03a (from the B02b review, 2026-11-30; confirmed at acceptance):** historical reward stability; the remaining historical reward consistency concerns are transferred here. Restoring persisted data is exact, but values the reward engine derives from it (XP, level, HP, bosses, streak) can still change with the current date or a changed engine; B03a's frozen inputs make them stable.
**Standing:** no GitHub-enforced branch protection (accepted limitation); owner approval before every merge stays mandatory; numbered Hobbies Test releases stay traceable (commit, version, checksum, certificate) and are never silently replaced.

**After B04b (2026-12-01, for B05a and the release):** deploy `supabase/migrations/20261201120000_b04b_reliable_sync.sql`, then the Claude connector and the website, then the phone app, and only after every client is updated `supabase/deploy-later/20261201130000_b04b_strict.sql` (owner approval for each step; reports/B04b.md §12). Check once on a Supabase branch/staging project (real PostgREST and hosted auth) before production. Live updates (Realtime) are not covered by the isolated tests.

**B11 carry-forwards (independent review, 2026-12-01):** Connected apps: better organization of each service and its setup instructions; **B14:** the Continue bar overlaps Home and Hero content and is too transparent; **B15:** navigation accessibility at very large font sizes; an actual TalkBack check before any production release (RELEASE_GATE).

**B12–B14 carry-forwards (2026-12-01):** widgets and notifications still use the older progress texts (switch to `ProgressView` with B46); the web version keeps and syncs the look and Home order but doesn't apply them yet; drag reorder is checked on the owner's phone (no emulator gesture); TalkBack check by a person stays in RELEASE_GATE.

**B12–B14 review carry-forwards (2026-12-02):** B15 clipped Hero navigation + accessibility; B16 animation/celebration polish; B46 widget/notification progress wording; cross-device UI-preference sync on hosted staging (RELEASE_GATE); a human TalkBack pass before release. Permanent: D57 edge-to-edge scrolling on Home and Hero.

**B15–B16 review carry-forwards (2026-12-02):** B33: revisit the Collection tab (D58) and build the true shared-element card → detail transition (remaining part of O05). Release gate: human TalkBack, predictive Back, celebration restrictions, low-end rendering. **Phase 2 (B11–B16) COMPLETE 2026-12-02.**

## v1.1 home of the historical batches B26–B49 (frozen mapping, 2026-12-07)
Status of these rows: SUPERSEDED (owner-approved 2026-12-07), requirements carried over. The mapping is in [v1.1/CROSSWALK.csv](v1.1/CROSSWALK.csv) (kind `historical_batch`); no live status is kept here.
