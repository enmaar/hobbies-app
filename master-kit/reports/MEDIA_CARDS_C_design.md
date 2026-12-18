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
