# Execution order — the only live authorization and status register (v1.1)

**Rule (AM-03):** this file governs *authorization* (which batch may run, who authorized it, when). The v1.1 roadmap ([v1.1/ROADMAP_INDEX.md](v1.1/ROADMAP_INDEX.md) → private Drive kit) governs *scope and dependencies*. No other document keeps a live status for P-batches: reports, the handover and notes link here. One batch at a time; nothing starts automatically; a batch runs only after an explicit owner authorization recorded below. (D99 allows authorized parallel groups; after P4-03 acceptance D110 also allows automatic progression inside an owner-preauthorized, bounded sequence of named batches recorded below.)

## Baseline references
- Accepted baseline: **build 228**, app commit `1a310c45346f7fb3ba8cf84e2d1011ee28e25769`; documentation head `cbc34a0cea07026c93671b6e109795b0eb12fbdd` (branch `claude/project-thread-723rjv`, kept).
- Long-lived work branch: **`integration`**, created 2026-12-07 at `cbc34a0` (owner-approved). Accepted batch work returns here by an owner-merged pull request ("fold into integration"). **`main`** = production only, untouched until the FQ01 final release; merging into `main` is a production release (root CLAUDE.md rule 1).
- Baseline tag `baseline-build-228` → `cbc34a0`: see the docs-incorporation closeout for its creation status.

## Authorization log
| Date (UTC) | Batch / step | Authorized by | Scope |
|---|---|---|---|
| 2026-12-06 | P4-01 | owner | strictly read-only reconciliation report |
| 2026-12-07 10:06 | P4-01 documentation incorporation ACCEPTED (9.6/10, no further round); **P4-02 authorized** | owner | P4-02 RISKY: test harness, synthetic fixtures and evidence register, DEF-43/DEF-44 fixes, strict synthetic B04b read-back, direct Room 2→7 and backup 2→11 tests (AM-07, mandatory), previous-Test update and older-format refusal, C09 background proposal only (nothing enabled), `.github/test-batch` fix, minor docs corrections; from `fe3c7d4`; no `main`, production, live Supabase, real saves, spending or P4-03; design approval before behaviour-changing work; stop at READY FOR REVIEW |
| 2026-12-07 | P4-01 acceptance + documentation incorporation + `integration` branch and baseline tag | owner | docs-only, sections C/F/H of the P4-01 supplementary report with the owner's final corrections; no app/web/Supabase/scripts/workflow/CI change, no build/test/CI/spend/production, no `main`, no P4-02 |
| 2026-12-07 15:48 | **D99 Fast plan** recorded (AM-08), prospective: effective only after P4-02 acceptance | owner | grouped LOW-RISK batches, up to three parallel authorized batches, combined test APK; authorizes no batch, spending or release; single-active-batch rule applies until P4-02 is accepted |
| 2026-12-07 16:26 | **P4-02 ACCEPTED** (final review 9.6/10, D73), G01 CLOSED; **D99 Fast plan now effective** | owner | Hobbies Test 231 `7cb744f` = P4-02 baseline; integration only by owner-merged PR; carry-forwards: full-motion stash handover on a device (Ultimate Bug Check), dedicated disposable database for future read-back tests, E-P402-05 note; no P4-03 or other batch authorized |
| 2026-12-07 16:39 | **P4-03 authorized** (owner: "GO P4-03 + P4-08"), in parallel with P4-08 under D99 | owner | P4-03 RISKY from `integration` `87d6409`: reversible Kobo switch-off, archive without delete/re-key, shared eligibility (DEF-27, DEF-29), Android/web/connector golden cases, old-client behaviour; design approval before implementation; no `main`, production, live Supabase, real saves or spending; stop at READY FOR REVIEW |
| 2026-12-07 16:39 | **P4-08 authorized** (owner: "GO P4-03 + P4-08", D99 parallel group with P4-03) | owner | P4-08 DESIGN: read-only for the app (no code, fixtures, builds, tests, spending); provisional global direction (G06 stage: proposal), current-vs-concept comparisons, free/local/synthetic mockups outside the app; bounded in-app prototype needs separate permission; final art approval only after P4-10; stop at READY FOR REVIEW |
| 2026-12-07 18:31 | **P4-08 ACCEPTED** (review 9.3/10, accept with fixes F1–F6; D105–D108) | owner | docs only; G06 stays OPEN; no final art, prototype, provider setup, spending or next batch authorized; integration only by owner-merged PR |
| 2026-12-07 23:29 | **D110 Fast plan 2.0** recorded (AM-09), prospective: effective only after P4-03 acceptance | owner | internal two-reviewer acceptance for LOW-RISK/DESIGN, internal verification + one external ChatGPT review for RISKY, phase-end ChatGPT audit, bounded preauthorized automatic progression, mandatory owner stops (root CLAUDE.md rule 19); authorizes no batch, spending, gate closure or release |
| 2026-12-08 00:24 | **P4-03 ACCEPTED** (final review 9.3/10 accept with fixes; fixes verified; owner phone test of Hobbies Test 244 passed); **D110 Fast plan 2.0 now effective** | owner | app `fb55600`; D100–D104, D109 stand; integration only by owner-merged PR (D99); G02 stays OPEN for its remaining stages; B04b real-save blocker, D71, D85 and the Ultimate Bug Check unchanged; no production deployment; no next batch authorized |
| 2026-12-08 00:30 | **P4-04 authorized** (owner: "GO step 2 + P4-04") | owner | P4-04 RISKY from `integration` `6555ae3`: DEF-14, DEF-22, DEF-23, DEF-24, DEF-28, DEF-30, DEF-32 (connected apps page, safe name matching, HttpFetch, optional IGDB key, ranking reuse of B20 metadata, pop-up snapshot, no future logs in stats); design approval before implementation (`reports/P4-04_design.md`); no schema/backup-format/wire change planned, no `main`, production, live Supabase, real saves or spending; stop at READY FOR REVIEW |
| 2026-12-08 08:52 | **P4-04 design approved** (owner: "i approve the P4-04 plan") | owner | D111–D117 as proposed; implementation starts; no schema, backup-format or wire change |
| 2026-12-08 11:24 | **P4-04 third small correction round allowed** (owner card: "Yes, fix it and check internally") | owner | after two internal corrective rounds (rule 19): release search IGDB key in the body (D114) + small UI polish; verified internally 9.4 / 9.2 |
| 2026-12-08 15:45 | **P4-04 ACCEPTED** (owner: "Yes, I accept it", after the phone test of Hobbies Test 251) | owner | external review 8.4 (build 249) → closeout verified internally 9.3 / 9.2; app `f90ca97`; next: owner-merged PR into `integration`; G02 OPEN; no next batch authorized |
| 2026-12-08 15:48 | **P4-05 → P4-06 → P4-07 preauthorized sequence** (owner: "GO P4-05 to P4-07", D110 automatic progression); **P4-05 authorized** | owner | P4-05 RISKY from `integration` `c4ecc9e` (P4-04 merged, PR #5): DEF-36–DEF-41, O15/A20, B30/B45/B49 applicable clauses; RISKY design on an owner card first; each next batch only after the previous one is accepted and merged, in its own thread; no spending, no production change |
| 2026-12-08 16:40 | **P4-05 design approved** (owner card: "Approve as proposed") | owner | D118–D123 as proposed (`reports/P4-05_design.md`); no Room, backup-format, sync or server change; releases.json stays phone-only (D90) |

## Status
Status values: NOT STARTED · AUTHORIZED · IN PROGRESS · READY FOR REVIEW · ACCEPTED · BLOCKED. Gates are all OPEN unless noted (G01 CLOSED 2026-12-07) ([v1.1/GATES.md](v1.1/GATES.md)).

| Batch | Title | Risk | Status / authorization | Gates |
|---|---|---|---|---|
| P4-01 | Baseline reconciliation and execution contract | DESIGN | AUTHORIZED 2026-12-06 (read-only); report reviewed 9.2/10; supplement reviewed 9.7/10; **ACCEPTED 2026-12-07** (owner); documentation incorporation reviewed 9.6/10, **ACCEPTED 2026-12-07** (owner, no further round) | G01 stage 1 (report) and stage 2 (documentation) **accepted**; **G01 OPEN** until P4-02 proof is accepted |
| P4-02 | Test harness and exact restore timing | RISKY | **AUTHORIZED 2026-12-07** (owner) → IN PROGRESS: design `reports/P4-02_design.md` approved 2026-12-07 12:01 UTC (D98) → READY FOR REVIEW (`reports/P4-02.md`, Hobbies Test 230; review 8.8/10, owner phone test 230 PASSED) → closeout F01–F04 **READY FOR REVIEW 2026-12-07** (`reports/P4-02-closeout.md`; Hobbies Test 231; not accepted) → final review **9.6/10, ACCEPTED 2026-12-07** (owner, D73); **Hobbies Test 231 (`7cb744f`) = P4-02 technical baseline**; awaiting owner-merged PR into `integration` | **G01 CLOSED 2026-12-07** |
| P4-03 | Tracker eligibility and reversible Kobo deactivation | RISKY | **AUTHORIZED 2026-12-07 16:39** (owner, "GO P4-03 + P4-08", D99 parallel with P4-08) → IN PROGRESS: design `reports/P4-03_design.md` **approved 2026-12-07 17:33 UTC** (D100–D104, rule 10 amended) → **READY FOR REVIEW 2026-12-07** (`reports/P4-03.md`, Hobbies Test 237) → review 8.3/10 CLOSEOUT REQUIRED (F01–F08) → **closeout READY FOR REVIEW 2026-12-07** (`reports/P4-03_closeout.md`, Hobbies Test 240, emulator 47934766268 625 OK / 0 failed; format 12 = D109) → final review **9.3/10 ACCEPT WITH FIXES** (F06-R, F08-R, F03-R, F05-R, executed count) → fixes done 2026-12-08 (`reports/P4-03_final_fixes.md`, app `fb55600`, Hobbies Test 242/244, unit 744 run / 0 failed, emulator 47943879218 659 OK / 0 failed / 0 crashes); owner phone test of Hobbies Test 244 **PASSED** → **ACCEPTED 2026-12-08 at 9.3/10** (owner); app `fb55600` = P4-03 technical baseline; integrated into `integration` by owner-merged PR #3 (2026-12-08 00:27 UTC, merge `6555ae3`) | **G02 OPEN** (remaining stages) |
| P4-04 | Metadata, connected apps and honest recommendation ranking | RISKY | **AUTHORIZED 2026-12-08 00:30** (owner, "GO step 2 + P4-04") → IN PROGRESS: design `reports/P4-04_design.md` **approved 2026-12-08 08:52 UTC** (owner, "i approve the P4-04 plan"; D111–D117); implementation on `claude/project-thread-y9hwmq` → **READY FOR REVIEW 2026-12-08** (final code `6014b40`, Hobbies Test 249; internal review D110 three rounds + verification, final 9.4 / 9.2; third small correction round allowed by the owner 11:24 UTC; report `reports/P4-04.md`); external ChatGPT review **8.4/10, CLOSEOUT REQUIRED** (build 249; owner phone test of 249 passed) → closeout `reports/P4-04_closeout.md`: four corrections, internal verification 9.3 / 9.2 after two internal rounds, final app code `f90ca97` = **Hobbies Test 251** (802 unit tests run / 0 failed); → **P4-04 ACCEPTED 2026-12-08** (owner, 15:45 UTC: "Yes, I accept it"; RISKY; external review 8.4 on build 249 → closeout of corrections 1–4 verified internally under D110 at 9.3 / 9.2, lower 9.2 governs; app `f90ca97` = Hobbies Test 251: 802 unit tests run / 0 failed, emulator 704 OK / 0 failed / 0 crashes; owner phone test of 251 passed); **integrated into `integration` (PR #5, 2026-12-08 15:47 UTC)** | G02 OPEN |
| P4-05 | Release tracking reliability | RISKY | **AUTHORIZED 2026-12-08 15:48** (owner, "GO P4-05 to P4-07", D110 sequence) → IN PROGRESS: design `reports/P4-05_design.md` **approved 2026-12-08 16:40 UTC** (owner card; D118–D123) → **READY FOR REVIEW 2026-12-08** (`reports/P4-05.md`; internal 9.1 / 9.0; Hobbies Test 256 `849fe76`: 830 unit run / 0 failed, emulator 753 OK / 0 failed); external review 8.2 → **CLOSEOUT READY FOR REVIEW 2026-12-08** (`reports/P4-05_closeout.md`; corrections 1–7; internal 9.1 / 9.1; Hobbies Test 259 `7a2f0b4`: 862 unit run / 0 failed, emulator 794 OK / 0 failed, update from 251; owner phone test of 256 passed); external verification 8.8 (round 2) → **CLOSEOUT ROUND 2 READY FOR REVIEW 2026-12-08** (`reports/P4-05_closeout2.md`; corrections 1–4; D124 owner; internal 9.0/8.4 → 9.1/8.9, fixes verified failing-first; Hobbies Test 262 `af1e6bb`: 878 unit / 0 failed, emulator 805 OK / 0 failed, update from 251; owner phone test of 259 passed); acceptance pending the external confirmation | G03 OPEN |
| P4-06 | Stable IDs and operation contracts | RISKY | PREAUTHORIZED in the owner sequence P4-05 → P4-07 (2026-12-08 15:48); starts only after P4-05 is accepted and merged | G04 |
| P4-07 | Auditable reward ledger and legacy migration | RISKY | PREAUTHORIZED in the owner sequence P4-05 → P4-07 (2026-12-08 15:48); starts only after P4-06 is accepted and merged | G04, G05 |
| P4-08 | Global visual identity and design system approval | DESIGN | **AUTHORIZED 2026-12-07 16:39** (owner, with P4-03 under D99) → READY FOR REVIEW (`reports/P4-08.md`) → review **9.3/10 accept with fixes**, F1–F6 applied → **ACCEPTED 2026-12-07** (owner; D105 provisional direction Mix A everyday + C for Hero/world, D106 switchable UI themes / one art style, D107 small Home world strip, D108 P4-10 rubric); awaiting owner-merged PR into `integration` | **G06 OPEN** (provisional direction only) |
| P4-09a | Financial architecture approval (AM-01) | DESIGN | NOT STARTED, NOT AUTHORIZED | G07 |
| P4-09b | Durable financial journal, mock only (AM-01) | RISKY | NOT STARTED, NOT AUTHORIZED | G07 |
| P4-10 | Real art and motion feasibility laboratory | RISKY | NOT STARTED, NOT AUTHORIZED | G06, G07 |
| P4-11 | Permanent asset manifest and full offline library | RISKY | NOT STARTED, NOT AUTHORIZED | G08 |
| P4-12 | Asset backup, encrypted privacy and exact recovery | RISKY | NOT STARTED, NOT AUTHORIZED | G08, G09 |
| P4-13 | Production-capable generation queue and AI Workshop core | RISKY | NOT STARTED, NOT AUTHORIZED | G07, G08, G10 |
| P4-14 | Economy, universal hero migration and mastery design | RISKY | NOT STARTED, NOT AUTHORIZED | G05, G11 |
| P4-15 | Shared habit engine and private prayer tracking | RISKY | NOT STARTED, NOT AUTHORIZED | G09, G12 |
| P4-16 | Basic-Fit attendance and weekly fitness progression | RISKY | NOT STARTED, NOT AUTHORIZED | G12, G13 |
| P4-17 | Phase 4 polish and foundation acceptance | LOW | NOT STARTED, NOT AUTHORIZED | G06, G18 |
| P5-01 | Story canon and media spoiler boundaries | RISKY | NOT STARTED, NOT AUTHORIZED | G10, G14 |
| P5-02 | Milestones, personal objectives, quests and game master | RISKY | NOT STARTED, NOT AUTHORIZED | G05, G14 |
| P5-03 | First win, combos, streak tiers and vault entitlements | RISKY | NOT STARTED, NOT AUTHORIZED | G05, G15 |
| P5-04 | Universal hero creator and identity reference sheets | RISKY | NOT STARTED, NOT AUTHORIZED | G06, G11 |
| P5-05 | Equipment wardrobe and visual evolution | RISKY | NOT STARTED, NOT AUTHORIZED | G06, G11 |
| P5-06 | Encounter model, rollout and boss lifecycle | RISKY | NOT STARTED, NOT AUTHORIZED | G05, G16, G17 |
| P5-07 | Boss stage art and active encounter UX | RISKY | NOT STARTED, NOT AUTHORIZED | G06, G16 |
| P5-08 | Companion creation, true sprite motion and evolutions | RISKY | NOT STARTED, NOT AUTHORIZED | G06, G17 |
| P5-09 | Companion lifecycle, sanctuary, memorial and resurrection | RISKY | NOT STARTED, NOT AUTHORIZED | G17 |
| P5-10 | Automatic companion expeditions and relationships | RISKY | NOT STARTED, NOT AUTHORIZED | G05, G17 |
| P5-11 | Card migration, ownership and milestone entitlements | RISKY | NOT STARTED, NOT AUTHORIZED | G05, G19 |
| P5-12 | Premium card book and rarity artwork | RISKY | NOT STARTED, NOT AUTHORIZED | G06, G19 |
| P5-13 | Acquisition history, favorites and spoiler protection | RISKY | NOT STARTED, NOT AUTHORIZED | G19 |
| P5-14 | Crafting and fair collection completion | RISKY | NOT STARTED, NOT AUTHORIZED | G05, G19 |
| P5-14b | Secure versioned collectible content packs | RISKY | NOT STARTED, NOT AUTHORIZED | G19, G20 |
| P5-15 | Phase 5 polish and progression acceptance | LOW | NOT STARTED, NOT AUTHORIZED | G06, G15, G18 |
| P6-01 | Story planning, branch preparation and literary engine | RISKY | NOT STARTED, NOT AUTHORIZED | G10, G14 |
| P6-02 | Manga and novel readers with cinematic sequences | RISKY | NOT STARTED, NOT AUTHORIZED | G06, G14, G16 |
| P6-03 | Celebration presentation and reward vault UX | RISKY | NOT STARTED, NOT AUTHORIZED | G06, G15 |
| P6-04 | Shared character dialogue and evolving memories | RISKY | NOT STARTED, NOT AUTHORIZED | G09, G14, G21 |
| P6-05 | Living world renderer and central village | RISKY | NOT STARTED, NOT AUTHORIZED | G06, G17, G22 |
| P6-06 | Discoverable regions and optional light exploration | RISKY | NOT STARTED, NOT AUTHORIZED | G06, G22 |
| P6-07 | Sanctuary, expedition grounds and memorial presentation | RISKY | NOT STARTED, NOT AUTHORIZED | G06, G17, G22 |
| P6-08 | Unified trophy room, adventure journal and museum | RISKY | NOT STARTED, NOT AUTHORIZED | G06, G14 |
| P6-09 | Permanent themed collections and legendary monuments | RISKY | NOT STARTED, NOT AUTHORIZED | G05, G19, G22 |
| P6-10 | Yearly goals, annual review and monthly adventure recap | RISKY | NOT STARTED, NOT AUTHORIZED | G09, G14 |
| P6-11 | Prestige, endgame and lifetime progression | RISKY | NOT STARTED, NOT AUTHORIZED | G05, G11 |
| P6-12 | Phase 6 polish and fantasy-world acceptance | LOW | NOT STARTED, NOT AUTHORIZED | G06, G18 |
| P7-01 | Discovery and ranked media recommendations | RISKY | NOT STARTED, NOT AUTHORIZED | G09, G23 |
| P7-02 | Intelligent rituals, reminders and minimum viable adventure | RISKY | NOT STARTED, NOT AUTHORIZED | G09, G15, G23 |
| P7-03 | Mihon supported integration feasibility and implementation | RISKY | NOT STARTED, NOT AUTHORIZED | G24 |
| P7-04 | Hero sync architecture decision and secure staging | RISKY | NOT STARTED, NOT AUTHORIZED | G04, G09, G25 |
| P7-05 | Web and Claude tracker parity | RISKY | NOT STARTED, NOT AUTHORIZED | G09, G25 |
| P7-06 | Web fantasy and collection parity | RISKY | NOT STARTED, NOT AUTHORIZED | G06, G09, G25 |
| P7-07 | Widget themes, hero scenes and wording | RISKY | NOT STARTED, NOT AUTHORIZED | G06, G15, G18 |
| P7-08 | Portable history import and asset export | RISKY | NOT STARTED, NOT AUTHORIZED | G08, G09, G20, G24 |
| P7-09 | Performance, battery, accessibility and privacy hardening | LOW | NOT STARTED, NOT AUTHORIZED | G09, G18, G26 |
| P7-10 | Phase 7 integrated visual and interaction polish | LOW | NOT STARTED, NOT AUTHORIZED | G06, G18, G26 |
| P7-11 | Final traceability and independent product audit | DESIGN | NOT STARTED, NOT AUTHORIZED | G26, G27 |
| P7-12 | Ultimate Bug Check and isolated release rehearsal | RISKY | NOT STARTED, NOT AUTHORIZED | G25, G27 |
| P7-13 | Owner-controlled final production release gate | RELEASE | NOT STARTED, NOT AUTHORIZED | G27 |
