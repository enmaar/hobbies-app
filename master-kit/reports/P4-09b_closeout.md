# P4-09b closeout: external review 7.8 (CLOSEOUT REQUIRED), mock only

**ACCEPTED (code, mock stage) 2026-12-10 14:26 UTC:** the owner reports that ChatGPT accepted the corrected commit
`5eba707` (§11). PR #13 into `integration` awaits the owner's merge. **Owner AC4 (the Neon lab runs) stays pending, so
G07 stays OPEN.** €0 spent.

**Status (2026-12-10, latest):** the fourth ChatGPT verification asked for one bounded fix (the recovered-request count
for standing approvals). Done in `5eba707` (§11): failing first, internal **9.5 / 9.4 accept**. No app code, no emulator.
**Owner AC4 pending. G07 OPEN.** €0.

Before that: the third ChatGPT verification scored **8.9, BLOCK** (attribution corrections, §10, internal 9.3 / 9.0).
Before that: the second ChatGPT verification scored **8.8, BLOCK** (three changes, §9, internal 9.3 / 9.3).
Before that: the first ChatGPT verification of this closeout scored **8.6, BLOCK** with three bounded
corrections, done in §8 (internal 8.4/8.3 → 8.5/8.4, then an owner-approved bounded fix verified 9.3 / 9.3).

Earlier status: corrections done. Internal verification 8.8 / 8.6 after the two internal correction rounds D110 allows,
both blocking only on one workflow-checker gap; the owner then approved one bounded fix (card 2026-12-10 09:48 UTC),
verified internally at **9.4 (accept)** (§6).

- Branch `claude/project-thread-ttzlme`, from `integration` `9a1eab7` (PR #11 merge).
- Commits: `2df27e2` (closeout) → `bbe6a7a` (internal round 1) → `4f7b07e` (internal round 2) → `e4f6e76`
  (owner-approved bounded checker fix, **corrected commit**).
- Wire v1 and the four ID kinds (`apr`, `fint`, `fatt`, `frec`) unchanged; no ids file touched.
- Label unchanged: LOW-RISK (D144), no app code, no phone test; targeted emulator run = core set (D145).

## 1. What the external review asked for, and what changed

| Review item | Fix (`finance/journal.sql` unless noted) | Failing-first case (`finance/tests/closeout.test.mjs`) |
|---|---|---|
| Invoice credits | A closed attempt's invoiced amount = its charge lines (or, while there is none, the journal's own settled/disposed amount) + its credit lines. A credit above what was charged goes to the owner (NEEDS_OWNER, frozen), nothing booked below zero | 5¢ settled then a lone 2¢ credit with other spending: spent 3, other attempt 8, LAB 13 → 11, no freeze; later charge line MATCHED, still 11. Credit above charge: frozen, nothing booked |
| Cumulative overcharges | Everything invoiced for one request above its worst case freezes the journal; tolerance judged once per attempt at run close (a correct split invoice no longer freezes) | 6¢ + 6¢ against a worst case of 11¢: frozen "overcharge (cumulative)" |
| Standing envelope | A standing approval's amount is a cap per Brussels month | standing 5.00: 4 × 1.05 fit, the 5th is deferred; renews next month |
| Post-transition limits | After the operational transition INITIAL takes no reservation, approval, transfer, and sends nothing reserved before it | refused with reason; LAB untouched; a reservation made just before is not sent |
| Attempt-bound release | Workers hold a **secret lease** (the journal keeps only its hash, min. 16 characters). Sending, releasing, vouching "no charge" in a cancel, and settling from usage need it. An answer recorded without it (another session, a callback) holds at worst case until reconciliation | two workers, one uncertain send: B can't reserve, release, or vouch; A's attempt held at 11¢; A's late answer kept; **1 provider call**; one logical key. A second session using the lease value it can read is refused. A zero-cost answer from another session can't settle |
| Explicit disposition amounts | `dispose` needs an amount (0 or more) and a reason; records `held_cents` and `disposed_cents`; above the worst case freezes | null amount / blank reason refused; 4 recorded; 12 > 11 freezes |
| Provider identity before send | `mark_sending` checks provider account and model against the intent and the approval; a mismatch is logged, nothing sent | wrong account, wrong model: **0 provider calls**, 2 `SEND_REFUSED` |
| Recovery of post-export liabilities and logical jobs | Deterministic idempotency key per logical job and attempt number. The recovery reconciliation books post-export sends as unmatched charges; `reserve` refuses a job whose attempts 1..10 already carry a recovered charge (approvals allow at most 10 attempts). No unfreeze after a recovery until a run with `covers_until` (ISO 8601 with offset, stored in UTC, never in the future) has closed | send between export and loss: LAB 5 + 7 + 4 booked, rec-1 and rec-2 `already_done`, **provider calls stay 3**, logical keys `rec-0/1/2 = DONE`, new work goes on (calls 4, LAB 20). Also when attempt #2 was the charged one (#1 free refusal or swept), and after a re-approval with a lower attempt limit |
| Durable freezing after interrupted reconciliation | `RECON_OPEN` is committed on its own and freezes the journal until the run closes. The run is bound to its session by a random token (only its hash is chained): no other session can add lines to or close a dead run; only the owner's `recon_abort` ends it | connection lost between rollback and freeze: nothing booked, still frozen, unfreeze refused while open, owner abort + unfreeze. Another reconciler session (even with a guessed token) can't close it |
| Genuinely delayed gateway answer | `gateway.mjs` keeps the provider's promise after its timeout; the real answer is recorded as `LATE_ANSWER` (errors kept in `lateErrors`); a provider that throws at once is held | 100 ms timeout, 400 ms answer: HELD at once, `RESERVE, MARK_SENDING, HOLD, LATE_ANSWER`, reconciliation settles 5¢, 1 call |
| Rebuild compares spent, reserved and held separately | `verify.mjs` compares per attempt and per account (ceiling, committed, reserved, held, spent, frozen) and intent/approval counts both ways | 5¢ moved from held to spent with the same total is caught; a chain-only intent is caught |
| Gateway access to owner free text | The gateway reads `v_approval_limits` (no owner words, no source) instead of `v_approval` | gateway `select owner_words` denied; catalog check: no gateway-readable relation has `owner_words` or `source` |
| Workflow-checker gaps | `scripts/lab-workflow-check.mjs` + new `scripts/lab-workflow-decode.py` (PyYAML, preinstalled on runners): text rules (no anchors/aliases/merge keys, no flow maps, no escapes or multi-line double-quoted values) **and** the same rules on decoded YAML (expressions read only `secrets.NAME`/`vars.NAME`, no FIN_ outside lab.yml; job environments plain non-lab names; only local non-lab reusable workflows; no `secrets: inherit`; lab.yml: only `workflow_dispatch`, a one-step branch guard pinned by sha256, every other job needs it with a plain condition, no `continue-on-error`) | self-test **50** cases (25 bypass samples from the reviewers); real workflows pass. One gap left: §6 |

Every earlier test file was adapted only where the meaning changed on purpose (an open run now freezes; a credit
returns NEEDS_OWNER instead of raising; a callback answer now holds until reconciliation; worker names are now
16+ character lease secrets). Nothing was skipped or weakened.

## 2. Executed results (`4f7b07e`, local Postgres 16, disposable databases)

| File | Result |
|---|---|
| arith | 12 / 12 |
| f01-f02 | 6 / 6 |
| f03 | 10 / 10 |
| f04-f06 | 15 / 15 |
| enforcement | 7 / 7 |
| round1 | 9 / 9 |
| round2 | 9 / 9 |
| **closeout (new)** | **23 / 23** |
| runner | 4 / 4 |
| restart before / after (real server restart) | 1 / 1, 1 / 1 |
| safety-lock hooks | 97 / 97 |
| workflow checker self-test | 50 / 50; real workflows OK |

**Failing first:** the 13 closeout cases fail 13/13 on `9a1eab7` (`closeout-failing-first.log`); the 7 round-1 cases
fail 7/7 on `2df27e2`; the 3 round-2 cases fail 3/3 on `bbe6a7a` (one reviewer also showed the recovery scan alone
fails on `bbe6a7a`). Each failure is behavioural (wrong amount, no freeze, a second provider call), except where an old
signature had no such guard at all.

**CI:** `f8d6e26` (final code: `e4f6e76` + a test-timing fix for the no-lock control race, which needed its 20 calls to overlap on a slow runner): build and targeted emulator run **green** ([build](https://github.com/enmaar/hobbies-app/actions/runs/48519426489), [smoke](https://github.com/enmaar/hobbies-app/actions/runs/48519426512)). Earlier: `2df27e2` and `bbe6a7a`: build (unit tests + the finance suite on CI's throwaway Postgres + checker) and the
targeted emulator run green. `4f7b07e`: green. Static counts in this report are
test-case counts; every number above is an executed run.

## 3. Internal reviews (D110, fresh context, adversarial)

| Round | Reviewer scores | Outcome |
|---|---|---|
| Review of `2df27e2` | 8.4 / 8.3 | block: re-send after recovery when the charged attempt wasn't n+1; another reconciler session could close a dead run; worker binding by a readable name; checker bypasses |
| Verification of `bbe6a7a` (round 1) | 8.8 / 8.5 | block: lower attempt limit on re-approval; covers_until stored raw; zero-cost answer from another session; checker bypasses via comments, explicit keys, `|| success()` |
| Verification of `4f7b07e` (round 2) | 8.8 / 8.6 | every money, recovery, lease and privacy fix confirmed by executed attacks; block only on §6 |
| Verification of `e4f6e76` (owner-approved bounded fix) | **9.4** | accept; ~55 bypass probes refused; only deferrable notes |

## 4. What is deliberately deferred

New rows in `DEFERRED.md` ("P4-09b closeout", "closeout r1/r2"): a 0-cent line under tolerance replaces a usage
amount; recovered charges carry no approval (account caps only); the recovery gate trusts the reconciler's
`covers_until`; callback answers no longer settle on their own; manual console attempts can't be released; recovery
dedupe needs the provider's lines to carry the idempotency key; the reconciler needs a direct (non-pooler) connection;
PyYAML vs GitHub parser differences. Found in the final verification, deferrable: an imported pre-closeout approval with
more than 10 attempts (none exists); a worker's own answer after another session's answer is not kept as LATE_ANSWER
(held, fails closed); upper-case `.YML` files; duplicate keys; an expression `}}` inside a quoted literal.

## 5. How owner approval is enforced with the credentials Claude actually has

Honest account, checked in this session:

1. **Claude's GitHub token is the owner's own account.** `gh api user` answers `enmaar` (type User) with admin rights on
   the repository. GitHub therefore **cannot tell Claude from the owner**: if Claude could reach the API, an
   environment's "required reviewer = owner" would accept Claude's approval, and the deployment-branch rule `lab` would
   accept a branch Claude pushed.
2. **What stops it today** (not GitHub-side guarantees):
   - the session's GitHub proxy refuses the environment and deployment API paths (`GET .../environments` → 403
     "not permitted through this proxy");
   - the safety lock (`.claude/hooks/guard.py`, 97 checks) blocks pushes to `lab`, `main`, `integration`, merges,
     workflow dispatch, deployment approvals, and environment, ruleset, secret and variable writes;
   - git pushes from this session are limited to its own `claude/**` branch;
   - Claude never holds a journal password or a Neon credential: they exist only as environment secrets that GitHub
     never returns through any API, and the owner types them in.
3. **What this does not cover:** a session without these locks, or a mistake in them. So before G07's paid stage
   (P4-10, a real provider key) the owner should add a guard Claude cannot reach: **a hard monthly budget set in the
   provider's own dashboard** (for example an OpenAI project budget at the approved envelope), and either a GitHub token
   for Claude without admin rights or a second reviewer identity. This is a DEFERRED row with home "G07 paid stage".
4. In the journal itself every write is a SECURITY DEFINER function owned by a role nobody logs in as; the gateway
   can't read the ledger, owner words, or another worker's lease secret; caps, freezes and the hash chain hold
   whatever GitHub does.

## 6. The last checker gap (owner-approved bounded fix)

Both final verifiers of `4f7b07e` showed that **top-level `env:` or `defaults:` in `lab.yml`** (for example `BASH_ENV`,
or a default shell `true {0}`) could make the branch guard pass on another branch. The owner chose "Yes, one bounded
fix" (2026-12-10 09:48 UTC). `e4f6e76`: lab.yml may have only `name`, `on`, `permissions`, `concurrency`, `jobs` at the
top; `${{ }}` expressions are read quote-aware like GitHub's template reader; duplicate keys fail closed; `.YML`/`.YAML`
files are checked. Self-test **58** (6 new cases fail on the `4f7b07e` checker). One fresh verifier: **9.4, accept**;
deferrable notes (DEFERRED): pin the guard's `runs-on`; `permissions: write-all` is checked only as text; list-form
`needs: [branch-guard]` is refused (fails closed); capitalized keys and a doubled `on` key are accepted by the checker
but refused by GitHub itself.

## 7. Next

ChatGPT check of §11 (prompt `reports/P4-09b_verification5_chatgpt_prompt.md`) → owner merges the PR into `integration` → owner's free
Neon sign-up and GitHub lab setup (steps in the project files; the reconciler must use the **direct**, non-pooler
connection) → AC4 runs. G07 stays OPEN.

## 8. ChatGPT closeout verification 8.6 (BLOCK): three corrections

Commits: `77d52c3` (corrections) → `d6d5b0f` (internal round 1) → `1e23590` (owner-approved bounded fix) → `4070e1c`
(disposal audit fields + docs; **corrected commit**). CI build green on `77d52c3`, `d6d5b0f`,
`1e23590`.

**1. A zero or partial line never removes a liability until the invoice says it is final.** `recon_line` takes a
`final` flag (reconcile.mjs passes `final: true` only when the provider marks the line complete).
- Closed attempt (settled from usage or disposed): the charge counts as the larger of the lines and the journal's own
  amount until a final line; then the invoice is authoritative. Test: 5¢ settled → zero line 5/3995 → replay
  ALREADY_BOOKED 5/3995 → partial 3 still 5/3995 → final 1 gives 0+3+1 = 4/3996 (spent / available after each step).
- Attempt in flight, answered or held: a non-final line is kept as a **pending** line (amount 0, `pending: true`); the
  attempt keeps its state. Pending charges count at once (`v_money`: never less than the pending lines), above the worst
  case they freeze, and usage settlement and owner disposal never go below them. The final line settles the total of
  all lines. Tests: held 11 + zero + replay + partial 3 + final 2 = 5; received usage 5 + zero line then usage + final 5
  = 5; pending 900 over 11 counted and frozen; pending 8 then usage 5 = 8; pending 6 then dispose 0 = 6 (the payload keeps
  the owner's requested amount).

**2. Invoice first, free refusal second, through the gateway.** `fin.release` decides under the journal lock (no state
read before it): an attempt already HELD, SETTLED or DISPOSED, or one with a pending charge line, gets one chained
`CONTRADICTION` row and a journal freeze; the booked or held amount stays. Tests: invoice settles 4 while the gateway is
sending, refusal arrives → status `contradiction`, spent 4, frozen, contradiction chained once, **one provider call**;
pending 4 then refusal → HELD at 11, frozen, one call; refusal first then invoice still releases and the bill freezes.

**3. Import bound to the kept export; post-export spending on its approval; unknown = blocked.**
- `finish_import(expected_seq, expected_head, words)`: the imported head must equal the sequence and hash the owner kept
  from the export run (run.mjs prints them), and the chain must verify. A valid but shorter export, or a wrong head, is
  refused and the journal stays importing.
- A post-export charge whose logical job is known (its idempotency key matches attempts 1–10 of a known intent) is booked
  against that intent's original approval and counts in `reserve` (money and request count). Test: approval 15, 7 used
  after the export → an 11¢ request is deferred by the approval amount.
- A charge whose job or approval can't be identified (no idempotency key, or a key of a job the recovered journal never
  saw) is booked and **blocks every send to that provider account** until the owner runs
  `fin.resolve_charge(provider, line, logical_key, approval, words)`: the key must match the line's idempotency key; the
  approval must be live and of the same provider; the charge then counts against that approval, and the named job is
  never sent again. Tests: a line without key; a job created and sent after the export; wrong job, missing, unknown,
  revoked or other-provider approval refused; once only.

**Executed (final code, local Postgres 16):** arith 12, f01-f02 6, f03 10, f04-f06 15, enforcement 7, round1 9, round2 9,
closeout **33**, runner 4, restart 1+1, hooks 97/97, checker self-test 58. Failing first: 5 new closeout cases fail on
`77d52c3`, the 2 newest on `d6d5b0f`; behavioural failures on `f8d6e26` for the first correction set (cv logs).
**Internal reviews (two fresh reviewers each):** `77d52c3` 8.4 / 8.3 BLOCK → `d6d5b0f` 8.5 / 8.4 BLOCK (pending
overcharge not counted) → owner card "Yes, one more small fix" → `1e23590` **9.3 / 9.3 accept**. Deferred: DEFERRED.md
"P4-09b verification 2" rows.

## 9. Second ChatGPT verification 8.8 (BLOCK): three remaining changes

Commits: `9ec0239` (changes) → `90b55df` (internal round 1) → docs. **Corrected commit `90b55df`.**

**1. A late free refusal (after the gateway's timeout) uses the same locked contradiction handling.** The gateway's
late-answer path sends a late `free_refusal` to `fin.release(..., documented free refusal)`, which decides under the
journal lock. Test: timeout → held → final invoice settles 4¢ → the refusal arrives: 4¢ still booked, one
CONTRADICTION, journal frozen, **exactly one provider call**, no late errors. (A late refusal after a timeout hold with
no invoice is also a contradiction: fails closed, the owner disposes.)

**2. The unresolved-charge block is checked again in `mark_sending`** (`fin._provider_blocked`, also used by `reserve`),
and `mark_sending` also refuses a job that is DONE or that the owner named in a resolution. Tests: a reservation made
before an unidentified charge arrives sends nothing after an ordinary unfreeze (zero sends) and sends only after the
owner's attribution; a reservation of the very job the owner names never sends, other jobs send again.

**3. Unkeyed recovered charges: explicit owner resolution, counted once on the right approval and account.**
`fin.resolve_charge(provider, line, job, approval, unrelated, words)`: the owner names the job, or states explicitly
`unrelated` (refused for a line carrying an app idempotency key); until then every send to that provider waits. The
charge then **moves**, exactly once, from the account it was booked on (the parent `INITIAL` when LAB and CREATION share
the provider) to the approval's account and window, and counts against that approval (money and one request);
`committed_of` and the independent rebuild (`verify.mjs`) apply the same move; a move that passes a ceiling freezes.
Test (shared provider): two unkeyed charges 7 and 5 → INITIAL 12 / LAB 0 / CREATION 0, retries refused, one provider
call → job named (LAB) → 12 / 7 / 0 → null job, unrelated (CREATION) → 12 / 7 / 5 → LAB approval 15 defers an 11¢
request, CREATION work settles 4 → 16 / 7 / 9, **two provider calls in total**, rebuild equals live.

**Executed (final code):** arith 12, f01-f02 6, f03 10, f04-f06 15, enforcement 7, round1 9, round2 9, closeout **37**,
runner 4, restart 1+1, hooks 97/97, checker 58. Failing first on `7468963`: the late refusal and early-reservation tests
fail, and with the tests adapted to the old 5-argument `resolve_charge` the explicit-unrelated checks fail too; the
named-job reservation test fails on `9ec0239`. **Internal reviews:** `9ec0239` 9.3 / 8.9 (blocker: an early reservation
of a job the owner named could still send) → `90b55df` **9.3 / 9.3 accept**. Deferred: DEFERRED.md "P4-09b verification 3".

## 10. Third ChatGPT verification 8.9 (BLOCK): attribution corrections

Commits: `f724f3c` (corrections) → `05bef46` (review follow-ups) → docs. **Corrected commit `05bef46`.**

**1. Before an existing reservation is sent, its approval's current limits are enforced again.** `fin._approval_usage`
(the same sum `reserve` uses: attempts' reserved + held + spent, post-export charges booked on the approval, resolved
charges) is checked in `mark_sending` with the reservation already in it, so it is **counted once**: money over the
approval amount, requests over the maximum, or an account over its ceiling minus margin → not sent, the reservation is
released at once and the job waits (DEFERRED_BUDGET). A retry of a job already counted waits too when the request count
is over (no attempts burnt). Tests: approval 15¢, job B reserved 11¢, a 7¢ recovered charge attributed to job A → B
never sent (zero calls, also on gateway retries), the 7¢ kept (LAB 7 / 3993); within-limit case approval 18¢ → B sends
(usage 18, two requests); request limit 1 + an attributed charge → B waits, three retries wait, one attempt, zero calls.

**2. `resolve_charge` checks a named job like `create_intent`** (`^[a-z0-9_:/.-]+#[0-9]+$`). Test on an unkeyed charge:
empty, whitespace-only and five malformed names are each refused; after each refusal the provider stays blocked and the
call count is unchanged; no RESOLVE row. Both valid choices still work (a well-formed job name; an explicit unrelated).

**3. Direct test of the destination-ceiling freeze.** LAB ceiling 120 (owner transfer), a 130¢ unkeyed charge booked on
the parent (LAB and CREATION share the provider) and resolved onto LAB → LAB frozen (freeze row chained), INITIAL counts
130 once, CREATION 0 and not frozen, the rebuild agrees.

Also: a reservation of the job the owner names as the charge stays DONE (never reported as a budget wait).

**Executed (final code):** arith 12, f01-f02 6, f03 10, f04-f06 15, enforcement 7, round1 9, round2 9, closeout **43**,
runner 4, restart 1+1, hooks 97/97, checker 58. Failing first on `f86287f`: the attribution, within-limit and key-syntax
tests fail (the ceiling test passes there by design: it asserts existing behaviour). **Internal reviews of `f724f3c`:
9.3 / 9.0 accept**; their two follow-ups (retry burning attempts, DONE status overwritten) are fixed in `05bef46` with tests.

## 11. Fourth ChatGPT verification: one bounded fix (recovered-request count)

**Corrected commit `5eba707`.** In `fin._approval_usage`, a recovered job's request (a post-export charge booked on its
approval) is left out only when that job has an attempt that already counts in the **same approval window**: for a
standing approval the same month; for a non-standing approval its lifetime (unchanged). Before, any attempt of the job
in any month suppressed it.

Test (failing first on `05bef46`: `expected "7|1", got "7|0"`): one-request standing monthly approval; job A has a
released attempt last month (clock 31 days back, window asserted different); after the export A's second attempt is
billed 7¢ and recovered by its idempotency key this month → this month shows 7¢ and **one** request; B is deferred for
the request count three times, gets no attempt and causes no provider call; A's charge is booked once (one
UNMATCHED_CHARGE, the month holds 7); the rebuild equals live.

**Executed:** arith 12, f01-f02 6, f03 10, f04-f06 15, enforcement 7, round1 9, round2 9, closeout **44**, runner 4,
restart 1+1, hooks 97/97, checker 58. **Internal (two fresh reviewers): 9.5 / 9.4 accept.** Their extra executed cases:
same-month attempt + charge = 1 request (not 2); non-standing lifetime unchanged; Brussels month boundary both sides.
Deferred: a RESOLVE naming a job that also has an attempt in the same month counts 2 requests (conservative; already in
DEFERRED "P4-09b verification 3").

## 12. Lab install on Neon (D147, owner card 2026-12-10 20:35 UTC)

The owner's first lab run (`install`, run 48640381895, lab commit `9caffce`) stopped at the planned probe: Neon refused the
pre-computed SCRAM verifier, and nothing was installed. Neon's documentation confirms that it accepts only plain login
secrets and keeps statement text in its Query performance history. Change (`finance/run.mjs`, `lab.yml`, runner test):

- `install` no longer reads `FIN_GATEWAY_PASSWORD` / `FIN_RECONCILER_PASSWORD`, and `lab-admin` no longer passes them.
- It probes with a throwaway role (`fin_login_probe`, dropped again) before installing anything; a refusal prints only the
  5-character server error code and stops with nothing installed.
- After the install, `fin_gateway` and `fin_reconciler` get throwaway first logins (240 random bits, made in the runner,
  never stored or printed), and the run's last line tells the owner to press Reset for both roles on Neon's Roles page.
  The owner puts the two generated values into `lab-send` / `lab-reconcile`; Neon stores them only as SCRAM verifiers.
- The local SCRAM verifier code and its RFC 7677 test are removed (no longer used).

**Executed:** runner 4/4 (install with no login secrets in the environment → both roles can log in and hold a verifier
of two different throwaway secrets → emulated Console reset → selfcheck → export verifies; probe role gone; nothing
sensitive printed; never installs twice), workflow checker OK, checker self-test 58.

**Internal review (two fresh reviewers): 9.4 / 9.4 accept.** One reviewer also executed the refusal path for real
(a database role without CREATEROLE): "refused a first login secret (error code 42501); nothing was installed", no
`fin` schema and no probe role left. Follow-ups applied: recovery note for a half-finished install (DEFERRED), a
"replaced by D147" marker in `P4-09b.md`, a meaningless test assertion replaced.

## 13. Lab install run 2: final check under the wrong role

Lab run 48643978682 (lab `c49d353`) installed everything (schema, throwaway first logins, genesis; each step saved)
and then stopped at the last line, `select fin.verify_chain()`, with "permission denied": the runner had already
reset to Neon's owner role, which has no rights inside `fin` (local tests ran as a superuser, so they never saw it).
Fix: the chain check now runs while still acting as `fin_owner_admin`. New runner test installs as a **non-superuser
CREATEROLE database owner** (like `neondb_owner`); failing first on the old code ("permission denied for schema fin"),
passing on the fix (runner 5/5). The lab database needed no reinstall: the owner's `selfcheck` runs the same full chain
check as `fin_gateway`.

## 14. Lab evidence (AC4, first part), 2026-12-10, lab `c49d353`

| Run | Result (public log, flags only) |
|---|---|
| install 48643978682 | schema, throwaway first logins and genesis saved; stopped at the final check (§13); no reinstall |
| (owner) | Reset of `fin_gateway` and `fin_reconciler` on Neon's Roles page; values into `lab-send` / `lab-reconcile` |
| selfcheck 48646450395 | green: 4 refusals as expected (direct ledger read/insert, owner-only unfreeze/approval as gateway); chain ok seq=3 head=`cdfeaffc…2d94`; mode real; 3 accounts; within limits; nothing frozen; mock only, paid calls 0 |
| export 48647070021 | green: export verified independently, seq=3, same head, live state equals the chain; encrypted with `age` to the owner's key (artifact 1567 bytes); plain file shredded; log check clean |

Still to do for AC4: a later `selfcheck` (persistence, same head or longer chain) and one run from `integration` that
must fail at the branch guard. G07 stays OPEN until the owner approves.

## 15. Lab evidence (AC4, second part), 2026-12-13

| Run | Result |
|---|---|
| 49091633190, branch `integration` (`fea7634`) | **failed at `branch-guard`** as required: "The lab workflow runs only from the branch 'lab' (D138). This run is from refs/heads/integration." Every job that holds secrets was skipped (upgrade, install, selfcheck, export, approve, generate, reconcile-total), so a work branch gets no lab secrets. |
| 49091693495, branch `lab` (`a735e9a`), selfcheck | green: the 4 refusals as expected; **chain ok from genesis, seq=222** head=`ef5ee68f…cb1c` (the journal kept its data across days and grew with the later lab runs of 2026-12-11); mode real; 3 accounts; within limits; nothing frozen; selfcheck paid calls 0; log check clean. |

Persistence is shown by the full chain check from genesis three days after the install (seq 3 → 222, the chain verifying
end to end). The head at seq 3 (`cdfeaffc…`) is not re-printed by selfcheck; the owner's encrypted export of
2026-12-10 holds it if a direct comparison is ever wanted.
**AC4 ACCEPTED by the owner 2026-12-13 10:44 UTC** (card "Accept AC4"). G07 stays OPEN for its other steps.
