# P7-04 design: hero sync architecture decision (options and recommendation)

**Status:** DESIGN (paper only), written 2026-12-15 by the thread "Plan online hero sync (P7-04)". It deepens the P7-04
part of the early design [`P7-04-06_design.md`](P7-04-06_design.md) (that file stays valid for P7-05/P7-06; where the two
differ for P7-04, this file wins). No code, no Supabase change, no spending. Small picks made by Claude under D198;
privacy pick D279 is an owner card. Build NOT AUTHORIZED: needs P6-12 integrated, D279/D280 answered and its own GO.
**Gates:** G04 (writer revisit), G09 (privacy before any sync exposure), G25 (staging, no live deployment). All stay OPEN.
**Contracts:** C01, C04, C08, C10, C11. **I-rows:** I10, I11. **Case:** B45-T03.
**Design criteria:** the recurring-findings checklist R1–R6 (`master-kit/INDEPENDENT_REVIEW.md`, D319).
**D-numbers:** inside the reserved block D277–D281 (no new numbers).

## 1. Goal
Choose the end-state hero sync architecture before the web and Claude get the fantasy side (P7-05/P7-06), and close the
structural cause of the most frequent review finding (R1 "older data wins", about ten batches so far) for the hero, so
that later batches stop finding it one section at a time.

## 2. What the code does today (checked on `integration` 33a0de5)
- **One writer.** The server keeps `sync_heads.hero_writer` + `hero_gen`; a hero write from another device or an older
  generation gets `not_writer` (`b04b_reliable_sync.sql:311-313`, live version `p406_ids_wire.sql:202-203`); a
  class-less hero never replaces one with a class (`p406_ids_wire.sql:206-207`). The first hero write claims the writer
  role and raises `hero_gen` in the same call (`p406:278-279`); "Replace my online profile" raises it and changes the
  epoch (`p406:376`). The phone claims writing on recovery (`SyncEngine.kt:1141`, `hobbies_claim_hero`). Every row gets
  its `rev` from one per-profile counter under the head lock (`b04b:129-139`), so rows written later in one call get a
  higher `rev`.
- **Push.** The writer phone sends the whole hero (`replace`, CAS on `base_rev`) when its fingerprint changed
  (`SyncEngine.kt:764-765`, `pushHero` 835; one conflict retry patches one `base_rev`, 843-847). The row is
  `RpgStore.cloudJson` (`RpgStore.kt:822`): the full `RpgState` without ledger and `pending` (D141), plus a `summary`.
- **Pull.** Only when another device is the writer is the online hero applied, whole, through
  `HeroBook.replaceFromCloud` (`HeroBook.kt:203-232`), after a checked local copy. What it keeps from the phone
  (`HeroBook.kt:225`): **only** `vault`, `identity` (`Identity.forReplace` + anchor reservation), `stable` through
  `Companions.forReplace` and `wardrobe` through `Wardrobe.forReplace`; the ledger starts again from a "recovery"
  checkpoint (D141); **every other field comes from online** (`claimed`, gold, perks, `pending`, `recentSurprises`,
  `stash`, `surprisesFrom`, `log` …). Claims and gold come from online; a few phone-kept parts inside `stable` and
  `wardrobe` are listed as declared exceptions in §4.1. Each of the four kept sections was added by a different batch (P5-03b, P5-04a/b, P5-05a, P5-08a ChatGPT F02). After a recovery the
  read-back check compares the whole hero row except `summary` (`SyncEngine.kt:1195-1199`).
- **Dead merge path.** `RpgStore.applyRemote` → `RewardRound.mergeRemote` (`RpgStore.kt:850`, `RewardRound.kt:115`)
  starts from `remote.copy(...)` and unites `claimed` while taking online gold: mixed sources (R1 + R3). It has **no
  production caller**; only the debug hooks (`P504aHooks.kt:100`, `P505aHooks.kt:110`, smoke sections using them) and
  about ten unit-test files call it, yet P5-04a, P5-05a, P5-06 and P5-08a each extended it.
- **No hero format number.** The online hero has no version of its own (WIRE is 1, `Ids.kt:28`; backup format 23,
  `BackupFormat.kt:136`); the cloud decoder ignores unknown keys (`RpgStore.kt:52`, used at 864/868). An app that doesn't
  know a newer section and becomes the writer would decode the newer hero, drop that section and upload the shorter hero
  (R1 + R4). In practice no such client reaches a real profile yet (Hobbies Test has no online profile; production 1.0.77
  predates B04b), so this is closed now, before the first B04b release.
- **Readers.** Web reads the hero through `hobbies_head` and the pulled `rpg/hero` row: `stable.zones` (time-zone history
  used by the day rules, `profile.js:143`, `dayrules.js:38`) and summary words (`profile.js:142-150`); the connector's
  `get_hero` returns `summary`, `name`, `perks` (`hobbies-mcp/index.ts:433-436`) and reads `stable.zones` too (:411).
  `hobbies_head` (live: `p406:414-433`) returns the hero minus `seed`, `claimed`, `stable`, `log`: a **deny-list**, so
  each new section (identity, wardrobe, future cards) is exposed by default.
- **Known privacy note.** DEFERRED (P5-05a r2, line 594): the online hero lists gear-look job ids, and
  `wardrobe.shown[LOOK]` may point to a fitness look (`Wardrobe.kt:347-348`, D202). Today only the owner's own login
  reads them; it becomes a C04 question as soon as web/Claude show more of the hero.

## 3. Options

### 3.1 Writer model (D277)
| Option | What | R1 older wins | R2 crash | R3 paid twice | R4 loose import | R5 IDs | R6 privacy | Cost |
|---|---|---|---|---|---|---|---|---|
| **W1 One writer, whole hero (today), hardened** | Phone stays the only writer; on handover the online hero replaces the local one through a declared per-section contract that encodes today's rules (§4.1) plus a format gate (§4.2) | closed structurally (contract + guard test + gate) | unchanged (HeroBook atomic + kept copy) | claims, gold and stamps from one source except the declared §4.1 exceptions; rewards derived on one device | gate refuses unknown/newer heroes | no change | allow-list view (§4.3) | small, phone only |
| W2 One writer + online event stream | Phone also uploads every reward event; readers replay | as W1 + replay order | two rows to keep in step | a second ledger copy to keep equal | new parser on 3 clients | new ids online | ledger online breaks D141 | large |
| W3 Operation-level merge (several writers) | Web/Claude/second phone may spend gold, equip, claim | conflicts by design | cross-device transactions | **double spend across devices** | op parser on 3 clients | new op ids | more writers see more | very large; only on a D130 trigger |
| W4 Server-computed hero | An Edge function derives the hero from logs | server and phone can disagree | n/a | reward rules duplicated in TypeScript | n/a | 64-bit `seed` through JS (rule 6) | all logic online | very large; breaks rule 6 |

**Pick (D277, D198): W1.** Neither D130 trigger has happened (no hero action wanted off the phone; one phone). W3 stays
the documented path if a trigger fires. Titles and sessions keep the B04b CAS contract unchanged.

### 3.2 How web and Claude read the hero (D278)
| Option | What | Verdict |
|---|---|---|
| V1 Read `rpg/hero` / head hero (today) | JS reads the full hero | exposes every section; no freshness signal |
| V2 Server projection (`hobbies_head` deny-list) | server strips some keys | leaks every future section by default; a live server change per section |
| **V3 Phone-written allow-list row `rpg/hero_view`** | the phone builds a small versioned display row; readers read only it | new sections hidden until listed; no server change needed to start; freshness checkable |

**Pick (D278, D198): V3**, with the rules of §4.3. Until a view exists (older phone), readers fall back to the hero row's
§4.3 fallback keys, read-only, labelled "from an older app".

## 4. Recommended design (W1 + V3)

### 4.1 Hero section contract (the structural R1 fix)
One table `HeroSections` (phone, pure Kotlin) names, for **every** field of `RpgState` and `StableRewards`, what happens
when an online hero replaces this phone's (writer handover, profile recovery) and whether it may be shown online. It
encodes **today's `replaceFromCloud` exactly**, not the dead merge path:

| Policy | Meaning | Fields today | Sent online? |
|---|---|---|---|
| `ONLINE` | the online writer's value replaces this phone's | every field not listed below, incl. `claimed`, gold, perks, `recentSurprises`, `stash`, `surprisesFrom`, `log`, and every `stable` field except the companion fields | yes |
| `ONLINE` (not sent) | taken as the online copy has it (absent = empty) | `pending` | no (`RpgStore.kt:825`) |
| `RESET` | starts again from a checkpoint | `ledger` (D141, "recovery" checkpoint, full old hero in the checked kept copy) | no |
| `PHONE` | never taken from online | `vault` | no |
| `CUSTOM(fn)` | an existing checked rule | `identity` (`Identity.forReplace` + anchor), `wardrobe` (`Wardrobe.forReplace`), `stable.companions`/`companionsFrom`/`giftsFrom` (`Companions.forReplace`) | yes |

- **One-source list** (asserted exactly by the test): from online, as one set: `claimed`, `gold`, `goldEarned`, `shards`,
  `perks`, `surprisesFrom`, `recentSurprises`, `stash` and every `stable` field except the companion fields.
  **Declared exceptions**, each safe in the "pay less, never twice" direction: `stable.companions` + `companionsFrom`
  (phone's kept while active, P5-08a ChatGPT F02/F05), `giftsFrom` (online, or 0 when the online companions fail the
  check, `Companions.kt:349-361`), `wardrobe.from` (earliest non-zero), `wardrobe.earned` (union), `wardrobe.rebuys`
  (larger count), `wardrobe.looks` (append-only, READY preferred per key), `wardrobe.v` and `peak` (larger), `shown`/`bases` (phone's key
  wins), `buy` (cleared), the whole phone wardrobe kept when the online one is empty or another hero's (display only;
  looks once per trigger key), `identity` (`forReplace`). Any new exception or policy change is its
  own rule-5 change with a "from" timestamp and an owner-visible decision, never a side effect.
- `replaceFromCloud` applies the table instead of its hand-written chain; `cloudJson` uses the same table for what goes
  online. Both stay byte-identical apart from the new envelope key `heroFormat` (§4.2), the only key outside the golden
  equality: golden tests old vs new on one generated hero per backup format 15–23 (made by
  the existing test builders, listed in the batch report) plus the `b04b`/`p4-06` fixtures.
- **Guard test:** a JVM test walks the serializer descriptors of `RpgState` / `StableRewards` and compares them with a
  committed snapshot (`HeroSections` field list + `HERO_FORMAT`). An unclassified field, or a changed field list without
  a `HERO_FORMAT` raise, fails. `HERO_FORMAT` also rises when an existing field's meaning or encoding changes (reviewer
  checklist item). Every later save batch (P5-09 … P7-08) classifies its new section in the same commit.
- **Retire the dead path:** `applyRemote` and `mergeRemote` leave `app/src/main`; so do `Identity/Wardrobe/Companions/
  Encounters.forMerge` once orphaned. Their unit tests move to `replaceFromCloud` with assertions at least as strict
  (never deleted or weakened, rule 2); the P5-04a/P5-05a debug hooks and their `smoke.sh` lines switch to the replace
  path. A static check fails if `mergeRemote`/`applyRemote` reappear in `app/src/main`.

### 4.2 Hero format gate (R1 + R4)
- The online hero envelope gets `heroFormat` **next to `summary`, not inside `RpgState`** (so no backup format change),
  from its own constant `HERO_FORMAT` (starts at 1, rises only when the hero field list changes; F9).
- Reading an online hero, a phone treats a `heroFormat` that is higher than its own, or malformed, as **newer than me**:
  it shows the online hero's summary read-only, never replaces its own hero with it, never claims the writer role and
  never uploads a hero ("Update Hobbies to take over this hero"). The hero key goes into the existing `unreadable` list
  (read again each sync, `SyncEngine.kt:328/434`). A gated recovery adopts titles and sessions, skips the hero step of the
  read-back check, adopts with `heroElsewhere = true` and does not claim.
- A **missing** `heroFormat` means `HERO_FORMAT` 1 (P7-04a's field list). A missing or **lower** `heroFormat` is replaced
  through the contract exactly as today: the online hero wins whole (except the `PHONE`/`CUSTOM` rules) and this phone's
  full hero is in the checked kept copy first. No other section is kept from the phone: empty sections are left out of
  the JSON (`EncodeDefault.NEVER`, `RpgModel.kt:143-148`, `StableRewards`), so "missing" can't be told from "emptied by the
  writer", and keeping it would bring back pruned data and mix stamps with online claims (R1 + R3). Older writers are
  fenced off by the belt below instead.
- The gate is durable: a phone that met a newer hero stores `heroNewer` in its sync state (cleared only by an app update
  that knows the format, or by a newer-format check passing). `pushHero`, `heroLost`'s replace and "Replace my online
  profile" refuse while it is set, and `pushEdits` leaves out the hero and view (titles, sessions and settings keep
  syncing). An in-place downgrade of the writer phone itself is fenced by the server `heroFormat` check (D281) and
  Android's version-downgrade refusal, not by this flag. The three replace paths are named in the tests: pull
  (`SyncEngine.kt:434`), `heroLost` (:828), recovery (:1121).
- Read-back after recovery (`compare()`, `SyncEngine.kt:1195-1199`) checks `heroFormat` equality on its own, then compares
  the rest without `summary` and `heroFormat`.
- **Belt for older clients** (none exist in the field, §2): `WIRE` becomes 2 in **all three clients together** (phone
  `data/Ids.kt:28`, web `web/ids.js:6`, connector `hobbies-mcp/ids.ts`, kept equal by CI), and `WIRE_CONTRACT.md` goes
  to version 2: §1 gets the row `rpg | hero_view | phone-only display row`, the hero envelope gets `heroFormat` (whole
  number, parsed like `wireMin`), §5 describes the server refusal. The shared golden
  `test-fixtures/p4-06/ids-golden.json` moves its blocked row to `wireMin` 3 (a `2 → not blocked` row added) and
  `scripts/ids-check.mjs` expects 2; no case removed (rule 2). Raising the server's `wireMin` to 2 at release (older
  phones, web pages and connectors then neither write nor recover until updated) and a `deploy-later` server check that
  answers `invalid` to an `id = 'hero'` write (in `hobbies_write` and in the profile-replace commit) whose `heroFormat` is lower than, or missing against, the stored one are
  drafted and proven on staging; going live is a rule-8 owner card in the P7-13 deploy order (D281).

### 4.3 `rpg/hero_view` (display row)
- Built on the phone from an **allow-list** in `HeroSections`: name, class, level, hobby XP, gold, house/gear tier names,
  title, sticker/card counts, boss summaries, the shown look as a neutral id (a private/fitness look becomes "own look"),
  story/canon ids already unlocked, asset ids + checksums of non-private pictures (I11), and `zones` (the time-zone
  history the day rules need; listed on the D279 card). Never: `seed`, `claimed`, ledger, vault, private XP, prayer/gym
  fields, private cosmetics, fitness stage, gear-look job ids. Every integer that can exceed 2^53 is a string. `v` = view
  version.
- Built from the **same snapshot** as the hero (`heroCloudExact`). The view has its own `base_rev` and its own sent
  fingerprint that includes `heroGen` and `epoch`.
- **Writes:** when the hero changed, hero + view go in one `atomic` call (hero first, so the view's `rev` is higher). When
  only the view is out of date (new `heroGen` after the first write or after "Replace my online profile", new epoch,
  new view version), a **view-only** write is sent, but only while the hero's last acknowledged fingerprint equals the
  current hero. If the answer shows only the view refused (`invalid`), the hero is sent again alone (the hero is what
  counts) and a note is kept. On `conflict`, both rows are read again and both `base_rev`s patched before the retry; a
  lost answer after an applied write therefore converges on the next try. `adopt()` records fingerprints per id
  (`rpg:hero`, `rpg:hero_view`), not one value for every `rpg` key (today `SyncEngine.kt:1218`).
- **Freshness rule for readers (R1):** the view counts only if `view.rev > hero.rev`, `view.heroGen == head.heroGen` and
  `view.epoch == head.epoch`. Otherwise readers show the hero summary labelled "updating from your phone" (or "from an
  older app" when no view exists), never stale view numbers and never nothing. Readers need only the hero row's `rev`.
  Since `rev` comes from one per-profile counter, an interleaved read can only give "updating", never a false "fresh".
- Nothing reads rewards, claims or money from the view (R3): display only, on every client.
- The deploy-later migration narrows `hobbies_head`'s `hero` to the allow-list summary keys **plus `heroClass` and
  `name`**, which the phone's recovery preview line needs (`CloudSync.kt:271-277`, used at `SyncEngine.kt:953`).
- **What readers take from the hero row:** only its `rev`, its `summary` minus `wornLook`, `name`, and `stable.zones`
  (fallback while the view isn't fresh); `perks` and everything else come from a fresh view only. The connector never
  returns `wornLook` or look ids to Claude; the AC9
  test covers the fallback output too.

### 4.4 Writer handover and restore (R1, R2, R3)
- Handover stays B04b: the old writer learns `not_writer`, keeps unsent hero changes in a recovery copy (`heroLost`),
  shows the online hero. The new writer takes the online hero through the contract (claims and gold together), so
  nothing paid online is paid again and nothing it never received is marked paid.
- A restore on the writer phone (D142 mark) re-sends the hero with a new view in the same call.
- "Replace my online profile" (new epoch, new `heroGen`): the view-only write above refreshes the view on the next sync.
- Two active phones on one profile: stays the D44 pause (safe direction); a D130 trigger watch, not built.

### 4.5 Staging and server (D280, D281)
- Proof on an isolated staging Supabase project with synthetic profiles and in the disposable DB job. The staging-only
  Hobbies Test variant **has an online profile**, an exception to root rule 3 that the D280 card states; it refuses the
  live project ref. Old phone 1.0.77 is replayed from recorded request shapes.
- Server drafts (`deploy-later`, proven on staging only): per-row `invalid` verdicts (DEFERRED P4-06 r1), the
  `heroFormat` write check, the narrowed `hobbies_head`. Nothing goes live before P7-13 (D85, rule 8, D281).
- DEFERRED P4-06 rows: "two active phones same number" and "create applied, answer lost, deleted elsewhere" stay D44
  pauses (safe); "replace refused for a set-aside +1" stays (unreachable with floors). Each gets its disposition line.
- I11 asset upload/delete/size cap (early design §3 Manifests) belongs to **P7-06** (first reader of the pictures);
  P7-04 lists asset ids + checksums only.

## 5. Build split and risk
| Part | What | Risk (D144) | Review | Owner stop |
|---|---|---|---|---|
| P7-04a | `HeroSections` contract + guard test + golden equality, `heroFormat` gate + `WIRE` 2, retire the merge path (tests moved), `hero_view` producer, writes and retries, freshness rule | LOW-RISK: no backup format change (`heroFormat` is an envelope key), no migration. The kit's RISKY label maps to LOW-RISK by D144's definition, as in the owner-merged plan (PR #60) | 2 internal + 1 ChatGPT (sync, rule 19), two rounds (D199) | D279 |
| P7-04b | Staging-only Hobbies Test variant, staging project, old/new matrix, server drafts (undeployed) | LOW-RISK: the drafts are function-only SQL with no data migration (D144) and are never deployed here; the early design's "server migration → RISKY" applies to their live deploy at P7-13 (rule-8 card); build-setup part owner-merged | 2 internal + the same ChatGPT pack | D280 card; G25 |
Runs alone against other hero-format batches (shared save contract, rule 18); 04a first, 04b on top.

## 6. Acceptance criteria (each tied to R1–R6)
**P7-04a**
1. **R1** Guard test fails on an unclassified field and on a field-list change without a `HERO_FORMAT` raise (failing first).
2. **R1/R3** Golden: new `replaceFromCloud` and `cloudJson` byte-equal to the old ones (apart from `heroFormat`) on one
   hero per format 15–23 and the existing fixtures; the one-source list and the declared exceptions hold exactly; the
   recovery read-back passes with `heroFormat` present.
3. **R1/R4** Newer or malformed `heroFormat` → shown, never replaced, claimed or uploaded on all three replace paths,
   recovery adopts without the hero, `heroNewer` survives restarts and blocks pushes even when `heroWriter == device`;
   missing or lower → replaced through the contract exactly as today, nothing extra kept (unit tests).
4. **R1** Freshness: view older than hero, other `heroGen` (first write, profile replace), other `epoch`, no view →
   readers show the labelled summary, never stale numbers or nothing; view-only refresh converges (disposable DB, 20
   interleavings incl. lost answer after apply and retry).
5. **R2** Kill between snapshot and write, refused view, conflict on both rows: hero sent, view converges, no half state.
6. **R3** Handover + restore + retry: zero extra payouts and nothing marked paid that was never received (P4-07
   invariants, `claimed` and gold from one source).
7. **R4** Readers refuse unknown `v`, missing required fields and numbers beyond 2^53 as numbers; strict string-exact
   read-back of `hero_view` over 20 chunk patterns.
8. **R5** No id re-keyed; `scripts/ids-check.mjs` green; fixed row id `hero_view` passes the writer gate.
9. **R6 / C04** `hero_view` equals a recomputation with no private input (private look → "own look"; no seed, claimed,
   ledger, job ids); privacy guard on every commit; G09 re-approval recorded before any reader ships.
10. `mergeRemote`/`applyRemote` absent from `app/src/main`; moved tests at least as strict; no web/connector write to
    `rpg/*` (static checks).
11. Writer disposition recorded with both D130 triggers checked; no second hero writer in code.
12. Targeted emulator section `[smoke-only:P7-04]` (hook builds hero + view from the fixture hero: allow-list,
    `heroFormat`, refuse path) + core set; updated P5-04a/P5-05a smoke lines.

**P7-04b**
13. B45-T03 on staging: concurrency, conflict, remote delete, lost connection, no cross-profile access, stale backup.
14. C10 old/new matrix (1.0.77 replay / new phone × old/new web × old/new connector × pre-migration / additive / strict)
    passes in the disposable DB and on staging; `heroFormat` server check (hero only) and `wireMin` 2 proven there
    (web and connector at WIRE 2 keep writing); the narrowed head still gives the recovery preview line.
15. Staging variant refuses the live project ref; synthetic data only; no live deploy (CI hook + report); B04b real-save
    blocker still OPEN; DEFERRED dispositions recorded.

## 7. Decisions
| D | Question | Pick | Type |
|---|---|---|---|
| D277 | Writer model | W1: phone only writer, whole hero, **plus** the section contract (today's rules), format gate, dead merge path retired; W3 only on a D130 trigger | small (D198) |
| D278 | How web/Claude read the hero | V3: phone-written allow-list `rpg/hero_view`, same snapshot, own base/fingerprint, view-only refresh, freshness by rev/heroGen/epoch, strict readers | small (D198) |
| D279 | What the online view may show | **A (recommended):** hobby-only numbers + time-zone history for day rules; own non-private pictures via a private bucket + short signed URLs; private looks shown as "own look"; no fitness stage, job ids or private categories. B: as A without personal pictures. C: A + a coarse private level band (needs an inference proof) | **OWNER: A chosen 2026-12-15 23:46 UTC (card)** |
| D280 | Staging environment | A (recommended): separate free Supabase project, synthetic data; staging-only test variant with an online profile (rule 3 exception) | owner card **at build start** (provider setup) |
| D281 | Deploy timing | nothing live before P7-13 (D85 order); `wireMin` 2 (also fences old web pages/connectors), `heroFormat` server check and narrowed head are rule-8 cards then, labelled RISKY at deploy; web/connector never dispatch paid work | small (D198) |

## 8. Design check
One fresh-context design-check reviewer (R1–R6 criteria, D319), 2026-12-15, round 1: **6.8**, 12 findings (H3/M5/L4),
all taken:
F1 the contract copied the dead merge path instead of today's replace (claims union + online gold, earlier stamps) →
table rebuilt from `HeroBook.kt:225` with a one-source rule (§4.1); F2 older writers ungated, missing format treated as
"as today" → WIRE 2 + `wireMin` and server check drafted, missing format keeps phone-only sections, malformed = newer,
gated recovery path (§4.2); F3 atomic pair blocked the hero and the retry patched one `base_rev` → own base/fingerprint,
hero-alone resend, both-rows conflict retry, `adopt` by id (§4.3); F4 permanent "updating" after first write/profile
replace/older writer → view-only refresh, labelled summary fallback (§4.3–4.4); F5 readers need `stable.zones` → zones in
the view, on the D279 card, head narrowed; F6 private look pointer and head deny-list → "own look", head narrowed; F7
dropped P7-04b criteria and I11 owner → AC13–15, I11 upload to P7-06; F8 rule-3 exception and risk mapping made explicit
(D280 card, §5); F9 own `HERO_FORMAT` + snapshot; F10 `viewSeq` dropped; F11 tests moved not deleted, smoke lines
updated; F12 one generated hero per format. Round 2 (fresh reviewer, verification): **8.4**; F3, F4, F6–F12 fixed, F1/F2/F5 partly; 9 new findings (N1 high, N2–N5
medium, N6–N9 low), all taken in the second corrective round: N1 the "missing format keeps phone sections" rule removed,
missing/lower = replaced as today (§4.2); N2 exact one-source list + declared exceptions (§4.1); N3 `heroFormat` outside
golden equality and checked separately in `compare()`; N4 WIRE 2 in all three clients + WIRE_CONTRACT v2, server check
hero only; N5 narrowed head keeps `heroClass`/`name`; N6 what readers take from the hero row; N7 server drafts' label
explained; N8 durable `heroNewer` flag on all push paths; N9 "sent online?" column. Final verification (fresh reviewer): **9.2, ACCEPT**; N1, N3–N5, N7, N9 fixed, N2/N6/N8 partly; six low text fixes
L1–L6 (full wardrobe exception list, fallback key list, `heroNewer` scope and the writer-downgrade fence, ids golden
and `ids-check.mjs` to WIRE 2, server check also on the profile-replace commit, line numbers) applied in this text.
R1–R6: closed / OK. No owner decision hidden as a small pick; D279 privacy card posted, D280 at build start.
