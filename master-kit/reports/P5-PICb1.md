# P5-PICb1: the in-app picture route made able to buy (switched off)

Batch: P5-PICb1 (plan `P5-PICb_plan.md`, D525–D528). Risk: **RISKY** (journal migration on Neon + money). Owner GO
"1: yes" (2026-12-16 12:58 UTC); cards D525–D528 all answered with the recommended option at 13:18 UTC.
Branch `claude/project-thread-q3o8wf`, one PR into `integration`, **owner-merged** (touches `supabase/`, `finance/`,
`.github`). No deploy, no spending, no live change happens in this PR: the deploy (D528) and the rehearsal (D527)
come after the merge, each an owner step. The real app keeps `REAL_GATEWAY_URL = ""` (nothing bought before release).

## What changed
| Area | Change | Files |
|---|---|---|
| Journal (DEFERRED MUST) | New ledger type `INTENT_FX`; `fin.refresh_intent_fx(intent, rate, date)`: one locked step, only for an ACTIVE/DEFERRED_BUDGET intent whose attempts are all RELEASED and never marked sending, a later and fresh date, a rate within ±15 % (else refused and the journal freezes); worst case recomputed from the intent's own dims/fee. `v_intent` reads rate, date and worst from the latest INTENT_FX. Granted to `fin_gateway` and `fin_app_gateway` only. | `finance/journal-p5-picb.sql` |
| Upgrade | New stage `p5pic` (a P5-PICa journal) → `post`; a P4-13a or older journal gets P5-PICa and P5-PICb1 in the same loss-free transaction. | `finance/install.mjs`, `finance/upgrade.mjs` |
| Independent rebuild | `rebuild()` applies INTENT_FX; `compareWithLive` also compares each intent's worst, rate and date (design check F3). | `finance/verify.mjs` |
| Runner | A reserve refused for "exchange rate too old" calls the refresh once, then reserves under the same key. No rate (`fx` null) = DEFERRED, nothing reserved. Paid routes run when `paidLab` or `paidApp`; a paid route without a fixed request answers "no recipe yet". A transparent-figure route never delivers a PNG without an alpha channel (billed FAILED_OUTPUT; header check). Route table checks a paid route's request strictly. | `finance/product.mjs` |
| Paid adapter | `openai-images.mjs`: model, size, quality, background, request text, maxima and account all from the route; transparent PNG; the picture is written to the bucket (3 tries) before the answer is recorded, else a billed failure (try 2 may run); cost from usage at the route's prices; switch `paidAppAllowed` (`PICTURES_PAID=1` + key). The Gateway class accepts it only behind that switch (app account) or inside a lab-send run (lab account). | `finance/openai-images.mjs`, `finance/gateway.mjs` |
| Exchange rate | ECB parse moved to `fx.mjs` (strict: one date, one plausible USD rate), with a per-instance, per-day cache; a rate older than 4 days is never handed out. The P5-PICa fallback rate `1.1600` and today's-date default are gone. | `finance/fx.mjs`, `finance/lab-p4-10.mjs` |
| Gateway | `fxNow`, `paidApp`, `gatewayEnv`; `status` of a gone copy returns `gone` + `sha256`. | `finance/app-gateway.mjs` |
| Edge Function | Builds the paid adapter only behind `PICTURES_PAID=1` + `OPENAI_API_KEY`; ECB rate; secret list updated. | `supabase/functions/pictures-gateway/index.ts` |
| Routes (D526) | `openai-app-flare` (approved, no request yet → waits for P5-PICb2) and `openai-lab-flare-rehearsal` (approved, fixed generic item, transparent). | `finance/routes.json` |
| Rehearsal tool (D527) | `lab-p5-picb.mjs`: writes the one D527 envelope (refuses a second), runs up to 4 pictures of a fixed generic item on the lab twin (a billed failure gets one try 2; stops at the first hold; a rerun asks the journal and never pays twice), decodes each delivered PNG and checks all four corners are transparent (D318). Wired into the lab branch by the follow-up lab PR. | `finance/lab-p5-picb.mjs` |
| CI | `p5-picb` tests under Node and Deno; Deno from a lockfile with integrity hashes. | `.github/workflows/build.yml`, `finance/deno-tool/` |

## Acceptance criteria (plan §5) and evidence
| # | Criterion | Evidence (local, Postgres 16, 2026-12-16) |
|---|---|---|
| 1 | FX refresh once, same key; refusals; rebuild; upgrade loss-free | `p5-picb` FX tests ×3 (waiting job bought under its original intent after +6 days; refused while RESERVED, after a sent-then-released try, same date; >15 % freezes, nothing written; upgrade from `p5pic` keeps every row, contract matches, reconciler denied) |
| 2 | Worst case 24c at 1.05, ≤ 25c | `p5-picb` sizing test (24 / 21 / 21, ≤ 25 at parity) |
| 2b | No ECB rate → DEFERRED, 0 calls; direction | `p5-picb` ECB test + gateway test |
| 3 | Gone → 410 + gone + sha | `p5-picb` gateway test |
| 4 | Adapter request = route's; refused without switch; app route waits; test app refused; no text in logs | `p5-picb` paid adapter test + gateway log scan |
| 5 | Bucket write ×3 fails → billed failure, try 2 delivers | `p5-picb` bucket test |
| 6 | Opaque PNG → billed failure, try 2 delivers | `p5-picb` D318 test |
| 7 | Earlier suites green | arith 12, f01-f02 6, f03 10, f04-f06 15, enforcement 7, round1 9, round2 9, closeout 44, p4-10 21, p4-13 51, p5-pic 18 (Node + Deno), p5-picb 15 (Node + Deno), runner 5, restart before/after, `deno check`, storage 5/5, hooks 97/97, lab workflow check OK. CI is the evidence of record (see the PR). |
| 8 | Rehearsal | tool tested here on a fake provider (`p5-picb` rehearsal test: one envelope, 4 pictures, 5 requests with one try 2, corners checked, rerun sends nothing, a hold stops the run); the real run after merge (owner, D527) |

No Kotlin or save-format change in P5-PICb1; as a RISKY batch it still ends with a targeted emulator run of the core set + `P5-PIC` (rule 22): see the PR for the run.

## Re-checked DEFERRED rows
- L-03 / N-1 / trusted view: the paid app route goes through the unchanged `runBatch` → `runJob` path (try 2 waits for
  try 1's bytes; `reserve_try` with the runner's try-1 view); `create_job_intent` still has no other caller. Stays info.
- Re-dated with reasons: see `DEFERRED.md` (P5-PICa rows).

## After the merge (owner steps, in order)
1. Neon: set the `fin_app_gateway` password (D147 Console reset) and run the lab `upgrade` (needs the lab branch to carry this code: lab PR).
2. OpenAI: new project `hobbies-app`, hard limit ~$25, new key.
3. Supabase (D528): Claude deploys the function and bucket; the owner pastes the secrets (switches stay 0).
4. Rehearsal (D527): lab `approve` then `generate` (≤ 6 requests, €0.50), then `reconcile_total`.

## Reviews
Round 1 (fresh-context, R1–R6 checklist): A 9.1, B 8.6. Taken:
- A-1 / B-2: targeted emulator run (core + `P5-PIC`) on the head (PR).
- A-2 / B-3: `refresh_intent_fx` refuses while the account is frozen; a >15 % jump freezes once per intent (no freeze loop, no row pile-up).
- A-3: tests for a try in flight (SENDING) and a HELD try.
- A-4: the independent rebuild refuses an INTENT_FX that is not later, or that follows an attempt not released or ever sent.
- B-1: the rehearsal tool `lab-p5-picb.mjs` + its test (was missing).
- B-4: a model/maxima mismatch in the adapter is a free refusal before sending (nothing left), not a hold.
- B-5: `usable` ties each switch to its own account (app switch = app account only, lab run = never the app account).
- B-6: the ECB read times out after 5 s (no rate = jobs wait).
- B-8: DEFERRED table row repaired.
Known, deferred (`DEFERRED.md`): B-7 (alpha check reads the current route request), A-5 (freeze recognised by reason text).
Round 2 (fixes only): A 9.3, B 9.3, accepted. Nits applied without another round: `cornersClear` refuses an unknown PNG
filter type; rehearsal header wording. Lows to `DEFERRED.md` (local-mismatch reason text; rehearsal bytes saved by the lab PR).

## External review closeout (ChatGPT 7.6 BLOCK, F01-F06)
Failing first: 6 new tests failed on the old code (`/mnt/project-files/p5-picb/closeout-failing-first.txt`, project files).
| # | Fix | Where |
|---|---|---|
| F01 | Usage counts must be JSON non-negative safe integers (no coercion); input = text + image, output details = image tokens (text tokens only 0), total = input + output, unknown token kinds refused. Unknown usage is HELD at the worst case (never a 0-cent settlement); usage above the maxima settles in full and freezes (existing safeguard). 15 bad shapes end to end. | `finance/openai-images.mjs` |
| F02 | `fin.approve_rehearsal_d527(words)`: one envelope ever, under the journal lock, fixed identity and limits; `fin.rehearsal_approval()` returns it only when exactly one, unrevoked, with the D527 limits; `rehearse()` runs only on it. 5 simultaneous approvals → 1; changed source, spoofed limits and unrelated ids refused, nothing sent. | `finance/journal-p5-picb.sql`, `finance/lab-p5-picb.mjs`, `finance/install.mjs` |
| F03 | `finance/png.mjs` decodes the whole file (CRCs, chunk order, exact bounded inflate, filters) and measures alpha; a request route needs its exact size; a transparent route needs clear corners, a clear border and a figure. Header-only, truncated, damaged, wrong-size, opaque RGBA, empty and clear-corners-only pictures are billed failures; try 2 delivers. The rehearsal never counts a picture whose corners are not clear. | `finance/png.mjs`, `finance/product.mjs`, `finance/lab-p5-picb.mjs` |
| F04 | The replay recomputes the worst case exactly (BigInt) from the intent's stored prices and fee and checks previous fields, status, frozen, real and then-fresh date, 15 % band; 10 hash-consistent forged journals refused. | `finance/verify.mjs` |
| F05 | ECB file read as strict XML (no comments/DOCTYPE/CDATA/entities, nesting, one dated cube, its one USD child, real dates, plain decimal); timeout, cache and no fallback kept. | `finance/fx.mjs` |
| F06 | `finance/deno-tool/package-lock.json` tracked (sha512 per package; test pins it); exact CI commands run green from a clean checkout (`closeout-clean-checkout-run.txt`). | `finance/tests/p5-picb.test.mjs` |

Evidence: all finance suites green under Node and Deno 2.9.9 (p5-picb 22, p5-pic 18, p4-13 51, closeout 44, p4-10 21, ...), `deno check` and storage 5/5. Internal verification of the closeout: 9.2 / 9.2 (accepted); their small follow-ups applied without another round (zero text-output count accepted, whole-border cut-out check, grey+alpha in the rehearsal check, DST-proof 7-day check). Known limits: `DEFERRED.md`. No app code changed: the emulator run on d8eaaf7 stays valid.

## Rehearsal, part 1 (D527, lab run #64, 2026-12-16)

- Lab upgrade (run #41) was loss-free (1379 rows, 227 intents, balances identical). The D527 envelope was written once
  (run #42); two later approve runs were refused by `fin.approve_rehearsal_d527` ("already exists"), as designed.
- Picture 1: two requests sent (try 1 and try 2), both answered 200 with the expected usage shape
  (`input_tokens` 57 = text 57 + image 0, `output_tokens` 439 = output image tokens, output text 0, total 496), about
  USD 0.0135 each, both settled from usage (billed). Both pictures were clean 1024x1024 transparent cut-outs, but the
  gateway judged them "empty": `decodePng` counted only alpha 255 as solid, and OpenAI's cut-outs top out at alpha 254
  (about 290,000 pixels at 250-254, none at 255). The run stopped after picture 1, as designed; nothing else was sent.
- Fix (this follow-up): a pixel is solid from alpha 250 (`SOLID_ALPHA`); a rerun skips a picture an earlier run
  finished (its bytes live only in that run's log) instead of stopping on "bytes not here"; the lab `keep` hook is
  ported. Failing-first: the new assertions fail on the old `png.mjs` ("alpha 254 is a solid figure: expected null, got
  'the picture is empty'"). Part 2 (pictures 2-4, at most 4 requests left in the envelope) runs after this merges.
