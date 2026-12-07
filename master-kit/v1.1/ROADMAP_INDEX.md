# v1.1 roadmap index (58 batches + approved N01 children)

> Index only. The full, immutable adopted specification is the private Master Kit v1.1 in the owner's Drive (see [README.md](README.md)). Approved amendments ([AMENDMENTS.md](AMENDMENTS.md)) govern the future scope they name. Live status and authorization live only in [../EXECUTION_ORDER.md](../EXECUTION_ORDER.md).

Source: `registers/BATCH_REGISTRY.json` (sha256 `861424613902…`); narrative scope and dependencies: `ROADMAP_REVISED.md` (sha256 `a9d143bc7388…`). Scope text and acceptance criteria are NOT copied here; each authorized batch's just-in-time prompt copies them verbatim from the source plus applicable amendments.

Status column is deliberately absent: see EXECUTION_ORDER.md (the only live register).

| ID | Phase | Title | Risk | Depends on | Gates | Contracts | Integration rows | Original cases | Old batches | Amendments |
|---|---|---|---|---|---|---|---|---|---|---|
| P4-01 | 4 | Baseline reconciliation and execution contract | DESIGN | — | G01 | C01, C07, C10, C11 | — | 0 | B49 | — |
| P4-02 | 4 | Test harness and exact restore timing | RISKY | P4-01 | G01 | C01, C08, C09, C11 | — | 0 | B49 | — |
| P4-03 | 4 | Tracker eligibility and reversible Kobo deactivation | RISKY | P4-02 | G02 | C01, C08, C11 | I11 | 0 | B26, B28, B31, B45, B46 | — |
| P4-04 | 4 | Metadata, connected apps and honest recommendation ranking | RISKY | P4-03 | G02 | C01, C08, C11 | I13 | 0 | B28, B29, B42, B45 | — |
| P4-05 | 4 | Release tracking reliability | RISKY | P4-04 | G03 | C01, C08, C09, C11 | — | 0 | B30, B45, B49 | — |
| P4-06 | 4 | Stable IDs and operation contracts | RISKY | P4-05 | G04 | C01, C08, C11 | I11 | 0 | B26, B32, B34, B45, B47 | — |
| P4-07 | 4 | Auditable reward ledger and legacy migration | RISKY | P4-06 | G04, G05 | C01, C05, C08, C11 | I01, I11 | 0 | B26, B30, B32, B34, B36, B44 | — |
| P4-08 | 4 | Global visual identity and design system approval | DESIGN | P4-01 | G06 | C01, C07, C11 | — | 0 | B27, B30, B33, B40, B41, B48 | — |
| P4-09 | 4 | Isolated AI laboratory cost and security harness | RISKY | P4-06, P4-08 | G07 | C01, C02, C09, C11 | — | 0 | B27, B30, B37, B40, B41, B48 | AM-01 |
| ↳ P4-09a | 4 | Financial architecture approval (child of P4-09, AM-01) | DESIGN | P4-06, P4-08 | G07 (design only) | C01, C02, C09, C11 | — | (parent's) | (parent's) | AM-01 |
| ↳ P4-09b | 4 | Durable financial journal implementation and verification, mock providers only (child of P4-09, AM-01) | RISKY | P4-09a | G07 (still OPEN after) | C01, C02, C09, C11 | — | (parent's) | (parent's) | AM-01 |
| P4-10 | 4 | Real art and motion feasibility laboratory | RISKY | P4-09 (**P4-09b verified**, AM-01) | G06, G07 | C01, C02, C07, C11 | — | 0 | B27, B30, B33, B40, B41, B48 | AM-01, AM-02 |
| P4-11 | 4 | Permanent asset manifest and full offline library | RISKY | P4-07, P4-10 | G08 | C01, C03, C08, C11 | I11 | 0 | B33, B37, B40, B41, B45, B47, B48 | — |
| P4-12 | 4 | Asset backup, encrypted privacy and exact recovery | RISKY | P4-11 | G08, G09 | C01, C02, C03, C04, C08, C11 | — | 0 | B37, B45, B47, B49 | — |
| P4-13 | 4 | Production-capable generation queue and AI Workshop core | RISKY | P4-09 (P4-09b authority, extended; AM-01), P4-11, P4-12 | G07, G08, G10 | C01, C02, C03, C06, C08, C09, C11 | I01, I14 | 0 | B28, B30, B33, B37, B40, B41, B48 | AM-01, AM-02 |
| P4-14 | 4 | Economy, universal hero migration and mastery design | RISKY | P4-07, P4-13 | G05, G11 | C01, C05, C11 | — | 3 | B26, B27, B30, B31, B32, B44 | — |
| P4-15 | 4 | Shared habit engine and private prayer tracking | RISKY | P4-12, P4-14 | G09, G12 | C01, C04, C05, C08, C09, C11 | I10, I13 | 0 | B26, B28, B29, B31, B42, B45, B47 | — |
| P4-16 | 4 | Basic-Fit attendance and weekly fitness progression | RISKY | P4-15 | G12, G13 | C01, C05, C06, C11 | I02, I13 | 0 | B26, B27, B28, B29, B31, B42, B45 | — |
| P4-17 | 4 | Phase 4 polish and foundation acceptance | LOW | P4-02, P4-03, P4-04, P4-05, P4-07, P4-08, P4-09, P4-10, P4-11, P4-12, P4-13, P4-14, P4-15, P4-16 | G06, G18 | C01, C06, C07, C11 | I01, I02, I03, I04, I05, I06, I07, I08, I09, I10, I11, I12, I13, I14 | 0 | B48, B49 | — |
| P5-01 | 5 | Story canon and media spoiler boundaries | RISKY | P4-17 | G10, G14 | C01, C05, C06, C11 | I03, I09 | 1 | B28, B29, B30, B35, B38, B39, B40, B41 | AM-02 |
| P5-02 | 5 | Milestones, personal objectives, quests and game master | RISKY | P5-01 | G05, G14 | C01, C05, C11 | — | 6 | B26, B28, B29 | AM-02 |
| P5-03 | 5 | First win, combos, streak tiers and vault entitlements | RISKY | P5-02 | G05, G15 | C01, C05, C06, C08, C11 | I08, I12 | 4 | B28, B31, B32, B34, B36, B46 | — |
| P5-04 | 5 | Universal hero creator and identity reference sheets | RISKY | P5-03 | G06, G11 | C01, C06, C11 | I02 | 1 | B26, B27, B40, B41, B44 | AM-02 |
| P5-05 | 5 | Equipment wardrobe and visual evolution | RISKY | P5-04 | G06, G11 | C01, C06, C11 | I02, I07 | 2 | B27, B28, B38, B39, B44 | AM-02 |
| P5-06 | 5 | Encounter model, rollout and boss lifecycle | RISKY | P5-01, P5-03, P5-05 | G05, G16, G17 | C01, C05, C06, C08, C11 | I04 | 3 | B26, B28, B30, B34, B38 | — |
| P5-07 | 5 | Boss stage art and active encounter UX | RISKY | P5-06 | G06, G16 | C01, C05, C06, C11 | I04 | 1 | B30, B33, B38, B48 | AM-02 |
| P5-08 | 5 | Companion creation, true sprite motion and evolutions | RISKY | P5-05, P5-06, P4-10 | G06, G17 | C01, C06, C11 | I05 | 0 | B27, B38, B40, B41, B48 | AM-02 |
| P5-09 | 5 | Companion lifecycle, sanctuary, memorial and resurrection | RISKY | P5-08 | G17 | C01, C05, C06, C11 | I05 | 1 | B38, B39, B40, B41 | AM-02 |
| P5-10 | 5 | Automatic companion expeditions and relationships | RISKY | P5-09, P5-03 | G05, G17 | C01, C05, C06, C11 | I06 | 1 | B26, B28, B29, B31, B41 | — |
| P5-11 | 5 | Card migration, ownership and milestone entitlements | RISKY | P5-06, P5-03 | G05, G19 | C01, C05, C08, C11 | — | 1 | B32, B33, B34, B36, B37 | AM-02 |
| P5-12 | 5 | Premium card book and rarity artwork | RISKY | P5-11 | G06, G19 | C01, C11 | — | 3 | B33, B35, B48 | AM-02 |
| P5-13 | 5 | Acquisition history, favorites and spoiler protection | RISKY | P5-12 | G19 | C01, C05, C06, C11 | I08 | 5 | B34, B35, B38, B39 | — |
| P5-14 | 5 | Crafting and fair collection completion | RISKY | P5-13 | G05, G19 | C01, C05, C11 | — | 6 | B32, B36 | AM-02 |
| P5-14b | 5 | Secure versioned collectible content packs | RISKY | P5-14, P4-12 | G19, G20 | C01, C03, C11 | — | 3 | B37 | AM-02 |
| P5-15 | 5 | Phase 5 polish and progression acceptance | LOW | P5-02, P5-03, P5-05, P5-07, P5-09, P5-10, P5-14, P5-14b | G06, G15, G18 | C01, C06, C11 | — | 0 | B48, B49 | — |
| P6-01 | 6 | Story planning, branch preparation and literary engine | RISKY | P5-15 | G10, G14 | C01, C02, C05, C06, C11 | I03, I09, I14 | 0 | B28, B29, B39, B40 | AM-02 |
| P6-02 | 6 | Manga and novel readers with cinematic sequences | RISKY | P6-01, P5-07, P5-09 | G06, G14, G16 | C01, C05, C06, C11 | I03, I04, I05 | 1 | B30, B38, B39, B40, B41 | AM-02 |
| P6-03 | 6 | Celebration presentation and reward vault UX | RISKY | P6-02, P5-03, P5-13 | G06, G15 | C01, C06, C09, C11 | I04, I08 | 0 | B28, B30, B31, B33, B35, B40, B41, B48 | AM-02 |
| P6-04 | 6 | Shared character dialogue and evolving memories | RISKY | P6-01, P5-04, P5-09 | G09, G14, G21 | C01, C02, C04, C06, C11 | I03, I05, I14 | 0 | B27, B29, B30, B39, B40, B41, B45, B47 | AM-02 |
| P6-05 | 6 | Living world renderer and central village | RISKY | P6-02, P5-08, P4-10 | G06, G17, G22 | C01, C06, C11 | I07, I09, I12 | 2 | B27, B38, B40, B41, B44, B46, B48 | AM-02 |
| P6-06 | 6 | Discoverable regions and optional light exploration | RISKY | P6-05, P6-04 | G06, G22 | C01, C06, C11 | I09 | 1 | B38, B40, B41, B44 | AM-02 |
| P6-07 | 6 | Sanctuary, expedition grounds and memorial presentation | RISKY | P6-06, P5-10 | G06, G17, G22 | C01, C06, C11 | I05, I06 | 0 | B38, B39, B41, B48 | AM-02 |
| P6-08 | 6 | Unified trophy room, adventure journal and museum | RISKY | P6-03, P6-07, P5-13 | G06, G14 | C01, C05, C06, C11 | I04, I07 | 4 | B38, B39, B40 | AM-02 |
| P6-09 | 6 | Permanent themed collections and legendary monuments | RISKY | P6-08, P5-14 | G05, G19, G22 | C01, C05, C06, C11 | I09 | 3 | B28, B36, B38, B39, B43, B44 | AM-02 |
| P6-10 | 6 | Yearly goals, annual review and monthly adventure recap | RISKY | P6-08, P4-04 | G09, G14 | C01, C06, C11 | I13 | 2 | B39, B42 | AM-02 |
| P6-11 | 6 | Prestige, endgame and lifetime progression | RISKY | P6-09, P5-05 | G05, G11 | C01, C05, C11 | — | 3 | B26, B27, B44 | AM-02 |
| P6-12 | 6 | Phase 6 polish and fantasy-world acceptance | LOW | P6-03, P6-04, P6-07, P6-08, P6-09, P6-10, P6-11 | G06, G18 | C01, C06, C11 | — | 0 | B48, B49 | — |
| P7-01 | 7 | Discovery and ranked media recommendations | RISKY | P6-12, P4-04 | G09, G23 | C01, C02, C06, C11 | I13, I14 | 0 | B28, B29, B42, B45 | AM-02 |
| P7-02 | 7 | Intelligent rituals, reminders and minimum viable adventure | RISKY | P7-01, P4-15, P4-16 | G09, G15, G23 | C01, C06, C09, C11 | I13 | 0 | B28, B29, B31, B42, B46 | — |
| P7-03 | 7 | Mihon supported integration feasibility and implementation | RISKY | P7-01 | G24 | C01, C11 | — | 0 | B45, B47 | — |
| P7-04 | 7 | Hero sync architecture decision and secure staging | RISKY | P6-12, P4-06, P4-12, P4-13 | G04, G09, G25 | C01, C04, C08, C10, C11 | I10, I11 | 1 | B45, B47, B49 | — |
| P7-05 | 7 | Web and Claude tracker parity | RISKY | P7-04, P7-02, P7-03 | G09, G25 | C01, C04, C08, C11 | I10, I11 | 1 | B45 | — |
| P7-06 | 7 | Web fantasy and collection parity | RISKY | P7-05 | G06, G09, G25 | C01, C04, C06, C08, C11 | I10, I11 | 2 | B33, B38, B40, B45 | AM-02 |
| P7-07 | 7 | Widget themes, hero scenes and wording | RISKY | P7-06, P7-02 | G06, G15, G18 | C01, C09, C11 | I12 | 5 | B31, B46 | AM-02 |
| P7-08 | 7 | Portable history import and asset export | RISKY | P7-06, P4-12, P6-08 | G08, G09, G20, G24 | C01, C02, C03, C11 | I11 | 3 | B37, B47 | — |
| P7-09 | 7 | Performance, battery, accessibility and privacy hardening | LOW | P7-07, P7-08 | G09, G18, G26 | C01, C07, C09, C11 | — | 3 | B48, B49 | — |
| P7-10 | 7 | Phase 7 integrated visual and interaction polish | LOW | P7-09 | G06, G18, G26 | C01, C06, C11 | — | 0 | B48, B49 | — |
| P7-11 | 7 | Final traceability and independent product audit | DESIGN | P7-10 | G26, G27 | C01, C06, C10, C11 | I01, I02, I03, I04, I05, I06, I07, I08, I09, I10, I11, I12, I13, I14 | 1 | B49 | AM-02 |
| P7-12 | 7 | Ultimate Bug Check and isolated release rehearsal | RISKY | P7-11 | G25, G27 | C01, C02, C03, C08, C09, C10, C11 | — | 2 | B49 | AM-02 |
| P7-13 | 7 | Owner-controlled final production release gate | RELEASE | P7-12 | G27 | C01, C10, C11 | — | 0 | B49 | — |

Counts: 58 registry batches (49 RISKY, 5 LOW, 3 DESIGN, 1 RELEASE as recorded in the source) + 2 approved N01 children. Every parent keeps its ID, dependencies, gates, contracts, cases and crosswalk rows; children inherit all of them. All other splits proposed in P4-01 remain PROVISIONAL (not listed).
