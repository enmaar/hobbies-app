# P5-PICb2: the paid AI request path that returns TEXT (wire v2), switched off

Batch: P5-PICb2 (D595; decisions D660–D668; design `P5-PICb2_design.md` with its design check in §10). Risk: **RISKY**
(money code; shared financial contract: the wire). Started 2026-12-17 on the coordinator's GO for the owner's media
cards part C; owner plan card posted 2026-12-17 09:59 UTC (built on the recommended option meanwhile, nothing
irreversible). Branch `claude/project-thread-90wykk`, one PR into `integration`, **owner-merged** (touches `finance/`,
`supabase/`, `.github`, `generation/GenGateway.kt`). **No deploy, no spending, no live change, no price approval** in
this PR: both paid text routes ship `approved: false`, the real app has no text queue (`Generation.text` = null) and
`REAL_GATEWAY_URL` stays empty. **No save-format, Room, backup or journal-schema change.**

## What it is
Media cards part C needs AI-drafted card lists (D535) and their second check (D547). The picture wire (v1) carries no
description of what to make and no text result. This batch adds wire **v2**: a job carries a small `brief` (a recipe
name and a few text fields) that is **part of the money key**, and a result may carry a `text`. Everything else is the
P5-PICb money path unchanged: one intent per logical key, at most two tries, an uncertain try held at its worst case and
never sent again.

## What changed
| Area | Change | Files |
|---|---|---|
| Recipes (D660, D662) | Brief grammar and limits, `briefHash`/`briefTarget`, recipes `cardlist` and `cardcheck` (request text, strict output schema, output check, free mock answer), text result checks, text route check. | `finance/recipes.mjs` |
| Runner (D661–D663, D666) | Job batch v1 or v2 (whole batch; v1 byte-for-byte as before); a brief job's category = brief kind and target = brief hash; result batch in the asked version; text delivery re-read from the bucket by checksum; a booked text whose copy is gone = final REFUSED; a picture route never answers a brief job and the reverse; `cardcheck` reads its draft only from the gateway's own bucket (key, history, title and checksum all checked); at most one NEW text send per request; `textMock`. | `finance/product.mjs`, `finance/app-gateway.mjs`, `finance/gateway.mjs` |
| Paid text adapter (D664, D667) | OpenAI Responses call built only from the route and the recipe; behind the same two switches as paid pictures (`PICTURES_PAID=1` + key); strict cost from usage (tokens in, tokens out, web searches counted from the answer); the text is checked by the recipe and written to the bucket (3 tries) before the answer is recorded; a refusal is RELEASED only when its `status:code` is on the route's owner-approved `free_refusals` list and the provider's error object was parsed, otherwise HELD; a model refusal, an incomplete or a malformed answer inside a 200 is a billed failure settled from usage. | `finance/openai-text.mjs` |
| Routes | Free `mock-cardlist`, `mock-cardcheck`; paid `openai-app-text-cardlist`, `openai-app-text-cardcheck` as **proposals, `approved: false`** (model, maxima, prices read 2026-12-17; maxima not yet measured). | `finance/routes.json` |
| Edge Function | Chooses the text adapter or text mock for recipe routes. Not deployed by this PR. | `supabase/functions/pictures-gateway/index.ts` |
| Phone wire | Wire v2 reader/writer, strict, sharing v1's job and result parsing. | `generation/TextWire.kt`, `GenWire.kt` (helpers made internal, no behaviour change) |
| Phone queue (D665, D666) | `TextQueue`: its own cache file in `noBackupFilesDir`, record before send, one job per request, two tries, six-hour wait after a free refusal, consumer sink until "saved", `redeliver`, `requeue` (owner tap only), `cancel`, other save history = STALE. | `generation/TextQueue.kt`, `Generation.kt` |
| In-app mock | Answers v2 with the same invented list as the server mock (byte for byte), keeps the money promises in miniature, never acks a text, refuses kind mix-ups. | `generation/GenGateway.kt` |
| Tests, hook, smoke | `p5-picb2` (26, Node + Deno), `TextWireTest` (6), `TextQueueTest` (25), golden fixtures `finance/fixtures/p5-picb2/` read by all three, hook `test_picb2`, smoke section `P5-PICB2` (shard 5). | `finance/tests/`, `app/src/test/…/generation/`, `app/src/debug/…/PicB2Hooks.kt`, `scripts/smoke-sections/0750-P5-PICB2.sh`, `.github/workflows/build.yml` |

One existing test was adapted, not weakened: `p4-13` "a newer format is refused" now uses format 3 (2 exists now) and
gained a case: a v1 batch relabelled as v2 is refused.

## Acceptance criteria (design §8) and evidence
Local runs, Postgres 16, 2026-12-17; CI on the PR head is the evidence of record.
| # | Criterion | Evidence |
|---|---|---|
| 1 | Golden v2 fixtures agree on Node, Deno and Kotlin; v1 untouched | `p5-picb2` fixtures test; `TextWireTest` golden briefs / job batch / result batch; `p4-13` 51 unchanged apart from the adapted case |
| 2 | Binding: changed brief, wrong target, unknown kind/field, oversize, control character, broken surrogate refuse the whole batch | `p5-picb2` binding + no-mixing tests; `TextWireTest` binding + grammar |
| 3 | Paid twice: asked 3× (same and new job id), two workers = 1 provider call, 1 amount, same text | `p5-picb2` paid-twice + two-workers; `TextQueueTest` paid twice / lost queue file |
| 4 | Refusals: listed → RELEASED, 0 committed, try 2 runs; unlisted → HELD, no second call; model refusal / bad output billed from usage; third try refused | `p5-picb2` refusal tests (mock, listed, unlisted, list rules, model refusal) ; `TextQueueTest` tries / free refusal |
| 5 | Crash after reserve / mark_sending / answer; bucket write 3× failing; phone crash before the consumer's save | `p5-picb2` crash + bucket tests; `TextQueueTest` crash mid-save, record before send, damaged file |
| 6 | Strict usage; overcharge freezes | `p5-picb2` strict usage + overcharge |
| 7 | Switches: no switch / key / approval / envelope / test app = nothing reserved; shipped paid routes unapproved | `p5-picb2` switches + shipped-routes tests |
| 8 | Privacy: no brief value in logs, journal rows, reasons | `p5-picb2` gateway privacy scan; `TextQueueTest` privacy |
| 9 | Earlier suites | arith 12, f01-f02 6, f03 10, f04-f06 15, enforcement 7, round1 9, round2 9, closeout 44, p4-10 21, p4-13 51, p5-pic 18 (Node + Deno), p5-picb 22 (Node + Deno), p5-picb2 26 (Node + Deno), `deno check`, storage 5/5, hooks 97/97, ids 304, smoke-select self-test, unit tests 2643/0. Emulator: core set + `P5-PICB2` + `P5-PIC` on the PR head (see the PR). |

## Recurring-findings checklist (R1–R7), implementer's answers
- **R1 older data wins:** the queue file is in no backup, so a restore never brings an old queue back; the journal is
  the only truth and asking is idempotent. A consumer whose saved list was rewound calls `redeliver` (same key, free
  for 30 days). A job of another save history is never sent (STALE) and its text is never offered to this save.
- **R2 crash mid-save:** server: text bytes in the bucket before the answer is recorded; a crash after reserve or
  mark_sending leaves the try held and never re-sent; after the answer the sweep settles from usage. Phone: one atomic
  file; DISPATCHED is written before the request and if that write fails nothing is sent; a received text stays in the
  file until the sink says saved; the pass carries a restore-generation and history check into the sink.
- **R3 paid twice:** the brief is in the logical key, one intent per key, two tries per ordinal, a new ordinal only by
  an explicit owner tap; one entitlement can never carry two different briefs on the phone; try 2 after a delivered
  try 1 returns try 1's text; a gone or damaged server copy and an unreadable answer never start a paid try by
  themselves (final refusal; after three unreadable answers the job ends; only the owner's re-queue buys again).
- **R4 loose import:** both wire directions strict (exact field sets, types, versions, sizes, checksum recomputed from
  the body, one bad element refuses the batch); the provider answer is parsed strictly and checked by the recipe; usage
  must be whole non-negative numbers that add up; the queue file is validated entry by entry.
- **R5 IDs:** no existing id re-keyed; v1 keys are unchanged (golden fixture); text jobs use the existing `job_` ids and
  the existing key grammar with a new target form `b.<40 hex>`.
- **R6 privacy:** a title leaves the phone only inside the request itself (to the gateway, then the provider); the key
  holds hashes; the entitlement must be an opaque id; reasons and log lines hold states and ids (scans in both suites);
  fixtures use invented titles; no key or token in any file.
- **R7 stale calculation / concurrent action:** the queue runs under one lock; the sink gets `stillOurs`; the server's
  per-request single text send and the journal's row locks cover two workers (test); `cardcheck` re-validates its draft
  at send time, not at plan time.

## Internal review, round 1 (two fresh reviewers, high effort): 8.7 / 8.7, all findings fixed
Neither reviewer found a way to pay twice, re-send a held try, release a billed refusal or run paid without the owner's
switches. Every finding was fixed and got its own test (server suite 22 → 26 tests, phone 23 → 31):
| Finding | Fix |
|---|---|
| A-F1 the gateway's `ack` removed a text's server copy | `ack` on a text key is refused (409); test through the real entry |
| A-F2 the model was never told the limits the check enforces | every hard limit is in both recipes' instructions; unusable source links are dropped instead of failing a billed answer; all other checks stay strict |
| A-F3 eight guards without a test that fails when they are removed | isolating tests: another app's draft, another history's draft, a held try's late text, changed bytes, a booked non-list, a paid second check, the size refusal, the adapter's kind guard |
| A-F4 the size guard counted characters | UTF-8 bytes of instructions + input + schema |
| A-F5 a job without a brief could reach a text intent under a picture route name | refused by the intent's own route before anything is reserved |
| A-F7 a text became undeliverable if its route left the table | the key's own category names the kind |
| A-F8 a non-JSON batch echoed 10 characters | fixed message, nothing quoted |
| A-F9 recipe lookup by plain property (`constructor`) | own-property lookups |
| A-F10 the opaque entitlement was only checked on the phone | checked by the gateway and by the phone's wire for every brief job |
| B-F1 one refused request or unreadable answer stalled the whole text queue | `plan` refuses what the recipe refuses; a refused request (HTTP 400, own exception) ends that job; the pass goes on; three unreadable answers end the job (never a paid try) |
| B-F2 a damaged server copy led to an automatic paid try 2 | server: final REFUSED like a gone copy; phone: a job that already received its text never retries by itself; mock answers the same |
| B-F3 reads waited for a whole pass | reads return the last written list without the lock |
| B-F4 a clock set back ended the six-hour wait | the wait is clamped, never skipped |
| B-F5 `plan` accepted any ordinal | a new ordinal only after the one before it failed or was cancelled |
| B-F6 the queue file was trusted for the key and the kept text | the planned target is stored and re-checked; a kept text is re-hashed before it is handed over |
| B-F7 READY written although a restore landed during the consumer's save | re-checked after the save; offered again |
| B-F8 trimming forgot a frozen brief | finished jobs without a text go first, READY last (known limit noted) |
| B-F9 mock differed from the real gateway | wrong text route = final refusal; same draft checks; damaged copy as the server |
| B-F10 small points | a text in hand survives another save being loaded; `requeue` under the lock; no title or text in any `toString` |
Deferred, not fixed (DEFERRED "P5-PICb2"): A-F6 (a listed refusal that arrives after the gateway's own timeout freezes
the journal: conservative), A-F11 (an identical text bought again inherits the old object's 30-day clock), the lost-file
six-hour wait, a sink that calls the queue waits for itself (documented in the code).
**Fix check (fresh verifier, 2026-12-18): 9.2.** Every finding fixed; 29 of 30 reverted fixes make a test fail; emulator run on the final code green (core set + `P5-PICB2` 12/12 + `P5-PIC`). Five new lows went to DEFERRED.

**Owner to confirm at merge (reviewer A's process note):** D664 (which refusals free the money) and D668 (what leaves
the phone) are a money and a privacy rule. They take effect only when a paid text route is approved; the free-refusal
list is approved with that route's card.

## ChatGPT external review: 8.3, closeout done (one targeted round)

Owner relayed ChatGPT 8.3 / CLOSEOUT REQUIRED (2026-12-18 08:40 UTC), findings F01-F09. Every finding was reproduced on
the old code first (head 72f9c527), then fixed in **e8745e1d** with a regression test. Fresh internal verifier on the final
code: **9.3** (all nine fixed; no paid-twice, wrong-release, data-loss or crash-mid-save risk; R1-R7 safe).

| # | Reproduced on the old code | Correction | Regression test(s) |
|---|---|---|---|
| F01 HIGH | 429 + `{"error":{}}` + no request id -> `free_refusal` -> released | `freeRefusal(route, status, body, requestId)`: needs a valid request id (`REQUEST_ID`) AND an error object with a non-blank message and a type or code; else thrown -> HELD at the worst case. Local pre-send refusals unchanged | JS "free-refusal list ... (closeout F01)" (unit cases); "closeout F01" (5 ambiguous cases on the real journal: HELD, worst case committed, try 2 never starts, 1 send; a real listed refusal still releases) |
| F02 HIGH | same draft sha + question via t1 vs t2 key: keys different, 3 provider calls, 12c committed | a check names its draft only by the **canonical try-1 key** (`DRAFT_REF_RX` / `draftRef` in recipes.mjs, `DRAFT_KEY` / `draftRef` in TextWire.kt); the gateway still accepts a booking on try 1 OR try 2 of that list (app, history, title target, PAID checksum, bytes hash, valid list unchanged); hook uses `draftRef` | "closeout F02" (real journal: list delivered on try 2, two phones/job ids -> one key, **1** provider call; t2 form refused at parse); Kotlin "closeout F02" |
| F03 MED | null / number / unknown-kind items filtered -> answer; incomplete message in a completed response -> answer | `outputKnown`: every item must be `message`, `web_search_call` or `reasoning`, else usage unknown -> HELD; the one message must itself be `completed` | "closeout F03" (4 malformed kinds: HELD, nothing stored; incomplete message = billed failure, try 2 delivers) |
| F04 MED | unrelated names / agree with another tier accepted | `cardcheckProblem(o, {draft})`: one verdict per draft entry, same order, exact names, `agree === (tier === draft tier)`; no draft = refused; `textFromAnswer(kind, raw, extra)`; instructions say so. Final tier stays in media cards C | "closeout F04" (unit cases + an unrelated set through the paid adapter = FAILED_OUTPUT, never DELIVERED) |
| F05 MED | corrupted ordinal + entitlement: 1 send; duplicate ids kept (2) | `TextJob.seal` = sha256 over the whole spending identity and state, written on every change; strict entry-by-entry decode (no `coerceInputValues`); duplicate job ids or requests dropped; impossible state combinations refused; re-checked right before a send | Kotlin "closeout F05" x3 (9 edited fields + cancelled->PLANNED: 0 sends; duplicates; unknown state / wrong type / missing seal drop only that entry) |
| F06 MED | caller mutation after plan changed the key; 1 send | fields copied + frozen (`unmodifiableMap(LinkedHashMap)`) before checking, and on load; valid() re-checked before DISPATCHED | Kotlin "closeout F06" (caller mutation: key unchanged; cast mutation throws, in memory and from the file) |
| F07 MED | cancel from another history -> Done (CANCELLED) | cancel refused during a restore or for another history; after the gateway answers, nothing is written if the save changed (the job's own save reads the journal's CANCELLED next pass) | Kotlin "closeout F07" (switch before, restore running, restore during the cancel; ends CANCELLED, 1 send) |
| F08 LOW | gateway took any draftKey <= 260 chars; phone parse took unknown kinds | phone `recipeProblem` refuses unknown kinds and runs in `jobBatch`/`parseJobBatch`; server draft key grammar; shared negative fixture `finance/fixtures/p5-picb2/bad-briefs.json` (16 cases) | JS + Kotlin "closeout F08" (both refuse all 16, accept the good briefs) |
| F09 LOW | mock: COMMON disagreeing but staying COMMON (79 of 400) | disagreeing verdict = one tier lower, COMMON -> RARE, identical on both sides | JS + Kotlin "closeout F09" (200 drafts + all-COMMON list; agree always matches the tier; passes F04) |

Failing-first: the new JS tests run against the old server code: 7 of 32 failed (F01 x2, F02 via the canonical-key and
fixture checks, F03, F04, F08, F09). The Kotlin repros ran before the fix (old API has no seal/draftRef, so the new tests
do not compile there).

Results on e8745e1d: unit 2651/0; finance Node: arith 12, f01-f02 6, f03 10, f04-f06 15, enforcement 7, round1 9,
round2 9, closeout 44, p4-10 21, p4-13 51, p5-pic 18, p5-picb 22, **p5-picb2 32/32**, runner 5, restart 1+1; Deno
p5-pic 18, p5-picb 22, p5-picb2 32; deno check clean; hooks 97/97; smoke-select self-test 0 failures; ids 304. CI and the
targeted emulator run on e8745e1d: build success, targeted smoke success (core set, P5-PIC device checks failed: 0, P5-PICB2 12/12 ok, failed: 0).

Verifier lows (accepted, DEFERRED "P5-PICb2"): (V1) an entry dropped for a damaged seal or a duplicate (and every text
job of a pre-closeout file, which has no seal: Hobbies Test only) also drops the phone's "one entitlement = one brief"
freeze for it; same class as D665's lost file. (V2) the in-pass re-check re-seals a damaged record as FAILED instead of
dropping it (unreachable: the record came from `all()`, already valid). (V3) stricter answer checks can turn a real
answer without message `status` or with slightly different names into a billed failure (try 2 may run, still max 2):
the rehearsal confirms the real shape.

## Known limits (also in DEFERRED "P5-PICb2")
1. **MUST before the price card:** `text_in` is not a hard provider cap once web search feeds results back. A rehearsal
   (own owner envelope) must measure tokens in/out, searches and latency and re-size the maxima; an overrun freezes the
   journal (fails closed) instead of overspending silently.
2. The Responses API request/usage shape and the refusal codes were written from documentation knowledge without a live
   call (the provider's docs host is not reachable from the build session); the rehearsal confirms them. The proposed
   free list is only `401:*` and `429:*`.
3. A call the function cannot finish inside its time limit is held at the worst case and its text is lost (reconcile).
4. Text copies live 30 days on the server; after that a lost list can only be bought again by the owner's tap.
5. Picture recipes (hero spec, chosen-look reference, phone corner check) are a later batch on this same wire (D660).
6. The real app gets a text queue only with the switch-on card (route approval + `Generation.text`).

## Owner steps
None for this PR beyond the ChatGPT review (pack in the project files, `p5-picb2/`) and the merge. No phone test is
asked: nothing visible changes and the emulator section proves the phone path on a device (D165).
