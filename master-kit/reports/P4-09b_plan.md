# P4-09b Durable financial journal (mock providers only): build plan for owner approval

**Status:** PLAN APPROVED by the owner 2026-12-09 23:55 UTC (card: "Approve, Neon setup at the end").

**Authorization record (C01).** Owner card "GO P4-09b + free motion test" (thread "Plan the next batch group", 2026-12-09 23:41 UTC). Gate G07, stage *journal implementation and verification with mock providers* (AM-01). Permitted: the journal schema and functions, the money-side gateway with a mock provider, sweep, reconciliation, export, rebuild, the `lab` workflow and its checks, the safety-lock additions, the four ID kinds, tests. Not permitted: any provider key, any paid request, any provider account, any change to the live Supabase project, anything on `main`. Owner stops inside the batch: the free Neon sign-up (no card) and the GitHub lab setup (`lab` branch rule + three environments). Evidence due: executed C02 F01–F06 + the P4-09 prompt cases + the two mandatory preconditions of `P4-09a_design.md` §13. Budget €0. G07 stays OPEN after this batch (AM-01).

**Approved design:** `reports/P4-09a_design.md` (D131–D138) is binding; this file only says how it is built. Spec files read for this batch (SHA-256 equal to `v1.1/MANIFEST.tsv`): `prompts/P4-09.md`, `specs/AUDIT_CORRECTIVE_CONTRACTS.md` (C02).

**Risk label (D144):** LOW-RISK: no backup format, no data migration of the app, no signing, no release. Because it adds ID kinds (`apr`, `fint`, `fatt`, `frec`), it still gets **one external ChatGPT review** (D144). No phone test (no visible app change). Two fresh internal reviewers (D110). Parallel with the motion test (D99): no shared code; this batch never touches the Hero/drawing code.

## What gets built (all in the public repo, no secrets)

| Part | Where | What |
|---|---|---|
| Journal | `finance/journal.sql` | one migration in its own schema `fin`: journal head (the one lock), accounts, approvals, intents, attempts, reconciliation runs, the hash-chained append-only ledger; `SECURITY DEFINER` functions only, fixed `search_path`, `REVOKE … FROM PUBLIC`, READ COMMITTED check, insert trigger that refuses any row not at head + 1 with the head hash, update/delete/truncate triggers; roles `fin_owner` (no login), `fin_gateway`, `fin_reconciler`, `fin_owner_admin`, `fin_reader`; ledger events incl. `INTENT`, `INTENT_STATUS`, `LATE_ANSWER` (precondition 2) |
| Gateway | `finance/gateway.mjs` | reserve → mark sending (committed before any call) → call → record → settle/hold; sweep with 2-minute leases and 10-minute hold rule; worst-case arithmetic (exact decimals, ÷ ECB rate × 1.05 × 1.21, rounded up once); refuses stale rates (> 4 days), unknown or unbounded prices, frozen journal |
| Mock provider | `finance/mock-provider.mjs` | scripted prices per billable dimension, timeouts, charged and free failures, late answers, overcharges, duplicate and fake callbacks; counts outbound calls. A real adapter does not exist and the runner refuses to start without a provider key, so zero paid calls is structural |
| Reconcile, export, rebuild | `finance/reconcile.mjs`, `export.mjs`, `rebuild.mjs` | match holds to (mock) usage records, `ADJUST`/`UNMATCHED_CHARGE`/freeze; private export with the chain head hash; rebuild every cache and the duplicate-key protection from the chain and compare |
| Tests | `finance/tests/*.test.mjs` | F01–F06, recovery, enforcement, property test (ledger sums = attempt states), golden FX/VAT cases, lock-removed control run; run on every change in CI on the throwaway Postgres 16 (build.yml) |
| Lab workflow | `.github/workflows/lab.yml` | started by the owner only, runs only from branch `lab`; jobs bound to environments `lab-admin` (install/upgrade journal), `lab-send` (mock self-check run; no provider key exists), `lab-reconcile` (reconcile + export). Prints no connection strings, prompts or keys; a log check fails the run if they appear |
| Workflow check | `scripts/lab-workflow-check.mjs` (in build.yml) | no other workflow names a lab environment or uses `pull_request_target`; the lab workflow runs only on `workflow_dispatch` from `lab`; with a self-test |
| Safety lock (precondition 1) | `.claude/hooks/guard.py` + tests | blocks Claude from pushing to `lab` (git and refs API), approving deployments (`pending_deployments`), and writing environments, rulesets or branch protection through the API |
| ID kinds | `web/ids.js`, `hobbies-mcp/ids.ts`, `data/Ids.kt`, `WIRE_CONTRACT.md` §6, shared golden cases | `apr`, `fint`, `fatt`, `frec` added together (D128 spelling); the wire contract and sync table are not touched |
| Emulator | `scripts/smoke.sh` section `P4-09b` | targeted run (D145): core set + a short check that the app still knows every earlier ID kind and the new ones, and that a backup holds no journal data |

## Owner steps (after everything is green in CI, with exact click-by-click instructions then)

1. **Neon:** sign up free (no card), one project, Postgres 16, EU region. Copy its owner connection string only into the GitHub environment `lab-admin` (never in chat).
2. **GitHub:** create branch `lab` from `integration`, a ruleset so only the owner can change it (no bypass list), and three environments (`lab-admin`, `lab-send`, `lab-reconcile`): required reviewer = owner, deployment branch = `lab` only.
3. **Run 1** (owner clicks "Run workflow" on `lab`, approves the commit Claude names): installs the journal on Neon and creates the login roles from passwords the owner generated and stored as environment secrets (exact steps given then), runs the mock self-check and an export. Claude never sees any of these values.
4. **Run 2** a few days later: the journal is still there and the chain verifies (multi-day check), plus a negative check that a run from a work branch gets no secrets.

## Acceptance criteria

1. Every case in `P4-09a_design.md` §9 executed and green on the CI throwaway database, including the lock-removed control run that must fail.
2. Both §13 preconditions built and tested.
3. Zero paid calls (structural + counted); no key, no provider account.
4. Neon install + self-check run green, and a later run shows the journal kept and verified (after the owner steps).
5. Unit tests + targeted emulator run green; two internal reviews ≥ 9.0; one ChatGPT review; no open financial, privacy or security finding.
6. G07 stays OPEN; P4-10 still needs its own owner GO and spending approval.
