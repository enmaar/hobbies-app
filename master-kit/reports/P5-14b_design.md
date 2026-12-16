# P5-14b design: secure versioned collectible content packs (early, paper only)

**Status:** EARLY DESIGN (paper only), written 2026-12-15 by the roadmap planning thread; picks marked (D198) were made
by Claude under the owner's standing D198 rule and can be changed by the owner before the build. Build needs the
dependencies integrated and its own GO (D198: approval of this plan = build GO after the batch before it merged).
**Gates:** G19 (cards, rarity, economy) and G20 (pack schema, namespace, rights, limits; threat model and sample pack
before work). Both OPEN. **Contracts:** C01, C03, C11; C02/I14 via AM-02 (potential paid consumer: none in this build).
**Integration rows:** none. **Inherited cases:** B37-T01, B37-T02, B37-T03.
**Depends on:** P5-14 (card catalog, crafting) and P4-12 (asset backup and exact recovery), plus the P5-11 `cards`
block and P4-11 picture library.
**Kit files read** (Drive, sha256 equal to `v1.1/MANIFEST.tsv`): `prompts/P5-14b.md`,
`specs/PROGRESSION_AND_FEATURES.md` (§6), `specs/AUDIT_CORRECTIVE_CONTRACTS.md` (C03), `DECISIONS_AND_GATES.md` (G19,
G20), `registers/ORIGINAL_ACCEPTANCE_CASES.md`. Nothing from the kit is copied; rules are named by ID.
**D-numbers:** D236–D238.

## 1. Goal

Let the owner add new card sets from a local ZIP file: preview them, check them safely, install them all-or-nothing,
update or remove them later, and never lose a card already earned. No code in packs, no remote downloads, no rewards
that the owner did not approve, and the three built-in sets stay exactly as they are.

## 2. What exists today

- Built-in sets come from `app/src/main/assets/stickers/<folder>/stickers.json` + `.webp` files, parsed by
  `rpg/Stickers.kt` (`Stickers.load/parse/apply`); the set list is a fixed enum `StickerSet` (FF9, FFX, SO3). Adding a
  set today needs a code change. This folder mechanism is the "local bulk import" the kit asks to keep (assumption).
- `rpg/StickerMigration.kt` only cleans ids with the three legacy prefixes; other ids are kept untouched.
- Picture library (`pictures/LibraryModel.kt`, `LibraryDb.kt`, `PictureLibrary.kt`, `PictureBackup.kt`, P4-11/P4-12):
  content-addressed, immutable versioned assets with ownership refs, spoiler/reveal flags, download state, backup and
  exact restore across stores (C03).
- No ZIP handling exists in the app today.

## 3. Design

### 3.1 Pack format (D236)
- One `.zip` with `pack.json` at the root and images under `cards/`. Manifest fields: `format` (1), `namespace`
  (`[a-z0-9-]{3,32}`), `version` (integer, rises on each update), `title`, `rights` (required text: source and licence),
  `sets[]` {`id`, `title`, `completionTitle` (optional cosmetic title only)}, `cards[]` {`id` `[a-z0-9-]{1,48}`, `name`,
  `set`, `rarity` (the six tiers), `kind`, `image` (path under `cards/`), `spoiler` (bool), `mythic` (bool, max one copy)}.
- Full card id = `<namespace>:<id>` (D128 derived, stable across versions). **Reserved namespaces:** `ff9`, `ffx`, `so3`
  (any case), `crd`, `ent`, `craft` and anything starting `hobbies`.
- No scripts, HTML, fonts or other file types; unknown manifest fields refuse the pack (strict schema).

### 3.2 Validation before anything is written (threat model for G20)
- Done on a copy in app-private staging only. Refuse: absolute paths, `..`, backslashes, drive letters, duplicate or
  case-colliding entry names, symlinks/special entries, encrypted entries, nested archives.
- Limits: ZIP ≤ 50 MB, ≤ 500 entries, each image ≤ 4 MB uncompressed, total uncompressed ≤ 150 MB, compression ratio
  ≤ 20:1 per entry (zip bomb), manifest ≤ 256 KB; counted while streaming, not trusted from headers.
- Images: WebP or PNG by magic bytes; bounds-only decode first; 256–2048 px each side; then a full decode check.
- Ids: unique inside the pack; must not collide with a card of another namespace; every card names an existing set and
  image; every image is used.
- Free-space check before staging (missing bytes + staging + reserve, C03); if short, refuse with nothing written.

### 3.3 Preview, install, update, remove (all-or-nothing)
- **Preview** shows title, version, rights text, number of cards per rarity, sets, spoiler count (spoiler names hidden),
  and what changes versus the installed version (added / renamed / retired cards). The owner confirms the rights line
  (D237) and the "add to drops" switch (D238).
- **Install:** blobs go into the P4-11 library as assets `pack.<ns>.<id>` with a new version per changed image; the
  pack registry row (namespace, version, manifest sha256, installed at, enabled, `dropsFrom`, `removedAt`) and catalog are written as one new
  generation with the C03 prepare/commit/recover journal. A crash before commit leaves the old state; after commit the
  new one; never mixed. The registry is a new table in the picture library Room DB (`pictures/LibraryDb.kt`): version
  bump, migration and exported schema in `app/schemas/` (rule 7), with the automatic backup before it.
- **Update** (higher version, same namespace): renamed cards keep their id and ownership; cards dropped from the new
  version stay owned and shown as "retired" with their bytes kept; lower or equal version is refused.
- **Remove:** the pack leaves drops and the catalog of unowned cards; **owned cards, their counts, history and bytes
  stay** (ownership refs keep the blobs). Reinstall of the same namespace reconnects by id, no new grant.
- **Rewards:** a pack never grants cards by itself. Its cards enter earned drop pools only when "add to drops" is on,
  and only from that moment (rarity weights unchanged; it changes only which card of a rarity). The pool for an event is
  chosen by the event's time against `[dropsFrom, removedAt)`, so the seeded roll (`RpgStore.kt:188`) of an older event,
  a redo or a re-run always gives the same card as before. They can always be
  crafted (P5-14). A set completion gives at most a cosmetic title (`set:<ns>:<setId>`, next to the enum-based built-in `set:<SET>`); no gold, XP or pack-defined odds.
- **Built-in sets** stay in the APK assets and are never turned into packs (B37-T03).

### 3.4 Save, backup, sync, offline
- Ownership stays in `RpgState.stickers` and P5-11 `acq` (`src = import` is never used for grants; drops keep their own
  source). Pack registry and assets live in the library store and go into backups through P4-12, so an exact restore on
  a new phone shows the same packs offline. This adds the pack registry to the backup: **new backup content = RISKY**.
- Online hero row: card ids and counts only (as today). Pack bytes and manifests are never uploaded to Supabase or the
  public repo; the kit's "sync manifest/assets" is met by the owner's backups (P4-12) and exact restore. Web shows no cards
  today and stays so; the connector summary (`RpgStore.cloudJson`) keeps `stickersOwned`, and `stickersTotal` counts
  built-in plus installed cards.
- Missing image (deleted, corrupt) -> generic rarity template; ownership unchanged; removing the pack and installing it again (or a newer version) repairs it. A re-import of the same installed version is refused (aligned with the build, D560).
- No automatic remote download and no network use. Generating a pack with AI would be a separate, gateway-bound job
  (AM-02, G07) and is not part of this batch.

### 3.5 Privacy and calm
Packs are the owner's own files and stay on the phone and in the owner's own backups. Spoiler cards follow the P5-13
spoiler mode. Import is a deliberate Settings action; nothing happens while driving or at bedtime.

## 4. Build split and risk

| Part | What | Risk (D144) | Review | Owner stop |
|---|---|---|---|---|
| P5-14b-0 | G20 threat model + written spec of the sample pack and hostile cases (paper only; rule 13: no fixtures in DESIGN) | DESIGN | 2 internal | G20 approval (limits, namespace, D237) |
| P5-14b | Validator, preview, journaled install/update/remove, backup of registry, drops switch | RISKY (new backup content) | 2 internal + ChatGPT (IDs, save/backup) | phone test; owner-merged |

Not combined with other batches: it changes the backup and must stay alone (rule 18: one persistence-touching RISKY
batch at a time).

## 5. Acceptance criteria and evidence

1. B37-T01 (the synthetic sample pack and hostile fixtures are built in this batch): the sample pack installs; hostile fixtures (traversal, absolute path, symlink, oversize, zip bomb, wrong
   type, bad dimensions, corrupt manifest, unknown field, colliding ids, reserved namespace) are each refused with no file
   or row written (directory and DB diff before/after equal).
2. Crash injection at each journal step (stage, prepare, commit, cleanup) yields one consistent generation.
3. B37-T02: rename and version update keep ownership; lower version refused; remove keeps owned records and bytes;
   reinstall reconnects without a grant; offline view; exact backup restore on a clean Hobbies Test shows the same packs.
4. B37-T03: FF9/FFX/SO3 ids, counts, art and set titles identical before/after any pack operation.
5. Drops: switch off -> pack cards never drop; on -> only from that time, rarity distribution unchanged (seeded test);
   a redo/re-run of an event from before `dropsFrom` or after `removedAt` gives the same card as before.
5b. Room migration of the library DB from the previous version, with exported schema; restore of a pre-P5-14b backup.
6. No network call during import (test hook); no pack data in the online row.
7. Emulator section `P5-14b` (install sample pack via test hook, remove, restore).

## 6. Decisions

| D | Question | Pick | Type |
|---|---|---|---|
| D236 | Pack format, limits, namespaces, storage | §3.1–3.3: strict manifest, limits above, reserved namespaces, P4-11 library + C03 journal | small (picked under D198; G20 still needs owner approval of the threat model) |
| D237 | Rights policy for imported art | A: rights line required + owner confirms "I made, generated or may use this art", phone/own backups only (recommended); B: only the owner's own or AI-made art, no licensed third-party art; C: any personal-use file, rights line optional | OWNER CARD: privacy → **OWNER CHOSE C: rights line optional (pack art still stays on the phone and in own backups, never online or in the repo)** (card 2026-12-15 00:14 UTC) |
| D238 | Rewards from packs | Opt-in "add to drops" at import, from that time only; craftable; set completion = cosmetic title only | small (picked under D198) |

## 7. Traceability

| Clause / case | Section |
|---|---|
| ZIP manifest fields, namespace/ids, set reward | 3.1, 3.3 |
| Validate paths/types/dimensions/duplicates/quota/licence/schema | 3.2 |
| Add/update/remove without losing ownership, no partial writes, rollback | 3.3, 5.1–5.3 |
| No code, no traversal, no remote download, no unapproved entitlement | 3.1–3.4 |
| Sync manifest/assets, missing-art fallback, local bulk import kept | 3.4, 2 |
| B37-T01, B37-T02, B37-T03; C03 | 5.1–5.4 |

**Depends on unwritten designs:** none of P5-05/P5-06 directly. Assumes P5-11 `cards` block and P5-14 drop/craft
rules exist as designed in `P5-11-14_design.md`; the meaning of "preserve local bulk import" is assumed to be the asset
folder mechanism and should be confirmed in the build prompt.

## 8. Design check

One independent reviewer (fresh context, code + kit checked) 2026-12-15: 6 findings (0 H / 3 M / 3 L); all taken:
F1 (M) pack cards in drop pools would change seeded outcomes of older events -> pool by event time vs `dropsFrom`/`removedAt` (§3.3, AC 5);
F2 (M) registry table in Room `LibraryDb` needs version bump, migration, schema (rule 7) -> stated (§3.3, AC 5b);
F3 (M) DESIGN part made fixtures (rule 13) -> P5-14b-0 paper only, fixtures built in P5-14b (§4, AC 1);
F4 (L) web has no card view today -> no web work; connector total counts packs (§3.4);
F5 (L) kit "sync manifest/assets" -> met by owner backups + exact restore, never Supabase (§3.4);
F6 (L) pack set titles: engine set titles are enum-based (`RpgEngine.kt:506`); build adds `set:<ns>:<setId>`, cosmetic only.
