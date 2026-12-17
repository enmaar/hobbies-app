# Media cards A: saving the cards (RISKY design, save format 30)

Status: **design for owner approval** (D630). Picks D631–D634 under D198. Build after approval.
Base: the approved media cards design (`MEDIA_CARDS_design.md`, D535–D549) and part B (screens, D570–D574, PR #209).
Coordinator 2026-12-17 00:52 UTC: start A now, backup format 30, D-block D630–D634.

## 1. What A does
A makes media cards **real and saved**. Each title has a frozen card list. Progress steps pay its cards, and the shop sells its shop cards for gold. Random cards drop while you enjoy other titles. Everything is stored in the hero file and in backups, and none of it goes online.
- **A ships switched off** (`MediaCards.APPROVED = false`, like milestone cards before D338). With the switch off, production grants nothing and a backup with media grants in it is refused. Hobbies Test switches it on through a test hook, so the emulator and phone can prove it.
- Lists are filled by part C (the AI list route, money) later. Until then, only the Hobbies Test hook writes lists, with made-up titles.

## 2. Change from the approved design (D630, owner card)
§1 of the approved design said "reuse the pack registry". A keeps the lists **in the card book instead** (a new phone-only `media` block):
- The pack registry needs a picture for every card, and media cards must exist before their picture is painted (design rule 7).
- The registry is shared with installable packs. Its rules (refuse on damage, picture rows) would make one bad media list block every pack.
- The card book already has frozen entitlements, Undo take-back, claims, the vault celebrations and backup checks. Media cards reuse all of that.
Effect for the owner: nothing visible changes. Cards, odds and prices work as approved.

## 3. Saved data (`CardBook.media`, new; format 30, HERO_FORMAT 3)
```
media: MediaBook(
  from: Long = 0,                       // switch-on moment (0 = off); steps before it never pay (rule 5)
  sets: Map<itemId, MediaSet>,          // the frozen list per title (written once)
  base: Map<itemId, Int>,               // the step already reached when a title was first judged (0..100)
  ents: Map<entId, MediaEnt>,           // every media card the hero got (earned, random or bought)
)
MediaSet(item, v = 1, at, cards: List<MediaCard> /* 1..30 */)
MediaCard(ord /* 1..30, unique */, name /* ≤ 60 chars */, rarity, step /* 0,20,..,100 */, route /* EARNED|SHOP|RANDOM */, spoiler)
MediaEnt(id, item, ord, card /* crd_… */, how /* earn|drop|buy */, at, day?, revoked = false, gold = 0)
```
- **Ids.** A card's id is `crd_<hash of media:<item>:<ord>>`. The entitlement id is `ent:card:media:<item>:<how>:<ord>`. One card can be owned once per route, so each id is paid once (`claimed`).
- **Ownership** stays one count in `stickers`, with a `CardAcq` record (new sources `media`, `drop`, `buy`). The card book invariant still holds (legacy + acq − used = stickers).
- **Online:** `Cards.forCloud` leaves `media` out: no title lists, names or lore online (design §3). The online row only sees anonymous `crd_` counts. `forReplace` keeps the phone's `media` whole, and `MediaCards.align` follows the claims like `alignEnts`.
- **Names stay off `cat`.** The catalog goes online, so media cards never get a `cat` line. Screens read names from `media.sets`.

## 4. Rules (all from D535–D539, D570–D574; picks D631–D634)
| # | Rule |
|---|------|
| 1 | **Start** = the title's first progress after `from` (a positive progress %, or a logged session). It unlocks step 0. |
| 2 | **Steps** are 0, 20, 40, 60, 80 and 100 % of `Progress.fraction` (a title without a measurable % only gets step 0). Each step is paid once. A title seen for the first time is judged from its current step, and passed steps don't pay, except step 0, so titles already running get their start cards (design rule 8). The EARNED cards of those passed steps move to the title's shop (rule 6), so no card is out of reach. |
| 3 | **Earned** cards of a reached step are granted at once (one copy, a vault celebration like milestone cards, quiet in the car or at bedtime). |
| 4 | **Undo:** a step taken back inside the Undo window revokes its earned cards and its random drop (count back, claim released, correction entry). A redo lands on the same cards. After the window nothing is taken back. |
| 5 | **Random (D631):** each newly reached step of one title draws **one** card from the RANDOM cards of *other* titles that are unlocked and not owned yet. The draw is fixed by the step's event id and the hero seed, so a redo or restore gives the same card. If no card is waiting, there is no draw (nothing is lost). |
| 6 | **Shop (D632):** a title's pack sells its unlocked SHOP cards one at a time, in story order, for gold. The price is the craft price of that card's tier (Common 60 … Legendary 3000; a Deity is never sold, see rule 7). The tier is shown before you buy, so nothing is random. Gold only, never real money. A purchase is final (no Undo). |
| 7 | **Routes when a list is frozen (D633):** in each step's group (by story order), the two highest tiers are EARNED, the next two SHOP and the last RANDOM; a Deity is always EARNED. Small groups fill EARNED first. This keeps the big moments for progress. |
| 8 | **Duplicates** cannot happen inside one title's routes (a drop and the shop skip owned cards). If one appears anyway (an odd restore), it is simply a second copy. |
| 9 | **Lists** are written once per title (`MediaCards.install`). A list never changes after a card from it is owned. Before that, part C may replace it once (a re-check), which is logged. |
| 10 | **Switched off (D634):** while `APPROVED = false`, `from` stays 0, nothing is granted, the hook refuses on the real app, and a backup holding media grants is refused (like milestone cards before D338, ChatGPT F03). |

## 5. Backup and restore (format 30)
- `BackupFormat.CURRENT` = 30. Older apps refuse a format-30 backup ("from a newer version"). Format 29 and older backups restore as before, with an empty media block.
- `MediaCards.problem` refuses a damaged block whole, and the save stays untouched:
  - sizes: ≤ 2 000 titles, each list 1..30 cards;
  - ords unique and 1..30; steps in {0,20,…,100}; known tiers and routes; names 1..60 characters, no control characters;
  - at most 3 Deity and 4 Legendary per list;
  - every entitlement matches its id, card hash, list entry and route; `how` = earn/drop/buy matches the card's route;
  - an entitlement's claim matches `revoked`; no grant before `from`; `from` = 0 while switched off;
  - base values 0..100.
- The hero's other checks (counts, invariant) still hold.
- Restore keeps the backup's media block. Gold already spent in the shop is part of the hero's gold history (the ledger), so a restore never pays twice.
- `LegacyRestoreMatrixTest` gets the v29 relabel row; the tests that name format 29 move to 30.
- `HeroSections`: `cards` stays CUSTOM/PART (the policy text names `media` as phone-only). HERO_FORMAT 3 plus a new `hero-formats.tsv` line.

## 6. Where it runs
- **One round per hero save**, right after milestone cards (`RpgStore` ward2, inside `book.cardRound`, so a stale round never grants or takes back). It is pure and saves in the same write.
- **Shop:** `MediaCards.buy(st, item, now)` is a single hero update (gold check, claim, card, ledger `buy:` entry) through `HeroBook`.
- **Screens:** part B's `MediaShelf.sets` is fed from `media.sets` plus each title's progress (owned counts from `stickers`). The shop row gets its buy button when the switch is on.

## 7. Acceptance (A)
1. Unit tests: start pays 5 (2 earned, 2 shop ready, 1 random waiting), steps pay once, Undo inside the window takes back, a redo gives the same cards, the random draw is stable, the shop price and gold check work, no double pay after restore, the switch-off refuses, and every `problem` rule refuses.
2. Format 30 backup round trip with media data, an older backup without it, and a newer-version backup refused.
3. Online copy: `forCloud` never carries `media`; a replace from the online row keeps the phone's lists and claims.
4. Targeted emulator run: the core set plus `0745-MEDIA-A` (hook switches on with made-up titles: start, step, buy, backup and restore, counts after).
5. Two internal reviewers ≥ 9.0, then a ChatGPT pack for the owner (save format).

## 8. Owner card (D630)
Approve A as above (lists in the card book on the phone, switched off until part C), or keep the pack registry route (slower, and one bad list could block every pack).
