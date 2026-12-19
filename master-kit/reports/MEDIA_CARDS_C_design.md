# Media cards C: real card lists and pictures (DESIGN; D650–D659)

Status: **DESIGN; owner card D650 APPROVED 2026-12-18 07:59 UTC; C1 built save-free on the mock route** ([MEDIA_CARDS_C1.md](MEDIA_CARDS_C1.md)). Owner GO for part C 2026-12-17 ~09:45 UTC (via coordinator, on Opus).
Builds on: [MEDIA_CARDS_design.md](MEDIA_CARDS_design.md) (D535–D539, D547 rarity method), part A (save, format 30,
D630–D634, PR #223) and part B (screens, PR #209). Production stays switched off (D634) until the owner's switch-on card.

## 1. Goal
A title the owner starts gets its own frozen card list from an AI that looked the title up (D535, D547: draft, a second
AI check, settle), and every unlocked card gets its painted picture (D511 recipe) through the paid picture route. Until
then the card shows its free D232 frame and name (D539 (5)).

## 2. What part C needs that doesn't exist yet
- **P5-PICb2 (dependency, its own batch, not part of C):** the paid wire v2: a request carries its brief (what to draw /
  what to write), bound to the logical key, and a **text result** (D242/D595: UTF-8, size cap, SHA-256). Part C's real
  list calls and real pictures wait for it. Until then everything in C runs on the free mock route in Hobbies Test.
- A money envelope (G07) for a first real run, and the switch-on card. Both are owner cards, later (§6).

## 3. Split (recommended, D650)
| Part | What | Risk | Waits for |
|---|---|---|---|
| **C1** (now) | Save-free logic + mock: the list request (title name, media type, tier guide only), parsing and checking the AI answer, the D547 settle step (draft vs. check), turning a settled list into `MediaCards.install`; a card's picture request (D511 recipe, name-light retry), refusal handling, the painted picture on the card in the card book (falls back to the frame). Jobs run on mock routes in Hobbies Test only. | LOW-RISK (no save change, no money) | nothing |
| **C2** | Save format 31: each frozen card keeps its tier reason and 1–2 source links (shown on the card's back, D547 step 4); the real routes once P5-PICb2 is merged. | RISKY (save format, ChatGPT) | P5-PICb2, C1 |
| **C3** | First real run inside an owner envelope (a few titles), then the switch-on card (lifts D634). | money + owner | C2, cards D653/D654 |

## 4. Rules (C1)
1. **When a list is asked for:** when a title is started (part A's start = first progress) and has no list. One request
   per title (stable key `media-list.<item>.r<round>`); a failed or refused request retries at most once a day, never
   blocks anything else, and never pays twice (journal, C02). Small titles get fewer cards (5–30), never filler.
2. **What goes out:** only the title name, the media type and the fixed tier guide (design §7). Never notes, habits,
   prayer, moods or any other record (rule 16).
3. **The answer:** strict JSON, each entry: name (≤ 60), tier, story position 0–100 %, spoiler yes/no, a one-line reason,
   1–2 source links. Anything malformed refuses the whole answer (it is asked again once).
4. **Settle (D547 step 3):** same tier = stands; one tier apart = the check's tier only if it cites a source; two or more
   apart = re-asked once with both reasons, then the lower tier stands. Then Deity ≤ 3 and Legendary ≤ 4 (extra ones step
   down one tier, story order kept); steps are the 20 % floor of the position; routes by D633 at install.
5. **Pictures:** one request per unlocked card (`media-card.<item>.<ord>.r<round>`); a documented free refusal is released
   at once and retried once with a gentler, name-light scene; a refused card keeps its frame; the card never depends on
   its picture (ownership, rarity and rewards come only from the save).
6. **Display:** the card book shows the painted picture when it is in the picture library, else the frame (part B).

## 5. Picks (Claude, D198; listed for the owner)
- D651: rules 1–3 above (start trigger, one retry a day, only title + type + guide go out).
- D652: settle rule 4 (lower tier after a second disagreement; Deity/Legendary caps step down).
- D655: picture rule 5 (free refusal released, one gentler retry, frame meanwhile).

## 6. Owner cards
- **D650 (now):** approve this plan and split (C1 now; C2 after P5-PICb2; C3 with money cards).
- **D653 (later, money):** the first real envelope (lists ~EUR 0.02–0.05 per title, pictures ~EUR 0.15 per step).
- **D654 (later):** switch media cards on in the real app (lifts D634).
D656–D659 reserved.

## 7. Privacy
Real titles, character names, lore and pictures never enter this public repository: tests and the Hobbies Test hook use
made-up titles only. Lists live in the save (phone and backups only, never online, part A), pictures in the private
picture library.

## 8. C2 build plan (2026-12-18; coordinator start under D198 after the owner's D650 and P5-PICb2's merge, PR 226)
RISKY (backup format 31) + ChatGPT review. Production stays off (D634); the real app has no text queue until switch-on
(`Generation.text` = null), so C2 runs on the free mock text routes in Hobbies Test only. **Pictures stay on the mock
route:** P5-PICb2 shipped the text wire only; real picture recipes are a later batch on the same wire.
Design check (fresh reviewer, 7.5: no critical, M1–M5 + m1–m6): all taken below.

1. **Save (format 31, HERO_FORMAT 4):** each frozen `MediaCard` may carry `why` (settled tier reason, ≤ 200), `src`
   (0–2 unique https links, ≤ 200 each), `role` (≤ 120) and `scene` (≤ 200) (the last two for the later picture recipe,
   so it needs no new format). All `EncodeDefault.NEVER` (a card without them encodes as in v30); `setProblem` checks
   them (no blank `why`, no control or format characters); a file older than 31 with any of these keys inside
   `cards.media.sets.*.cards[*]` is refused; a format-30 app refuses a format-31 file. `HERO_FORMAT` 4 + its line in
   `hero-formats.tsv` (the hero's type hash changes); the online row stays without the media block (`Cards.forCloud`), and
   an online row at 3 stays accepted. `MediaSet.v` stays 1.
2. **Reading the answers, at the recipe's own limits (m1):** `cardlist` `{v:1, entries:[{name ≤ 60, role ≤ 120, scene ≤ 200,
   tier, at 0–100, why ≤ 200, sources ≤ 2 https ≤ 200}]}`, 1–30 entries (D651's "5–30" becomes 1–30), Deity ≤ 3,
   Legendary ≤ 4, unique names; `cardcheck` `{v:1, verdicts:[…]}` one per draft entry, same order, exact names, `agree`
   exactly when the tier equals the draft's. A bad source link is dropped, not fatal; anything else refuses the answer.
3. **D656 (pick): spoiler flag.** By the settled, capped tier: a Legendary or Deity card at 50 % of the story or later is
   a spoiler card. The back's reason text can also tell the plot: the back of a spoiler card shows its reason only once
   that card is owned (DEFERRED: a "may contain spoilers" gate for the others).
4. **D657 (pick): no re-ask, no new paid ask without an owner tap.** There is no re-ask recipe: two tiers or more apart →
   the lower tier stands (`settle` never asks). The queue's own second try (D666) still happens; a request that ends
   FAILED or CANCELLED is never asked again by itself (a new ordinal only on an owner tap, the C3 "try again" button).
   Supersedes D651's daily retry.
5. **The list pass** (`MediaListJobs.pass`, Hobbies Test only: the test hook and opening the card book, like the picture
   pump; the worker path comes with C3):
   - **Entitlements:** list `ml:` + 32 hex of SHA-256("hobbies-media-list:v1:" + hero seed + ":" + item id); check `mc:` +
     32 hex of SHA-256("hobbies-media-check:v1:" + list entitlement + ":" + draftSha). Stable across restore and reinstall,
     never a title.
   - **Brief (m2):** title with control/format characters replaced by spaces, trimmed, clipped to 200 on a code-point
     boundary; media mapped for all six types (E-book → `book`). Frozen at the first ask: when a list job exists for the
     entitlement, its fields are reused (a renamed title keeps the list already asked).
   - **Sink (M2):** the delivered text is read strictly at once. Good: kept in `noBackupFilesDir/media-lists/<entitlement>.<target>.json`
     (write-then-rename), answer "saved". Bad: a refusal marker `<entitlement>.refused` (no title, a short reason),
     answer "saved" too, so the job ends READY and is never offered forever. Both only while `stillOurs`.
   - **Check (M5):** planned only once the kept draft reads clean and its file's SHA-256 equals the job's; draftKey =
     `TextWire.draftRef(list job key)`, draftSha = the job's delivered sha256. A damaged kept file is deleted and the job
     redelivered (free).
   - **Install (M3):** both kept → settle → `MediaCards.install` inside the store's guarded change with the save's
     restore-generation token (the `mayJudge`/`MarkGuard` pattern), re-checking under it that the title still exists with
     the same media type and the brief's entitlement still matches this hero; then the files are deleted after the hero is
     saved. A pass that finds a title with a list deletes leftovers (crash between install and delete). `install` null →
     refusal marker.
   - **Wanted (M2):** started, not finished, no list, no refusal marker, no list/check job FAILED or CANCELLED; jobs
     already under way are carried every pass; at most one NEW list per pass; oldest id first.
   - **Older restore (M4):** a wanted title whose list (or check) job is READY but has no list and no kept file is
     **redelivered** (free, the same text, so card ords and earn ids match), never requeued.
   - **Cleanup (m5):** kept files and markers whose entitlement belongs to no title of this hero are deleted at the start
     of a pass.
6. **Display:** tapping a named media card (owned, or unlocked and shown) opens its back: tier, reason, links (D656 rule
   for spoiler cards). Never for a hidden or spoiler-back card.
7. **Carried, not in C2:** C-1/C-4 (picture refusal rule, list-bound picture key: the picture recipe batch), C-2 (worker
   path, owner's retry button: C3, before switch-on).

## 9. C3b plan (2026-12-18; owner card 13:04 UTC "Yes, plan it now": plan + money card, no spending)
C3a (D659) built the safeguards mock-only. C3b is what is left before a real paid card list: measure, price, approve,
switch on. **No spending and no server change happen without the owner cards below.**

**Key fact:** Hobbies Test never charges (`Generation` has no real gateway in the test build) and the real app only
gets one at the final release (`REAL_GATEWAY_URL` is empty, `main` is untouched). So the **first real paid list in the
app happens at release**; before that, the only real calls are an owner-approved **lab rehearsal** (like the FF7 picture
test and the P5-PICb rehearsal: owner-merged `lab` branch, owner Approve tap, lab account).

Steps, in order (each its own PR; nothing merges into `main`):
1. **C3b-1 (LOW-RISK, mock, auto-merge): DEFERRED C3a-1.** "Try again" on a title whose queue file was lost plans from
   the title's frozen brief file (`<ent>.brief`) with the next ordinal the queue allows, instead of showing a dead row.
   Unit test + MEDIA-C smoke line. No money. **Built 2026-12-18:** the tap plans the frozen brief as ordinal 1 again
   (same key, so the journal answers what it has for free); unit tests `c3b1_*` in `MediaListJobsTest` (the emulator
   section runs unchanged: losing the queue file is a unit-test case).
2. **C3b-2 (lab, owner merges + owner taps): the measuring rehearsal** (MUSTs in DEFERRED "P5-PICb2"). Lab PR: copy
   integration's `finance/openai-text.mjs` + text recipes to `lab`, a lab twin of each text route with **wide measuring
   maxima** (`text_in` 200,000, `text_out` 16,000, `web_search` 4: worst ≈ EUR 0.35 per request), **one try per request**
   (no second try in the lab), variant `media-c3b-rehearsal` with **6 requests**: 3 public, well-known titles chosen by
   Claude (not from the owner's library; names may sit in lab code like the FF7 test), each one `cardlist` + one
   `cardcheck`, plus **one wrong-key call** with an obviously fake constant key (expected free: rejected before
   processing; held at worst case until reconciliation proves it). 7 reservations × ≈ EUR 0.35 ≈ EUR 2.45 →
   envelope = **money card D680, recommended up to EUR 3** (inside the lab's own ceiling; typical real cost ≈ EUR 0.30).
   An answer above even these maxima settles the real amount and freezes the lab journal: an expected, safe rehearsal
   outcome (it is what the rehearsal is for), not a failure. It records per request only states and numbers (public
   logs): input/output/reasoning tokens, web searches, latency against the 110 s limit, the usage shape, message
   `status`, exact echo of draft names (V3), refusal `status:code` (never a body or key tail), recipe-check failures
   (A-F2), the `cardcheck` input share (its "over half of `text_in`" refusal), repeated names after tidying (C2-9), and
   whether a listed refusal can arrive late (A-F6). Then a **reconciliation run** (`lab-reconcile`, `reconcile_total`
   with the owner's OpenAI usage figure) releases the held wrong-key call only if it was really free. Lab queue rule
   applies (no other lab run queued).
3. **C3b-3 (owner-merged, money): price + route card D681.** From the rehearsal: re-size `text_in` / `text_out` /
   `web_search` maxima with margin, set the real worst case and typical cost per title, propose `free_refusals`
   (`401:*`, `429:*` only if the rehearsal showed them unbilled; a content-policy 400 stays HELD), and the owner's
   confirmation of **D664** (free-refusal rule) and **D668** (only the title and media type leave the phone). PR flips
   the two `openai-app-text-*` routes to `approved: true` (finance/ = owner merge).
4. **C3b-4 (owner, server):** redeploy `pictures-gateway` from the repo with the approved routes, still switched off
   (`PICTURES_PAID=0`); the OpenAI project key and `APP_APPROVALS` are owner secrets set at go-live (P7-13 runbook).
   Live Supabase changes only with the owner's explicit OK (rule 8).
5. **C3b-5 (code, reviewed; owner-merged because it touches the gateway keying): the real app's text queue.** Today
   `Generation.text` is null in the real app and `keyOf` knows only picture jobs (DEFERRED P5-PICb2): wire a real-app
   `TextQueue` on `HttpGenGateway` with text keys, name the real `cardlist`/`cardcheck` routes in `MediaListJobs`, and
   set `PAID_APPROVED = true` (still behind `MediaCards.APPROVED = false` (D634), so nothing runs; D659's "raised with
   D653/D654" means: raised in code now, effective only with D654). `REAL_GATEWAY_URL` is set by the release/go-live
   step (owner).
   **Built 2026-12-19 (with step 3's route flip, D681; one owner-merged PR):** `MediaListJobs.listRoute/checkRoute` (mock in
   Hobbies Test, `openai-app-text-*` in the real app), `PAID_APPROVED = true` for those two routes only, `Generation.textOn`
   / `text()` on the real gateway, `finance/routes.json` app text routes `approved: true` with `free_refusals: ["401:invalid_api_key"]`.
6. **D654 switch-on card (owner):** lifts D634 (`MediaCards.APPROVED = true`). Takes effect in the release build, together
   with the go-live secrets (OpenAI project key, `PICTURES_PAID=1`, the app envelope `APP_APPROVALS`); real lists then fall
   under the owner's monthly AI cap (EUR 10–20 after go-live, D306; asks only near the cap).

Worst case per title in the app today (unmeasured, current route maxima): 2 questions × 2 tries × ≈ EUR 0.16 ≈ EUR 0.64; typical ≈ EUR 0.03–0.05 per
question. Step 3 replaces these with measured numbers. Pictures stay on the mock route (picture recipes batch: C-1, C-4).

**Rehearsal results (lab runs #67 + #68, 2026-12-18; D680 envelope EUR 3; 6 of 7 requests used):**
| Request | Input tokens | Output (reasoning) | Searches | Latency | Result |
|---|---|---|---|---|---|
| title 1 list (#67) | 9,198 | 2,251 (68) | 1 | 42 s | valid 30-card list, HELD (cache-write field; fixed, PR #235) |
| title 2 list | 9,059 | 2,333 (74) | 1 | 45 s | 30 entries, 30 links, no repeats |
| title 2 check | 11,279 | 1,589 (87) | 1 | 25 s | 30 verdicts, 29 agree |
| title 3 list | 9,031 | 1,848 (60) | 1 | 37 s | 21 entries, 23 links, no repeats |
| title 3 check | 15,021 | 1,215 (98) | 1 | 20 s | 21 verdicts, 21 agree |
| fake key | – | – | – | 0.3 s | `401:invalid_api_key` (type `invalid_request_error`), HELD until reconciled |

All answers: response and message `completed`, only `output_text` parts, cache writes 0 with explicit cache mode, exact
draft-name echo (V3: every check passed the recipe). Own request size 2.5 KB (list) / 9.6–12 KB (check), far below half
of `text_in`. Real cost ≈ $0.031 per question (≈ EUR 0.06 per title), against the current app route worst case $0.13 per
question. The current app maxima (60,000 in / 6,000 out / 4 searches) hold ≥ 4× / 2.5× / 4× margin over the measured
maxima: no re-size needed. Still open for D681: `reconcile_total` with the owner's OpenAI usage figure (shows whether the
401 was free), then the owner disposes of the two held calls.

**Owner cards:** D680 (now): rehearsal envelope (this replaces §6's D653: a lab envelope now, because the real app has no paid calls before the release; the real app's lists then run under the monthly AI cap, a change from D650/D658's "first real run inside an envelope" that the card states). D681 (after the rehearsal): prices, route approval, D664/D668.
D682 (with step 4): redeploy OK. D654 (last): switch-on. D683–D684 reserved.
