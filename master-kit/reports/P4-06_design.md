# P4-06 Stable IDs and operation contracts: design for owner approval

**Status:** PROPOSED 2026-12-09, for the owner's decision card (RISKY design, rule 19 owner stop). Nothing below is built yet.

RISKY (gate G04, stage "ID/wire/writer options and read-only inventory"). Branch `claude/project-thread-r48ifu` from integration `22fd8bf` (P4-05 merged, PR #6). Kit prompt `prompts/P4-06.md` and 9 supporting kit files read through the Drive connector, every SHA-256 equal to `v1.1/MANIFEST.tsv`. Trace: A03, A04, DEF-01, I11, C01/C08/C11, B26/B32/B34/B45/B47 (no primary original cases; those cases belong to P4-14, P5-13, P5-14, P7-04, P7-05, P7-06, P7-08).

## 1. Read-only inventory (what exists today)
| Record | ID today | Who makes it | Safe? |
|---|---|---|---|
| Title (`items.id`) | integer, Room AUTOINCREMENT | phone: 1, 2, 3 … (never reused, also not after a restore: the counter is never lowered); after "use online" the next block of 10^9 above every online phone id (D43) | yes on the phone |
| Title / session made on the web or by Claude | integer `Date.now() × 1000 + random(0–999)` ≈ 1.8 × 10^15 (above 10^14, `WEB_IDS`) | web `app.js newId`, connector `index.ts newId` | **gap 1:** two makes in the same millisecond collide 1 in 1,000; the clash is refused by the server (never overwritten) but the +1 then fails five times and says "too many changes" or "deleted" |
| Session (`logs.id`) | same as titles | same | same |
| Operation id | text `<source>:<uuid>` (phone, web, Claude) | everyone | yes (random 122 bits) |
| Reward / claim ids | text from stable sources: `drop:<title>:<n>`, `kill:<title>[:r<run>]`, `chest:<log>`, `crit:`, `lucky:`, `quest:<day>`, `golden:<week>`, `raid:<monday>`, `ach:`, `level:`, `legacy:` … | phone only (hero writer) | yes; they point at title/log numbers, so those must never change (rule 4) |
| Run record | text `<title>:<finishedAt>` | phone | yes |
| Online row key | (`user`, `kind`, `id` text) | server | **gap 2:** the phone reads a row id with `toLongOrNull`, so `"007"` and `"7"` both become title 7, and a number above 2^53 (which the web can't hold exactly) is accepted; a few sync paths use `toLong()` and would stop the whole sync on a bad id instead of setting that row aside |
| Server | accepts any text id for titles and sessions | `hobbies_apply` (B04b, not deployed: D85) | **gap 3:** no check that the id is a safe whole number or equals the row's own `id` field |
| Wire version | none | — | **gap 4:** no way for a newer server to tell an older client "update first" |

Already proven earlier and kept: title + session + operation record + outbox entry in one Room transaction (B04a/B04b), operation ids applied once with a request hash, tombstones kept forever (D40), D44 pause instead of partial sends, stale save histories never acknowledged, phone-only hero writer with a server-side writer claim (D37), profile isolation by row-level security (B04b tests).

## 2. Proposed decisions (D125–D130)

**D125 Old IDs are their own mapping.** Every existing title, session, operation, reward/claim, run and online row id keeps its exact spelling forever. The "legacy mapping" is identity, written down as a versioned ID registry (`data/Ids.kt`, mirrored for web and Claude) with golden cases. No re-key, no migration, no Room or backup format change.

**D126 One safe spelling for title and session numbers.** A whole number from 1 to 9,007,199,254,740,991 (the largest the web can hold exactly), written as plain digits (no sign, leading zero, decimal point or exponent); the online row id must equal the row's own `id`. Phone, web, Claude and the server refuse anything else: the row is set aside as unreadable (kept, counted, retried, never rounded, never stops the sync). Number bands, each disjoint: phone 1 to 10^14 − 1 (a D43 block that would reach 10^14 is refused and syncing pauses with a note); existing web/Claude numbers 10^14 to 2^52 − 1 stay readable; **new** web/Claude numbers are random in 2^52 to 2^53 − 1 (52 random bits from the browser's secure random), which can't meet any existing number.

**D127 A clash on create is retried, never merged.** When the web or Claude creates a title or session and the server already has a different record (or a deleted one) under that number, nothing is written; it tries again with a fresh number and a fresh operation id (the first one was never applied, so nothing counts twice), at most 3 times, then says honestly "couldn't save, nothing changed".

**D128 New kinds of records get text IDs (used from P4-07 on).** Never numbers on the wire or in files. Two families: *derived* ids `<kind>:<part>[:<part>…]` built from stable sources (title/log numbers, run number, rule version, ordinal), so a retry, restore or replay gives the same id and pays once; *minted* ids `<kind>_<32 hex>` (128 random bits) for records without a stable source (asset, generation job, import row), made once and stored before first use. Kinds registered now: `run`, `enc` (encounter), `rwd` (reward event), `ent` (entitlement), `ast` (asset), `job`, `imp`. Parts are plain numbers or `[a-z0-9-]`. Existing reward spellings stay as they are (D125). IDs are never compared across save histories (a restored other save is another history).

**D129 Wire contract version 1.** The current row/operation contract (kinds, id spellings, modes create/replace/merge/delete/put, operation id + hash, statuses) is written down as wire version 1 (`master-kit/WIRE_CONTRACT.md`). The server's head answer gains `wire` and `wireMin` (a new migration file, **not deployed**: D85 order unchanged, rule 8). Phone, web and Claude stop writing (reads keep working, plain note "update the app to keep syncing") when `wireMin` is above their version; a missing field means 1. The server-side refusal of old writers is designed for the first real bump (strict step), not needed at version 1.

**D130 One writer, merge trigger written down.** The phone stays the only writer of the hero (D21/D37, rule 6); web and Claude keep read-only hero views. Operation-level hero merge is **not** enabled. P7-04 must revisit it only if a trigger happens: the owner wants a hero-changing action off the phone (spend gold, equip, claim) or regularly uses two phones on one profile. Title/session progress keeps the B04b operation contract (ids + compare-and-set), unchanged.

## 3. What changes (bounded)
- Phone: `data/Ids.kt` (registry, safe parser, D128 generators); every sync read of a row id goes through the safe parser; D43 band guard. No Room, backup, reward or UI change.
- Web + Claude connector: shared `ids.js` / `ids.ts` (exact copy, checked in CI like `syncwrite`), new-band random ids, retry on create clash, wire check.
- Server: one new **undeployed** migration (`supabase/migrations/…_p406_ids_wire.sql`): trigger refusing unsafe title/session ids in the same transaction (no partial write), head answers `wire`/`wireMin`. Tested only on the throwaway CI database.
- Docs: `WIRE_CONTRACT.md`, DECISIONS, GATES row for G04 (stays OPEN), report.

## 4. Proof planned (after approval; failing-first)
- Shared golden cases `test-fixtures/p4-06/ids-golden.json` run on phone, web, connector and SQL: safe/unsafe spellings, bands, aliases ("007", "7.0", "1e3", 2^53), D128 spellings.
- Concurrent create / retry / delete on the throwaway database: forced number clash on create (retried with a fresh id, nothing overwritten, counted once), same operation sent twice (once), delete racing a create (tombstone wins, nothing resurrected).
- Restore across histories: older backup restored → new numbers still above every number this phone ever used; another save's history never acknowledged; reward ids unchanged.
- Legacy mapping: pre-kit fixtures (Room v2 / backup v2 synthetic saves) migrate with every title, session and claim id byte-identical.
- JS numeric safety: every id produced by every client ≤ 2^53 − 1; unsafe ids refused on read and by the server; hero JSON never parsed in JavaScript (rule 6 test stays).
- D44 pause and exact rollback: existing B04b tests rerun, plus an alias clash ("7" vs "007") pausing instead of merging.
- Old/new client fixtures: head without `wire` (old server) works; `wireMin` 2 makes phone, web and Claude read-only with no write sent.
- Targeted emulator run with the core set (install, update over Hobbies Test 262, startup, +1, backup/restore round trip) plus an ID hook.

## 5. Risks
- Medium-low: the phone's sync read path changes (safe parser). Mitigation: same results for every id the app has ever made (golden + migration fixtures); bad rows are set aside instead of stopping sync.
- Server changes stay undeployed until the first release (D85); the live connector and production app are untouched.
- Not covered now (honest): real two-phone use and live server behaviour (P7-04, P7-12 final gate).
