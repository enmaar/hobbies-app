# P5-11, P5-12, P5-13, P5-14 design: cards, collection book, provenance and fair completion (early, paper only)

**Status:** EARLY DESIGN (paper only), written 2026-12-15 by the roadmap planning thread; picks marked (D198) were made
by Claude under the owner's standing D198 rule and can be changed by the owner before the build. Build needs the
dependencies integrated and its own GO (D198: approval of this plan = build GO after the batch before it merged).
**Gates:** G05 (economy: odds, costs, milestone rarities only after simulations), G06 (art/system look), G19 (card
templates, rarity, economy; first use P5-11), G07 (only if card art is paid). All stay OPEN.
**Contracts:** C01, C05, C06, C08, C11; C02/I14 via AM-02 (P5-11, P5-12, P5-14 are paid or potential paid consumers).
**Integration row:** I08 (P5-13 is a producer next to P5-03: card entitlement + reveal/visibility; consumer P6-03).
**Inherited cases:** B33-T01 (P5-11); B33-T02, B33-T03, B33-T04 (P5-12); B34-T01..T03, B35-T01, B35-T02 (P5-13);
B32-T01..T03, B36-T01..T03 (P5-14).
**Kit files read** (Drive, sha256 equal to `v1.1/MANIFEST.tsv`): `prompts/P5-11.md`, `prompts/P5-12.md`,
`prompts/P5-13.md`, `prompts/P5-14.md`, `specs/PROGRESSION_AND_FEATURES.md` (§6), `specs/ART_DIRECTION_BIBLE.md`
(card rarity reference, VDES-09), `specs/AUDIT_CORRECTIVE_CONTRACTS.md` (C05, C11), `DECISIONS_AND_GATES.md` (G05, G19),
`registers/ORIGINAL_ACCEPTANCE_CASES.md`. Nothing from the kit is copied; rules are named by ID.
**D-numbers:** D225–D235 (this file); D236–D238 = P5-14b; D239 = P5-15.

## 1. Goal

Turn the existing sticker book into a premium card collection without losing a single sticker: every old id, count and
picture stays. Add separate card rewards for real milestones of a title (25/50/75 %, volume, season, arc, true finish),
a better card book, honest "where did this card come from" history, a nine-card favourites cabinet, spoiler protection,
and a fair, deterministic way to finish a set with gold and spare copies, with no paid or gold-bought random packs.

## 2. What exists today (claude/project-thread-o4zl39 = integration)

- **Stickers** (`rpg/Stickers.kt`): catalog from `assets/stickers/{ff9,ffx,so3}/stickers.json` (164 entries with art);
  ids `FF9:<name>` etc. (`Stickers.idFor`); six rarities in `rpg/RpgModel.kt` `Rarity` (COMMON..DEITY) with a gold
  refund per rarity; old hand lists in `LegacyStickers`.
- **Ownership:** `RpgState.stickers: Map<String, Int>` (id -> count) in `rpg_state.json`, synced in the online hero
  row (`RpgStore.cloudJson`, ledger stripped by `Ledger.forCloud`); the connector shows only a sticker count.
- **Renames/clean-up:** `rpg/StickerMigration.kt` runs on every load; ids of the three legacy sets that no longer exist
  become gold (`fix:stickers:v1`). It only touches ids that start with `FF9:`, `FFX:` or `SO3:`.
- **Sources** (`RpgEngine.odds/roll`): `daily` (quests, chest sticker), `raid`, `lucky`, `kill<tier>`, and the shop
  `pack` (3 stickers for `Gear.PACK_COST` gold, `Shop.pack` in `rpg/Ledger.kt`, ref `shop:pack:<n>`). Lucky Star perk
  shifts odds. A duplicate adds +1 count **and** pays its rarity refund in gold (`RewardRound.pay`, `Shop.pack`).
- **Ledger** (`rpg/Ledger.kt`, D139): every sticker change is an entry with ref, class, time, game day; older entries
  fold into the checkpoint above 4000 entries, so per-copy provenance is lost after folding.
- **Book UI** (`ui/screens/Hero.kt` `stickerBook`, `StickerCard`, `StickerDetail`; `ui/components/HoloSticker.kt`,
  tilt shine): one list grouped by rarity, set progress, a tile on Hero (D58, deep link `hero/stickers`). Set completion
  gives a title `set:<SET>` (`RpgEngine`).
- **Pictures** (`pictures/LibraryModel.kt`, P4-11): versioned assets with ownership refs, `spoiler`/`revealed`,
  download state separate. **Vault** (P5-03b design, D184): reveal separate from ownership, Secret level for story items.

## 3. Design

### 3.1 IDs and records (P5-11, D225, D226)
- **Legacy ids are the card ids forever** (rule 4): no re-key, no copy into a new map. `RpgState.stickers` stays the one
  ownership count for all cards (old and new), so balances, ledger `Bal.stickers`, set titles and the online count keep
  working unchanged.
- **New ids (D128):** milestone entitlements are derived `ent:card:<kind>:<itemId>:r<run>:<ordinal>` (kinds `q25 q50
  q75 vol season arc finish`); each ent's card id is derived from it, `crd_<first 32 hex of sha256(entId)>`, so a redo or
  re-run lands on the same id (a subject chosen later fills that id, never a new one); crafts `craft:<n>`.
  **Guard:** no new id may start with `FF9:`, `FFX:` or `SO3:` (an older app's `StickerMigration` would turn it into
  gold); test this with the old migration code as a fixture (old-client compatibility, C08).
- **One `cards` block (v1) in the hero file**, all fields default-empty: `from` (activation time), `legacy` (baseline:
  id -> count at migration, date unknown), `ents` (milestone entitlements), `acq` (acquisition records, §3.4), `fav`
  (ordered, max 9), `seen` (revealed spoiler cards), `spoil` (per-collection spoiler mode), `cat` (catalog of `crd_`
  cards: kind, rarity, title name, subject/art ref, spoiler flag), `msFrom` (milestone activation, §3.3), `crafts` / `pity`
  counters (P5-14). Introduced once in P5-11 so later batches change no save format. `crd_` cards never join the earned
  drop pools (`Stickers.ofRarity`), so today's seeded rolls (seed xor event id, `RpgStore.kt:188`) give the same card.
- **Online row:** carries `stickers` (as today), `fav` and `cat` (title names are already online); `acq`, `ents`,
  `legacy`, `seen` are phone only (stripped like the ledger in `Ledger.forCloud`). `claimed` (synced) still holds every
  paid ent id, so a profile recovery can never pay twice. `replaceFromCloud` (`RpgStore.kt:499`) keeps the phone's full
  hero in the checked local copy first (`HeroBook.keepLedger`, as for the ledger); the recovered hero arrives with
  `cards.from == 0` and is re-baselined (§3.2: provenance becomes "unknown", nothing is paid or taken). If
  `RewardRound.mergeRemote` is ever used again it must keep the local phone-only `cards` fields.
- **Backup:** the block travels inside the hero in every backup; the format number goes up by one at build time (next
  free number after P5-02b/P5-03). Automatic safety backup before the migration (rule 21).

### 3.2 Migration (P5-11, RISKY)
One-time, idempotent (`cards.from == 0` -> run): write the back-filled `acq` records (§3.4), set `legacy` = current
`stickers` minus those back-filled copies (so the §3.4 invariant holds from the first save), stamp `from`, all in the
same `update{}` save. Counts, rarities, pictures and the D139 ledger are untouched (no ledger entry: nothing paid).
Re-running on a restored older file repeats the same baseline for that history. Rates and odds are unchanged (G19).

### 3.3 Milestone card entitlements (P5-11, C05 "milestone cards", D227)
- Each crossing of 25/50/75 %, a verified volume or season end, a canon major arc end (P5-01) and the **true FINISH**
  (not an encounter victory or "caught up", P5-06) is its own entitlement, even when several fall on one log. Own
  ledger class `milestone-card`; not inside the 3-a-day surprise cap (so cap-exhausted days still grant).
- **Activation gate (G05/G19, kit "rates unchanged until approved"):** P5-11 ships with milestone grants off
  (`msFrom = 0`). A small owner numbers card (milestone rarities + eligibility; gate approval, not a D-number) comes before
  activation; approval stamps `msFrom`. Crossings before `msFrom` never pay (rule 5).
- Paid once per ent id via `claimed`; only crossings after `msFrom` and after the title's baseline progress at
  activation (no retroactive flood). The boundary used is frozen in the ent; later metadata changes neither add nor take
  away (stale-metadata correction = C05 compensation only after approval).
- **Owned at once, art later:** the ent fixes kind and rarity by a deterministic rule (numbers card after simulation);
  the subject (a permitted, spoiler-safe media character or an original inspired one, chosen inside app eligibility
  rules) and its picture are fulfilment. Until art exists the card shows a local template with the title name and moment
  icon (€0). Until P5-13 spoiler mode exists, a subject flagged spoiler shows the generic cover (kit: secret art
  locked). Paid art only through the one gateway and a G07 envelope (AM-02, D233); widgets never trigger it.
- **Undo** of the log within the existing window revokes the ent (`undo:<entId>`, count back) and a redo reuses the same
  id and frozen outcome; restore of an older backup restores that history without regrant; stale generation callbacks are
  bound to the ent id and ignored if revoked.
- **Achievement booster** (earned only, existing odds) and **mythic** (one-of-a-kind flag on a catalog card, max one
  copy, never craftable, not a seventh tier) are records only in P5-11; which achievements grant them is the numbers card.

### 3.4 Provenance (P5-11 writes, P5-13 shows, D228)
- `acq` record per copy gained: `{ref, card, at, src, day, odds, dup}`; `ref` = the paying reward/ledger ref (`#n` for
  the n-th card of a pack). `src` in `legacy daily chest quest raid lucky kill pack booster milestone craft import`.
  Written in the same save as the payment from P5-11 on.
- Legacy copies show "date unknown, from before cards". Copies from unfolded ledger entries are back-filled with their
  real ref/time/source at migration; nothing is invented. Invariant (unit test): `legacy + acq - consumed = stickers`.
- Bounded: above 2000 records the oldest fold into per-card, per-source counts with first/last date.
- Count changes that are not gains are records too: craft spends, Undo revokes and `StickerMigration` renames/trades
  (`fix:stickers:*`) book `consumed` lines, so the invariant also holds after an old backup is cleaned on restore.

### 3.5 Card book (P5-12, LOW-RISK UI)
Unified book plus franchise views; filters rarity / owned / missing / recent / duplicates and search; set progress;
lazy grid with stable scroll restore; full-screen zoom with tilt shine and a touch/keyboard fallback (no sensor needed);
shared-element card growth for card inspection; the separate O05/DEF-17 hobby card -> item detail route on Home/Library
(B33-T04, ≤300 ms, Back, Remove animations respected). Local six-tier templates (frame, gem, ornament, effects) per the
Art Bible direction; rarity never changed by styling. Where the book lives is D231; the tier look is D232.

### 3.6 History, favourites, spoilers (P5-13, LOW-RISK UI on P5-11 fields)
Card detail shows source, time (or "unknown"), title/boss, the normalised odds of that source at the time (Lucky Star
included) and duplicate count. Nine-card cabinet across franchises, reorderable, owned cards only, purely cosmetic.
Spoiler mode per collection (D234): locked/unrevealed spoiler cards show a generic cover (no name, picture, silhouette
or alt text), also in notifications, recap, vault preview, widgets and exports; reveal needs a confirm and only sets
`seen`. The vault (I08) gets card lines through P5-03b's levels; showing never claims anything.

### 3.7 Crafting and fair completion (P5-14, D229, D230)
- Pick a missing card, see the exact cost (gold plus spare copies of that rarity), confirm, get exactly that card:
  deterministic, no dice. The last copy of any card is never consumed. Consuming spares gives no gold back (each
  duplicate already paid its refund once). One ledger entry `craft:<n>` (class `craft`) in one save; insufficient
  balance or a lost race under the store lock fails with nothing written; Undo within 5 minutes books `undo:craft:<n>`.
- Optional duplicate protection / pity for earned drops and a near-complete-set fallback are rules with numbers: only
  after the P5-14 simulation and the owner numbers card (B36-T03, G05/G19). No reroll, no voluntary transform (separate
  G19 approval, not designed here). High rarities stay reserved for real achievements.
- The gold-bought random **shop pack** is retired in the P5-14 build (shop row `Hero.kt:758` and `buyPack` removed;
  kit P5-14 forbids gold-bought random packs); old `shop:pack` ledger history and `packsOpened` stay; existing set titles and pity rollover stay intact.

### 3.8 Calm, privacy, offline
New cards earned driving or at bedtime wait in the vault (D187/D188). No personal data in card subjects; prompts for
paid art pass the P5-01 spoiler wall and AM-02 gateway. Everything works offline with local templates; missing art never
removes ownership.

## 4. Build split and risk

| Part | What | Risk (D144) | Review | Owner stop |
|---|---|---|---|---|
| P5-11 | `cards` block, migration, ids, milestone ents, acq writes, guard | RISKY (migration) | 2 internal + ChatGPT (IDs, save format) | phone test; numbers for milestone rarities later |
| P5-12 + P5-13 | Card book, inspection, O05 route, history, cabinet, spoiler mode | LOW-RISK | 2 internal | D231/D232 taste cards before build; group phone test |
| P5-14 sim | Economy simulation (craft costs, protection, retire pack) | LOW-RISK (paper + tool) | 2 internal | numbers card (G05/G19) |
| P5-14 | Crafting, protection/pity per numbers card, shop pack retired | LOW-RISK | 2 internal + ChatGPT (IDs, ledger) | owner-merged (rule 28: IDs) |

P5-12 and P5-13 are combined into one build/PR (D199 rule 4): same Collection screens and components, no save-format
change (they only write `fav`, `seen`, `spoil` defined in P5-11). P5-11 stays alone (migration). P5-14 needs the
simulation first. P5-14b (packs, own design) follows P5-14.

## 5. Acceptance criteria and evidence

1. B33-T01: golden fixtures of real-shaped (synthetic) saves: every legacy id/count identical after migration, twice.
2. Re-baseline after `replaceFromCloud` and after restore of a pre-P5-11 backup: counts equal, no payment, invariant holds;
   `fav`/`seen`/`spoil` round-trip through backup and online row (so P5-12/13 change no format).
2b. Old-client test: the pre-P5-11 `StickerMigration` on a post-P5-11 save changes nothing (no gold refund of new ids).
3. Overlapping triggers (25 % + volume + finish on one log) give three ents; cap-exhausted day still grants; retry,
   Undo/redo, restore and profile recovery give no duplicate; stale metadata change grants nothing new.
4. No grant while `msFrom = 0` or for progress before `msFrom`/baseline; odds and pools unchanged (seeded roll test
   equals today's with `crd_` cards present); spoiler-flagged milestone subjects show the generic cover.
5. B33-T02/T03: all filters, set completion, zoom, no sensor, reduced motion/holo off, 1000+ synthetic cards, landscape,
   TalkBack, stable memory; B33-T04 distinct O05 route.
6. B34-T01..T03: unknown legacy dates shown honestly; source/normalised odds/perk per source; `legacy+acq-consumed`
   equals counts after undo/retry/sync.
7. B35-T01/T02: locked vs owned, reveal/hide, cabinet empty/full/order, backup/sync, no leak in notification, recap,
   vault preview, widget, TalkBack.
8. B32-T01..T03, B36-T01..T03: insufficient balance, concurrent craft, last copy kept, no double refund, offline,
   migration, seeded draws, near-complete set, empty pool, no duplicates available, pity rollover, set titles kept,
   reproducible simulation, owner numbers approval.
9. Emulator sections: `P5-11` (migration + milestone hook), `P5-12` (book/inspect/route), `P5-14` (craft + undo).

## 6. Decisions

| D | Question | Pick | Type |
|---|---|---|---|
| D225 | Card ids | Legacy sticker ids are card ids; new `crd_`, `ent:card:…`, `craft:<n>`; never `FF9:/FFX:/SO3:` | small (picked under D198) |
| D226 | Where card data lives | One `cards` v1 block in the hero file via P5-11; counts stay in `stickers`; acq/ents phone only | small (picked under D198) |
| D227 | Milestone entitlement rules | Seven kinds, own class outside surprise cap, off until the G05/G19 numbers card stamps `msFrom`, then from `msFrom` + baseline, frozen boundary, art later | small (picked under D198) |
| D228 | Provenance | Per-copy `acq`, legacy "unknown", back-fill from unfolded ledger only, fold above 2000 | small (picked under D198) |
| D229 | Crafting shape | Choose-a-missing-card, gold + spares, last copy kept, no refund on spend, Undo 5 min, no reroll | small (picked under D198) |
| D230 | Shop random pack | Shop row removed in the P5-14 build (kit forbids gold-bought random packs); history kept | small (picked under D198; in morning list) |
| D231 | Where the card book lives (D58 revisit) | A: keep the tile on Hero + deep link (recommended); B: Collection tab, Settings behind a gear; C: Collection section in Library | OWNER CARD: taste → **OWNER CHOSE A: keep the tile on Hero** (card 2026-12-15 00:13 UTC) |
| D232 | Six-tier card look | A: Art Bible metal/gem frames silver -> prismatic, restrained shine (recommended); B: one dark frame with rarity colour accents; decide on a local same-subject six-tier mock | OWNER CARD: taste → **OWNER CHOSE A, richer (ornate gold frames, tier gems, full painted art; all existing stickers remade with AI, see DECISIONS D232)** (2026-12-15 16:11 UTC) |
| D233 | Card art spending | A: €0 local templates + existing sticker art now (recommended); B: small G07 pilot (same subject, six tiers) when the envelope opens; C: AI art for every milestone card via the queue | OWNER CARD: money → **OWNER CHOSE C: AI art for every milestone card via the queue (needs its own G07 envelope card before P5-12+13; free template until each picture arrives)** (card 2026-12-15 00:13 UTC) |
| D234 | Spoiler default | Per collection; story-linked sets default "hide unrevealed"; others "show all"; confirm to reveal | small (picked under D198) |
| D235 | Build split | §4 table | small (picked under D198) |

Numbers: milestone rarities/eligibility on a small G05/G19 card before P5-11 activation (§3.3); booster/mythic sources,
craft costs and protection/pity on one G05/G19 numbers card after the P5-14 simulation, like P4-14.

## 7. Traceability

| Clause / case / row | Section |
|---|---|
| P5-11 preserve ids/counts/art, six tiers, no stats; B33-T01 | 3.1, 3.2, 5.1–5.2 |
| P5-11 separate 25 %/volume/season/arc/finish, booster, mythic, rates unchanged | 3.3, 5.3–5.4 |
| P5-12 book, filters, zoom, tilt fallback, templates, O05; B33-T02..T04 | 3.5, 5.5 |
| P5-13 provenance, odds, cabinet, spoiler, I08; B34-T01..T03, B35-T01..T02 | 3.4, 3.6, 5.6–5.7 |
| P5-14 deterministic craft, last copy, no double refund, no paid packs; B32, B36 | 3.7, 5.8 |
| C05 milestone/craft rows, C08 old client, AM-02 | 3.3, 3.7, 3.1, 3.8 |

**Depends on unwritten designs:** P5-06 gives the encounter/run ids, the true-FINISH vs victory event and the progress
basis for 25 % steps; P5-05 (wardrobe) decides whether cosmetic gear can be a craft input (assumed: no, gold + spares
only). P5-01 arc ends are assumed available as canon facts; if not, `arc` ents stay off.

## 8. Design check

One independent reviewer (fresh context, code + kit checked) 2026-12-15: 8 findings (1 H / 5 M / 2 L); all taken:
F1 (H) milestone grants activated before G05/G19 rate approval -> off until a numbers card stamps `msFrom` (§3.3, D227);
F2 (M) `legacy` = full map plus back-filled `acq` double-counted -> legacy minus back-fill (§3.2);
F3 (M) `crd_` card id/catalog unstated, lost on recovery -> id derived from ent, `cat` block, online (§3.1);
F4 (M) `replaceFromCloud` wipes phone-only `cards` fields -> local copy + re-baseline, AC 2 (§3.1, §5);
F5 (M) new catalog cards could change seeded drop outcomes -> `crd_` never in drop pools (§3.1, AC 4);
F6 (M) secret art before P5-13 -> generic cover for spoiler subjects in P5-11 (§3.3);
F7 (L) invariant broken by StickerMigration/craft/undo -> `consumed` lines (§3.4); `craftFrom` field undefined -> D230 reworded;
F8 (L) kit traces B32/B34/B36/B37 also to P5-11: covered as supporting clauses via §5 items 3, 6, 8; only B33-T01 is primary.
