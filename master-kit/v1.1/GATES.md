# v1.1 gates and final owner decisions

> Index only. The full, immutable adopted specification is the private Master Kit v1.1 in the owner's Drive (see [README.md](README.md)). Approved amendments ([AMENDMENTS.md](AMENDMENTS.md)) govern the future scope they name. Live status and authorization live only in [../EXECUTION_ORDER.md](../EXECUTION_ORDER.md).

Source: `DECISIONS_AND_GATES.md` (sha256 `409425f3e4d1…`) (staged matrix is normative), `AUDIT_AND_VERIFICATION.md` (sha256 `289402b9c255…`).

**Every gate is OPEN.** A gate closes only with actual evidence and an explicit owner approval recorded in EXECUTION_ORDER.md. No approval is inferred from this plan or from this index.

## Gates G01–G27 (staged)

| Gate | Title | What may be authorized at entry | Design approval | Later proof | Status |
|---|---|---|---|---|---|
| G01 | Baseline & kit incorporation | P4-01 read-only report only | P4-01 report; then separately approve sanitized docs incorporation; P4-02 harness authorized afterward | P4-02 fixtures and core checks; no future fixture required for read-only entry | **CLOSED 2026-12-07** (owner; P4-02 accepted 9.6/10) |
| G02 | Tracker amendments | P4-03/P4-04 tracker behavior proposals and scope/test plan | approve reversible eligibility and metadata boundaries per batch | legacy/re-enable/filter and source tests after respective changes | OPEN |
| G03 | Release evidence and privacy | P4-05 high-water/privacy proposal | approve algorithm and synthetic provider fixtures | P4-05 tests; physical background proof P7-12 under C09 | OPEN |
| G04 | IDs, ledger dependencies and writer model | P4-06 ID/wire/writer options and read-only inventory | approve encoding/legacy mapping before migration; P7-04 revisit writer | P4-06 concurrent fixtures; later compatibility evidence; no second writer assumed | OPEN |
| G05 | Reward economy and migration | P4-07/P4-14 bounded ledger/economy design and synthetic simulations | approve C05 event taxonomy, D20 amendment or equivalent before migration; rates after simulations, before activation | P4-07 migration; P4-14 simulations; P5/P6 per-source tests | OPEN |
| G06 | Art and system-specific visual approval | P4-08 provisional global direction + bounded local/mock comparison; no final art approval | P4-10 real asset pilot separately authorized via G07; validate then approve global style and each system visual design before production UI | P4-10 actual Test art; each system physical acceptance after work; no P4-10 proof required at P4-08 | OPEN |
| G07 | Laboratory and provider spending activation | P4-09 mock harness design/authorization only (AM-01: P4-09a design, P4-09b the **real durable journal with mock providers**, not a mock journal) | **P4-09b verified as the financial authority** (C02 F01–F06 executed evidence green) plus verified provider/terms/cost/envelope and the owner's explicit G07 spending approval before paid P4-10; P4-13 extends that same authority (no second ledger) | P4-10 measured pilot; C02 journal tests P4-09/13; new spend separate | OPEN |
| G08 | Permanent storage and recovery | P4-11 manifest/restore design and headroom proposal | approve consistent snapshot/recovery protocol before P4-11/12; provider costs separately | P4-11 download proofs; P4-12 exact restore/pruning tests; P4-17 vertical slice | OPEN |
| G09 | Privacy boundaries and prayer aggregate proof | P4-12 privacy threat model/key recovery design; P4-15 projection proposal | approve encrypted container design before work; local-only until projection inference proof and owner approval | P4-12/15 recovery and adversary tests; reapprove P7-04/05/06 before sync exposure | OPEN |
| G10 | Generation and canon contract | P4-13 queue/accounting/canon interface proposal; bounded mock work | approve C02/C06 job, version and budget semantics before product queue; story specifics G14 later | P4-13 failure/finance tests; P4-17 slice; P6-01 branch tests | OPEN |
| G11 | Universal hero, class conversion and prestige | P4-14 hero conversion and simulation plan | approve exact class mapping after simulation before state migration; P5-04/05 visual design G06 and prestige P6-11 separately | migration equality and evolution/ascension proof after each batch | OPEN |
| G12 | Prayer and habit rules | P4-15 local habit/salat method and rate options | approve timing, eligibility, rewards and private data flows before implementation | P4-15 DST/reward/private tests; C09 before background activation | OPEN |
| G13 | Fitness verification and consequence | P4-16 read-only integration evidence/manual fallback proposal | approve method, permissions and weekly/rate rules before work | attendance and privacy tests, physical evidence with permission | OPEN |
| G14 | Narrative, manga and character continuity | P5-01 canon/interface and bounded story mock; preliminary cadence | approve schema/spoiler contract before P5-01; P6-01 literary plan; P6-02 same-scene bounded prototype then reader/chapter visual approval | P5-01 synthetic continuity; P6-01/02 actual story and reader tests; future prototype not required at P5-01 | OPEN |
| G15 | Celebrations and behavioral safety | P5-03 reward visibility/vault design; safe display options | approve entitlement and non-distracting presentation before work; P6-03 cinematic prototype/approval; quiet/motion protected | P5-03 ownership; P6-03 physical safety/reveal proof; C09 if background | OPEN |
| G16 | Encounter timing and full reward scope | P5-06 encounter policy with G17 lifecycle substage (before any encounter activation) | approve boundaries, full bundle vs FINISH, catch-up companion lifecycle and correction contract before P5-06; visual stages P5-07 separately | P5-06 encounter/undo/legacy tests; P6-02 chapter fulfillment later | OPEN |
| G17 | Companion lifecycle, animation and expeditions | P5-06 shared catch-up/replay/final lifecycle policy only; P5-08 sprite prototype scoped later | approve lifecycle with G16 before encounter activation; P5-08 real sprite design with G06; P5-09/10 state/gift rules before work | P5-08 motion, P5-09 lifecycle, P5-10 gifts, P6-07 sanctuary tests | OPEN |
| G18 | Phase visual, UX and behavioral acceptance | P4-17 and each phase benchmark/checklist proposal (calibrate before affected work) | approve thresholds and bounded quality fixes; no data changes under LOW | physical comparison after phase, C06 slice Phase 4; risky child if needed | OPEN |
| G19 | Card templates, rarity and economy | P5-11 migration/odds proposal; P5-12 visual prototype; P5-14 crafting simulation | approve eligibility/odds before activation; six tiers before UI; optional crafting transform separately | P5-11 ownership, P5-12/13 gallery/provenance, P5-14 simulation and spend tests | OPEN |
| G20 | Pack and import/export security | P5-14b secure schema threat model and sample pack; P7-08 import/export design | approve namespace/rights/limits and import policy before respective work | fuzz/import/restore tests after each implementation | OPEN |
| G21 | Memory and conversations | P6-04 memory data flow and bounded dialogue prototype | approve retention/knowledge/permission and sample dialogue before product engine | memory delete/export/restore, no spoofed state, privacy and quality | OPEN |
| G22 | World controls and building unlocks | P6-05 bounded world/controls prototype permission before renderer; R13 undecided | validate physical mock and approve renderer/controls and building rules before product implementation; P6-06/07 separately | device/culling/accessibility and persistent unlock proof after work | OPEN |
| G23 | Discovery and reminder policies | P7-01 discovery and P7-02 reminder design/test plan | approve data/sources/feedback/frequency and C09 physical harness before background use | accuracy, opt-out, safety and measured outcome tests | OPEN |
| G24 | Integration feasibility and source terms | P7-03 read-only supported API/terms; P7-08 supported formats | approve bounded integration/fork only with evidence, otherwise approved manual fallback | physical integration or documented limitation; import sample tests | OPEN |
| G25 | Web/connector parity, staging and deployment plan | P7-04 staging and writer compatibility design | approve isolated test and parity scope; no live deployment; writer change only if explicit | cross-client/staging/security proof; P7-12 rehearsal; production steps G27 | OPEN |
| G26 | Measured quality and final audit | P7-09 read-only profiling/calibrated acceptance plan | approve bounded fixes; split any persistent/security/cost changes into risky children | actual device comparisons, P7-10 polish, P7-11 semantic audit | OPEN |
| G27 | Ultimate Bug Check and explicit production approval | P7-11 independent audit; P7-12 isolated real-save rehearsal separately authorized | approve rehearsal scope, actual compatibility matrix and final candidate readiness; P7-13 each live action separately approved | P7-12 full regression/readback; P7-13 post-release health/acceptance; release itself excluded from readiness | OPEN |

G01 note: the P4-01 report and the documentation incorporation are separate stages of G01. **G01 stays OPEN** until P4-02 delivers its harness proof. Stage record (owner, 2026-12-07): stage 1 report ACCEPTED; stage 2 documentation incorporation ACCEPTED (review 9.6/10). G01 remains OPEN until the P4-02 proof is accepted. **Stage 3: P4-02 harness proof ACCEPTED 2026-12-07 (final review 9.6/10, Hobbies Test 231 `7cb744f`); G01 CLOSED by the owner.**

Phase 4 stage record (P4 safety closeout, 2026-12-14; records only, closes nothing): the owner approved these Phase 4 stages, each gate stays **OPEN** until its later proof and the owner's explicit closing. G02: P4-03/P4-04 accepted. G03: P4-05 accepted. G04: P4-06 accepted (two-phone numbering revisit P7-04). G05: P4-07 accepted, P4-14a/b accepted (D155, D157, D158). G06: P4-08 provisional direction, P4-10 lab art (no final art approval). G07: stage 1 envelope D148 (P4-10), P4-09b verified by the owner 2026-12-13 (AC4), P4-13a extends the same journal; the provider-side OpenAI hard limit ($100 a month, enforced) is set by the owner 2026-12-14; the GitHub reviewer / non-admin token part is still open (DEFERRED "P4-09b closeout"). G08: D152/D153 designs, P4-11 and P4-12a accepted. G09: D159 (P4-12b) and D161 (P4-15) designs, P4-12b, P4-15a/b and P4-17c accepted. G13: D162 design, P4-16 integrated; the at-the-gym phone proof is deferred by the owner to the app finish. G14: P5-01 early design D170–D173 only. G18: D164 thresholds; the Phase 4 full run (P4-17b) green; the Phase 4 sign-off is the owner's.

## Final owner decisions FQ01–FQ15 and budget BUD-01

| ID | Confirmed direction | Destinations |
|---|---|---|
| FQ01 | C final-only production | P7-11, P7-12, P7-13 |
| FQ02 | C permanent themed collections | P6-09 |
| FQ03 | B + G3 full encounter rewards/chapter, intelligent boundaries | P5-06, P6-02 |
| FQ04 | B start active titles at current progress | P5-06, P5-08 |
| FQ05 | C aggregate XP, identifiable prayer local; privacy gate | P4-15, P7-04 |
| FQ06 | D + custom €100 creation + €40 lab, confirmed €140; after completion €10→€20 approved, recurring infrastructure separate | P4-09, P4-13 |
| FQ07 | C unified art with controlled variations | P4-08, P4-10 |
| FQ08 | D + H1 + P1 + M1 significant memories, define hero, contextual dialogue, evolve | P5-04, P6-04 |
| FQ09 | B predictable prep, only affected unreleased content changes | P5-01, P6-01 |
| FQ10 | B four reveal levels + exact driving preference; safety conflict gate | P5-03, P6-03 |
| FQ11 | D + O1 full permanent downloads + low-space warning | P4-11, P4-12, P7-08 |
| FQ12 | D + P4 early isolated lab + approved routing/manual override + €40 | P4-09, P4-10, P4-13 |
| FQ13 | D + W3 hybrid world + central village and regions | P6-05, P6-06, P6-07 |
| FQ14 | D manual rituals + feedback-based reminders | P7-02 |
| FQ15 | C global identity early, system-specific approval before implementation | P4-08, P4-17, P5-15, P6-12, P7-10 |
| BUD-01 | Direct latest authorization €140 initial allowance, further spend only with explicit approval; planning only, no implementation | P4-09, P4-13 |

BUD-01 is a budget policy only: it authorizes no spending. Spending needs the G07 activation described in AM-01.

G07 note (owner clarification, 2026-12-07, AM-01): before any paid activation, P4-09b must be the **verified** financial authority. P4-10 may start only after P4-09b is verified, C02 F01–F06 evidence is green and the owner explicitly approves a G07 envelope. P4-13 extends the same journal authority (or migrates it loss-free); it never creates a second ledger. G07 stays OPEN until then.
