# P5-PICb2 (text part): the paid AI wire for text results (DESIGN)

Status: **DESIGN, picks D660–D668 (D669 spare); design check done (12 findings, all taken: §10).** Coordinator GO 2026-12-17 09:46 UTC (D595: the
D242 text wire ships with wire v2). RISKY (money code). No journal change, no save-format change, no Room change.
G07, G08, G10 stay OPEN. Nothing is deployed, approved or spent by this batch; production stays switched off.

## 0. In short
The picture gateway (P5-PICa/b1) can buy a picture. This batch lets the same gateway and the same journal buy a
**text answer** (first user: the AI-drafted card list of a title, media cards part C, D535/D547; next: the story
writer, P6-01b). One wire change (v2) adds two things: a small **brief** a job carries (what to ask), bound to the
job's money key, and a **text result** beside the picture result. All money rules stay the journal's: one intent per
key, at most 2 tries, held when uncertain, never re-sent.

## 1. Scope (D660)
- **In:** wire v2 on both sides with golden fixtures; the recipe table (server) with `cardlist` and `cardcheck`;
  a route-driven OpenAI text adapter (Responses API, optional web search) behind the existing paid switch; a free
  mock text provider (server) and mock text answers in the in-app mock gateway (Hobbies Test); the phone's
  `TextQueue`; tests; a Hobbies Test hook and smoke section.
- **Out (later batch on the same wire, no further wire change):** picture recipes (hero spec fields, chosen-look
  reference, the phone's corner check, plan §2 F4–F7), the story writer's own recipe and its D598 binding (P6-01b),
  the media cards part C consumer (its thread), any route approval, envelope, rehearsal, deploy or switch-on.

## 2. Wire v2 (D661)
- A batch is **v1 or v2 as a whole**. v1 stays byte-for-byte what it is (picture jobs without a brief; fixtures in
  `finance/fixtures/p4-13/` untouched). v2 (`formatVersion: 2`): every job has the 15 v1 fields plus `brief`
  (required object); every result has the 8 v1 fields plus `text` (object or null). The gateway answers in the
  version it was asked in. A v2 result carries at most one of `asset` / `text`; DELIVERED needs exactly one, with
  its receipt.
- **Brief:** `{ "kind": <a-z 2–16>, "v": 1, "fields": { name: string } }`; at most 12 fields; names `^[a-z][a-zA-Z0-9]{0,23}$`;
  values 1–2,000 UTF-16 units and at most 6,000 in all, well-formed Unicode, no control characters (U+0000–U+001F,
  U+007F). Exact field sets and tighter lengths per kind are the recipe's (unknown kind or field = the whole batch
  refused). The wire limits leave room for the story writer's brief (P6-01b states its fields and confirms).
- **Text result:** `{ sha256, bytes, mime, body, provider, model, promptVersion }`; `mime` is `application/json`;
  `body` is the text itself (a JSON string value); `bytes` = its UTF-8 length, 1…`MAX_TEXT` (98,304; a test proves the largest recipe-valid answer fits);
  `sha256` = SHA-256 of those UTF-8 bytes. Both sides recompute both and refuse a mismatch.
- A batch carries at most `MAX_TEXT_JOBS = 4` jobs on text routes (a full answer stays below the phone's 2 MB limit).
  The phone sends **one** text job per request, and the gateway itself starts **at most one new text send per
  request** (a web-search answer can take most of the function's time); further ones answer DEFERRED and are asked again.
- **No mixing (design check M4):** whether a key is a text or a picture key comes from the route recorded on its
  intent. A job without a brief on a recipe route, or with a brief on a route without a recipe, or whose brief kind
  is not the route's recipe and the job's category, answers REFUSED before anything is written or checked as a picture.
- Golden fixtures `finance/fixtures/p5-picb2/` (job batch, result batch, brief hashes; invented titles only) are read
  by the Node, Deno and Kotlin tests.

## 3. The brief is bound to the money key (D662; plan F4)
`briefHash = sha256("hobbies-brief:v1\n" + kind + "\n" + v + "\n" + for each field in name order: name + "=" + value + "\n")`
(UTF-8). A v2 job's `targetAsset` must be `"b." + first 40 hex of briefHash`. The target is part of the logical key,
so **one key = one brief**: the same key can never be answered for another question, and the same question (same
brief, entitlement, save history, versions, profile, ordinal) is one job on any phone, after any restore.
Both sides check it (phone when planning and when reading a batch; gateway in `parseJobBatch`; a mismatch refuses the
whole batch). The journal sees only the hash target: **no title or other brief text is ever written to the journal,
a log or an event** (D668). The brief's kind must equal the job's `category` and the route's `recipe`.

## 4. Recipes (server, `finance/recipes.mjs`)
A recipe = `{ fields, briefProblem(fields), build(route, brief, deps) → provider request, check(text) → problem|null, mock(brief) → text }`.
- **`cardlist`** (D535, design §7 step 1): fields `title` (≤ 200), `media` (game|anime|manga|series|audiobook|book|film).
  Request: fixed instructions + the fixed tier guide + the title and media type as data; strict JSON-schema output;
  web search allowed up to the route's `web_search` maximum. Output check: an object `{ v: 1, entries: [1…30] }`,
  each entry exactly `{ name ≤ 60, role ≤ 120, scene ≤ 200, tier ∈ six tiers, at 0…100 (integer), why ≤ 200, sources: [0…2 https URLs ≤ 200] }`,
  Deity ≤ 3, Legendary ≤ 4, no duplicate names, no control characters. Anything else = a billed failed try.
- **`cardcheck`** (design §7 step 2): fields `title`, `media`, `draftKey` (the draft job's logical key), `draftSha`.
  The gateway takes the draft **from its own bucket**, only if all hold: `draftKey` is a `cardlist` key of the same
  save history whose target is the brief hash of this check's own `title`/`media`; the journal booked `draftSha` for
  that key or its other try; the bytes hash to `draftSha` and pass the `cardlist` check. Otherwise REFUSED (final:
  "the draft is gone or is not this title's") before anything is reserved. Output check: `{ v: 1, verdicts: [≤ 30] }`,
  each `{ name ≤ 60, tier, agree: bool, why ≤ 200, sources }`. Settling the two answers (design §7 step 3) is part C's.
- **The recipe check runs once, in the adapter, before the bucket write and before the answer is recorded** (design
  check M5): a failed output books no sha (a billed failed try). The stored text is the parsed answer re-serialised
  (compact JSON, well-formed Unicode checked). Re-delivery later checks only sha, size and UTF-8, so a later change
  of a recipe never turns a delivered text into a failure.
- The mock versions answer a deterministic invented list from the brief hash (no network, no title echoed back
  beyond what was sent).

## 5. The paid text adapter (`finance/openai-text.mjs`, D664, D667)
- Route-driven like `openai-images.mjs`: model, provider account, recipe, billable maxima all from the route. A text
  route declares exactly the dims `text_in`, `text_out`, `web_search` and a `recipe` and a `text` block
  `{ reasoning: low|medium, search_context: low|medium, free_refusals: ["<status>:<code>" | "<status>:*", …] }`.
  A route serves one category, so each recipe has its own route (`…-cardlist`, `…-cardcheck`). Request: `POST /v1/responses`,
  `max_output_tokens = text_out max`, `max_tool_calls = web_search max` (tool listed only when > 0), `store: false`,
  the reserve's idempotency key.
- **Cost from usage, strict** (no coercion): `input_tokens`, `output_tokens` non-negative safe integers,
  `total_tokens` (when present) = their sum; details objects may only hold the known keys (`cached_tokens` ≤ input,
  `reasoning_tokens` ≤ output); searches = the number of `web_search_call` output items (every one counted, so the
  journal can only over-book a search, never under-book). Cached input is priced at the full input price (same
  precedent as the image adapter). Unknown shape = no usage = held at the worst case.
- **Outcomes:**
  | Provider says | Journal | Phone sees |
  |---|---|---|
  | 200, valid text, stored in the bucket | settled from usage | DELIVERED (+ text) |
  | 200, model refusal / incomplete / text fails the recipe check / bucket write failed 3× | settled from usage (billed) | FAILED_OUTPUT charged → try 2 |
  | error whose `status:code` is on the route's owner-approved `free_refusals` list | **RELEASED** in the one locked step (nothing booked) | FAILED_OUTPUT free → try 2 |
  | any other error, timeout, network failure, no request id | HELD at worst case until reconciliation | UNCERTAIN (never re-sent) |
  | usage above the worst case | settles the real amount, journal freezes (D134) | unchanged rule |
- **"Documented free refusal" (D664):** released only when the provider's `status:code` is on the route's
  `free_refusals` list, which the owner approves with the route's price card from the provider's documentation and
  the rehearsal's reconciled evidence. The list ships **empty in code**; the proposed text routes list `401:*` and
  `429:*` (rejected before any processing; a parsed provider error body is required). Such a refusal says the
  account, not the question, is the problem: the phone waits 6 hours before try 2 of a free-refused request and the
  gateway starts one text send per request, so a wrong key or a full provider limit does not burn both tries of
  every title at once (design check M1; a persistent breaker is DEFERRED). A content-policy `400` is **not** on it until a reconciled rehearsal
  shows it unbilled (a forum report says reasoning models may bill it). If a released refusal was billed after all,
  the monthly `reconcile_total` shows the difference and the OpenAI project's own hard limit bounds it. The image
  adapter keeps D135 (everything held) until its own recipes batch decides with the same list mechanism.
- **Switches (unchanged, D667):** the Gateway class accepts `openai-text` only on the app account behind
  `PICTURES_PAID=1` + key, or the lab account inside an owner-started lab-send run. `usable()` needs an approved
  route, an owner envelope (`APP_APPROVALS`), a recipe. Proposed route `openai-app-text-terra` (gpt-6.1-terra,
  $1 / $5 per million in / out, web search $10 per 1,000 calls, OpenAI pricing page read 2026-12-17; maxima 60,000
  in, 6,000 out, 4 searches → worst ≈ $0.13 ≈ €0.14–0.16; a real list ≈ €0.03–0.05) is listed with
  **`approved: false`** (two routes, one per recipe): the price card, envelope, rehearsal and switch-on are owner
  cards of a later step. **Before that price card (MUST, design check H3/H4/M2):** `text_in` is not a hard provider
  cap once web search feeds results back (only `max_tool_calls` and the search context size limit it), so the
  rehearsal must measure real input, output (reasoning included) and latency and the maxima are re-sized from it
  with margin; an answer above the worst case freezes the whole journal (D134), pictures included. A call the
  function can't finish (110 s) is held until reconciliation and its text is lost (`store: false`).
  Hobbies Test never charges (unchanged, also inside the journal).

## 6. Delivery, storage and crash safety (D663)
- **Server:** the adapter writes the text bytes to the private bucket (by sha256) **before** the answer is recorded,
  like pictures. Asking again (crash, restore, second phone) re-reads the journal: a settled try answers DELIVERED
  with the same text from the bucket; nothing is sent or charged again. **Text is never acked** (design check
  H1/H2): the server copy stays its 30 days (D303 limit; ≤ 96 KB), so a restore of an older backup, a new phone and
  the `cardcheck` step can all read it again for free. After that a booked text whose copy is gone answers REFUSED
  "the server copy is gone" (final; never a new paid try by itself; the owner's re-queue buys it again).
- **Phone (`generation/TextQueue.kt`, D665):** its own small queue, **not** in the picture library's table and
  **not in any backup**: one JSON file in `noBackupFilesDir` (`gen-text.json`, written with the shared atomic
  write). The journal is the truth; the file is a cache. A request is recorded as DISPATCHED before it is sent.
  A DELIVERED text is checked (size, hash, UTF-8) and kept in the file until the consumer's sink says "saved"
  (the sink must be idempotent per request and gets a `stillOurs` check: the pass works for one save history); only
  then READY and the body is dropped from the file. A consumer that lost a READY text (an older backup restored)
  calls `redeliver`: same key, asked again, answered from the server copy for free. `plan` refuses a different brief
  for a request (kind, entitlement, ordinal) that already exists: the consumer freezes its brief (design check M3).
  The entitlement is an opaque id (`^[a-z]{2,12}:[0-9a-f]{16,64}$`), never a title slug: the journal stores it (L1). A crash anywhere = the same step runs again; a lost file (new phone, restore, clear data) = the
  consumer plans the same request again, gets the same key and the journal answers what it has, free.
- Tries: at most 2 per ordinal (the key carries the try; the journal refuses a third). A new ordinal only by an
  explicit `requeue` call that the consumer wires to an owner tap (D666). Another save history's requests are never
  sent (STALE), as for pictures.
- Privacy: a PRIVATE request never becomes a job (G09, unchanged). Events and reasons hold states and ids only.

## 7. What part C gets (interface, D666)
```kotlin
val q = Generation.text(context)                       // Hobbies Test: mock gateway; real app: null until switch-on
q.plan(TextRequest(kind = "cardlist", entitlementRef = "<stable id of the title's list>",
                   fields = mapOf("title" to …, "media" to …), route = "mock-cardlist"))   // idempotent
q.runOnce(sink)                                        // TextSink: suspend (TextJob, body, stillOurs) -> Boolean  (true = saved)
q.jobs() / q.latest(kind, entitlementRef) / q.cancel(jobId) / q.requeue(jobId) / q.redeliver(jobId)
```
The mock answers an invented, valid list in the real output format, so part C can build and test end to end.

## 8. Acceptance criteria (executed evidence)
1. Golden v2 fixtures parse and re-serialise identically on Node, Deno and Kotlin; brief hash and key agree; v1 fixtures unchanged.
2. Binding: a changed brief under the same key, a wrong target, an unknown kind/field, an oversized value, a control
   character or a broken surrogate refuses the whole batch (both sides); nothing is written to the journal.
3. Paid twice: the same job asked 3× (same and new job id) = 1 provider call, 1 settled amount, same text; try 2 after a
   delivered try 1 delivers try 1's text.
4. Refusals: a listed free refusal → RELEASED, committed 0, try 2 runs; an unlisted error → HELD at worst, UNCERTAIN,
   no second call; a model refusal / bad output → billed from usage, try 2 runs, a third try is refused.
5. Crash: killed after reserve / mark_sending / answer → asked again answers from the journal, never a second call;
   bucket write failing 3× → billed failure. Phone: a crash between receive and the consumer's save delivers
   once to the consumer's store and never buys again (text is never acked).
6. Strict usage: string/negative/fractional counts, a wrong total, unknown detail keys → held; search calls counted.
7. Switches: no switch / no key / unapproved route / no envelope / Hobbies Test on a paid route → nothing reserved,
   provider calls 0. The shipped paid text route is `approved: false`.
8. Privacy: no brief value in any log line, journal row, event or error text (scan in tests).
9. All earlier finance (Node + Deno) and Kotlin tests green; smoke section `P5-PICB2` + core set green.

**After the internal review (2026-12-17):** a damaged server copy is final like a gone one; `ack` is refused for a text
key; `plan` checks the recipe's field rules and takes ordinal N > 1 only after N−1 failed or was cancelled; a refused
request ends its job and the pass goes on (details: `P5-PICb2.md`, review table).

## 9. Review route
Design check (one fresh reviewer) → build → 2 internal reviewers at high effort with R1–R7 → ChatGPT pack in
`/mnt/project-files/p5-picb2/` → owner merge (touches `finance/`, `supabase/`, `.github`).

## 10. Design check (fresh reviewer, 2026-12-17): no critical finding, 12 findings, all taken
H1 ack could lose a paid text → text is never acked, 30-day copy, final "gone" answer, `redeliver` (§6). H2 `cardcheck`
draft dangling / any booked sha → draft kept (no ack), sibling try accepted, key, history, title and content checks,
final refusal (§4). H3 `text_in` not a hard bound → rehearsal-measured maxima are a MUST before the price card (§5).
H4 output limits → smaller field limits, `MAX_TEXT` 96 KB with a test, output maximum re-sized at the rehearsal (§2, §4).
M1 account refusals burning tries → one send per request, 6-hour wait on the phone, breaker DEFERRED (§5).
M2 timeout → one new text send per request enforced by the gateway; lost late answer stated (§2, §5). M3 one brief per
request → `plan` refuses a changed brief; wider wire limits for the story brief (§2, §6). M4 mixing → kind from the
intent's route, REFUSED on a mismatch, one route per recipe, cap on text jobs (§2, §5). M5 recipe drift → checked once
before settlement (§4). L1 opaque entitlement, no search items or provider messages in logs (§6, §5). L2 pass guard (§6).
L3 server-side well-formedness, re-serialised body (§4). Checked and fine: the journal SQL accepts the new keys with no
change; two asks for one key; CI lists; the no-backup file as a cache.
