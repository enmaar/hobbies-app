# v1.1 integration and activation register (index) + AI consumer roles

> Index only. The full, immutable adopted specification is the private Master Kit v1.1 in the owner's Drive (see [README.md](README.md)). Approved amendments ([AMENDMENTS.md](AMENDMENTS.md)) govern the future scope they name. Live status and authorization live only in [../EXECUTION_ORDER.md](../EXECUTION_ORDER.md).

Source: `registers/INTEGRATION_ACTIVATION.md` (sha256 `61ef2a8c1184…`). All rows PENDING until producer and consumer approvals record the actual contract, fixture and owner sign-off.

| Row | Producer | Consumer | Record contract (proposed) | Pending state / fallback | Integration fixture | Status |
|---|---|---|---|---|---|---|
| I01 | P4-07 | P4-13, P4-17 | stable entitlement v + job ref | earned/pending; generic local reveal | log→job→verified asset→offline→restore→reveal with no double charge/claim | PENDING |
| I02 | P4-16 | P5-04, P5-05 | fitness event/evolution trigger v | fitness reward works, visual evolution pending | third visit and later hero transformation exactly once; no retro grant | PENDING |
| I03 | P5-01 | P6-01, P6-02, P6-04 | canon event/dependency and spoiler frontier v | structured events, draft pending; no invented story | multi-title branch change and reader/dialogue same canon; old chapters unchanged | PENDING |
| I04 | P5-06, P5-07 | P6-02, P6-03, P6-08 | encounter/stage/chapter/victory entitlement v | full reward earned, generic immediate win; manga pending | full catch-up vs true FINISH, checkpoint overlap, Undo/restore and late fulfill once | PENDING |
| I05 | P5-08, P5-09 | P6-02, P6-04, P6-07 | companion identity/lifecycle/scene request v | detail/signature local, story/conversation/sanctuary pending | abandon then revive while art pending; same identity, memorial, completed accessible | PENDING |
| I06 | P5-10 | P6-07 | expedition event/specialty/gift v | gift earned and history accessible; environment pending | only real hobby activity; no regrant on sanctuary render | PENDING |
| I07 | P5-05 | P6-05, P6-08 | hero appearance/owned house tier v | existing look/gallery retained; residence pending | old look selected, approved new house, day/night, restore preserves ownership | PENDING |
| I08 | P5-03, P5-13 | P6-03 | vault entitlement + reveal/version/visibility | reward recorded; safe generic presentation | show once, interrupted/restarted reveal, spoiler-safe, no new claim | PENDING |
| I09 | P5-01, P6-01 | P6-05, P6-06, P6-09 | validated story/world unlock event v | unlocked event durable; region display pending | region/monument permanently unlocked after consumer; no walking rewards | PENDING |
| I10 | P4-15 | P7-04, P7-05, P7-06 | approved private-filtered projection v | full local XP; remote disabled until G09 proof | subtraction/inference and key recovery; no private fields on any client | PENDING |
| I11 | P4-03, P4-06, P4-07, P4-11 | P7-04, P7-05, P7-06, P7-08 | versioned wire, event/asset manifest | old client compatible or closed; UI parity pending | golden contracts per producer; web/connector/portable restore end-to-end | PENDING |
| I12 | P6-05, P5-03 | P7-07 | scene manifest/streak tier v | widget retains previous safe visual or honest pending | multiple widgets, time/day-night, low-memory, no paid generation | PENDING |
| I13 | P4-04, P4-15, P4-16 | P6-10, P7-01, P7-02 | verified outcome/habit/metadata projections | existing recommendations and factual history; new discovery pending | privacy separation, no fake progress, feedback and stats totals | PENDING |
| I14 | P4-13 | P6-01, P6-04, P7-01 | job/finance intent and approval envelope v | mock or approved job queue; feature disabled if unsupported | text/image/chat/recommendation cost, branch invalidation and no duplicate billing | PENDING |

## I14 / C02 extension (AM-02): every generation path, one financial gateway

**Financial authority (AM-01 clarification, owner 2026-12-07):** I14's producer is P4-13, but the financial authority it uses is the journal **verified in P4-09b**. No paid activation (P4-10 or any later consumer) happens before P4-09b is verified; P4-13 extends that authority and never adds a second ledger.

I14's source consumers (P6-01, P6-04, P7-01) are kept. AM-02 adds every batch that can create, request, retry or fall back to generated content. Roles:

- **FINANCIAL AUTHORITY / GATEWAY**: owns the journal and the single gateway.
- **PAID CONSUMER**: its approved scope causes provider requests; every request, retry, background job, queue item and fallback goes only through the gateway (reserve pending liability → dispatch → settle).
- **POTENTIAL PAID CONSUMER**: may generate content if its approved scope does; bound by C02/I14 "where applicable". Its JIT prompt must state which role it actually has; if it generates nothing it is recorded as reader/non-consumer.
- **ENTITLEMENT PRODUCER**: earns the right to content (milestone, prestige, resurrection, card unlock); writes an entitlement only, never spends.
- **CACHED-CONTENT READER**: shows stored, already-generated assets; never spends; a missing asset shows an honest placeholder, never a silent request.
- **FINANCE VERIFIER**: audits/rehearses the journal and gateway.
- **NON-CONSUMER**: no generation in v1.1 scope; becomes a consumer only through a new approved amendment.

**P7-07 widgets never trigger paid generation** (also I12's fixture). Web and Claude connector (P7-05/P7-06) never dispatch paid requests unless an approved amendment routes them through the same gateway.

Verification (both required, neither replaces the other): **static** — no provider client or provider credential outside the gateway module; **runtime** — every dispatched provider request has a matching authorization record and pending journal entry, dispatch logs reconcile with the journal, unauthorized dispatch is refused (fail closed), tested with mock providers before any paid use.

No new feature and no spending permission is implied by any role below.

| Batch | Title | Role(s) |
|---|---|---|
| P4-01 | Baseline reconciliation and execution contract | NON-CONSUMER |
| P4-02 | Test harness and exact restore timing | NON-CONSUMER |
| P4-03 | Tracker eligibility and reversible Kobo deactivation | NON-CONSUMER |
| P4-04 | Metadata, connected apps and honest recommendation ranking | NON-CONSUMER |
| P4-05 | Release tracking reliability | NON-CONSUMER |
| P4-06 | Stable IDs and operation contracts | NON-CONSUMER |
| P4-07 | Auditable reward ledger and legacy migration | ENTITLEMENT PRODUCER |
| P4-08 | Global visual identity and design system approval | NON-CONSUMER |
| P4-09a | Financial architecture approval | FINANCIAL AUTHORITY / GATEWAY |
| P4-09b | Durable financial journal (mock only) | FINANCIAL AUTHORITY / GATEWAY |
| P4-10 | Real art and motion feasibility laboratory | PAID CONSUMER |
| P4-11 | Permanent asset manifest and full offline library | CACHED-CONTENT READER |
| P4-12 | Asset backup, encrypted privacy and exact recovery | CACHED-CONTENT READER |
| P4-13 | Production-capable generation queue and AI Workshop core | FINANCIAL AUTHORITY / GATEWAY, PAID CONSUMER |
| P4-14 | Economy, universal hero migration and mastery design | NON-CONSUMER |
| P4-15 | Shared habit engine and private prayer tracking | ENTITLEMENT PRODUCER |
| P4-16 | Basic-Fit attendance and weekly fitness progression | ENTITLEMENT PRODUCER |
| P4-17 | Phase 4 polish and foundation acceptance | CACHED-CONTENT READER |
| P5-01 | Story canon and media spoiler boundaries | POTENTIAL PAID CONSUMER |
| P5-02 | Milestones, personal objectives, quests and game master | POTENTIAL PAID CONSUMER, ENTITLEMENT PRODUCER |
| P5-03 | First win, combos, streak tiers and vault entitlements | ENTITLEMENT PRODUCER |
| P5-04 | Universal hero creator and identity reference sheets | PAID CONSUMER |
| P5-05 | Equipment wardrobe and visual evolution | PAID CONSUMER |
| P5-06 | Encounter model, rollout and boss lifecycle | ENTITLEMENT PRODUCER |
| P5-07 | Boss stage art and active encounter UX | PAID CONSUMER |
| P5-08 | Companion creation, true sprite motion and evolutions | PAID CONSUMER |
| P5-09 | Companion lifecycle, sanctuary, memorial and resurrection | PAID CONSUMER, ENTITLEMENT PRODUCER |
| P5-10 | Automatic companion expeditions and relationships | NON-CONSUMER |
| P5-11 | Card migration, ownership and milestone entitlements | POTENTIAL PAID CONSUMER, ENTITLEMENT PRODUCER |
| P5-12 | Premium card book and rarity artwork | PAID CONSUMER |
| P5-13 | Acquisition history, favorites and spoiler protection | ENTITLEMENT PRODUCER, CACHED-CONTENT READER |
| P5-14 | Crafting and fair collection completion | POTENTIAL PAID CONSUMER, ENTITLEMENT PRODUCER |
| P5-14b | Secure versioned collectible content packs | POTENTIAL PAID CONSUMER |
| P5-15 | Phase 5 polish and progression acceptance | NON-CONSUMER |
| P6-01 | Story planning, branch preparation and literary engine | PAID CONSUMER |
| P6-02 | Manga and novel readers with cinematic sequences | PAID CONSUMER |
| P6-03 | Celebration presentation and reward vault UX | POTENTIAL PAID CONSUMER, CACHED-CONTENT READER |
| P6-04 | Shared character dialogue and evolving memories | PAID CONSUMER |
| P6-05 | Living world renderer and central village | POTENTIAL PAID CONSUMER |
| P6-06 | Discoverable regions and optional light exploration | POTENTIAL PAID CONSUMER |
| P6-07 | Sanctuary, expedition grounds and memorial presentation | POTENTIAL PAID CONSUMER, CACHED-CONTENT READER |
| P6-08 | Unified trophy room, adventure journal and museum | POTENTIAL PAID CONSUMER, CACHED-CONTENT READER |
| P6-09 | Permanent themed collections and legendary monuments | POTENTIAL PAID CONSUMER, ENTITLEMENT PRODUCER |
| P6-10 | Yearly goals, annual review and monthly adventure recap | POTENTIAL PAID CONSUMER |
| P6-11 | Prestige, endgame and lifetime progression | PAID CONSUMER, ENTITLEMENT PRODUCER |
| P6-12 | Phase 6 polish and fantasy-world acceptance | NON-CONSUMER |
| P7-01 | Discovery and ranked media recommendations | PAID CONSUMER |
| P7-02 | Intelligent rituals, reminders and minimum viable adventure | NON-CONSUMER |
| P7-03 | Mihon supported integration feasibility and implementation | NON-CONSUMER |
| P7-04 | Hero sync architecture decision and secure staging | NON-CONSUMER |
| P7-05 | Web and Claude tracker parity | CACHED-CONTENT READER |
| P7-06 | Web fantasy and collection parity | POTENTIAL PAID CONSUMER, CACHED-CONTENT READER |
| P7-07 | Widget themes, hero scenes and wording | CACHED-CONTENT READER |
| P7-08 | Portable history import and asset export | CACHED-CONTENT READER |
| P7-09 | Performance, battery, accessibility and privacy hardening | NON-CONSUMER |
| P7-10 | Phase 7 integrated visual and interaction polish | CACHED-CONTENT READER |
| P7-11 | Final traceability and independent product audit | FINANCE VERIFIER |
| P7-12 | Ultimate Bug Check and isolated release rehearsal | FINANCE VERIFIER |
| P7-13 | Owner-controlled final production release gate | NON-CONSUMER |
