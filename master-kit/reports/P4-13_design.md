# P4-13: design (generation queue core, one money journal for every paid job)

Status: **APPROVED** by the owner's design card 2026-12-12 05:32 UTC ("Approve as proposed") = **D154**. Implementation
notes (P4-13a): the job ID uses the existing D128 kind `job` (`job_<32 hex>`, already registered) instead of a new
`gjob` kind; identity/canon versions are integers (1 until Phase 5); the logical key leaves the target VERSION out (D154:
the version can move up under A-L6, the job stays the same); each paid try has its own logical key (`:t1`,
`:t2`), because the journal never re-reserves a settled intent. The report (`reports/P4-13.md`) lists every deviation.
Branch `claude/project-thread-3g1qic` from `integration` `29d7393` (includes P4-12a, #21).
Kit files read (read-only, to `/tmp` only, all hashes match `v1.1/MANIFEST.tsv`): `prompts/P4-13.md`,
`ROADMAP_REVISED.md`, `specs/AUDIT_CORRECTIVE_CONTRACTS.md` (C01, C02, C03, C06, C08, C09, C11),
`specs/ARCHITECTURE_AND_DATA.md` §§1–2, `specs/AI_GENERATION_AND_BUDGET.md` §§1–6, `DECISIONS_AND_GATES.md` (G07, G08, G10),
`TESTING_AND_ACCEPTANCE.md`, `registers/ORIGINAL_BATCH_CROSSWALK.md`, `registers/ORIGINAL_ACCEPTANCE_CASES.md`,
`registers/INTEGRATION_ACTIVATION.md` (I01, I14), `registers/BATCH_REGISTRY.json`, `registers/NEW_FEATURES.md`.

## 1. Authorization and label
- Owner: "Go p4-13 to p4-15" (project thread, 2026-12-12 05:25 UTC) = a preauthorized sequence (D110). This thread
  does only P4-13; P4-14 and P4-15 start in fresh threads after P4-13 is accepted and merged.
- Dependencies: P4-09b verified (G07 note, AM-01), P4-11 accepted + integrated (#20), P4-12a accepted + integrated (#21).
- Label: **RISKY** (D144: the picture database gets a schema migration v1 → v2; the lab money journal gets a
  loss-free schema upgrade). New ID kinds + the money journal → **one external ChatGPT review** (rule 21) besides the
  two internal reviewers; one targeted emulator run; one owner phone test of a Hobbies Test build.
- Spending: **none.** Mock provider only; zero paid requests (structurally refused). A later paid product run needs its
  own owner envelope on the `INITIAL/CREATION` account (G07 owner stop). No new server, no Supabase change.
- **Split (C11 A16, as the P4-01 report proposed):** **P4-13a** = queue + money core (this design). **P4-13b** = the
  real-app AI Workshop screen (spoiler-safe status, owner priority controls, manual requests), which is a visual/taste
  batch for later (before P4-17, its own card). P4-13a only gets a plain Hobbies Test page to prove the queue.

## 2. What P4-13a builds

| Part | What it does |
|---|---|
| **Job record** (phone, `library.db` v2, Room migration v1 → v2, exported schema) | One row per generation job: `gjob_<32 hex>` (new ID kind, D128 minted), **logical key**, category, target asset ID + version, entitlement ref, save-history ID, identity/canon versions (text, empty until Phase 5), quality profile, route version, priority class, state, attempts, provider request ref, intent ref (`fint_…`), result SHA-256, safe status text. Jobs are device-only, like the outbox: **not in backups** (backup format stays 14). |
| **Logical key** | `category + target asset@version + entitlement ref + save-history ID + identity/canon versions + quality profile + ordinal`. The same key = the same job forever, on any phone, after any restore. A deliberate re-do by the owner = next ordinal = a new job and a new money intent (never a silent reroll). |
| **Job states** (kit AI_GEN §3) | `PLANNED → RESERVED → DISPATCHED → RESULT_RECEIVED → VALIDATED → STORED → READY`, plus `DEFERRED_BUDGET`, `OFFLINE_WAIT`, `NEEDS_REVIEW`, `RETRYABLE_FAILURE`, `PERMANENT_FAILURE`, `CANCELLED_UNRELEASED`, `STALE_DEPENDENCY`. Every change is one database transaction with an event row. Job READY ≠ owned or revealed (those stay in the picture library and reward ledger). |
| **Planner** | Turns an earned entitlement into a job. The **model or server never writes earned state**: it can only deliver bytes for a job that already exists. No AI grant, no XP, no reveal. |
| **Priority** | Hero first, then boss victories, then companion evolutions, then everything else; ties = oldest entitlement first. Lower classes always get a turn when higher ones are empty or waiting; nothing earned is ever dropped. |
| **Retry limits** | At most 2 attempts per job (as in P4-10), backoff, then `PERMANENT_FAILURE` that only an owner re-queue (new ordinal) restarts. An uncertain send is **never** retried blindly: it waits for the journal to settle it (D135). |
| **Routing** | A versioned, owner-approved route table (category → provider, model, quality profile, price version). A manual override per job may only choose another **approved** route; it can't skip cost, privacy or quality checks. Provider outage → job waits (`OFFLINE_WAIT`), a switch only to an approved fallback route. |
| **Fallback** | No picture yet, a cap reached or a failure: the app shows its generic local picture + "your art is on its way". Logging, +1, rewards and the offline app never wait on the queue ("no logging blocker"). |
| **Preparation horizon** | P4-13a plans jobs only for **already-earned** entitlements (horizon 0). The "prepare the next likely stage" setting is built as an interface with the value 0; real values come with the Phase 5 categories (hero, bosses, companions). |
| **Safe metadata** | Status texts, file names, notifications and accessibility labels show only the category ("hero picture", "boss picture"), never a title, name or locked spoiler. A test checks this. |
| **Privacy** | A job with privacy class `PRIVATE` (prayer, future habit records) is refused by the planner and the gateway (G09). This keeps P4-12b and P4-15 free. |
| **Money (journal, `finance/`)** | The **same** P4-09b journal (no second ledger). Product intents carry the job ID, save-history ID and entitlement ref; the journal refuses a second intent for the same logical key, so a restored or second phone can't pay twice: it gets the existing result instead. A per-model price table (P4-10 D148 deferred item). Test-build jobs (`com.hobbies.tracker.test`) can only use the mock provider ("test mode can't charge production"). The open deferred items marked "P4-13" are closed (export amounts as text, late free refusal freeze, recovered charges attributed to their approval, operational post-export month window, key-case check) or re-dated with a reason in DEFERRED. |
| **Operational €10 → €20** | Already in the journal (P4-09b: operational start, standing envelope, month open, raise ≤ €20). P4-13a adds the **notices** as journal read-outs: €8 notice, €10 "allow up to €20 this month?" prompt, and 80 % / 100 % of a raised ceiling. Shown in the lab run summary now; the in-app pop-up comes with the always-on gateway (§4 b). Nothing is switched to operational now. |
| **Exchange format** (phone ↔ gateway) | Two strict, versioned JSON files: a *job batch* (phone → gateway) and a *result batch* (gateway → phone: job ID, intent ID, SHA-256, size, type, provenance). Results enter the phone only through the P4-11 checked download path. Golden fixtures shared by the Kotlin and Node tests (C08). |
| **Lab journal upgrade** | A loss-free upgrade of the Neon lab journal (AM-01): verify chain + totals before, upgrade, verify again; every P4-10 charge (36 attempts, €1.18 reconciled) carries over exactly. Run by the owner from the lab workflow (admin approval), like the P4-09b install. |
| **Hobbies Test page "Generation queue"** | Plans synthetic jobs, runs them through an in-app mock gateway, shows every state, and has test hooks for: duplicate request, duplicate callback, kill mid-job, provider outage/switch, unknown cost, cap reached, failed output, cancellation, restored pending job, stale result. The real app gets the code switched **off** (I14: "feature disabled if unsupported"). |
| **A-L6 (P4-11 entry condition)** | A picture registered with the same ID + version but other bytes now fails with a clear error and the queue issues the next version **with** its owner refs; no asset without an owner. |

## 3. Acceptance criteria (proofs)
1. Concurrency + duplicates: two workers, two phones, a restart, a recomposition and a repeated callback for one job
   → one intent, one charge, one READY picture.
2. Unknown cost / no route / no envelope / frozen journal → refused before sending, job `DEFERRED_BUDGET`, nothing lost.
3. Provider outage and switch: waits, then only an approved fallback route; no double charge.
4. Late invoice, month boundary, budget extension (€10 → €15 = €15 total), €8/€10 notices: correct numbers (F05).
5. Failed output (bad bytes, wrong type, size) → rejected, charge still accounted, job retried at most once, then needs owner.
6. Cancellation: unsent job → `CANCELLED_UNRELEASED`, money released; a sent job's charge is settled, never dropped.
7. Restored pending job (old save, new phone, F01/F04): the journal total never goes down; the job reattaches to its
   existing result or waits; it never sends again under the old key.
8. Stale result (other save history, other version, after a restore) → quarantined, still charged (C03).
9. Locked asset metadata: no spoiler in any status text, file name or label.
10. Test build cannot charge: a test-package job on a paid route is refused by the gateway.
11. F01–F06 rerun on the upgraded journal, plus the loss-free lab upgrade (before/after totals equal).
12. I01/I14 producer contracts: entitlement → job → reservation → verified picture → offline display → restore, with
    golden fixtures; the consumer side (Phase 5/6) stays pending.
13. C09 physical background: **not** in this batch (no background worker; jobs run when the test page asks). Reported
    as "not authorized, not claimed".

Tests: JVM unit tests (state machine, keys, priority, routing, metadata, migration v1 → v2 with Room's helper),
Node journal tests on the CI Postgres (existing F01–F06 + new product cases), a new `P4-13` smoke section
(targeted run with the core set, D145), original-case lines B28/B30/B33/B37/B40/B41/B48 in the report (proved here or
left to the batch the crosswalk names; no acceptance by mapping alone).

## 4. Decisions for the owner (one card)
| # | Question | Proposal |
|---|---|---|
| a | Split | **P4-13a now** (queue + money core, mock only); **P4-13b** (real-app AI Workshop screen) later with its own card, before P4-17 |
| b | Who sends paid jobs | **Owner-started lab runs for now** (GitHub lab workflow, as in P4-10; €0, no new service). An always-on gateway (needed for the seamless €10/month go-live) is decided later with its own card and cost shown first |
| c | Priority | Hero, then boss victories, then companion evolutions, then the rest; ties oldest first; nothing dropped |
| d | Retries | At most 2 attempts per job, then the owner re-queues; never a blind retry |
| e | Label and review | RISKY + 2 internal reviewers + 1 ChatGPT review + targeted emulator run + one owner phone test (Hobbies Test "Generation queue" page). No spending |

New decision number on approval: **D154**. G07, G08 and G10 stay OPEN (this is G10's design stage; the tests and the
owner's approval after work move it on).

## 5. Out of scope
Any paid request, the real-app AI Workshop (P4-13b), an always-on server, background workers on a phone (C09),
real categories and the preparation-horizon values (Phase 5), story/canon specifics (G14), the encrypted private box
(P4-12b: **not affected**; P4-13a stores nothing private and refuses `PRIVATE` jobs, so P4-12b can get its own card any
time before P4-15).
