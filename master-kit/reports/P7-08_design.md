# P7-08 design: portable history import and asset export (build-ready design, paper only)

**Status:** DESIGN (paper only, no code), written 2026-12-15 by the thread "Plan history import and export (P7-08)".
It deepens the early design in [`P7-07-08_design.md`](P7-07-08_design.md) §3–§6 (P7-08 parts) and **replaces it where
they differ**. Small picks are made by Claude under D198 (owner may change them before the build); one owner card (D355,
privacy). Build is NOT authorized: it needs P7-06, P4-12 and P6-08 integrated, the save chain before it merged
(… → P6-11 → P7-08), and its own GO.
**Risk:** **RISKY** (new backup format + Room migration; D144). Review: 2 internal reviewers + 1 ChatGPT review (save format, IDs), each
answering R1–R6 (D319); owner phone test; isolated new-device restore.
**Gates:** G08, G09, G20, G24 (all OPEN). **Contracts:** C01, C02, C03, C11 (CACHED-CONTENT READER). **I-row:** I11.
**Inherited cases:** B47-T01, B47-T02, B47-T03 (+ B37 clauses). **D-numbers:** D350–D355 (D341–D349 left free for other threads).
**Kit file read:** `prompts/P7-08.md` (Drive, sha256 `96089f61…ffe4`, equal to `v1.1/MANIFEST.tsv`). The other kit files
were read for the early design (same hashes).

## 1. Goal (from the prompt, in plain words)
1. **Import past history** from other services (Goodreads, MyAnimeList, Letterboxd, Steam, as far as their supported
   export formats allow): read offline, preview, dedupe, check, map by hand, then one owner-confirmed merge. Never a
   reward flood, never an invented past completion, undo possible.
2. **Portable export**: versioned readable JSON plus CSV, keeping dates, ratings and progress, and re-importable
   ("export → reimport gives exact totals"). No credentials.
3. **Asset export**: every owned asset (pictures now; manga/novel/collection assets when P6-08 adds them) in a pack with
   checksums, restorable on an isolated new device.
4. Keep these apart from the **exact Hobbies backup** (full restore, unchanged) and from the **independent private-box
   and finance recovery** (P4-12b recovery code, C02 journal). Legacy backups (v1 … current) keep restoring exactly.

## 2. What exists today (checked on `integration` 7a2b7ce)
- Exact backup: `backup/BackupFormat.kt` (`CURRENT = 23` today; P5-11 makes 24; the number for P7-08 is set at build
  time, after every save-chain batch before it), journaled restore with safety copy and crash recovery
  `backup/RestoreEngine.kt` (`Journal`, `recoverIfNeeded`, `SaveGate`, `LocalFiles.writeAtomic`), edit gate
  `backup/EditGate.kt`, pictures `pictures/LibraryManifest.kt` + `PictureBackup.kt` (content-addressed by SHA-256),
  private box `privatebox/*` + `backup/BoxRestore.kt` (P4-12b, recovery code).
- Strict pack reader precedent: `generation/HeroPack.read` (file count, size and dimension caps, PNG only, 64-hex ids,
  refuses whole). R4 notes "no shared check yet".
- Titles: `data/Model.kt` `Item` (Long id, phone band; `source`/`externalId` = metadata source, `linkSource`/`linkId` =
  steam/psn/anilist/trakt/listen; dates `addedAt/startedAt/finishedAt`; `rating`, `note`, `quote`, progress fields).
  New phone ids only via `Repository.newPhoneId` (floors only rise; P4-06 D125/D126). Adding: `Repository.add` /
  `insertItem` (sync create goes out through the outbox).
- Id registry `data/Ids.kt`: kind `imp` is registered (minted `imp_<32 hex>`).
- Steam: `sync/Sync.kt` `Steam` (owned games + total playtime with the owner's Web API key from the `secrets` store).
  Goodreads has no API (`net/LinkLookup.kt:135`); MAL ids resolve through AniList.
- **Things that pay or count from a title's state without any log** (the reward-flood surface; each needs the rule in §3.4):
  1. XP: `Rpg.legacyMinutes` (`rpg/RpgEngine.kt:331`) credited in the XP book (`StableRewards` `ItemXp.hiMin/hiXp`,
     `StableRewards.kt:219, 523`).
  2. Stat points: minutes per moment from `legacyMinutes` (`StableRewards.kt:538`).
  3. Achievements: `data/Stats.kt:184–200` (`finished()` and `rated()` read title state; `units(GAME)` and the hour
     achievements read logs); unlocked achievements become hero titles (`RpgEngine.kt:628`).
  4. Run records: B21 writes a run-1 record for every finished title it first sees (`rpg/Runs.kt`), which feeds the
     Trophy Room and story legends (`story/StoryRules.kt:63–79`).
  5. Boss tiers / runs for ACTIVE and FINISHED titles (`RpgEngine.kt:487–498`); a run-1 boss is sized from current
     progress and pays drops and the kill from it (`:275–293, 735–745`; `:418` is only the replay boss).
  6. Encounters: archived fights for finishes before `encountersFrom` (`rpg/Encounters.kt:292–298`).
  7. Companions: one per title in NOW/PAUSED/CAUGHT_UP/FINISHED places, finished ones born "legacy"
     (`rpg/Companions.kt:95–141`).
  8. Completion recaps: skipped for back-filled finishes (`finishedAt <= addedAt`, `data/Completions.kt:192`).
  9. P5-11 milestone cards and anything later in the chain that reads titles (P5-14b, P6-01a, P6-04a, P6-08+09, P6-11):
     the build re-runs the inventory in §3.4 on its own base commit. (Full reader list with call sites: §3.4.)
  Streaks, daily quests, raids, surprises, first wins and combos read **logs** only, so a log-free import cannot touch them.

## 3. Design

### 3.1 Sources and what each brings (D350)
| Source | Input | Read | Brings | Not brought |
|---|---|---|---|---|
| Goodreads | the owner's own "Export library" CSV | offline | title, author, year, ISBN13, Goodreads book id, exclusive shelf, rating 1–5, date read, date added, number of pages | review text and Private Notes (left out: private), custom shelves (offered as tags in mapping, off by default) |
| MyAnimeList | the owner's own export XML (anime and manga files, `.xml` or `.xml.gz`) | offline | title, MAL id, type, status, score 1–10 (→ 1–5, rounded half up), watched episodes / read chapters + volumes, start/finish dates, times re-watched | tags, comments |
| Steam | the existing Web API call (`Steam.sync` route, owner's key, owned games) | online, reader only | app id, name, total playtime minutes; titles are paired (`linkSource=steam`), so later real playtime is logged and wakes them; the per-game achievements call skips dormant titles | dates (Steam gives none per session: no start/finish dates are invented) |
| Hobbies portable v1 | the app's own portable export (§3.6) | offline | titles with every portable field | sessions (see below) |
| Letterboxd | — | — | **unsupported**: the app has no film type (D350); documented in the import screen ("Films are not tracked in Hobbies") and in the report (B47-T03) | — |
Rules for every source: no scraping, no logins on the owner's behalf, no network for file sources; Steam uses only the
documented Web API already in use (G24 evidence: the export features are the services' own; the report lists the
source-terms links). **Sessions are never imported** (not even from the portable file): logs drive streaks, quests,
surprises, first wins and XP rates, so imported history stays log-free; the portable file's per-title logged minutes
come back as part of the title's progress, shown as "imported". The exact Hobbies backup stays the way to bring back
sessions exactly.

### 3.2 Strict reading (R4) (D352)
One small shared reader, `importx/StrictRead.kt` (pure Kotlin), used by all four parsers and the asset pack:
- **Whole-file refusal** (nothing parsed further, nothing written, a plain reason shown): size over the cap (file 20 MB,
  gz expanded 60 MB, at most 10 000 rows, line 64 KB), not UTF-8 (BOM allowed), wrong file kind, CSV header missing a
  required column or repeating one, XML with a DOCTYPE/external entity (parser has DTDs and entities switched off),
  broken quoting/XML, the same external id twice with different data, a portable/asset file whose `format`, `version`,
  checksum, size or SHA-256 does not match, or any unknown field or value in **our own** formats (portable, asset pack:
  fully strict, like `HeroPack.read`).
- **Row-level skip** (only for the three outside formats, whose columns we don't control): a structurally valid file may
  have rows the app can't use (unknown status, no title, a date that doesn't parse, a number out of range, a type the
  app doesn't track). Each such row is listed in the preview under "Skipped" with its reason and is never written. Unknown
  *extra columns* are ignored; required columns are exact.
- Text fields are trimmed, control characters removed, length-capped (title 300, creator 200, note 500); numbers must be
  plain digits in range (MAL score 0–10, rating 1–5, episodes/chapters 0–100 000, playtime 0–10 000 000 minutes); dates
  must be real calendar dates not after "now"; a finish date before a start date drops the start date (shown).
- Parsing streams (no whole-file string), runs off the main thread, and can be cancelled at any point; cancel or a
  refusal leaves the save untouched (nothing is written before §3.5).
- Error texts pass through `system/Redact.kt`; no file content, path or account id goes into logs or crash reports.

### 3.3 Preview, dedupe and mapping
Each readable row becomes a **plan row**: `new` / `match` (already in the save) / `conflict` / `skipped`.
- Match order: (1) an earlier import of the same `(source, externalId)` (from `importBase` `src`/`ext`, §3.4), or for the
  portable file the same title id with the same title and type; (2) an existing title with the same link
  (`linkSource/linkId` for steam; no network lookups for file sources, so MAL ids match only through earlier imports);
  (3) normalised title (Unicode NFKC, lower case, punctuation and leading articles removed) + same media type + same
  creator when both have one. A row that matches more than one title, or two rows that match each other across sources
  (Goodreads + MAL for the same light novel), becomes a `conflict` the owner resolves by hand (pick one title, or "add as
  new", or "skip").
- A `match` **never changes** the existing title (no progress, rating, date or status overwritten: newer local data
  wins, R1). No "fill empty fields" option (a filled rating or date could change achievements or records).
- Mapping per row: media type (book rows default to E-book, changeable to Audiobook), status/shelf, moment (default from
  type; a switched-off moment puts the title on its archive shelf as D102 does). Imported titles **never** become the
  current pick or join Up next: Finished → FINISHED; reading/watching/playing → ON_HOLD (Paused); plan-to → Someday;
  dropped → abandoned shelf. Steam games with playtime under 60 minutes are unticked by default (small pick, D350).
- The preview shows totals per status and type, the skipped rows with reasons, and "Nothing changes until you tap
  Import". The confirmed plan is frozen with a **plan hash** (SHA-256 of the rows to write + a fingerprint of the save's
  titles and logs only).

### 3.4 No reward flood: imported titles are dormant history (D351, revised after the design check)
**The marker lives on the title itself**, so it travels with the title everywhere (Room, backups, the online row, web,
Claude, a second phone's "use online"), never separated from it (design check H3):
- `Item.importId: String?` = `imp_<32 hex>` (D128 minted, registered kind; one per import) and `Item.importBase: String?`
  = a compact, versioned text `v1;t=<import ms>;src=<source>;ext=<externalId>;u=<progress units at import: chapter,
  season, episode, hours, percent>;fp=<16-hex hash of the owner-editable fields at import>`. Both nullable,
  `@EncodeDefault(NEVER)` (titles without them are written exactly as before, so older seals and online rows are
  unchanged), sent online as known fields only once set (the B17 `quote`/`shelf` pattern in `cloud/CloudRows.kt`).
  Room: version bump + migration + exported schema in `app/schemas/` (rule 7). Web and the Claude connector keep both
  fields untouched (they already keep unknown row fields; a golden row fixture proves it, `DEFERRED.md:614` pattern).
- **No hero record at import.** Nothing is written to the hero when titles are imported, so the import is one store and
  one Room transaction (§3.5).
- **Dormant** = `importId != null` and no **waking log**: a log on that title with `at > t` that adds minutes or
  progress (a 0-minute Steam achievement refresh does not wake it). Derived from the title and the logs alone, so it is
  identical after restore, sync, "use online" or a hero rebuilt elsewhere (R1).
- While dormant, the title is left out of every reward and count input. One helper, `Imports.dormant(item, logs)`, is
  applied at **every** reader of title state or run records that pays or counts. Inventory on 7a2b7ce (the build
  re-runs it on its own base and a unit test lists the readers by name):
  1. reward round snapshot and XP book (`RpgEngine.legacyMinutes` `:331`, `StableRewards.kt:425, 523`);
  2. stat points (`StableRewards.kt:538`);
  3. bosses: tiers, `BossRun` and drops/kill for run 1 (`RpgEngine.kt:275–293, 487–498, 735–745`);
  4. run records written at first sight (`Runs.kt`, `:372` frozen minutes) and every `sr.runs` reader: Trophy list
     (`Runs.kt:427`), encounters (`Encounters.kt:289–300`, families `:427–446`, family titles `RpgEngine.kt:~631`),
     companions (`Companions.kt:95–141, 180`), story triggers and legends (`StoryRules.kt:58–79`);
  5. achievements and their hero titles (`data/Stats.kt:139, 156, 184–200`; checked at `Repository.kt:300`, Stats screen
     `ui/screens/Stats.kt:254`);
  6. completion recaps (`Completions.reconcile`, called at `HobbiesApp.kt:61`, `Repository.kt:557, 741`,
     `BossDefeated.kt:215`): an imported title gets `addedAt = t`, so a dated past finish is back-filled
     (`finishedAt <= addedAt`, `Completions.kt:192`) and never recapped; the filter covers date-less finishes too;
  7. P5-11 milestone cards and every later save-chain reader (P5-14b, P6-01a, P6-04a, P6-08+09, P6-11).
  Streaks, daily quests, raids, surprises, first wins and combos read logs only; an import writes no logs.
- **Waking** (first waking log): the title joins as a normal title whose imported part is frozen, so only new progress
  pays (rule 5, per-title "from" point; `claimed` only grows). All of it is **derived from `importBase`**, so it is the
  same on every device and after any restore:
  - XP and stat points count only progress above the imported **units** (`u`), converted with the title's current
    minutes per unit, so a later length/metadata change can't pay the imported part (design check M3);
  - boss: the tier is fixed at wake; the drop ids `Runs.dropId(id, 1, 1..reached at import)` and, for an imported
    finish, `Runs.killId(id, 1)` are added to `claimed` at wake with no payout; only drops the new log crosses pay (H1);
  - the run-1 record that B21 writes at first sight is flagged `imported = true` with no rewards (date-less imported
    finishes use `t` and `dateUnknown = true`); story, encounters, cards and trophies skip records flagged `imported`
    (shown as "Imported" in history only);
  - achievements never count an imported finish or rating; a re-finish after waking counts normally;
  - companions are born as baseline (existing legacy path), no clip, no gift.
- Imported titles show in Library, search, history and the portable export with an "Imported" label and their real
  source dates; never as a session, a streak day or a Hobbies-era finish.
- **Golden check (acceptance core):** for any save S and import I, every reward and count (XP, level, stat points, gold,
  claimed ids, ledger, quests, raids, surprises, vault, trophies, achievements, companions, encounters, story, cards,
  recaps) is equal before and after I. After one waking log of M minutes / k units on an imported title, the only change
  is what those M minutes and the drops crossed by those k units pay: no kill or drop for imported progress, no family,
  story trigger or achievement from an imported finish.

### 3.5 Commit, crash safety and undo (D353, revised)
Commit (one store):
1. Re-check: the fingerprint of **titles and logs only** (not the hero, so a reward round or sync during the preview
   doesn't force a re-preview; design check M5) still equals the one frozen with the plan; otherwise back to preview.
2. **Automatic checked safety copy** (the existing pre-migration routine), required; if it fails, stop.
3. Hold the library `EditGate` and bump the restore epoch (`RestoreEpoch`), the pattern restores already use, so reward
   rounds and sync saves already running go stale and retry after (design check M2; `SaveGate` only orders
   restores/backups).
4. **One Room transaction**: reserve the new phone ids (a small bulk form of `Repository.newPhoneId`, floors only rise,
   R5) and insert every title with its `importId`/`importBase`. Room commits all titles or none (R2). Titles go online
   by the normal state diff, each carrying its own marker.
5. Release the gate. A crash anywhere leaves the old save or the whole import; there is no second store to repair.
Undo this import (Settings › Import history): safety copy, gate + epoch bump, then **one Room transaction** deleting the
titles of that `importId` that are still **dormant and untouched** (`fp` still equals the hash of their owner-editable
fields: title, type, status, shelf, rating, note, quote, progress units, dates; sync-only fields such as
`achievementPct` or queue order don't count, L3). Because dormant titles have no logs and no run records, nothing is
left behind in trophies, story or encounters (M1). Woken or edited titles stay and are listed ("kept: you used these").
Deletes go online by the normal delete path. Undo pays nothing and takes nothing away (nothing was paid).
**Matches never change an existing title** (the early "fill empty fields" option is dropped: a filled rating could
unlock an achievement; M5).

### 3.6 Portable export `hobbies-portable` v1 (D354)
A single `.zip` written through the system file picker:
- `portable.json`: `{format:"hobbies-portable", version:1, createdAt, appVersion, environment, titles:[…],
  checksum}`; each title: `id` (its title number, used with title + type for same-save reimport dedupe), title, type,
  moment, status, shelf, creator, year, dates (added/started/finished), rating, note, quote, tags, progress fields, total
  logged minutes (information only), imported-from (`source:externalId` when it came from an import), and its run records (dates, rating; no reward ids).
- `titles.csv` (one row per title, readable columns, ISO dates) and `sessions.csv` (date, title, minutes, progress
  note; read-only history, never imported back).
- **Never in it:** credentials, the `secrets` store, sync cursors/outbox/device id, the hero (no seed, no reward books;
  a one-line readable hero summary is in `README.txt`), the financial journal, and the private box contents (D355).
- Written as temp file + rename in the app cache, then copied to the chosen place; a cancelled or interrupted export
  leaves no partial file at the destination (the picker target is written only from a complete, verified temp zip).
- Reimporting it into the **same** save: every title is a `match` (exact totals unchanged). Into a **new** save: titles,
  statuses, shelves, dates, ratings, notes, quotes, tags and progress come back exactly, as dormant history (§3.4).
  Sessions and logged minutes do not (they are history; the exact Hobbies backup restores them).

### 3.7 Asset pack `hobbies-assets` v1 (D354)
- A `.zip`: `assets.json` (`format`, `version:1`, `createdAt`, `entries:[{sha256, kind, bytes, mime, width, height,
  rights, sensitive}]`, checksum) + `files/<sha256>` for every owned asset in the P4-11 library manifest (pictures now;
  P6-08 collection/manga/novel assets when that manifest kind exists; kinds unknown to this build are refused, not skipped).
- `rights` is the D237 pack-rights line (optional); `sensitive` assets (fitness looks, D201) are **never** in the pack:
  they live only in the private box.
- **Restore on a device** (also a fresh install): read strictly (§3.2: every entry's size and SHA-256 must match,
  dimensions within `LibraryRules`, no unknown kind/field, no path tricks: names must be exactly `files/<64 hex>`),
  stage all files in a temp folder, verify all, then add them to the picture store in one step; any failure → nothing
  added. Content-addressed, so it **never replaces** an existing picture (same hash = same bytes) and never removes one
  (R1). It brings bytes only; which picture a hero/title uses still comes from the save (exact backup) or the next
  matching job key.
- The private box keeps its own recovery: the encrypted box file travels in the exact backup folder (P4-12b), restored
  with the recovery code; the asset pack never holds the box key or the box (prompt "key recovery").
- DEFERRED P4-12a B-L2b (two `hobbies-pictures` folders): folder restore picks the folder whose files match the
  manifest hashes; if both or neither match fully, it refuses with a clear reason (still never wrong).

### 3.8 Backup format and Room bump
Titles gain `importId` / `importBase`, so: Room version bump + migration + exported schema (rule 7), and one backup
format bump (number at build time). An older app refuses the new file ("made by a newer version", before anything
changes) instead of dropping the markers. All older formats restore exactly (titles without markers are written as
before, seals unchanged) and mean "no imports". Automatic backup before the migration (existing rule). The hero gets no
new field. The P7-07 default widget style may ride the same bump if P7-07 is built first (D282); otherwise P7-07 keeps
it in `extras.ui` without a bump. **Known limit:** an older app version on a second device that syncs the same profile
would keep the markers (unknown online fields go to `extra`) but not honour them; the owner uses one phone and both apps
update together at release; the report states it.

### 3.9 Screens (reuse `Ds.kt`, dark cozy look)
Settings › Backups & data › **Import history** (choose source → file picker / Steam → preview with tabs New / Already
there / Needs a choice / Skipped → Import) and **Export** (Portable history (.zip), Pictures & assets (.zip)). Past
imports list with Undo. Hobbies Test test hooks: `import-fixture <name>`, `export-portable`, `import-undo`,
`assets-roundtrip` (debug build only, `scripts/check-test-hooks.sh`).

### 3.10 Privacy (rule 16, R6)
Fixtures are synthetic (invented titles and ids); no real export of the owner's accounts in the repo, reports or CI
logs. The import never sends file content anywhere. The portable export is the owner's own file; the app shows "This
file holds your library in plain text" before saving.

## 4. Build split and risk
One build, **RISKY** (new backup format + Room migration; touches the save format and adds ids → 2 internal + ChatGPT, D144/D110).
Not combined with anything. Suggested internal order (one PR): StrictRead + parsers + fixtures → plan/preview →
dormant filter + golden check → commit/undo → exports → asset pack → format bump → screens/hooks.

## 5. Acceptance criteria and evidence
1. **B47-T01:** fixtures for each source: valid, malformed (bad header, broken quoting/XML, DOCTYPE, wrong encoding,
   oversize, too many rows), duplicate rows, missing dates, out-of-range numbers, cross-provider same title → exact
   expected plan (new/match/conflict/skipped counts and reasons); whole-file refusals leave the save byte-identical.
2. **B47-T02:** large file (10 000 rows) within time/memory limits on the emulator; cancel at parse and at preview →
   nothing written; a kill during the commit or the undo transaction leaves the old save or the whole result; undo
   removes exactly the untouched dormant titles and leaves no trophy, story or encounter trace; export → reimport into the same save = no change, into a
   new save = exact totals (titles, statuses, ratings, dates, progress, logged minutes).
3. **No reward flood (golden check §3.4):** after importing a 500 h Steam game, 300 finished books (with and without
   dates), 50 finished anime and a paused anime at 20/24 episodes, every reward and count is byte-equal to before (hero
   file unchanged). Then one waking log each: the paused anime's +1 episode pays only the drop(s) that episode crosses
   and its minutes; the Steam game's +30 min pays only 30 minutes; a re-read of an imported finished book pays no kill or
   drop for the imported part; no achievement, recap, story trigger, encounter family, companion clip or trophy reward
   comes from imported progress. Same result after a length change (metadata) on a dormant title before it wakes.
   A unit test fails if a new reader of title state or run records is added without the dormant filter.
4. **R1:** a match never overwrites newer local data; restoring a backup from before the import removes it cleanly;
   restoring one from after it keeps it; "use online" on a second (test) device with the hero push lost still sees the
   titles as dormant (marker on the title); web and Claude edits keep the markers (golden row fixture); an asset pack
   never replaces or removes a picture; floors only rise.
5. **R3/R5:** new title ids from `newPhoneId`, `imp_` ids pass `node scripts/ids-check.mjs`; retrying an import or undo
   pays nothing and creates no duplicate.
6. **B47-T03:** Letterboxd and any other source documented as unsupported with the reason; no scraping (static check:
   no new network host in parsers).
7. **Exports:** portable zip opens in a plain JSON/CSV reader; holds none of the excluded data (scan test for the secret
   store keys, hero seed, box content); interrupted export leaves no file at the destination.
8. **Asset pack:** checksum round trip on an isolated new device (fresh Hobbies Test install, no sync), every asset
   restored byte-identical; a tampered file/size/name refuses the whole pack; private box restored there only with its
   recovery code.
9. **Format bump:** all older formats restore exactly; older app refuses the new one; automatic backup before upgrade.
10. Unit tests green; targeted emulator run `[smoke][smoke-only:P7-08]` (core set incl. backup/restore round trip) on
    the head commit; owner phone test (short, D165): import a real own Goodreads/MAL export file on Hobbies Test, look at
    the preview, import, undo; export and open the zip on a computer.

## 6. Decisions
| D | Question | Pick | Type |
|---|---|---|---|
| D350 | Import sources and scope | Goodreads CSV, MAL XML (anime + manga), Steam (existing Web API), Hobbies portable v1; Letterboxd documented unsupported (no film type); sessions never imported; Steam games under 60 min unticked by default. Replaces the scope half of the early D285. | small (D198) |
| D351 | How imports avoid a reward flood | Marker on the title (`importId`, `importBase`; Room + backup bump); titles stay dormant until their first waking log; at wake the imported units, drops and kill are frozen/claimed without pay and run records are flagged `imported`; achievements never count imported finishes; golden check covers import and wake. Refines D284 (no separate ledger, no hero record). | small (D198) |
| D352 | Import strictness (R4) | Shared `StrictRead`: whole-file refusal for structure/limits/our own formats; row-level "Skipped" only for outside formats, shown in the preview; nothing written before commit. | small (D198) |
| D353 | Commit, crash safety and undo | Plan hash over titles + logs, safety copy, `EditGate` hold + epoch bump, one Room transaction for commit and for undo; undo removes only untouched dormant titles. Refines D284. | small (D198) |
| D354 | Export formats | `hobbies-portable` v1 zip (JSON + CSV, no hero/secrets/finance/box) and `hobbies-assets` v1 zip (content-addressed, verify-all-then-add, never replaces, no sensitive looks); B-L2b folder pick by hashes. | small (D198) |
| D355 | What the readable export may contain about private things | **A (recommended):** never the private box (prayer, fitness, private records) or the money journal; notes and quotes included. **B:** also a separate *encrypted* private file, opened only with the recovery code. **C:** like A, and notes/quotes left out too (titles, dates, progress, ratings only). Replaces the privacy half of the early D285. | **OWNER CARD: privacy — answered A (owner card 2026-12-16 00:16 UTC)** |

## 7. Traceability
| Prompt clause / case | Section |
|---|---|
| Goodreads/MAL/Letterboxd/Steam subject to supported formats | §3.1, D350, AC6 |
| preview/dedupe/validation/manual mapping | §3.2, §3.3, AC1 |
| no retroactive reward flood, no invented past completion | §3.4, AC3 |
| portable backup/restore distinct from asset export; exact restore and private/finance recovery distinct | §1, §3.6, §3.7, AC7, AC8 |
| owner controls sensitive content and rights | §3.6, §3.7 (`rights`, `sensitive`), D355 |
| legacy import compatibility | §3.8, AC9 |
| versioned JSON + CSV, dates/ratings/progress | §3.6, AC2 |
| dry-run, owner-confirmed merge, rollback/undo, no credentials | §3.3, §3.5, AC2, AC7 |
| malformed/duplicate/missing, cross-save restore, large file, cancel, interrupted export, key recovery | AC1, AC2, AC4, AC7, AC8 |
| R1–R6 (D319) | R1 §3.3/§3.7/AC4; R2 §3.5/AC2; R3 §3.4/§3.5/AC5; R4 §3.2/AC1; R5 §3.5/AC5; R6 §3.2/§3.6/§3.10/AC7 |
| I11 (asset manifest consumer) | §3.7 |

## 8. Design check
One independent reviewer (fresh context, code on 7a2b7ce + kit prompt) 2026-12-15: 3 High, 5 Medium, 5 Low; all taken.
- H1 waking boss paid drops/kill for imported progress → drops and kill claimed without pay at wake; AC3 rewritten (§3.4).
- H2 readers of run records and raw titles were missed (encounters, story triggers, trophies, companions, recaps,
  achievements) → full reader inventory with call sites, no run records at import, `imported` flag on wake records (§3.4).
- H3 dormancy only in the hero could be lost via sync/"use online" → marker moved onto the title (Room + wire field,
  rule 7), derived waking, no hero record (§3.4, §3.8).
- M1 undo not crash-safe and left history → one Room transaction, nothing in history to leave (§3.5).
- M2 `SaveGate` doesn't block reward rounds → `EditGate` hold + epoch bump, single store (§3.5).
- M3 minute baselines drift with length changes → baseline in progress units (§3.4).
- M4 claims the code can't deliver (logged-minute reimport, save id, outbox creates, MAL via AniList) → corrected (§3.3, §3.6).
- M5 hero in the plan fingerprint; "fill empty fields" could unlock achievements → titles+logs fingerprint; option dropped.
- L1 hero size → no hero record; L2 Steam achievement calls → skipped for dormant titles, 0-minute refresh doesn't wake;
  L3 untouched hash only on owner-editable fields; L4 Private Notes excluded, `EncodeDefault(NEVER)`, date-less finishes,
  golden web row; L5 §2 inaccuracies fixed.
