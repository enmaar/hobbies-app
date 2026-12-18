# P5-PICb: plan (switching on the in-app picture route)

Status: **PLAN (design check 7.6 → verification 8.7, all findings taken; F-A–F-E text fixes applied), waiting for owner cards D525–D528.** Owner GO for P5-PICb: "1: yes" (2026-12-16 12:58 UTC, project chat).
Builds on the approved design `P5-PIC_design.md` (D300–D306) and the merged code part P5-PICa (PR #88).
Decision numbers **D525–D529** (D529 spare). RISKY (money; journal upgrade = migration). G07, G08, G10 stay OPEN.

## 0. In short
P5-PICa built the picture gateway on a mock. P5-PICb makes it able to really buy a picture and proves it once:
fix the two known limits (old exchange rate, lost delivery record), add the paid OpenAI adapter, decide what text the
gateway sends for each kind of picture, then the owner steps (Neon upgrade, live deploy, route approval, a ~€0.50
rehearsal). **The real app still buys nothing until the release** (`main` untouched, rule 12; `REAL_GATEWAY_URL`
is set in the release build, D493 decides at P7-13 whether launch day starts with it on). Hobbies Test never charges.

## 1. Two gaps the P5-PIC design left open (found while starting P5-PICb)
1. **What the gateway asks OpenAI to draw.** The job batch (wire v1) names a category, a target and a route, but no
   description: the gateway has nothing to build a request from. Today's only in-app job makers are the hero creator
   (`IdentityJobs`: candidates + sheet) and the wardrobe (`WardrobeJobs`, opaque tokens on purpose, paid route = P5-05b
   after its key change). Bosses, companions and cards come as lab-made picture packs (`PaidPack`).
2. **Cut-outs (D318).** Lab figures are drawn on a flat key colour and cut out offline (`hero-pack.py`). In the app
   there is no offline step.

## 2. Split (design check F11)
- **P5-PICb1 (this batch):** journal FX entry, gone flag, real exchange rate, the paid adapter with its own sized
  route, bucket-write safety, transparent-figure check at the gateway, the DEFERRED rows, the live deploy (switched
  off) and the rehearsal. No phone change, no wire change. RISKY (journal migration + money).
- **P5-PICb2 (own plan card later):** request recipes + wire v2 brief bound to the logical key (F4), hero spec fields
  and the chosen look as a reference (F5, F6), the phone's corner check and its FAILED_OUTPUT/try-2/ack flow (F7),
  Hobbies Test writing v2 against a mock recipe so the emulator proves the phone writer (F11).
  **D595 (2026-12-17):** wire v2 also carries D242's text result (UTF-8, size cap, sha256, golden fixtures on both
  sides), moved here from P6-01b so the money wire changes once; P6-01b's paid writer waits for it. Until P5-PICb2 the
  real gateway answers every app job `DEFERRED: no recipe yet` (nothing reserved, nothing sent).
  **Built 2026-12-17 (D660–D668, `P5-PICb2.md`):** wire v2 with the text result and the text recipes; the picture
  recipes (F5–F7 above) are a later batch on the same wire.

## 3. What P5-PICb1 builds (one PR into `integration`, owner-merged: touches `supabase/`, `finance/`, `.github`)
### 3.1 Exchange rate (DEFERRED MUST, F2, F3, F12)
- New ledger type `INTENT_FX` and `fin.refresh_intent_fx(intent, rate, date)`, granted to `fin_app_gateway` and
  `fin_gateway` only. One locked step; it refuses unless: intent status ACTIVE or DEFERRED_BUDGET; **no attempt exists
  that is not RELEASED, and no attempt ever had MARK_SENDING**; the new date is later than the intent's current date
  and passes `_fx_ok`; the new rate is within ±15 % of the intent's current rate (outside: refused and the journal
  freezes for the owner). The worst case is recomputed only from the INTENT row's own `dims` and `fee`
  (`fin.worst_case`), never from today's route. Payload: old/new rate, old/new date, old/new worst.
- `fin.v_intent`: `fx_rate`, `fx_date` and `worst_cents` come from the latest INTENT_FX of that intent, else the INTENT
  row. `verify.mjs`: `rebuild()` applies INTENT_FX; `compareWithLive` also compares each intent's worst, rate and date;
  `import_row` / the type check accept the new type.
- The runner (`product.mjs`) calls the refresh only for an existing intent whose rate `_fx_ok` refuses, before `gw.run`.
- The gateway reads the ECB daily file with the existing `ecbUsdRate` (strict parse; USD per 1 EUR, the journal's
  direction; the wrong comment at `product.mjs` "EUR per provider currency unit" is fixed and a direction test added).
  No rate ≤ 4 days old → the job waits (DEFERRED, nothing reserved); P5-PICa's `1.1600` fallback and today's-date
  default are removed. Known: after long holidays (Easter) the 4-day limit can make jobs wait until the next ECB file;
  the per-day cache lives per function instance only.
### 3.2 Gone flag (F9)
`status` of a booked picture whose server copy is gone answers `410 { gone: true, sha256 }` (the journal only keeps the
hash; the phone already knows bytes/type/size from its own delivery record or checks the backup copy by hash).
### 3.3 Paid adapter, sizing and bucket safety (F1, F8, F13)
- A product adapter `openaiImages` (shared by the gateway and the lab rehearsal): `background: "transparent"`,
  `output_format: "png"`, quality medium, size from the route, no free phone text (P5-PICb1 has only the fixed
  rehearsal recipe). The gateway class accepts it only when (function) `PICTURES_PAID=1` + `OPENAI_API_KEY` are set, or
  (lab) inside an owner-started lab-send run (`paidLabAllowed`).
- **Own sized route** `openai-app-flare` (account `openai:hobbies-app`, not approved until card D526) with maxima from
  the request kind instead of the lab's general ones: text in 1,500, image in 8,000, image out 4,000 tokens. Worst case
  $0.1915 → `fin.worst_case` (×1.05 margin, ×1.21 VAT) ≈ **€0.21 a picture at today's rate (€0.24 at 1.05)**;
  per-request maximum €0.25 (below a rate of ≈ 0.97 the journal refuses: safe side). Real flare-medium pictures cost ≈ $0.02 (P4-10 §3), so a
  normal answer settles at ≈ 3 cents; an answer whose total is above the worst case settles, freezes and stops
  (D134, unchanged; a single dimension over its max inside the total does not freeze, it shows in reconciliation).
- **Bucket write before the answer counts:** the picture bytes are written to the bucket (3 tries, bounded) before
  `record_answer`; if every write fails the try is recorded as a billed FAILED_OUTPUT ("bytes could not be stored"),
  so try 2 may run (at most 2 tries); a picture is never left "bytes not here" forever.
- **How the switch reaches the runner (F-D):** `runBatch` gets `paidApp: true` only from the function when
  `PICTURES_PAID=1` and the key are set; `usable()` accepts a paid route when `paidLab || paidApp`. Test:
  `PICTURES_PAID=0` → DEFERRED, provider calls 0.
- **One adapter, route-driven (F-B):** `openaiImages` takes model, size, quality, maxima and provider account from the
  route (the P4-10 adapter keeps its own fixed lab maxima); a golden test pins the request maxima.
- **Lab twin route** `openai-lab-flare-rehearsal`: the same sized dims and model, account `openai:hobbies-lab`,
  category `hero`, profile `rehearsal`, used only by the rehearsal (D527).
- **Transparent figures (D318):** the gateway refuses (billed FAILED_OUTPUT) a PNG whose header colour type has no alpha.
  It can't afford a full decode (2 s CPU); a fully opaque RGBA file passes here and is caught by the phone in
  P5-PICb2 (F7). The rehearsal checks real transparency offline (decoded, corners clear).
- A moderation refusal from OpenAI is held at its worst case until the monthly reconciliation (unchanged rule; the
  owner card says so).
### 3.4 DEFERRED rows aimed at P5-PICb (F10)
Done here: FX MUST; gone flag; Deno pinned by checksum in CI; L-03 / N-1 / trusted view re-checked against the paid
adapter (report). Re-dated with a reason: monthly reconciliation owner run (needs real app spending = release, P7-11);
JOB_BIND growth (info, bounded by job ids), N-2 views/triggers checks (owner-level rights, P7-11 audit); nonce store
(all actions idempotent); download deadline, B-11, LOST retry on a folder change, one folder listing per ack pass
(phone side → P5-PICb2).

## 4. Owner steps (each its own card; nothing happens before the card)
| Card | What |
|---|---|
| D525 | Approve this plan (split b1/b2; b1 = journal FX, gone flag, paid adapter, sized route, deploy off, rehearsal) |
| D526 | Route approval (G07) for `openai-app-flare` (and its lab twin): prices re-read 2026-12-16 on OpenAI's model page ($5 text in / $8 image in / $30 image out per million, unchanged), medium quality, worst ≈ €0.21 (€0.24 at a 1.05 rate), at most €0.25 a picture, at most 2 tries; a real picture ≈ 3 cents |
| D527 | Rehearsal (D304): €0.50 from INITIAL/CREATION, at most 6 requests (4 pictures + 2 retries; a try 2 is its own request), transparent test pictures of a generic item (no app data), 7 days, through the same core on the lab branch with the **lab** key (`openai:hobbies-lab`); the app project's own key is first proven by one real picture at the release phone test (D304) |
| D528 | Live Supabase (rule 8, D301 list, completed): deploy `pictures-gateway` (JWT on), private bucket `gen-results`, secrets `OPENAI_API_KEY`, `FIN_APP_GATEWAY_URL`, `OWNER_USER_ID`, `PICTURES_ENABLED=0`, `PICTURES_PAID=0`, `APP_APPROVALS={}` (no `PICTURES_MOCK`). `APP_INSTALL_KEY` and the OPERATIONAL approval can only exist at release. Claude deploys the function and bucket with the connector after the yes; the owner pastes the secret values. |
| — | Owner to-dos: OpenAI project `hobbies-app` with a ~$25 hard limit (inside the $100 account limit) and its key into Supabase; Neon password for `fin_app_gateway` (D147); lab `upgrade` run after merge |

## 5. Acceptance criteria (executed evidence)
1. FX: an unsent waiting intent older than 4 days is refreshed once and then reserves under its original key; refresh
   refused for a RESERVED/SENDING/HELD/RECEIVED attempt, a sent-then-released attempt, an older or equal date, a rate
   outside ±15 % (freezes); rebuild compares worst/rate/date; upgrade loss-free on the CI database (stage `picb`).
2. Worst case test: `fin.worst_case(route dims, 0, 1.05) = 24` and ≤ 25 at the band edge.
2b. No ECB rate ≤ 4 days → DEFERRED, nothing reserved, provider calls 0; direction test (USD per EUR).
3. Gone: status after ack/expiry = 410 + gone + sha.
4. Paid adapter refused without its switch/key; request body = transparent PNG, medium, the rehearsal text (golden);
   no prompt text in any log (log scan).
5. Bucket: write failure ×3 → billed FAILED_OUTPUT, try 2 runs; success → DELIVERED with bytes present.
6. Opaque PNG header → billed FAILED_OUTPUT.
7. All P5-PICa tests (Node, Deno, Kotlin) still green; smoke `P5-PIC` + core set green.
8. Rehearsal (after D527, owner run): ≤ 4 pictures settled from usage, journal total reconciled, pictures transparent.

## 6. Review route
2 internal reviewers at high effort (rule 19, R1–R6), one ChatGPT pack in `/mnt/project-files/p5-picb/`, owner merge.

## 7. Design check (fresh reviewer, high effort, 2026-12-16): 7.6, 13 findings, all taken
F1 sizing → §3.3 own route and worst case; F2 refresh preconditions/band/grants/view → §3.1; F3 rebuild compare → §3.1;
F4 brief binding, F5 chosen-look reference, F6 spec fields, F7 phone cut-out flow → P5-PICb2 (§2); F8 bucket write →
§3.3; F9 gone source → §3.2; F10 DEFERRED rows → §3.4; F11 split → §2; F12 ECB reuse/direction/holidays → §3.1;
F13 full secret list, release-only items, rehearsal key, moderation hold → §4, §3.3.
Verification (second fresh reviewer): 8.7, F-A worst-case figure (≈ €0.21, not €0.17), F-B lab twin route + route-driven adapter, F-C max_requests 6, F-D `paidApp` switch, F-E freeze wording: all applied above.
