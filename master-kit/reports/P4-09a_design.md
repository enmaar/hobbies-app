# P4-09a Financial architecture: design for owner approval

**Status:** **ACCEPTED 2026-12-09** (DESIGN, delegated technical acceptance under D110: final internal verification 9.2 / 9.0; design approved by the owner 10:09 UTC; condition "accept after P4-06" met: P4-06 accepted 13:54 UTC; re-check in §14 found no conflict). G07 stays OPEN; nothing built, bought or set up.

**Authorization record (C01).** Owner exact words: "ok start" (2026-12-09 09:47 UTC) to the offer "open G07, and I start the P4-09a money plan beside P4-06", then the card choice "Yes, plan now, accept after P4-06" (09:48 UTC). Gate G07, stage *design only* (AM-01). Scope: paper design of the financial authority. Not permitted: code, fixtures, builds, tests, provider or backend accounts, keys, spending. Evidence due now: this design + two internal reviews; evidence due later (P4-09b): executed C02 F01–F06. Dependencies: P4-08 accepted; P4-06 **design approved (D125–D130), not yet accepted**: P4-09a is accepted only after P4-06 is accepted, with a re-check against P4-06's final ID rules (owner card). Expiry: none; G07 stays OPEN after P4-09a and after P4-09b (AM-01).

**Class:** DESIGN (read-only). Parallel with P4-06 (RISKY) under D99: no shared code, state, server or test environment; shared files are only the registers (EXECUTION_ORDER, DECISIONS), merged after P4-06. Branch `claude/project-thread-8qpjcl` from integration `22fd8bf`.

**Inputs read** (Drive kit, each SHA-256 equal to `v1.1/MANIFEST.tsv`): `prompts/P4-09.md`, `specs/AI_GENERATION_AND_BUDGET.md` §§1–6, `specs/AUDIT_CORRECTIVE_CONTRACTS.md` C01/C02/C09/C11, `specs/ARCHITECTURE_AND_DATA.md` §§1–6, `DECISIONS_AND_GATES.md` (G07, FQ06, FQ12, BUD-01), `TESTING_AND_ACCEPTANCE.md`, `registers/ORIGINAL_BATCH_CROSSWALK.md`, `registers/ORIGINAL_ACCEPTANCE_CASES.md`. Repo: `v1.1/AMENDMENTS.md` (AM-01, AM-02), `v1.1/GATES.md`, `v1.1/INTEGRATION.md` (I14), `DECISIONS.md` D108, D125–D130 (P4-06 branch).

**Trace.** B27, B30, B37, B40, B41, B48; A07, A45, Idea-A11, FQ06, FQ12, BUD-01. P4-09 has **no primary original acceptance case** (`ORIGINAL_ACCEPTANCE_CASES.md`); the supporting cases of those B-batches belong to P5-01…P7-09 and are about rewards, packs, art and performance, not money. Disposition: none applies to P4-09a; P4-09b re-checks this. B48 (performance/battery) applies later only if a background runner is ever proposed (none is).

---

## 1. What the financial authority is (and is not)

One **journal** outside every game save: the only place that says how much money is approved, reserved, spent or uncertain. Every paid request in this project (lab images now; AI Workshop, story, chat, recommendations later: AM-02) asks the journal first and is recorded before it leaves. The journal grants no reward, holds no game state, and the phone app never writes it in P4-09a/b/P4-10.

**Where the P4-09 prompt's other clauses go** (C11 A15/A16 disposition, AM-01 split):

| P4-09 clause | Home |
|---|---|
| ledger / reservation / approvals, F01–F06 rules, backend choice | this design (P4-09a) |
| provider abstraction (money side): the request spec the journal needs (§3 intent: category, logical key, provider account/model, quote version, every billable dimension's maximum, envelope, privacy class) and the mock provider | built in P4-09b |
| provider abstraction (product side): identity references, canon/spoiler versions, quality profile, job states (AI_GEN §2–3) | P4-13 / G10, extending the same gateway |
| provenance | money provenance (provider account, model, quote version, attempt, provider request id, output SHA-256) is in the journal from P4-09b; asset provenance and manifest: P4-11 / G08 |
| independent artifact store | P4-10 lab outputs go to owner-private storage with their SHA-256 recorded on the attempt; the permanent store is P4-11 / G08 |
| €40 lab sub-account within €140, mock financial authority outside game saves, durable intent, ambiguous delivery | §§2–7 here, built and proven in P4-09b |
| approved providers, current quotes, request limits, terms | G07 at P4-10 (not decided here) |

Not in scope: picking the provider or model, the product queue (P4-13/G10), the operational €10/month notices in the app (P4-13), any real request.

## 2. Accounts and envelopes (BUD-01, FQ06, FQ12)

All amounts are **whole euro cents, gross** (VAT and currency margin included); arithmetic in exact `numeric`, never floating point.

| Account | Fixed ceiling | Kind | Usable after safety margin |
|---|---:|---|---:|
| `INITIAL` (parent) | €140.00 | one-time | €133.00 |
| `INITIAL/LAB` | €40.00 | one-time, P4-10 lab only | €38.00 |
| `INITIAL/CREATION` | €100.00 | one-time, first app assets (P4-13+) | €95.00 |
| `OPERATIONAL/<yyyy-mm>` | €10.00; the owner may raise that month to at most €20.00 total | monthly, Europe/Brussels calendar month, only after an explicit owner-dated operational transition (P4-13); no carry-over, no automatic renewal | €9.00 (raised: €19.00) |

- **Ceilings are fixed by BUD-01** and change only through an owner `TRANSFER` (LAB ↔ CREATION) or an owner raise; database checks keep LAB + CREATION ceilings ≤ €140.00 and any month ≤ €20.00. So the lab can never quietly use creation money.
- **Envelope** = the owner's spending approval for one account: amount, provider account + model, allowed categories, maximum worst case per request, maximum number of requests, maximum attempts per request, valid from/until, the owner's exact words and their source. An envelope's amount can never exceed what is left in its account. Each request names exactly one envelope. Raising a month sets a new total (€15 means €15, not €10 + €15).
- No envelope, an expired or revoked one, or a request outside its scope = refused. Planning never authorizes spending.
- Notices: LAB at 50 %, 80 %, 100 % of the envelope (lab report + thread). OPERATIONAL keeps €8 and €10, plus 80 %/100 % of a raised ceiling (P4-13 builds them).
- The operational transition keeps every open reservation and hold in the window it was approved in (C02).
- **Owner clarification (2026-12-09 10:08 UTC, thread):** the €140 covers app creation and initial creation costs only; after go-live it is replaced by the €10–€20 monthly cap. In that operational phase spending must be **seamless: no approval per image or per request**. So at the operational transition the owner gives **one standing monthly envelope** (€10 every Europe/Brussels month, all approved categories, request/attempt limits as safety fences) that applies automatically each month; the owner is only asked when a cap gets close: the €8 notice, and at €10 one pop-up to allow up to €20 for that month (never more). The same idea applies before go-live: one envelope covers a whole approved batch (e.g. the P4-10 lab's 18 images), never one approval per image. Unused initial money does not carry into the monthly cap unless the owner decides otherwise at the transition.

## 3. Journal records

| Record | Key | Contents |
|---|---|---|
| Journal head | single row | sequence counter, last hash; **the one lock every write takes** (§4) |
| Financial account | `INITIAL`, `INITIAL/LAB`, … | name and parent only; its ceiling and frozen state are derived from ledger events |
| Approval (envelope) | `apr_<32 hex>` | §2 fields as given in its `APPROVE` event; revocation, requests used and amount used are derived from the ledger |
| Intent | `fint_<32 hex>` | one logical paid request: account, approval, category, **logical request key (unique)**, provider account, model, quote version + date, each billable dimension's maximum, worst-case estimate, privacy class, game/entitlement reference (empty in the lab), status (`ACTIVE`, `DEFERRED_BUDGET`, `DONE`, `ABANDONED`) |
| Attempt | `fatt_<32 hex>` | intent, attempt number, idempotency key sent to the provider (if supported), state (§5), provider request id, raw usage numbers, output SHA-256 |
| Reconciliation run | `frec_<32 hex>` | time, source (provider usage export / invoice id), totals compared, result, entries it caused |
| Ledger entry | gapless sequence number | type (below), account, approval, intent, attempt, amount in cents and in provider currency, VAT part, FX rate + its date, actor role, time (`clock_timestamp()` read after the lock), month window, previous hash, own hash |

- **Logical request key** = category + target reference + quality profile + **ordinal**. The same key can only ever have one intent, so a restart, retry, redraw, restore or callback can't make a second one. A deliberate re-generation (owner re-queue) gets the next ordinal, so it is a new intent, never a blocked duplicate. A `DEFERRED_BUDGET` intent is reused (same key) when money is available again.
- IDs follow P4-06 D128 minted ids (`<kind>_<32 hex>`, made once, stored before first use). The kinds `apr`, `fint`, `fatt`, `frec` are added to the shared ID registry in P4-09b, after P4-06 is accepted (shared ID contract changes one at a time, D99).
- **Ledger entry types** (every money-relevant change is one; nothing money-relevant changes outside the ledger): `GENESIS` (BUD-01 ceilings), `APPROVE`, `REVOKE`, `TRANSFER`, `RAISE` (month), `OPERATIONAL_START`, `FREEZE`, `UNFREEZE`, `RESERVE`, `MARK_SENDING`, `RECEIVED`, `HOLD`, `RELEASE`, `SETTLE`, `DISPOSE`, `ADJUST`, `UNMATCHED_CHARGE`, `RECON` (a reconciliation run's result). The intent/attempt/approval/account rows are **caches**: their state columns change only inside the function that writes the matching ledger event, in the same transaction, and P4-09b rebuilds them from the chain and checks they match. Only the ledger is append-only and chained.
- **Money per attempt is one state at a time:** `RESERVE` puts its worst case in *reserved*; `HOLD` moves that same amount from reserved to *held* (and ends it as a reservation); then exactly **one closing entry**: `RELEASE` (0: nothing sent, or the provider confirmed no charge), `SETTLE` (the real gross amount) or `DISPOSE` (an owner-set amount from 0 upwards, with a reason). `ADJUST` is a signed correction allowed after **any** closing entry (late invoice, VAT, FX, a "free" refusal that was billed after all). A charge the reconciler finds with no attempt at all is booked as `UNMATCHED_CHARGE` and freezes.
- **Balances, derived per account** (parents = sum of children): *reserved* = `RESERVE` amounts with neither `HOLD` nor a closing entry; *held* = `HOLD` amounts with no closing entry; *spent* = `SETTLE` + `DISPOSE` + `ADJUST` + `UNMATCHED_CHARGE`; *ceiling* = `GENESIS` ± `TRANSFER` / `RAISE`; *frozen* = last of `FREEZE`/`UNFREEZE`. P4-09b has a property test: the ledger sums equal the sum over every attempt's current state, for random interleavings.

## 4. Reserving money (F02, F06)

**Every write to the journal takes the journal-head row lock first** (`SELECT … FOR UPDATE`, READ COMMITTED, inside a `VOLATILE` database function), and only then, in separate statements, reads balances and appends. This is enforced, not a convention: login roles have **no table privileges at all**, only `EXECUTE` on `SECURITY DEFINER` functions with a fixed `search_path`; the functions refuse to run at any isolation level other than READ COMMITTED; and a `BEFORE INSERT` trigger on the ledger itself locks the head and refuses any row whose sequence is not head + 1 or whose previous hash is not the head hash, so no insert path can skip the lock. Read-only balance views need no lock (one statement = one consistent snapshot) and no money decision is made from them. One lock for everything means: no two writes ever see the same balance, no deadlocks (there is no second lock to order), and the hash chain and the gapless sequence number are assigned under the same lock. Volume is tiny (tens of requests), so one lock costs nothing. P4-09b tests it under exactly this isolation level, including a deliberate attempt with the lock removed to show the test catches over-reservation.

Under that lock a request is checked against **every cap it touches**: its envelope (amount and request count), its sub-account, `INITIAL` (€140) and, later, its month:

`available = ceiling − spent − reserved − held − safety margin` (safety margin = max(€1.00, 5 % of the ceiling); envelopes use the amount left in their account, which already includes the margin).

Refused, nothing sent, intent `DEFERRED_BUDGET` (or refused outright) when: any cap is short of the worst case, any billable dimension is unpriced or unbounded, the FX rate is too old, the envelope is missing/expired/revoked/out of scope or its request count is used up, the attempt limit is reached, or the account or journal is frozen. A `TRANSFER` or `RAISE` that would put a ceiling below what is already spent + reserved + held is refused.

**Worst case (exact numeric, rounded up to the cent once, at the end):**
`EUR = (Σ over every billable dimension: dated primary price × declared maximum + any per-request fee or provider minimum) ÷ ECB rate (provider currency per 1 EUR) × 1.05 × 1.21`

Billable dimensions include input text tokens, reference/input images, output tokens, output images by size/quality, edit surcharges and per-request minimums. Dividing by the ECB rate converts to euro; × 1.05 is the currency margin, × 1.21 Belgian standard VAT; both are only safety margins and the real invoice settles it (VAT stored separately on `SETTLE`). The gateway fetches the ECB daily reference rate and stores it with its date on the intent; the function refuses a rate older than 4 calendar days (this fails closed on long holiday weekends, e.g. the Tuesday after Easter: acceptable). The request sent to the provider carries exactly the maxima declared on the intent (output count, size, max tokens), so the provider can't be asked for more than was reserved. P4-09b carries golden arithmetic cases, e.g. $0.10 at 1.1600 USD/EUR → 0.10 ÷ 1.16 × 1.05 × 1.21 = €0.10953 → €0.11 (a version that forgot the conversion would give €0.13), and $1.00 + $0.02 fee at 0.9000 → €1.43990 → €1.44.

Illustrative (spec §3): €8.00 settled + €1.20 reserved under €10 with no margin leaves €0.80, so a €1.00 request is deferred.

## 5. Sending, retries and uncertainty (F03)

Attempt states and the only legal moves (enforced by the database):

`RESERVED → SENDING → RECEIVED → SETTLED` · `RESERVED → RELEASED` · `SENDING → HELD` · `RECEIVED → HELD` (answer but no usage numbers) · `HELD → SETTLED` / `DISPOSED` · `SENDING → RELEASED` only on a provider-documented free refusal.

Every state change commits in the same transaction as its ledger event.

1. **Reserve:** `RESERVE` + attempt in `RESERVED`, with a lease (owner worker id, 2 minutes).
2. **Mark sending:** `MARK_SENDING` is committed (with the idempotency key) **before** any network call, as a conditional change (`RESERVED` and lease still mine → `SENDING`); the worker sends only if exactly this change succeeded.
3. Call the provider. 4. Record the answer (`RECEIVED`, provider request id, usage). 5. `SETTLE` the real gross amount (or `RELEASE` for a documented free refusal).

- **Crash after 1, before 2:** nothing was sent; the sweep releases the reservation only once its lease has expired (`RESERVED → RELEASED`), so it can never take a live worker's reservation, and that worker's step 2 then fails safely.
- **Crash or timeout after 2 without an answer:** the sweep (run by the gateway at every start and before every new reservation) moves `SENDING` older than 10 minutes to **HELD** at the full worst case.
- **Crash after 4, before 5:** the sweep settles `RECEIVED` from the stored usage numbers, or moves it to `HELD` if they are missing. It is **never re-sent automatically**. "It timed out" is never "it cost nothing".
- **A real answer arriving after HELD** is stored on the attempt; the hold ends only through the reconciler matching it to provider usage (`SETTLE`) or an owner `DISPOSE`; anything billed later is an `ADJUST`.
- **Known failures:** documented free refusal → `RELEASE`; charged failure → `SETTLE`; anything else → `HELD`.
- **Retry** = a new attempt with a new reservation, only after the previous one ended in a known state, within the envelope's attempt limit, with bounded backoff. After the limit only the owner re-queues (new ordinal).
- **Callbacks** (if a provider uses them): accepted only when authenticated and matching an existing attempt's provider request id; a repeat is a no-op (unique provider account + request id); an unknown or fake callback is refused and logged and never moves money.
- **Expired envelope:** no new attempt starts; one already sent keeps its liability in its original window.
- **Cancellation:** cancel at the provider if supported; money is released only when the provider confirms no charge, otherwise held or settled as charged.

## 6. Saves, restores and devices (F01, F04)

- The journal is never part of a game save, backup, export or sync row. A game restore, reinstall, new phone, other save history, new key or app update can't rewind, reset or touch it.
- A game backup may later (P4-13) keep **read-only receipts** (intent id, amount, journal sequence + hash) to show history. Restoring them never writes the journal. A restored pending job that tries to send again presents its old logical key and is refused as a duplicate; genuinely new generation always needs a new intent and reservation.
- Results for something no longer valid are quarantined and still counted as spent.
- **Provider switch:** caps belong to the accounts, not the provider; a new provider or provider account needs a new envelope.
- **Manual console use** of a provider is not allowed during the lab unless first recorded as a manual intent under an envelope; reconciliation catches anything unrecorded and freezes.

## 7. Freeze, reconciliation and recovery (F05, F06)

- **Fail closed:** if the gateway can't reach the journal, the hash chain doesn't verify, the database compute is suspended (e.g. a free-plan quota ran out) or the journal answers anything unexpected, nothing is sent. Nothing earned in the game depends on this (the lab has no game state; later, earned items stay pending with generic art, spec §5).
- **Freeze** (journal or one account): written automatically by the gateway or the reconciler on an overcharge, an invoice/usage line matching no attempt, a reconciliation difference above max(€0.10, 2 %), a hash-chain break or a suspected key leak; also by the owner. While frozen nothing new is reserved. **Only the owner can `UNFREEZE`.**
- **Reconciliation** (a `frec_` record) after every lab run and monthly: journal vs the provider's usage/billing export at the invoice's real rate. Matches settle holds; late invoices, VAT and FX differences become `ADJUST` entries in the original window, even when that pushes it over its ceiling (shown honestly as an overrun; that account then stays frozen until the owner decides).
- **Tampering is detected, not prevented:** tables are owned by a no-login role; login roles have no table privileges (only the functions, §4); row and truncate triggers refuse any update or delete of ledger rows; cache rows are rebuilt from the chain and compared; a canonical byte encoding (fixed number and time formats, computed in the database) is hashed into the chain. Someone with the database owner's console access could still disable that, so the chain plus the private exports are what reveal it.
- **Independent history:** after each lab run a journal export with the chain head hash is pulled into owner-private storage (owner's project files or Drive) by a private session using the read-only `fin_reader` role, or encrypted in CI to the owner's public key (the private key never leaves the owner); never as a public artifact or log. With the provider's invoices that makes three independent records. The Neon free plan only keeps a 6-hour restore window, so the export is what recovery relies on.
- **Recovery:** if the journal is lost or its chain doesn't verify: dispatch stays frozen; rebuild from the last export + provider usage records; every gap counts as liability at worst case; only an owner `UNFREEZE` reopens.
- **Credential leak:** freeze, revoke the provider key, reconcile, owner disposition before any new envelope. Provider-side spending limits, where they exist, are an extra fence only; the journal never claims a provider can't bill more than reserved.

## 8. Where the journal lives (isolated, non-production; cost shown first)

Checked 2026-12-09 on the providers' own pages ([Supabase pricing](https://supabase.com/pricing), [Supabase billing](https://supabase.com/docs/guides/platform/billing-on-supabase), [Neon pricing](https://neon.com/pricing), [Cloudflare D1 pricing](https://developers.cloudflare.com/d1/platform/pricing/)).

| Option | Cost | Fit | Verdict |
|---|---|---|---|
| **A. New free Neon Postgres project** (owner signs up, no card) | €0 | plain Postgres, the same engine as the live stack and the CI throwaway database (CI uses Postgres 16; P4-09b pins the same major version on Neon); free projects are not paused (they sleep after 5 idle minutes and wake on the next connection); 1 GB storage; 6-hour restore window; separate vendor = fully isolated from the live Supabase project | **Recommended** |
| B. Cloudflare Workers + D1 (free) | €0 | never paused, always-on HTTP endpoint (useful if P4-13 needs a server gateway); but SQLite (a second SQL dialect), new tooling (wrangler), not testable on the existing CI Postgres | alternative; revisit at G10/P4-13 |
| C. A third Supabase project | free plan allows only 2 active projects per person and both are in use; Pro ≈ $25–45/month | recurring infrastructure is not approved (BUD-01) | rejected |
| D. A schema inside the live Supabase project | €0 | not isolated; live project changes need owner approval (rule 8) and D85 | rejected |

In every option the **CI throwaway Postgres** (already used by P4-02…P4-06) runs all F01–F06 tests on every change, at €0.

**Roles and secrets** (the repository is public, so this is strict):

| Role | May | Where its credential lives |
|---|---|---|
| table owner (no login) | owns tables | nowhere; the Neon project owner (the owner) creates it once |
| `fin_gateway` | reserve, mark sending, record answer, sweep, `FREEZE` | GitHub **Environment** `lab-send` (with the provider key) |
| `fin_reconciler` | read, `RECON`, `SETTLE`/`ADJUST`/`UNMATCHED_CHARGE` from provider records, `FREEZE` | separate Environment `lab-reconcile` |
| `fin_owner_admin` | `APPROVE`, `REVOKE`, `TRANSFER`, `RAISE`, `OPERATIONAL_START`, `DISPOSE`, `UNFREEZE`, migrations | separate Environment `lab-admin` |
| `fin_reader` | read only (exports, owner views) | private session or the owner; never CI |

- **All three environments:** the owner is the required reviewer, "allow administrators to bypass" is off, and **deployment is allowed only from one protected branch `lab`** that only the owner can update (ruleset; `claude/**` branches can't deploy to it, so a workflow edited on a work branch can't reach the secrets). Each run is started by the owner from `lab` (GitHub "Run workflow"; Claude's safety lock already blocks dispatches), and the approval screen shows the commit: the owner approves only the commit Claude names in the thread. The provider key (P4-10, owner direction: only as a GitHub secret) lives only in `lab-send`.
- Defence in depth: build/test/smoke workflows never reference these environments and none runs on `pull_request_target` (CI check); P4-09b adds a block on the GitHub pending-deployment approval API to Claude's safety lock (`.claude/hooks/guard.py`, today it doesn't block it) and tests it, so Claude can't approve a run; a negative test shows a run from a work branch gets no secrets.
- Within one environment every job sees its secrets; that is why the three roles get three environments.
- The runner never prints prompts, outputs, keys or connection strings; a log check fails the run if journal-protected fields appear. The phone never holds a provider key (C02).

## 9. What P4-09b builds and proves (mock providers only, zero paid requests)

Builds: the journal schema and functions (one migration: CI database, then the Neon project after the owner signs up), the money-side gateway interface, the runner with a **mock provider** (scripted prices per billable dimension, timeouts, charged and free failures, duplicate and fake callbacks, overcharges, late answers), sweep, export, reconciliation, the three protected environments, the `lab` branch rule, the workflow check, the safety-lock block on deployment approvals, the ID kinds `apr`/`fint`/`fatt`/`frec`. No provider key exists in P4-09b and the runner refuses to start a real adapter without one, so zero paid calls is structural; a test also counts outbound provider calls = 0.

Executed evidence required (C02 F01–F06 + P4-09 prompt):

| Case | Test |
|---|---|
| F01 | settle €9; then a synthetic Hobbies Test save from when €4 was spent is restored and its pending job + receipts try to send again with the old logical key: refused as duplicate, journal head hash and totals byte-identical (€9 + open liabilities) |
| F02 | ≥ 20 parallel workers and two "devices" racing for one envelope, LAB, CREATION, `INITIAL` €140 and a month raised €10 → €20, under READ COMMITTED: no cap is ever passed; a raise is a new total; a control run with the lock removed shows the test catches over-reservation |
| F03 | kill after reserve (released by sweep only after the lease), sweep racing a live worker (worker's send refused, nothing double), kill after sending (held, never resent), after answer before settle (settled from stored usage or held); late real answer after hold; duplicate and fake callbacks; expired envelope; attempt limit; every illegal state move refused |
| F04 | fresh client (reinstall/new phone) re-submitting existing logical keys: deduplicated, nothing reset; old save history; provider switch needs a new envelope; manual console intent; leaked-key drill freezes; gateway role can't write approvals, transfers, dispositions or unfreeze |
| F05 | Brussels month change (`clock_timestamp()` after the lock, `Europe/Brussels`) at 23:59/00:00 including a lock wait across midnight, and daylight-saving days; a billed "free" refusal and an invoice after an owner `DISPOSE` (both `ADJUST`); an unmatched console charge (`UNMATCHED_CHARGE`, frozen); a transfer below what is committed (refused); initial → operational transition with open holds; late invoice, VAT and FX `ADJUST` into the original window; overrun shown and frozen; cancellation with unpaid or uncertain liability |
| F06 | journal unreachable, compute suspended, broken hash chain, unknown or unbounded price, stale FX rate, overcharge: fail closed, nothing sent, nothing earned lost |
| Recovery (C02, C03) | drop the database, rebuild from the last export + mock provider records; gaps count as worst-case liability; dispatch stays frozen until the owner unfreezes |
| Enforcement | direct `INSERT`/`UPDATE`/`DELETE`/`TRUNCATE` by every login role refused; function at REPEATABLE READ refused; cache rows rebuilt from the chain equal the live ones; ledger-sum vs per-attempt-state property test; a run from a work branch gets no secrets; Claude's approval call blocked |
| P4-09 extra | concurrent reserve, failed/retried charge, cancellation, cross-role and cross-environment isolation (lab never touches the real profile; no other workflow can read the lab secrets), runner and journal survive restarts (database restart in CI + a multi-day check on Neon), golden FX/VAT arithmetic, zero paid calls |

Risk RISKY (money + persistence); one external ChatGPT review (D110). C09: no background job; runs are manual and owner-approved only.

## 10. Proposed decisions (provisional numbers D131–D138; renumbered at integration if P4-06 uses them)

- **D131 Journal home:** a separate free Neon Postgres project (option A), never the live Supabase project or any game save; all tests also on the CI throwaway database. €0; the owner creates the account at the start of P4-09b.
- **D132 Money rules:** whole euro cents, gross; fixed ceilings LAB €40 + CREATION €100 under one €140 cap, changed only by owner transfer or raise; later OPERATIONAL €10/month (owner may raise to at most €20 that month), Europe/Brussels month, no carry-over; safety margin max(€1, 5 %), so usable LAB €38, CREATION €95.
- **D133 Envelope = owner approval** for one account or a whole batch, never per image; after go-live one standing €10/month envelope renews by itself each month and the owner is asked only near a cap (€8 notice, €10 pop-up to allow up to €20) (amount within what is left, scope, per-request worst case, request and attempt limits, expiry, owner words), checked as its own cap; written only through the owner-reviewed admin environment.
- **D134 Reservation:** every journal write takes one journal-wide lock first, enforced (functions only, insert trigger, READ COMMITTED check); every cap is checked under it; worst case = every billable dimension at its maximum + minimums, ÷ ECB rate × 1.05 × 1.21, rounded up once; unknown/unbounded price or FX older than 4 days refused.
- **D135 Record before sending, never blind retry:** database-enforced attempt states; `SENDING` committed before the call; anything uncertain is HELD at worst case until matched with provider records or disposed by the owner; per attempt reserved → (held) → exactly one closing entry (`RELEASE`, `SETTLE` or owner `DISPOSE`), later corrections only by `ADJUST`; sweep with leases; bounded attempts; duplicate callbacks no-op, unknown ones refused.
- **D136 Append-only, hash-chained ledger** (every money-relevant change is a ledger event; other rows are rebuildable caches; tampering detected, not prevented) with private exports after every run and reconciliation against provider invoices; mismatch, overcharge, chain break or key doubt freezes automatically; only the owner unfreezes.
- **D137 Saves never touch money:** no game restore, reinstall, new phone, key change or sync can rewind or reset the journal; game backups may only carry read-only receipts; a restored job can't send again.
- **D138 Lab sending and secrets:** owner-approved manual runs only; three owner-reviewed GitHub environments (send, reconcile, admin) deployable only from the owner-only `lab` branch, started and approved by the owner, Claude blocked from approving; nothing sensitive in public logs or artifacts; the phone never holds a key; P4-09b is mock-only with structural zero paid calls.

## 11. Acceptance criteria for P4-09a

1. Covers every AM-01 item: journal model, F01–F06 rules, isolated backend choice with cost shown first, envelope/BUD-01 enforcement, restore/retry/idempotency (§§2–9), and gives every P4-09 prompt clause a home (§1).
2. Two fresh-context internal reviews (D110) both ≥ 9.0, with no open financial, privacy or security finding.
3. Owner approval of the design and of D131–D138 on a decision card (G07 design stage; no spending).
4. P4-06 accepted, and this design re-checked against P4-06's final ID rules (owner card 2026-12-09).
5. Nothing built, bought, created or connected; G07 stays OPEN.

## 12. Risks and open items (for G07 at P4-10, not decided here)

- Exact provider, model, dated prices per billable dimension, terms, data retention, whether the provider honours an idempotency key and which failures are documented as free: verified at G07; until then every timeout is a hold.
- VAT treatment for a private buyer and the provider's billing currency: the 21 % + 5 % margins are conservative; the first real invoice checks them.
- Neon free-plan details can change; P4-09b re-checks the page before sign-up; the design works on any plain Postgres.
- Every paid run and admin write needs the owner's click in GitHub: deliberate, but it adds a small step to each lab session.
- For product jobs (P4-13) the logical request key also needs the save-history id and canon version (P4-06 D128: ids are never compared across save histories); checked in the P4-06 re-check.
- The product gateway for app-triggered generation (P4-13) may need an always-on server (option B or similar): decided at G10, extending this journal, never a second ledger (AM-01).

## 13. Carried to P4-09b (from the final internal verification, 9.2 / 9.0)

**Mandatory preconditions** (part of P4-09b's acceptance; both internal corrective rounds of P4-09a are used, D110):
1. **`lab` branch really owner-only.** Claude pushes with the owner's GitHub identity, so GitHub alone can't tell them apart. P4-09b adds `lab` to Claude's safety lock (push and refs-API block) and blocks the pending-deployment approval API and environment/ruleset API writes, with tests; `lab` changes only through an owner-merged PR whose workflow diff the owner sees; environments: no bypass list, "prevent self-review" off. The real gate is the owner's per-run approval of a reviewed commit.
2. **Intents in the chain.** Add `INTENT`, `INTENT_STATUS` and `LATE_ANSWER` ledger events whose canonical payload hashes the intent's fixed fields (logical key, quote version, maxima, privacy class), so intents and duplicate-key protection can be rebuilt from the chain; rebuild test.

**Settled in P4-09b** (listed in `DEFERRED.md`): gateway role also writes `RELEASE`/`HOLD`/`SETTLE` for its own steps and the sweep; `REVOKE EXECUTE … FROM PUBLIC` on every function; the head advances once per inserted row; legal move `RECEIVED → RELEASED` for a documented free refusal (or `SETTLE 0`); any billed "free" refusal freezes; envelope "used" includes `ADJUST` and envelopes use no second margin; `UNMATCHED_CHARGE` goes to the provider account's single envelope account, otherwise `INITIAL`, and freezes; freeze threshold per reconciliation run and per line; the CI export uses the `lab-reconcile` read rights (not `fin_reader`); hash and order by sequence, never by time.

**At P4-09a closeout:** privacy check of the public commit (rule 16), the spec-hash record above (rule 17), EXECUTION_ORDER / DECISIONS (final D-numbers) / CHATGPT_HANDOVER updates.

## 14. Re-check against P4-06's final ID rules (2026-12-09, after P4-06 acceptance)

Checked against P4-06's final branch (`dc0fde1`, app `210f3b5` = Hobbies Test 272): `DECISIONS.md` D125–D130 (final text; the closeout only added a note to D127), `data/Ids.kt` (`KINDS`, `minted`, `mintedRegex = [a-z]{2,4}_[0-9a-f]{32}`) and `WIRE_CONTRACT.md` §6.

| Point | Result |
|---|---|
| Minted spelling `<kind>_<32 lowercase hex>` (D128) | matches §3 (`apr_`, `fint_`, `fatt_`, `frec_`) |
| Kind names fit the registry pattern (2–4 lowercase letters) | yes: `apr` 3, `fint` 4, `fatt` 4, `frec` 4; none clashes with `run`, `enc`, `rwd`, `ent`, `ast`, `job`, `imp` |
| "A new kind is a recorded decision" (`Ids.kt`) | the four kinds are part of the owner-approved design (§3) under D136; P4-09b adds them to `Ids.KINDS`, the web/connector copies and `WIRE_CONTRACT.md` §6 together, after PR #7 is merged |
| Wire contract v1 (D129) | not touched: the journal lives in its own database, never in the sync `records` table |
| Single hero writer (D130), legacy ids (D125), safe numbers (D126), create clash (D127) | not touched: the journal stores no game ids except an optional text entitlement/job reference (P4-13) |
| "IDs are never compared across save histories" (D128) | consistent with §12: product logical keys (P4-13) carry the save-history id |

No change to D131–D138 needed. Integration order: P4-06 (PR #7) first, then this docs-only branch; register conflicts (EXECUTION_ORDER, DECISIONS, DEFERRED) resolved after #7 merges.
