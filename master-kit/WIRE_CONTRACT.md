# Wire contract, version 2 (P4-06, D125–D130; P7-04a, D530–D534)

How the phone, the web version, the Claude connector and the online profile (Supabase) talk about records. Written
down as **version 1** in P4-06; it describes what the code already does (B04b sync, P4-06 ID rules). The server side of
P4-06 is an additive migration that is **not deployed** (D85, rule 8): it goes live with the first real release.

**Version 2 (P7-04a, 2026-12-16, D531):** the hero row carries `heroFormat`, the phone writes the display row
`rpg/hero_view`, and §5 describes the server refusal drafted for the release. All three clients went to `WIRE = 2`
together; the server's `wireMin` stays 1 until the P7-13 release (rule-8 owner card, D281).

Version: `WIRE = 2` in `data/Ids.kt` (phone) and `web/ids.js` (web; the connector's `ids.ts` is an exact copy, checked
in CI). Shared golden cases: `test-fixtures/p4-06/ids-golden.json` (run by `IdsTest`, `scripts/ids-check.mjs` and the
server tests in `supabase/tests/p406-ids-db.test.mjs`).

## 1. Records

One table `records(user_id, kind, id text, data jsonb, deleted, rev, updated_by, updated_at)`, keyed by
`(user_id, kind, id)`. `rev` is a change number per profile (the sync cursor). Kinds:

| kind | id | data |
|---|---|---|
| `item` | title number (§2) | the title (`Item` fields; unknown fields kept in `extra` and sent back) |
| `log` | session number (§2) | the session (`LogEntry`; `itemId` = its title number; `opId` = the operation that made it) |
| `prefs` | `main` | settings |
| `rpg` | `hero` | the hero. **Only the phone writes it** (D130, rule 6); its `seed` is 64-bit and never passes through JavaScript. Envelope keys next to the hero's fields: `summary` and (version 2) `heroFormat`, a whole number parsed like `wireMin` (missing = 1). A client whose own hero format is lower, or that can't read the value, never replaces its hero with this one, never claims the writer role and never writes a hero (`reports/P7-04_design.md` §4.2) |
| `rpg` | `hero_view` | (version 2) the phone-only display row for the web and Claude: an allow-list built from the same hero snapshot (`cloud/HeroView.kt`): `v`, `heroGen`, `epoch`, `heroRev` (null, or the online rev of the hero row a view sent alone was built from), `heroFormat`, `heroClass`, `name`, `summary` (hobby-only numbers and tier names), `look` (`"own look"` or null), `bosses`, `zones`, `story`, `assets`. Every whole number beyond 2^53 is text. It counts only while `view.heroGen == head.heroGen`, `view.epoch == head.epoch` and it describes the reader's hero row: `view.heroRev == hero.rev` for a view sent alone, `view.rev > hero.rev` for one sent with its hero (same transaction); readers refuse any other shape (summary allow-list with types, zones `{from, zone}`, empty `story`/`assets` in v1); otherwise readers show the hero summary labelled "updating from your phone" (or "from an older app" with no view). Display only: nothing reads rewards, claims or money from it. Written with the hero in one atomic call (hero first), or alone, built from the hero row as read online, while it is the phone's last confirmed one |
| `status` | `phone` | the phone's status report (mode `put` only) |

Deleting writes a tombstone (`deleted = true`, data kept for recovery). A deleted title's sessions are deleted with it.

## 2. Title and session numbers (D125, D126)

- **Spelling:** plain ASCII digits, no leading zero, from 1 to 2^53 − 1 (9007199254740991, the largest whole number
  JavaScript holds exactly). Not numbers: `007`, `7.0`, `1e3`, `-7`, `+7`, ` 7`, `７`, `٣`, 2^53 and above.
- **A row is read only when** its id is such a number, a live row's own `data.id` (when present and not null) names the
  same number (as a JSON number or as the same digits), and a live session's `data.itemId` (when present and not null)
  is such a number. JSON null counts as absent. Everyone applies the same rule: phone `CloudRows.rowNumber`, web and
  connector `rowNumber` (`ids.js`), server trigger `records_check_ids`.
- **Set aside, never misread:** a row that fails the rule is not read as any title; the phone keeps its key in its
  unreadable list and fetches it again later, the web and Claude leave it out. It is never deleted or overwritten by a
  reader, and it never stops a sync or a "Use my online profile" (it stays online untouched).
- **Exact texts (closeout, correction 4):** the web and Claude judge a row by the server's own texts of `data->>'id'` and
  `data->>'itemId'` (selected next to `data`), never by the number JavaScript parsed (which may already be rounded); a
  row from the live channel is read again with those texts before it is shown. The phone reads the raw JSON text. The
  shared cases are `test-fixtures/p4-06/ids-golden.json` (`rawRow`, `spelling`); PostgreSQL keeps one printed form of
  each number (`7e0` → `7`, `70e-1` → `7.0`), and only that form is ever read.
- **What "set aside" covers (closeout, correction 3):** a live title or session with a safe number that fails the rule
  above, **and the sessions of such a title**. Nobody changes them online: not a pull, an outbox operation, an edit, a
  deletion (also of a session removed here or of the title deleted here), a demotion, a cascade, a recovery or a
  profile replacement. The server answers `aside` for any write onto one (section 3) and refuses a replacement whose
  save holds one of their keys (section 4). The phone keeps its own copy and any waiting change; a change of a set-aside
  title is sent once the row reads again. Rows under an old key spelling (`007`) are no title of any number and stay
  editable and deletable (D126).
- **A number taken by a set-aside row:** a title or session made on a phone and never sent, whose number belongs online
  to a set-aside row (or to a tombstone the phone never knew), pauses syncing for your choice (D44). A row whose key the
  phone already knows online (fingerprint, base or change number) is its own and never pauses.
- **Kind and key (server trigger):** an existing title or session row can't change its `kind` or `id`, nor its `data.id`
  or `data.itemId` so that it disagrees; old rows stay as they are.
- **Server:** a new title/session row must have a safe number; on a new row, and on an edit that changes `data.id` or
  `data.itemId`, those fields must agree as above. Rows that already exist in an old spelling keep working (edit,
  delete, restore) as long as an edit leaves those fields alone. A refusal raises an error, so the whole call writes
  nothing (no partial write; per-row `invalid` answers are deferred, DEFERRED.md).
- **Bands** (who makes which numbers; existing numbers are never changed, D125):

| band | range | made by |
|---|---|---|
| phone | 1 … 10^14 − 1 | the phone: Room ids given out explicitly by `Repository` with `Ids.phoneNext` (floor kept per table as `sqlite_sequence` rows `p406_phone_items/logs`; set up inside the same transaction as the first new number after updating, from the table, its sequence and every phone-band number the saved sync state knows online, deleted ones included, so a cold start is covered; a sync state file that is there but can't be read, or a SQLite sequence already past 10^14, starts a fresh 10^9 block; raised again when numbers are reserved after a recovery or replacement); after a recovery or replacement new numbers continue in a block of 10^9 above every phone number online (D43), never reaching 10^14 (`Ids.phoneBlock`; otherwise "numbers used up", nothing changed) |
| legacy web | 10^14 … 2^52 − 1 | old web/Claude numbers (time-based); kept as they are, no new ones |
| web | 2^52 … 2^53 − 1 | web and Claude: 52 random bits from a secure source (`newWebId`) |

  A phone that already holds web-band rows still numbers its own new rows in the phone band (a SQLite sequence raised
  by a pulled web row is ignored).

## 3. Writes (`hobbies_write`)

`p_writes: [{kind, id, mode, data, base, base_rev}]`, plus `p_atomic`, `p_op_id`, `p_op_hash`, `p_epoch`, `p_device`,
`p_source`, `p_hero_gen`. Modes: `replace` (compare-and-set on `base_rev`; null = must not exist), `merge` (only fields
that differ from `base`), `create` (must not exist; an identical row counts as done), `delete` (tombstone), `put`
(status report only). `p_atomic` true: all or nothing (a progress operation is title + session).

**Operation id:** `<source>:<uuid>` with a hash of the request's intent. Applied at most once per save history; the same
id with another hash is refused (`mismatch`); a repeat gets the stored answer (`duplicate`); a repeat after the profile
was replaced is `duplicate` when its session is in the current history, else `stale`. A call that is refused or not
applied (atomic) stores nothing for the id.

**Answer:** `{status, results: [{kind, id, status, rev, deleted, data}], head, heroGen}`. Statuses: `applied`,
`partial`, `duplicate`, `mismatch`, `stale`, `conflict`, `deleted`, `epoch`, `not_writer`, `invalid`, and (closeout)
`aside`: the row, or the title of the session, is set aside (section 2); nothing was written. A `create` onto any
existing row is never `aside` but `conflict` (a clash, below). In an atomic call the overall status is the first
refusal in alphabetical order, so a client reads the per-row statuses to know which row was refused (the phone does).

**Head before every write (closeout, correction 5):** the web asks `hobbies_head` right before each write and writes
nothing until a head answer has arrived and its `wireMin` allows it (a failed head blocks, a rising `wireMin` blocks at
once); an old server without the field counts as version 1. The phone checks it at the start of each sync.

**Create clash (D127):** a `create` of a title or session answered `conflict` or `deleted` *with a `rev`* means the
number is taken (by another record or a tombstone): nothing was written. The web and Claude try again with fresh
numbers, at most 3 times in all, then say "couldn't save, nothing changed". The web uses a fresh operation id for each
try. **D127 note (owner, 2026-12-09):** the Claude connector keeps the caller's `operation_id` for its tries, because
Claude may repeat that id later and must then get `duplicate`, not a second session; this is safe because a clashing
atomic call stores nothing for the id, and the intent hash contains no record numbers. The phone numbers above every
phone-band number it has seen online (tombstones included) and in its own band, so its own new numbers don't meet
existing records; if one still does (a phone that never saw the tombstone), sync pauses for your choice (D44).

## 4. Reads

`records` by change number (`rev > cursor`, pages), `hobbies_head`, and single rows. Restore/replace: `hobbies_restore_stage`
+ `hobbies_restore_commit` (whole profile, atomic, checked against the expected change number and row count; one
unsafe number refuses the whole commit; closeout: a save holding the key of a set-aside row is answered `aside`, and
nothing is replaced or recorded). Hero ownership: `hobbies_claim_hero` (generation number).

## 5. Head and version (D129)

`hobbies_head` answers `rev, epoch, heroWriter, heroGen, items, logs, hero` (hero without seed/claims) and, since
P4-06, `wire` (the contract version the server speaks) and `wireMin` (the oldest client version that may still write),
from the one-row table `hobbies_wire` (not writable by users).

- Missing or null `wireMin` = 1 (a server before P4-06). A whole number or its digits = that version. Anything else
  is treated as "newer than me" (stop writing).
- When `wireMin` is above a client's `WIRE`: the client **sends nothing** (no operation, edit, hero, status, first
  upload, replace or recover) and shows "update the app to keep syncing; nothing was sent". **Reading keeps working**:
  the phone still pulls (rows it can't read are set aside as always), the web still shows the profile, Claude can still
  read. The waiting phone operations stay in its outbox and are sent once, after an update or when `wireMin` drops.
- Server-side refusal of old writers (version 2, drafted in P7-04b, proven on staging only, live only at P7-13 by a
  rule-8 owner card, D281): `wireMin` 2 stops older phones, web pages and connectors from writing or recovering until
  updated; `hobbies_write` and the profile-replace commit answer `invalid` to an `id = 'hero'` write whose
  `heroFormat` is lower than, or missing against, the stored one. Until then the clients' own checks are the fence.

## 6. New kinds of records (D128, from P4-07 on)

Text ids, never numbers. Kinds: `run`, `enc`, `rwd`, `ent`, `ast`, `job`, `imp`, and (P4-09b, D136) the financial
journal's `apr`, `fint`, `fatt`, `frec`: minted only, and only inside the separate journal database (never in a sync row,
save or backup), so adding them changed nothing on the wire (`WIRE` stayed 1 until P7-04a).
- Derived: `<kind>:<part>[:<part>…]`, parts are whole numbers ≥ 0 or `[a-z0-9-]{1,64}`; a part made only of digits has
  no leading zero (`run:7`, never `run:007`). Same sources give the same id (a retry or replay pays once).
- Minted: `<kind>_<32 lowercase hex>` (128 random bits), stored before first use.
Existing reward/claim spellings (`drop:…`, `kill:…`, …) stay exactly as they are (D125).

## 7. Changing this contract

A change that an older client could misread raises `WIRE` and, once every client has it, `wireMin`. Raising `wireMin`
on the live profile is a server change: only with the owner's approval (rule 8).
