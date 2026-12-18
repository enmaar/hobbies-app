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
