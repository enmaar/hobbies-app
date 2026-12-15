# P5-PIC: design (buying pictures inside the app, the in-app route promised by D192)

Status: **EARLY DESIGN, read-only.** No code, no deploy, no spending, no live Supabase change. Owner cards: §8 (answered 2026-12-15 00:35–00:36 UTC: all recommended options = D301–D304, D306; D300 design approved 00:37 UTC). Design check (1 fresh reviewer, high effort): 7.3, 10 findings, all taken (§10).
Decision numbers **D300–D309 reserved** for this design (D291–D299 left free for threads already running).

## 0. In short
Today a paid picture can only be made by an owner-started run of the `lab` workflow on GitHub. After go-live the app
must buy its own pictures quietly inside the €10 (max €20) month, with no approval per picture (owner rule 2026-12-09,
D133). This design adds one small server piece (the **picture gateway**) that holds the OpenAI key, asks the existing
money journal before every paid call, makes the picture, and hands it to the phone, which stores it in the picture
library. The phone never holds a key and never decides a price.

## 1. Why, when, label
- **Why:** D192 ("lab route now, in-app later, own batch before P5-07"); D221 (paid companion art), D233 (AI art for every
  milestone card) and P5-07 boss art all need pictures made from the real app after release, per earned entitlement.
- **Timing:** `main` stays untouched until the final release (rule 12), so before go-live the real app never runs this
  code. Hobbies Test only uses mock routes (P4-13a: "test mode never charges"). The route therefore matters **from the
  release on**; it is built now so P5-07b, P5-08b and P5-12+13 code against the real client instead of a stub. Until
  release their paid proof sets keep using the lab route (P5-04 §3.5 A).
- **Split:**
  - **P5-PICa** (code, mock only, €0): F04 fix, gateway code, phone client, in-app €8 / €10 notices, journal upgrade
    (new login role + capped month raise, as SQL tested on the CI database only). **RISKY** (D144: journal schema
    upgrade = migration; money). 2 internal reviewers at high effort + **one external ChatGPT review** (first path where
    the phone can cause real spending, rule 15). Targeted emulator run (`P5-PIC` section + core set) and **one owner phone
    test** on Hobbies Test (mock flow, notice and pop-up look; D144). Owner-merged: the PR never gets the `auto-merge`
    or `phone-ok` label (money PR, rule 28 / D290).
  - **P5-PICb** (activation, owner stops only): the loss-free Neon journal upgrade (§4, touches the real journal), live
    deploy (rule 8 card with the exact list in §5), route approval with prices re-read that day and the per-model price
    table (G07, D148 item), the paid-path proof (card 4), then off until the operational start at release.

## 2. How one picture is bought (the flow)

1. The queue (P4-13a) has a `PLANNED` job for an **earned** entitlement (horizon rules unchanged). Only while the app
   is open (foreground; C09 background work stays unauthorized), never from a widget, never for a `PRIVATE` job.
2. The real app sends the existing **job batch** (P4-13a exchange format v1, strict JSON) to the gateway with its
   online-profile login token. The batch names a route **id** only; provider, model, prices and maxima come from the
   gateway's own copy of `finance/routes.json` (only `approved: true` routes).
3. The gateway checks: login belongs to the one owner account (secret `OWNER_USER_ID`) **and** the request is signed by
   the real app's own install key (an Android Keystore key made on the phone; its public half is registered once by the
   owner in Settings, and only that key's requests are accepted). This closes DEFERRED P4-13a A-F4: the web version and
   the Claude connector share the owner login but have no install key, and Hobbies Test is never registered, so "test
   mode never charges" no longer trusts the app id the batch declares. Then: privacy class ordinary, request text within the category's allow-list (D193 hero: words +
   app art; D223 cards/companions: title name + genre only), body size limits.
4. **Money first, same journal (D131, Neon):** `RESERVE` the worst case under the right envelope: before the operational
   start a CREATION envelope; after it the standing monthly OPERATIONAL envelope (D133). Short of money →
   `DEFERRED_BUDGET`, nothing sent, the picture waits ("your art is on its way"). Then `MARK_SENDING` is committed
   **before** the call (D135). Same logical key = same intent forever: a retry, restore or second phone gets the
   existing result, never a second charge.
5. Call OpenAI with the reserved maxima and a timeout that fits inside the server's time limit (Supabase free plan:
   150 s wall clock and 2 s CPU per worker, waiting on the network not counted,
   [limits](https://supabase.com/docs/guides/functions/limits)); gateway timeout 110 s. The server only hashes the bytes
   and reads the PNG/WebP header for type and size (cheap); the full decode check stays on the phone. Answer →
   `RECEIVED` with usage → check bytes (PNG/WebP, size, dimensions, SHA-256) → `SETTLE` from usage. No answer in time
   → answer `UNCERTAIN`; the journal sweep moves it to `HELD` at worst case; **never re-sent automatically** (D135).
6. The picture is put in a **private** storage bucket under `<job id>/<sha256>` (no titles in names, C03 safe metadata).
   The library's source reference stays the content address `gen:<sha256>` exactly as today (`GenWire.assetProblem`
   refuses anything else; no wire change). The `gen:` source asks the gateway's `status` action for a short-lived signed
   link (5 min) at download time; the link is never stored (no secret URL in the manifest, D152).
7. **F04 (mandatory precondition):** the phone downloads into app-private staging **outside** the library lock, then
   verifies (SHA-256, type, size, dimensions) and commits **under** the lock with the restore-generation and
   save-history check (`registerIf`/`fetchIf` rule). A slow download can never make a restore wait. Stale result →
   quarantined, still counted as spent (C03).
8. The phone confirms (`ack` with job id + SHA-256) only once the picture is READY **and** copied into the backup
   folder at least once (P4-12a); then the gateway deletes the server copy (card 3). A job asked again later is answered
   from the journal + bucket (`status` action), so an app killed mid-way picks up where it stopped.
9. **After the server copy is gone, a picture is never bought again by accident.** A BROKEN or NEED_PENDING picture
   (D152, P4-12a) is repaired from the backup folder copies (closes P4-12a A-N3 for generated pictures). If no copy
   exists anywhere, the job goes to `NEEDS_REVIEW` for the owner ("picture lost, buy again for about €x?"); a missing
   server copy or missing bytes can **never** start a paid try 2 by itself (closes the risk in DEFERRED L-02 and
   "fix verification A"). The journal's duplicate-key refusal still answers a restored old save with the existing intent.
10. **Held money after a crash:** a gateway killed after OpenAI answered leaves the try `HELD` at worst case. The month
   cap counts it at worst case meanwhile; the AI Workshop shows "1 picture payment waits for the monthly check"; the
   monthly reconciliation (§6b) settles it from OpenAI's usage records. Expected: rare (a few a year), handled in the
   owner's monthly check, never a per-picture question.

## 3. Money rules in the app (caps decided; the in-app raise is new, card 5)
- **Caps:** €10 per Europe/Brussels month, raise up to €20 total, no carry-over (D133, BUD-01). Outer fence: the OpenAI
  project hard limit ($100/month, owner-set) and the gateway key used only by this route.
- **Notices (P4-13a promised the in-app pop-up "with the always-on gateway"):** every gateway answer carries a
  read-out (spent, reserved, held, cap). At €8: one calm notice per month. At €10: one pop-up "Allow up to €N this
  month?" (amounts: card 5). **New (card 5, amends D133/D138):** today only the owner-reviewed admin environment may
  raise a month (`fin_owner_admin`). Proposed: the owner's tap in the real app (owner login + install key) may raise the
  **current** month only, up to €20 total; the database takes the month from its own clock, and refuses a tap that is
  older than 10 minutes or was shown for another month (a pop-up held at bedtime on the 31st and tapped on the 1st asks
  again). Bedtime and car moments queue the pop-up for later (calm behaviour).
- **No per-picture approval** after go-live; before go-live every paid run still needs its own envelope (D133).
- **Off switch:** Settings "AI pictures" off stops sending at once; a journal `FREEZE` or the gateway secret
  `PICTURES_ENABLED=0` stops it server-side. Logging, +1 and rewards never wait on pictures.

## 4. Journal changes (P5-PICa, loss-free upgrade like P4-13a)
- New login role `fin_app_gateway` with **exactly** `fin_gateway`'s product grants (`finance/install.mjs`: bind_job,
  create_job_intent, reserve_try, reserve, mark sending, record answer, settle_from_usage, release, hold, cancel_job,
  sweep, notices, status reads, freeze) plus the capped raise below; **not** approve, transfer, unfreeze, dispose.
  Separate from the lab's `fin_gateway`, so either can be revoked alone. Its Neon password is set with the D147
  Console-reset step.
- New wrapper `fin.app_month_raise(new_total, shown_window, tap_time, words)` over the existing `fin.raise_month`:
  OPERATIONAL only, month from the database clock, refuses a stale tap or another month, ≤ €20 total, actor
  `app-owner-tap` (only if card 5 says yes).
- **Standing envelope:** €20 per month, so the month total (€10, raised up to €20) is what decides; `reserve` caps a
  standing approval per month, so a €10 envelope would make every raise useless.
- **One shared gateway core:** the money/queue logic (`finance/product.mjs` rules, including the L-03 / N-1
  "try 2 waits for try 1's bytes" check and the trusted-view rule) becomes one plain module with the database and
  provider injected, imported unchanged by the Node lab runner and the Deno function; no rewrite.
- Upgrade (P5-PICb) run by the owner from the lab workflow (lab-admin approval), with verify-before / verify-after totals
  equal (every P4-10 and lab charge carried over exactly).

## 5. Where the gateway runs (card 1) and what changes live
Recommended **A: one new Supabase Edge Function `pictures-gateway` in the live project.** The real app already signs in
there, the free plan includes it, and the journal stays on Neon (D131), so **no table, schema or data of the live
project changes**. The exact live changes, each listed on the rule 8 card at P5-PICb:
1. deploy function `pictures-gateway` (JWT verification on; it also checks the owner id itself),
2. one private storage bucket `gen-results` with no public access and a policy that allows only the function's
   service role (the phone never reads it directly, only through 5-minute signed links); files deleted per card 3,
3. secrets: `OPENAI_API_KEY`, `FIN_APP_GATEWAY_URL` (Neon role above), `OWNER_USER_ID`, `PICTURES_ENABLED`. This
   **moves a provider key out of GitHub-only storage** (P4-09a §8 / D138: key only as a GitHub secret), so card 1 amends
   that too,
4. no scheduler and no database change: the journal sweep and the deletion of old server copies run inside each
   gateway call (P4-09a §5 already runs the sweep before every reservation).

**Separate provider account:** a new OpenAI project `hobbies-app` (not `hobbies-lab`) with its own key and a hard
monthly limit near the €20 cap (about $25, owner-set), booked as its own provider account in the journal, so lab and
app spending never mix in blocks or reconciliation, and a stolen key can cost at most that limit.

Alternative **B: a Cloudflare Worker + R2** (new free account, fully apart from the live project, but a second vendor and
the login check must be rebuilt). **C: no in-app route** (lab runs only; every picture after go-live needs the owner to
start a GitHub run): breaks the "seamless" owner rule, so not recommended.

## 6. Privacy (rule 16, G09, FQ05)
- Sent to OpenAI: only the category's allowed words (§2.3) and, where a design says so, the app's own picture as input.
  Never notes, moods, habits, prayer, gym, names of the owner or anything `PRIVATE` (refused twice: phone and gateway).
- The gateway never logs prompt text, picture bytes, keys or signed links; error texts pass through `Redact`.
- Server copies live only until the phone confirms (card 3). The journal stores amounts, ids and hashes, never text.
- The public repo gets generic code and mock fixtures only.

## 6b. Open DEFERRED rows aimed at "always-on gateway / first paid product run"
| Row | Disposition |
|---|---|
| P4-13a final closeout F04 (download lock) | closed in P5-PICa (§2.7) |
| P4-13a review A-F4 (app identity) | closed in P5-PICa (install key, §2.3) |
| L-02, "fix verification A", L-03, N-1, trusted view | closed in P5-PICa (§2.9 and the shared core, §4) |
| L-04 (try 2 already sent before try 1's late picture) | stays open (inherent); in-app sends try 2 only after try 1 ended with a known result |
| P4-10 D148 per-model price table | closed in P5-PICb (route approval, G07) |
| P4-09b A-F5, A-F6b, `covers_until`, verification 2/3 rows (reconciliation details) | re-dated to the first real monthly reconciliation after release (P5-PICb sets the monthly owner run: export + reconcile from `lab-reconcile`, D136; Neon's 6-hour window makes the export the recovery path) |
| P4-13a JOB_BIND growth, L-01 index, N-2 / NULL-rights checks | re-dated to P5-PICb (journal upgrade adds the index and the rights checks) |
| P4-11 B-F7, N3–N5, P4-12a B-L2a, A-N1, A-N2, A-N3 ("first batch where generation fills the real-app library") | taken into P5-PICa: A-N2 by F04 + bounded download timeouts, A-N3 by §2.9, the rest checked and closed or re-dated with a reason in the report |

## 7. Acceptance criteria (P5-PICa, all on mock, executed evidence)
1. F04: a slow/blocked download never holds the library lock; a restore during a download completes; the late bytes are
   then quarantined (tests on the real `PictureLibrary`).
2. Gateway refuses: no/foreign login, test app on a paid route, `PRIVATE`, unknown or unapproved route, oversize body,
   text outside the category allow-list → nothing reserved, nothing sent (counted provider calls = 0).
3. Duplicates: two phones, a restart, a restored old save and a repeated send for one logical key → one intent, one
   charge, one stored picture.
4. Timeout → `UNCERTAIN` → sweep `HELD`; never re-sent; late answer only via the reconciler (D135).
5. Caps: €8 notice once, €10 pop-up, tap → raise ≤ €20 (a €25 raise refused by the database), month boundary in
   Brussels time, `DEFERRED_BUDGET` jobs resume next month with the same key.
6. Bad output (wrong type, size, hash) → rejected, charge still accounted, at most 2 tries (D154).
7. `ack` (sent only after READY + one backup-folder copy) deletes the server copy; a copy never acked is deleted after
   the card-3 limit; a later BROKEN/lost picture is repaired from the backup folder, else `NEEDS_REVIEW`; **no path
   starts a paid try because bytes or the server copy are missing** (test).
8. No prompt text, key or link in any log (log scan test), no spoiler in names or status texts (C03).
9. Journal upgrade SQL loss-free on the CI database (before/after totals and chain verify); F01–F06 rerun;
   `fin_app_gateway` can't approve, transfer, unfreeze or dispose; the app raise refuses a stale tap and another month.
11. Install key: a request with the owner login but no or another install key (web, connector, Hobbies Test) is refused.
10. Hobbies Test: the whole flow against an in-app mock gateway (smoke section `P5-PIC`); the real app keeps it switched
    off until the operational start (C06).

Tests: Kotlin unit tests (client, F04, notices, install key), the function's handler run under Deno in CI (`deno test`,
added to the workflow) against the CI Postgres journal, a mock provider and a local storage stand-in
(`supabase/tests/test-server.mjs` is only a PostgREST stand-in for sync, so it is not enough), Node journal tests.

## 8. Owner cards (one per choice; numbers on approval)
| # | Kind | Question | Options (recommended first) | D |
|---|---|---|---|---|
| 1 | live Supabase + money | Where does the picture gateway run? | **A one new function + private bucket + 4 secrets in the live project (no table change; the OpenAI key moves into Supabase secrets; new OpenAI project with ~$25 limit)**; B Cloudflare (new account); C no in-app route | D301 |
| 2 | money | Fast pictures or cheaper slow ones? | **A fast (about a minute, normal price)**; B overnight via OpenAI's batch service (reported half price, arrives within 24 h, more moving parts; price to be re-read at G07) | D302 |
| 3 | privacy | How long may the server keep a picture copy? | **A until the phone has it and it is in one backup (max 30 days)**; B until the phone has it (max 7 days; a lost picture may then need buying again) | D303 |
| 4 | money | How do we prove the paid path before release? | **A one lab rehearsal of the same gateway core with real OpenAI (≈€0.50 envelope, ≤10 pictures) + a first real picture checked at the final release phone test**; B let Hobbies Test spend from a small test envelope (breaks "test mode never charges", needs a test login) | D304 |
| 5 | money | May a tap in the app raise this month's cap? | **A yes, current month only, up to €20 total, pop-up offers €12 / €15 / €20**; B yes, one step only (straight to €20); C no, raises only through the GitHub admin run (not seamless) | D306 |

Design approval itself (rails, split, label, §2–§7) = **D300**; D305 = small technical picks below (D198):
foreground-only sending; gateway timeout 110 s; signed link 5 min; bucket names by job id + hash; stale-tap limit
10 minutes; Deno test harness. D307–D309 spare. G07, G08, G10 stay OPEN.

## 9. Out of scope
Any deploy or spending (P5-PICb, own cards), background sending (C09), paid text/chat (P6-01b/04b reuse this gateway
later with their own envelopes), picking new providers, the operational start itself (release, FQ01).

## 10. Design check (one fresh reviewer, high effort, 2026-12-15)
Score 7.3; all 10 findings taken: F1 in-app raise is a new money decision → card 5, server-clock month, stale taps
refused; F2 open DEFERRED rows → §6b, install key for app identity; F3 ack vs re-download → ack after backup copy,
repair from backup, never a paid try from missing bytes (§2.9); F4 source stays `gen:<sha256>` (§2.6); F5 full grant
list, €20 standing envelope, D147 (§4); F6 live list completed, key move, separate OpenAI project (§5); F7 owner phone
test, no auto-merge labels, Neon upgrade in P5-PICb (§1); F8 raise amounts → card 5; F9 Deno CPU limit, shared core,
real Deno harness; F10 held-money workload (§2.10).
