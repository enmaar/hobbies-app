# P4-09a Financial architecture: design for owner approval

**Status:** DRAFT, waiting for internal review (D110) and the owner's decision card. Not approved.

**Authorization record (C01).** Owner exact words: "ok start" (2026-12-09 09:47 UTC) to the offer "open G07, and I start the P4-09a money plan beside P4-06", then the card choice "Yes, plan now, accept after P4-06" (09:48 UTC). Gate G07, stage *design only* (AM-01). Scope: paper design of the financial authority. Not permitted: code, fixtures, builds, tests, provider or backend accounts, keys, spending. Evidence due now: this design + two internal reviews; evidence due later (P4-09b): executed C02 F01–F06. Dependencies: P4-08 accepted; P4-06 **design approved (D125–D130), not yet accepted**: P4-09a is accepted only after P4-06 is accepted, with a re-check against P4-06's final ID rules (owner card). Expiry: none; G07 stays OPEN after P4-09a and after P4-09b (AM-01).

**Class:** DESIGN (read-only). Parallel with P4-06 (RISKY) under D99: no shared code, state, server or test environment; shared files are only the registers (EXECUTION_ORDER, DECISIONS), merged after P4-06. Branch `claude/project-thread-8qpjcl` from integration `22fd8bf`.

**Inputs read** (Drive kit, each SHA-256 equal to `v1.1/MANIFEST.tsv`): `prompts/P4-09.md`, `specs/AI_GENERATION_AND_BUDGET.md` §§1–6, `specs/AUDIT_CORRECTIVE_CONTRACTS.md` C01/C02/C09/C11, `specs/ARCHITECTURE_AND_DATA.md` §§1–6, `DECISIONS_AND_GATES.md` (G07, FQ06, FQ12, BUD-01), `TESTING_AND_ACCEPTANCE.md`, `registers/ORIGINAL_BATCH_CROSSWALK.md`, `registers/ORIGINAL_ACCEPTANCE_CASES.md`. Repo: `v1.1/AMENDMENTS.md` (AM-01, AM-02), `v1.1/GATES.md`, `v1.1/INTEGRATION.md` (I14), `DECISIONS.md` D108, D125–D130 (P4-06 branch).

**Trace.** B27, B30, B37, B40, B41, B48; A07, A45, Idea-A11, FQ06, FQ12, BUD-01. P4-09 has **no primary original acceptance case** (`ORIGINAL_ACCEPTANCE_CASES.md`); the supporting cases of those B-batches belong to P5-01…P7-09 and are about rewards, packs, art and performance, not money. Disposition: none applies to P4-09a; P4-09b re-checks this. B48 (performance/battery) applies later only if a background runner is ever proposed (none is).

---

## 1. What the financial authority is (and is not)

One **journal** outside every game save: the only place that says how much money is approved, reserved, spent or uncertain. Every paid request in this project (lab images now, AI Workshop, story, chat, recommendations later: AM-02) asks the journal first and is recorded before it leaves. The journal is not a game feature: it grants no reward, holds no game state, and the phone app never writes it in P4-09a/b/P4-10.

Not in scope: picking the image provider or model (G07 at P4-10), the product queue and job states (P4-13/G10), operational €10/month pop-ups in the app (P4-13), any real request.

## 2. Accounts and envelopes (BUD-01, FQ06, FQ12)

All amounts are **whole euro cents, gross** (VAT and currency margin included); never floating point.

| Account | Ceiling | Kind | Rule |
|---|---:|---|---|
| `INITIAL` (parent) | €140.00 | one-time | sum of the two below can never pass €140 |
| `INITIAL/LAB` | €40.00 | one-time | P4-10 lab only |
| `INITIAL/CREATION` | €100.00 | one-time | first app assets (P4-13+) |
| `OPERATIONAL/<yyyy-mm>` | €10.00, owner may raise that month to at most €20.00 total | monthly, Europe/Brussels calendar month | starts only at an explicit, owner-dated operational transition (P4-13); no carry-over, no automatic renewal |

- Moving money between LAB and CREATION, raising any ceiling, or spending past €20 in a month needs a new owner approval entry. Planning never authorizes spending.
- An **envelope** is the owner's spending approval, stored as an approval record: account, amount (a ceiling for that account, never added on top of it: approving €15 for a month makes the month €15, not €25), provider + model, allowed categories, maximum worst-case cost per request, maximum number of requests, maximum attempts per request, valid from/until, the owner's exact words and the message they came from. No envelope, an expired one, or a request outside its scope = refused.
- Notices: LAB at 50 %, 80 % and 100 % of the envelope (shown in the lab report and the thread). OPERATIONAL keeps €8 and €10, plus 80 %/100 % of a raised ceiling (P4-13 builds them).
- Unused money is never transferred automatically; the operational transition settles or carries every open liability to the window it was approved in (C02).

## 3. Journal records

| Record | Key | Contents | Rules |
|---|---|---|---|
| Financial account | `INITIAL`, `INITIAL/LAB`, … | ceiling (from approvals), frozen flag | one row each; the lock point for reservations |
| Approval | `apr_<32 hex>` | §2 fields, `grant` / `revoke` | written only by the owner-admin role, after the owner's explicit words |
| Intent | `fint_<32 hex>` | one logical paid request: account, approval id, category, logical request key (unique), provider/model, quote version, worst-case estimate, game/entitlement reference (empty in the lab) | a logical request key can have only one intent: a restart, retry, screen redraw or callback can't create a second |
| Attempt | `fatt_<32 hex>` | intent, attempt number, idempotency key sent to the provider (if it supports one), status, provider request id, raw usage numbers | at most the envelope's attempts per intent |
| Ledger entry | sequence number | `RESERVE`, `RELEASE`, `SETTLE`, `ADJUST` (late invoice/VAT/FX), `HOLD` (uncertain), `DISPOSE` (owner decision on a hold), `FREEZE`/`UNFREEZE`, `APPROVE`/`REVOKE`, `TRANSFER`; amounts in cents and in provider currency with the FX rate and its date; actor role; time (UTC) | **append-only**: no update or delete, refused by the database itself; each entry carries the hash of the previous one (hash chain) |

IDs follow P4-06 D128 *minted* ids (`<kind>_<32 hex>`, made once and stored before first use). The kinds `apr`, `fint`, `fatt` are registered in the shared ID registry in P4-09b, after P4-06 is accepted (shared ID contract changes one at a time, D99).

Balances are **derived** from the ledger, never stored as a separate counter: `settled` = SETTLE + ADJUST; `outstanding` = open reservations + holds, both at worst case.

## 4. Reserving money (F02, F06)

Inside **one database transaction that locks the account rows** (account, its parent and, when used, the month), every request is checked against every cap it touches:

`available = ceiling − settled − outstanding − safety margin`, for the sub-account, `INITIAL` (€140) and the month.

Refused (nothing sent, intent marked "deferred: budget") when: any `available` is smaller than the worst-case estimate, the price is unknown, the envelope is missing/expired/out of scope, the attempt limit is reached, or the account or the whole journal is frozen. Because all reservations take the same lock, two workers, two devices or two runs can't both spend the last euro.

- **Worst-case estimate** = dated primary price (provider currency) × the request's maximum size/count × FX (latest ECB reference rate + 5 %) × 1.21 (Belgian VAT, standard rate) rounded **up** to the cent. Settlement replaces it with the real gross amount once known (invoice or usage record); the difference is an `ADJUST` that keeps the original approval window.
- **Safety margin** = max(€1.00, 5 % of the ceiling): the lab can really reserve at most €38.00 of €40.
- Illustrative (spec §3): €8.00 settled + €1.20 reserved under €10 with no margin leaves €0.80, so a €1.00 request is deferred.

## 5. Sending, retries and uncertainty (F03)

1. Reserve (§4) → 2. write the attempt as **SENDING and commit** → 3. only then call the provider → 4. record the answer (provider request id, usage) → 5. settle and release the unused part.

- **Crash or timeout after step 2** (no clear answer): the attempt becomes **HELD** at its full worst case. It is **never re-sent automatically**. It is resolved only by matching the provider's own usage/billing records, or by an owner disposition. "It timed out" is never treated as "it cost nothing".
- **Known failures:** a failure the provider documents as free (refused before work starts) releases the reservation; a charged failure settles like a success. Unknown = HELD.
- **Retry** = a new attempt with a new reservation, only after the previous attempt has a known end, and only within the envelope's attempt limit. Bounded backoff, no endless regeneration; a person (owner) re-queues after the limit.
- **Callbacks** (if a provider uses them): accepted only when authenticated and matching an existing attempt's provider request id; a repeat is a no-op (unique provider + request id); an unknown or fake callback is refused and logged, never creates an intent or money movement.
- **Expired approval:** an attempt can't start after its envelope expires; an attempt already sent keeps its liability in the original window.
- **Cancellation:** cancel at the provider if supported; money is released only when the provider confirms no charge; otherwise held/settled as charged.

## 6. Saves, restores and devices (F01, F04)

- The journal is never part of a game save, backup, export or sync row. A game restore, reinstall, new phone, other save history, new key or app update can't rewind, reset or touch it.
- A game backup may later (P4-13) keep **read-only receipts** (intent id, amount, journal sequence + hash) to show history; restoring them never writes the journal. A restored old pending job can't send anything: new generation always needs a new intent and reservation.
- Results that arrive for something no longer valid are kept aside (quarantined) and still counted as spent.
- **Provider switch:** caps belong to the account, not to the provider; a new provider needs a new envelope.
- **Manual console use** of a provider is not allowed during the lab unless first recorded as a manual intent under an envelope. The reconciliation (§7) catches anything unrecorded and freezes.

## 7. Freeze, reconciliation and recovery (F05, F06)

- **Fail closed:** if the gateway can't reach the journal, the hash chain doesn't verify, or the journal answers anything unexpected, nothing is sent. Nothing earned in the game depends on this (the lab has no game state; later, earned items stay pending with the generic art, spec §5).
- **Freeze** (whole journal or one account) on: provider overcharge, an invoice or usage line that matches no attempt, a reconciliation difference above €0.10 or 2 % (whichever is larger), suspected key leak, hash-chain break. While frozen nothing new is reserved. Only an owner `UNFREEZE` entry lifts it.
- **Reconciliation** after every lab run and monthly: journal vs the provider's usage/billing export, converted at the invoice's real rate; late invoices, VAT and FX corrections become `ADJUST` entries in the original window, even if that pushes it over its ceiling (shown honestly as an overrun; that account then stays frozen until the owner decides).
- **Independent history:** besides the database, after each lab run the runner produces an export of the new entries with the chain head hash; it is stored privately (owner's project files or Drive), never in the public repository or public CI logs/artifacts. With the provider's own invoices this gives three independent records. If the journal is ever lost, dispatch stays frozen; it is rebuilt from the last export + provider records, every gap counts as liability at worst case, and the owner disposes.
- **Credential leak:** freeze, revoke the provider key, reconcile, owner disposition before any new envelope. Provider-side spending limits, where they exist, are an extra fence only; the journal never claims a provider can't bill more than reserved.

## 8. Where the journal lives (isolated, non-production; cost shown first)

Checked 2026-12-09 on the providers' own pages ([Supabase pricing](https://supabase.com/pricing), [Supabase billing](https://supabase.com/docs/guides/platform/billing-on-supabase), [Neon pricing](https://neon.com/pricing), [Cloudflare D1 pricing](https://developers.cloudflare.com/d1/platform/pricing/)).

| Option | Cost | Fit | Verdict |
|---|---|---|---|
| **A. New free Neon Postgres project** (owner signs up, no card) | €0 | plain Postgres 17 like the live stack and the CI throwaway database, so the journal SQL is tested on CI exactly as P4-06 does; free projects are not paused (they sleep after 5 idle minutes and wake on the next connection); 1 GB storage; separate vendor = fully isolated from the live Supabase project | **Recommended** |
| B. Cloudflare Workers + D1 (free) | €0 | never paused, always-on HTTP endpoint (useful if P4-13 later needs a server gateway); but SQLite (a second SQL dialect), new tooling (wrangler), not testable on the existing CI Postgres | alternative; revisit at G10/P4-13 for the product gateway |
| C. A third Supabase project | free plan allows only 2 active projects per person and both slots are in use; Pro ≈ $25–45/month | recurring infrastructure is not approved (BUD-01) | rejected |
| D. A schema inside the live Supabase project | €0 | not isolated; live project changes need owner approval (rule 8) and D85 | rejected |

Plus, in every option: the **CI throwaway Postgres** (already used by P4-02…P4-06) runs all F01–F06 tests on every change, at €0.

**Who sends the paid requests (P4-10 lab):** a small runner started by the owner as a manual GitHub Actions run (allowed because the owner asks for it, rule 12), using the provider key and the journal connection as GitHub secrets set by the owner (owner direction 2026-12-07: key only as a GitHub secret at P4-10/G07). The repository is public, so the runner **never prints prompts, outputs, keys or connection strings** and never uploads outputs as public artifacts; outputs go to private storage chosen at P4-10. The phone never holds a provider key (C02).

**Database roles:** `fin_gateway` may only call the journal functions (reserve, mark sending, record result) and can't edit tables, create approvals or unfreeze; `fin_owner_admin` (approvals, dispositions, freeze/unfreeze) is used only after the owner's explicit words; nobody can update or delete ledger entries (database trigger, also for the table owner).

## 9. What P4-09b builds and proves (mock providers only, zero paid requests)

Builds: the journal schema and functions (one migration, applied to the CI database and, after owner sign-up, the Neon lab project), the runner with a **mock provider** (scripted prices, timeouts, charged/free failures, duplicate and fake callbacks, overcharges), the export and reconciliation tools, the ID kinds `apr`/`fint`/`fatt`. No provider key exists in P4-09b, and the runner refuses to start a real adapter without one, so zero paid calls is structural, plus a test that counts outbound provider calls = 0.

Executed evidence required (C02 F01–F06 + P4-09 prompt):

| Case | Test |
|---|---|
| F01 | settle €9, then restore a game snapshot taken at €4 (synthetic Hobbies Test backup round trip): journal still €9 + open liabilities, nothing reset |
| F02 | parallel workers (≥ 20) and two "devices" racing for LAB, CREATION, `INITIAL` €140 and a month raised €10 → €20: total reserved never passes any cap; ceiling raise = new total, not added |
| F03 | kill the runner between reserve / sending / answer; timeout after send; duplicate and fake callbacks; expired envelope: no automatic resend, holds at worst case, duplicates no-op, fakes refused |
| F04 | reinstall / new phone / old save history / provider switch / manual console intent / leaked-key drill: nothing resets; switch needs a new envelope; leak freezes |
| F05 | month change in Europe/Brussels, initial → operational transition with open holds, late invoice, VAT/FX correction, cancellation with unpaid or uncertain liability: each lands in its original window, overruns shown and frozen |
| F06 | journal unreachable, broken hash chain, unknown price, overcharge: fail closed, nothing sent, nothing earned lost |
| P4-09 extra | concurrent reserve, unknown price, failed/retried charge, fake callback, cross-role isolation (gateway can't approve/unfreeze/edit; lab never touches the real profile), cancellation, expired approval, journal and runner survive restarts (database restart in CI + a multi-day check on the Neon project), zero paid calls |

Risk RISKY (money + persistence); one external ChatGPT review (D110). C09: no background job; runs are manual only.

## 10. Proposed decisions (provisional numbers D131–D138; renumbered at integration if P4-06 uses them)

- **D131 Journal home:** a separate free Neon Postgres project (option A), never the live Supabase project or any game save; all tests also on the CI throwaway database. Cost €0; the owner creates the account at the start of P4-09b.
- **D132 Money rules:** whole euro cents, gross; accounts LAB €40 + CREATION €100 under one €140 cap; later OPERATIONAL €10/month (owner may raise to at most €20 that month), Europe/Brussels month, no carry-over, no automatic transfer.
- **D133 Envelope = owner approval record** (scope, per-request worst case, request and attempt limits, expiry, owner words). Only the owner-admin role writes it; a raise sets a new total.
- **D134 Reservation:** one locked transaction checks every cap; worst case = dated price × max size × (ECB + 5 %) × 1.21, rounded up; unknown price refused; safety margin max(€1, 5 %).
- **D135 Record before sending, never blind retry:** SENDING is committed before the network call; anything uncertain is HELD at worst case until matched with provider records or disposed by the owner; bounded attempts; duplicate callbacks no-op, unknown ones refused.
- **D136 Append-only, hash-chained journal** with private exports after every run and reconciliation against provider invoices; mismatch, overcharge or key doubt freezes; only the owner unfreezes.
- **D137 Saves never touch money:** no game restore, reinstall, new phone, key change or sync can rewind or reset the journal; game backups may only carry read-only receipts.
- **D138 Lab sending:** owner-started manual runs only, provider key and journal access as owner-set GitHub secrets, nothing sensitive in public logs/artifacts, the phone never holds a key; P4-09b is mock-only with structural zero paid calls.

## 11. Acceptance criteria for P4-09a

1. Covers every AM-01 item: journal model, F01–F06 rules, isolated backend choice with cost shown first, envelope/BUD-01 enforcement, restore/retry/idempotency (§§2–9).
2. Two fresh-context internal reviews (D110) both ≥ 9.0, with no open financial, privacy or security finding.
3. Owner approval of the design and of D131–D138 on a decision card (G07 design stage; no spending).
4. P4-06 accepted, and this design re-checked against P4-06's final ID rules (owner card 2026-12-09).
5. Nothing built, bought, created or connected; G07 stays OPEN.

## 12. Risks and open items (for G07 at P4-10, not decided here)

- Exact provider, model, dated price, terms, data retention, whether the provider honours an idempotency key and documents free failures: verified at G07; until then every timeout is a hold.
- VAT treatment of a private Belgian buyer and the provider's billing currency: the 21 % + 5 % margin is conservative; first real invoice checks it.
- Neon free-plan details can change; P4-09b re-checks the page before sign-up and the design works on any plain Postgres.
- Public CI logs: a leak of prompts or outputs is a privacy risk; P4-09b adds a log check that fails the run if journal-protected fields appear.
- The product gateway for app-triggered generation (P4-13) may need an always-on server (option B or similar): decided at G10, extending this journal, never a second ledger (AM-01).
