# P6-08, P6-09 design: museum, journal, permanent collections and monuments (early, paper only)

**Status:** EARLY DESIGN (paper only), written 2026-12-15 by the roadmap planning thread; picks marked (D198) were made
by Claude under the owner's standing D198 rule and can be changed by the owner before the build. Build needs the
dependencies integrated and its own GO (D198: approval of this plan = build GO after the batch before it merged).
**Gates:** P6-08: G06 (VDES-11 museum / timeline / encyclopedia look), G14 (story knowledge shown, spoiler wall).
P6-09: G05 (reward economy for collection rewards), G19 (cards and rarity for collection cards), G22 (monuments in the
world). All OPEN.
**Contracts:** C01, C05, C06, C11; AM-02. **I-rows:** I04, I07 (P6-08), I09 (P6-09).
**Inherited cases:** B38-T01, B38-T02, B39-T01, B39-T02 (P6-08); B43-T01, B43-T02, B43-T03 (P6-09; FQ02 replaces the
timed-cutoff parts with any-time tests).
**Kit files read** (Drive, sha256 equal to `v1.1/MANIFEST.tsv`): `prompts/P6-08.md`, `prompts/P6-09.md`,
`specs/NARRATIVE_AND_WORLD.md`, `specs/PROGRESSION_AND_FEATURES.md` (§7). Not read here (the build reads them):
`specs/AUDIT_CORRECTIVE_CONTRACTS.md` C05, `registers/ORIGINAL_ACCEPTANCE_CASES.md`, `registers/INTEGRATION_ACTIVATION.md`
(repo summaries used).
**D-numbers used:** D08, D12, D128, D139, D170, D177, D198, D199; new D261–D265.

## 1. Goal
One place for everything the owner has done and earned: a **museum** (finished titles, boss wins and replays, cards,
home upgrades, hero looks, companions and memorials, story codex) and a **journal** (a day-by-day timeline that keeps
real activity and RPG events apart). Next to it, **permanent themed collections**: sets that can be started and
finished any time, with cosmetic rewards and a **monument** in the village when a set is done. Nothing is invented,
nothing earned is taken away, and old history never pays again.

## 2. What exists today
- `ui/screens/Fame.kt` `HallOfFameScreen`: grid of finished items, filter by moment, average rating; `RecapScreen` +
  `Recap.draw` monthly share card. Entry from Stats (`StatsScreen(onHall, onRecap, onWeek)`).
- Reward history: `RpgState.claimed`, the audit ledger `RpgState.ledger` (P4-07, D139, phone only), `pending`/`log`.
- Bosses: runs in `StableRewards.bosses` (`rpg/RpgEngine.kt` `advanceRuns`); Hero tiles in `ui/screens/HeroSections.kt`.
- Story facts and unlocks in `story.db` behind `visibleStory()` (P5-01, D170). Pictures in `library.db` (P4-11).
- Item ratings are not used by the reward engine (no `rating` in `RpgEngine.kt` / `StableRewards.kt`): editing a rating
  pays nothing today.
- No collections, monuments, codex, journal or museum exist.

## 3. Design
**3.1 One history, read model only (P6-08, D12, D261).** The museum replaces the Hall of Fame (same entry points plus
Hero and Collection); no second history screen. A pure `HistoryIndex` builds rows from saved records: items (finished,
dates, rating, note, quote), logs, ledger reward events (gold/loot), encounter wins and replays (I04, P5-06/07), home
upgrades and hero looks (I07), card acquisitions (P5-13 provenance), companion lifecycle (I05), story unlocks and codex
facts through `visibleStory()` only. Each row: source id, kind, real-or-RPG flag, time, zone, game day.
- **Unknown stays unknown:** missing finish time, minutes or loot → "not recorded"; events before the hero existed or
  before replays were tracked get an honest "before records" label. No estimates are filled in.
- **Replay vs catch-up vs true finish** are separate row kinds (I04 policy from P5-06).
- **Pagination:** keyset by (time, source id), explicit zone, grouped by game day (`DayClock`); stable under long histories.
- **Corrections:** ledger corrections show as "corrected" with a link to the original (provenance), never silent.
- **Filters/sort:** date, type, family, rating, real/RPG. **Favourites:** personal shelves (no competition) built from
  the existing item `favorite` flag (backup v8), ordered by rating then finish date; **no new stored data** (not in
  `UiPrefs`: it is synced and older builds drop unknown keys, `data/UiPrefs.kt:68`, `:114`). Editing a rating, note
  or favourite never writes a reward.
- **Codex:** characters, places, factions, magic, artifacts, events from unlocked facts only; locked ones never listed.
- **Galleries** (bosses stages, transformations, cards, memorials) read the picture library; READY pictures work offline;
  missing ones show a placeholder and "art pending".
**3.2 Privacy.** Habit data (prayer, fitness, private box) never appear in the journal or exports (C04/G09 require it;
D265 records it). Which sections a share/export may hold follows the one privacy card D268 (P6-10), no second card.
Export: plain text/CSV or share image with a preview and consent step; no ids, no account data.
**3.3 Permanent collections (P6-09, FQ02, D08).** A versioned catalog `collections/catalog.json`: set id `col:<slug>`
and definition version `v<n>` (D128 derived), members as rules over real history (e.g. finish N titles of a family,
own all cards of a franchise). Progress is **derived**, never stored. No start or end date, no deadline, no season.
- **Claims:** each milestone pays once with claim id `col:<slug>:<milestone>` in `RpgState.claimed`, only for events at
  or after a new hero stamp `stable.collectionsFrom` (rule 5); older history counts toward progress display but pays
  nothing. New definition versions keep old claims; a milestone already claimed under v1 is never paid again under v2.
- **Rewards are cosmetic:** a title, a unique card (through P5-11/P5-13 card ownership), a display frame. No gold
  rewards unless the numbers card says so (D263); no paid random loot; no artificial scarcity.
- **Opt-out (D265):** hero field `stable.collectionsOff` (same format bump); hides progress and pauses claims; earned
  rewards and monuments stay. On opting back in, milestones crossed meanwhile pay once (same ids; no lost eligibility).
- **Completion and monuments:** the first time a set is seen complete, a mark `CollDone(slug, at, paid)` is appended to
  `stable.colDone` (same bump, never trimmed), also when the completion came from history before `collectionsFrom`
  (then `paid=false`, labelled "before records", no reward). The monument `bld:mon-<slug>` (P6-05 catalog) is derived
  from the mark, not from a claim or live progress, so a later Undo or definition change never removes it and old
  achievements still get their monument. Restore brings marks and claims back with the hero.
- **IDs:** the build registers kinds `col` (and `bld` if P6-05 hasn't) in `web/ids.js` `KINDS` + `scripts/ids-check.mjs`.
**3.4 Save, sync, restore.** New hero fields `stable.collectionsFrom` (stamped at activation), `colDone`, `collectionsOff` → **new backup format
number** (older apps refuse the file; today `BackupFormat.CURRENT = 16`), no migration of existing data. Claims ride the
existing `claimed` set and online hero row (phone is the only writer, rule 6; web only reads). Undo of the source
activity follows the existing claim/undo rules (C05). Retry and restore give the same ids, so nothing pays twice.
**3.5 Money.** No paid generation in this build. Collection card art uses existing card art or mock; paid art later
through the one gateway and a G07 envelope (AM-02).

**Depends on unwritten designs:** P5-06/P5-07 encounter and replay records (I04); P5-05 looks/house history (I07);
P5-09 lifecycle; P5-11–P5-14 card ownership, provenance and crafting; P6-03 vault/celebration presentation; P6-07.

## 4. Build split and risk
| Part | What | Risk (D144) | Review | Owner stop |
|---|---|---|---|---|
| P6-08 | Museum + journal + codex + galleries + favourites (read model, no new stored data) | LOW-RISK | 2 internal (ChatGPT via the combined P6-09 pack) | museum look card D264, group phone test |
| P6-09 | Collections catalog, claims, `collectionsFrom`, monuments | RISKY (new backup format) | 2 internal + ChatGPT | numbers card D263, phone test |
**One combined build and PR** (D199 rule 4): same museum screens (the collection archive is a museum room), same history
index. The PR is owner-merged as RISKY; each part keeps its own ACs. ChatGPT review goes in one pack (D198). If P6-11 is
built right after, its hero fields could share one format bump (stacking, D199); only if both are ready together.

## 5. Acceptance criteria and evidence
1. B38-T01: finished titles without logged time/loot show "not recorded"; rating/note edits pay nothing; replay and
   Undo rows correct.
2. B38-T02 / B39-T01: sort/filter, spoiler mode, 5 000-row synthetic history pages smoothly; timestamps with zone;
   missing old events labelled; real vs RPG distinct.
3. B39-T02: reward totals in the museum equal ledger and claims; Undo and restore keep them equal; privacy filter on.
4. Codex shows only unlocked facts (spoiler wall unit test); locked lore absent from lists, search and export.
5. Galleries complete offline; missing art placeholders; no duplicated history screen remains.
6. B43-T01: start/finish any time; DST and offline progress lose nothing; no cutoff exists.
7. B43-T02: duplicate claim pays once; late start works; v1→v2 definition keeps claims, no repay.
8. B43-T03: collection completeness correct; opt-out keeps earned rewards and monuments, re-opt-in pays crossed
   milestones once; restore of an older backup keeps them and pays nothing again (history before `collectionsFrom`
   pays nothing but still yields the completion mark and monument; Undo of the last source log keeps the monument).
9. Older app refuses the new backup; new app restores all older formats.
10. Unit tests green; smoke sections `museum` and `collections` plus the core set (RISKY: one targeted run on the final code).

## 6. Decisions
| D | Question | Pick | Type |
|---|---|---|---|
| D261 | History model | One read-only `HistoryIndex` over saved records; museum replaces Hall of Fame; no stored copy | small (picked under D198) |
| D262 | Collection ids and claims | `col:<slug>` + `v<n>`, claims `col:<slug>:<milestone>` in `claimed`, from `stable.collectionsFrom`; completion marks `stable.colDone`; monuments derived `bld:mon-<slug>` from the mark | small (picked under D198) |
| D263 | What collection milestones pay (G05/G19, after simulations) | A: cosmetic only (title, unique card, frame) (recommended). B: cosmetic + small gold on set completion. C: cosmetic + XP | OWNER CARD: numbers (G05/G19) |
| D264 | Museum look (VDES-11) | A: list/timeline first, with a "walk in" museum room in the village (recommended). B: illustrated museum rooms first, list as fallback. C: plain lists only | OWNER CARD: taste |
| D265 | Opt-out and habits | Opt-out (`stable.collectionsOff`) hides progress and pauses claims, keeps earned, re-opt-in pays crossed milestones once; habit/private-box data never in journal or exports (C04/G09) | small (picked under D198) |

## 7. Traceability
| Clause / case / row | Section |
|---|---|
| Unified trophy room, no duplicate screens (D12) | 3.1, AC 5 |
| Replay vs catch-up, unknown history, correction provenance; I04 | 3.1, AC 1–3 |
| Timestamps/zone, pagination, filters; B38-T02, B39-T01 | 3.1, AC 2 |
| Galleries offline, codex, privacy export; I07 | 3.1–3.2, AC 4–5 |
| FQ02 permanent sets, no deadline, opt-out; B43-T01..T03 | 3.3, AC 6–8 |
| Exactly-once, old/new definitions, restore | 3.3–3.4, AC 7–9 |
| Monuments from real achievements; I09, G22 | 3.3 |
| AM-02 | 3.5 |

## 8. Design check
One independent reviewer (fresh context, code + kit checked) 2026-12-15: 6 findings (1 H / 2 M / 3 L); all taken:
F1 (H) monument from the final claim missed sets completed before `collectionsFrom` and could vanish: `colDone` marks (§3.3).
F2 (M) favourites in `UiPrefs` (synced, dropped by older builds): use the existing item `favorite` flag, no new data (§3.1).
F3 (M) opt-out storage and re-opt-in undefined: hero field, pay crossed milestones once (§3.3, D265).
F4 (L) new kind `col` registered in the D128 registry (§3.3).
F5 (L) gates split per batch (header).
F6 (L) habit exclusion is required by C04/G09, not a pick; export contents follow D268, no second privacy card (§3.2).
