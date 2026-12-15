# P7-05 + P7-06 parity audit: what the web version and the Claude connector are missing

**Status:** READ-ONLY AUDIT (docs only), 2026-12-15, written ahead of the builds to shorten them. No code, server,
fixture or deploy change. Builds stay NOT AUTHORIZED (EXECUTION_ORDER); this file adds a gap list and a build order to
the approved early design [`P7-04-06_design.md`](P7-04-06_design.md) and follows the later, deeper P7-04 design
[`P7-04_design.md`](P7-04_design.md) (D278 `hero_view` allow-list, D279 = A owner pick, D280 card at P7-04 build start);
it changes none of their decisions.
**Code read:** `integration` at `7a2b7ce` (rechecked against `613b17d`, which only adds docs): `web/*` (app.js 676 lines, profile.js, places.js, progress.js, syncwrite.js,
ids.js, dayrules.js, style.css), `supabase/functions/hobbies-mcp/index.ts` (+ shared .ts copies), `hobbies-pair`,
`pictures-gateway`, the phone's online writers (`cloud/AndroidSync.kt` `prefsJson`, `cloud/CloudRows.kt`,
`cloud/SyncEngine.kt`, `rpg/RpgStore.kt` `cloudJson`), `rpg/RpgModel.kt`, `rpg/StableRewards.kt`, the phone screens list
(`ui/screens/*`), DEFERRED rows marked B45 / web / connector, RELEASE_GATE deploy rows.
**Not read:** the private Drive kit (the design already checked `P7-05.md` / `P7-06.md` against MANIFEST); the live
Supabase project (rule 8; nothing queried).

## 1. Short answer
- The web version has three tabs (Now, Library, Settings) and does the tracker basics well: +1, finish with rating/note/
  quote, make current, reorder Up next, add/edit/delete, Someday/Paused/Abandoned shelves, Kobo switch-off refusals, the
  bedtime no-autostart rule (D60), the game day and streak, safe writes (B04b operations, P4-06 ids, D129 wire check).
- The connector has 14 tools: the same tracker basics plus `list_sessions`, `get_settings` / `update_settings` and a
  read-only `get_hero` (summary numbers only).
- **Most phone features added since about B19 are missing on both** (the B21 Caught up shelf and the P4-03 Kobo
  switch-off are handled), and the whole fantasy side (P5-01 … P5-11) is missing except the hero's numbers and the
  P5-04a hero words. §3 has 46 rows: 40 real gaps, 1 already at parity (T21), 5 that stay phone-only on purpose
  (T17, T19, T26, T28, F10). 15 gaps can be built **without P7-04** (no new online data, no server change, read-only or
  plain text-field writes) — see §5 "Wave A".
- What is online in the repo is **not live**: the live web site and connector wait for the D85/D281 deploy order at
  P7-13 (RELEASE_GATE "pending connector deploys"). Parity work is repo + staging only until then.

## 2. What is online today (the data the web and Claude can read)
| Row | Written by | Holds | Read by web | Read by connector |
|---|---|---|---|---|
| `item/<id>` | phone, web, Claude | every `Item` field incl. `quote`, `shelf`, `favorite`, `length`, `tags` (B22 text) | all fields; shows title, progress, cover, rating, favourite, quote, note, shelf | all fields; `ITEM_FIELDS` writable list has no `tags`, `length` |
| `log/<id>` | phone, web, Claude | sessions (+1, timer, FINISH, …) with `opId` | only for "moments today" and delete | `list_sessions`, `get_item` recent sessions |
| `prefs/main` | phone, web, Claude | settings in `AndroidSync.prefsJson` + every look/Home field `ui.*` (B12/B13) | 16 settings; of `ui.*` only `ui.momentOn.KOBO` | `get_settings` returns the whole row (incl. `shortsBlock`, `ui.*`); writes 15 settings (no `shortsBlock`); acts only on `ui.momentOn.KOBO` |
| `status/phone` | phone | app version, links, streak, time zone, last syncs | Settings › Your phone, streak | `get_overview`, `get_settings` |
| `rpg/hero` | **phone only** (rule 6) | the `RpgState` with ledger, **vault** and pending emptied (`Ledger.forCloud`, `Ledger.kt:359`): `seed`, `claimed`, `gold`, `perks`, `stickers`, `log`, `recentSurprises`, `stash`, `stable.*` (zones, runs, bosses, quests, goals, raids, favs, looks …), `identity`, `wardrobe`, plus `summary` | `stable.zones`, `summary.hero*` words (P5-04a) | `summary` (get_hero), `stable.zones` (day rules) |

**Never online (phone-only by design, and must stay so):** private box, habits, prayer and gym (D161 option R, C04),
release-tracking state (D90), AI Workshop / generation queue / spending journal (AM-02, rule 14), the picture library
bytes (P4-11; D279 = A: own non-private pictures via short signed links, P7-06), backups and restore, story database (`story/StoryDb`), blocker, car/bedtime automations,
widgets.

**Note for P7-04:** the hero row carries far more than the web needs (`claimed`, `seed`, ledger-adjacent `stable`
maps). It is read-only and hobby-only, so this is not a leak, but it is exactly why D278 `rpg/hero_view` is the right
reader contract: the fantasy screens of P7-06 should be built on `hero_view`, never on raw `rpg/hero` fields.

## 3. Gap list
Columns: **W** = web, **C** = connector (✓ has it, ½ partly, ✗ missing). **Needs** = what it depends on:
*now* (data is already online and no server change is needed), *op* (a new write operation shape; sync/IDs review),
*view* (needs `rpg/hero_view`, P7-04), *new data* (data that is not online at all yet; G09 privacy check), *no* (must
stay phone-only). **Where** = P7-05 tracker or P7-06 fantasy.

### 3a. Tracker (P7-05)
| # | Phone feature (batch) | W | C | Needs | Notes |
|---|---|---|---|---|---|
| T1 | Look and Home order applied: density, text size, covers, accent, moment order, hidden moments (B12–B14) | ✗ | ✗ | now | `ui.*` fields are synced but ignored (DEFERRED B12–B14). Web must also *keep* them untouched on writes (it does today). |
| T2 | Responsive Library: filters by moment/place/type, sort, favourites, rating (B18) | ½ | ½ | now | Web has one text search + a wide table; connector `list_items` filters moment/status/type/search but not shelf/favourite/tag. |
| T3 | Someday backlog as its own list, move back to Up next (B18) | ½ | ✓ | now | Web shows shelf as a pill and can change place in Edit, no Someday list. |
| T4 | Caught up: "New chapters out" state and moving back (B21) | ½ | ½ | now | Shelf is shown; the "new out" signal comes from release tracking, which is phone-only (D90) → show the shelf only. |
| T5 | Completion history and replay runs per title (B21) | ✗ | ✗ | view | Lives in `stable.runs`; read via `hero_view` (DEFERRED: "Claude shows no history"). |
| T6 | Lengths and time left (B20) | ½ | ✗ | now (show) / op (edit) | Web edits the plain `minutesLeft`/`totalMinutes`/`episodeMinutes` fields only. `length` is a nested `LengthEstimate` (`Length.kt`: source, confidence, `CLEARED` marker, manual always wins) that feeds XP minutes, boss eligibility and the next-reward bar (`RpgEngine.kt:187`, `Encounters.kt`, `NextReward.kt`). The phone reads it strictly, so a badly shaped write makes the title unreadable there, and `hobbies_write` replaces the whole field (phone lookup vs web manual). **Wave A: show only.** Editing needs a shared shape validator, a golden case and the sync review (Wave B). |
| T7 | Tags: show, filter, edit (B22) | ✗ | ✗ | now | `tags` is one comma text (Tags.kt rules: lowercase, max 8 × 24). Port `normalize/encode` with a shared golden case. Always write text, never a list; `""` clears; leave `null` alone when a title never had tags. Two edits at once: last writer wins (documented, acceptable). |
| T8 | Mood + adaptive What now / Suggest (B22) | ✗ | ✗ | now | Pure rules; port `Suggest`/`WhatNow` to JS with shared golden fixtures (design §3). Mood is an input on the page, not saved. |
| T9 | Continue bar and finish recap (B17, P5-03) | ✗ | ✗ | now / view | "Continue" = last active titles (now). The phone's recap rewards come from the hero → only a plain "Finished!" + reward line from `hero_view`. |
| T10 | Undo the last +1 (B04a) | ✗ | ✗ | op | Phone UNDO deletes the log and restores fields as an atomic `hobbies_write` with an `opId` (`ProgressOps.kt`); no server change needed. Rewards (rule 5): the phone's undo shortfall handling (`DayWins.kt`) runs only on its own Undo path, so a web/Claude undo of an already rewarded session needs a phone-side rule first (or undo only for sessions the phone has not yet seen). Own golden case + sync/IDs review. |
| T11 | Correction: type the exact progress (SET) | ½ | ½ | op | Web Edit and `update_item` set fields directly, not as a SET operation with a log; golden "correction" case required (B45-T01). |
| T12 | Top-of-Up-next insert as CAS (B17) | ✗ | ✗ | op | DEFERRED B17: two clients inserting at the top in the same seconds isn't detected. Design §3 makes it a CAS operation. |
| T13 | Quick add with cover/metadata lookup and duplicate check (B19) | ½ | ½ | now | Web adds a bare title ("your phone will fill in the cover"). A duplicate check by title is pure JS; metadata lookups stay on the phone (keys). |
| T14 | Share target / PWA install (B19) | ✗ | — | now | `manifest.webmanifest` + `share_target`; no service-worker caching of profile data (privacy). |
| T15 | Session history per title and per week | ✗ | ½ | now | Web never shows sessions; connector lists the last N days. |
| T16 | Stats, Sunday recap, honest wellbeing numbers (B24) | ✗ | ✗ | now (hobby time) / no (scrolling) | Hobby time and counts come from logs + items: port with golden cases. Scrolling time, pop-up counts and outcomes are measured on the phone and never synced (`Wellbeing.kt`, `Weekly.kt`, `ScrollLearning.kt`): stay phone-only unless a later G09 decision puts them online. |
| T17 | Release view and switches (B25, P4-05) | ✗ | ✗ | no | D90: release data stays on the phone. Keep a one-line "on your phone" note. |
| T18 | Streak freeze tokens, daily goal progress (B03, P4-07) | ½ | ½ | now / view | Streak number is shown; tokens are in the hero → `hero_view`. |
| T19 | Moment switch (Kobo on/off) (P4-03) | ½ | ½ | no | Refusals work; switching itself stays a phone action (the phone settles the archive). Keep. |
| T20 | `shortsBlock` setting on the connector | ✓ | ✗ | now | Tiny: add to `SETTINGS_FIELDS` (field already synced). |
| T21 | Connected-app status (Steam, PSN, Trakt, AniList, Listen) | ✓ | ✓ | — | Parity already. |
| T22 | Golden cross-client fixtures: +1, finish, undo, correction, concurrent insert, auth expiry, offline reconnect (B45-T01) | ½ | ½ | now / op | +1, finish, eligibility, ids and day rules already have shared cases in CI (`build.yml`). Missing: undo, correction, concurrent insert, auth expiry, offline reconnect. |
| T23 | Old-row id fallback (DEFERRED P4-06 closeout row 40) | ½ | ½ | now | Set the id from the validated key when the row lacks a valid `id`. Small, fits Wave A. |
| T24 | Phone id kinds in `web/ids.js` / `ids.ts` (DEFERRED `hid`) | ✗ | ✗ | view | Web/connector miss `hid`, `wlk`, `stage`, `cmp`, `cfm`, `cml`, `exp` (compare `Ids.kt` with `web/ids.js`). The phone leaves them out on purpose until web/Claude read those records (`Ids.kt:80-82`). Add them in Wave C with the screens that read them; never minted on web. IDs → sync/IDs review. |
| T25 | Timer sessions (phone timer, `KIND_TIMER`) | ✗ | ✗ | now | Web and Claude log +1 or minutes only; a "log N minutes" on the web equals the connector's `minutes` argument. A live running timer stays a phone feature. |
| T26 | B17 completion inbox and recap reconcile (`CompletionInbox.kt`) | — | — | no | Phone-only by design: the phone shows one recap for a finish made anywhere. Listed so T9 never duplicates it. |
| T27 | Achievements and milestones (`Stats.kt`) | ✗ | ✗ | now | Hobby-only counts from items + logs; golden case. |
| T28 | Release *history* view (design §3 P7-05) | ✗ | ✗ | no (default) | D90 keeps release data on the phone; only a history the owner opts into later. |

### 3b. Fantasy and collection (P7-06), all read-only
| # | Phone feature (batch) | W | C | Needs | Notes |
|---|---|---|---|---|---|
| F1 | Hero card: class, level, XP bar, HP, stats, gold, title | ½ | ✓ | view | Web shows only the P5-04a words; numbers are in `summary` today, move to `hero_view`. |
| F2 | Hero creator identity words (P5-04a) | ✓ | ✓ | view | Both read them from `summary` (`get_hero` spreads it); move to `hero_view` with a golden hero fixture. |
| F3 | Hero picture (painted art, P5-04b paid pictures) | ✗ | ✗ | view + D279 | Bundled art can be shipped with the web; own generated pictures only under D279 A (signed URLs). |
| F4 | Wardrobe: worn look, tiers (P5-05a) | ✗ | ½ | view | `summary` has worn tiers + look id; web shows nothing. Per P7-04 §4.3 the look id is never returned to Claude, and a private/fitness look shows as "own look". |
| F5 | Next reward bar (P5-02 D178) | ✗ | ✗ | view | |
| F6 | Daily quests, weekly raid (P5-02b) | ✗ | ✗ | view | In `stable.assign/raids`; read-only list. |
| F7 | Personal goals (P5-02b) | ✗ | ✗ | view | Hobby goals only; private goals never (C04). |
| F8 | Game master line (P5-02c) | ✗ | ✗ | view | Computed on the phone; `hero_view` carries today's line or nothing. |
| F9 | First win, combo, streak tiers (P5-03a) | ✗ | ✗ | view | |
| F10 | Reward vault (P5-03b) | — | — | no | **Not online**: `Ledger.forCloud` empties the vault, and the P7-04 allow-list (`P7-04_design.md` §4.3) never lists it. Stays phone-only unless a later owner decision adds a summary. |
| F11 | Bosses and encounters, boss defeated screen (B17, P5-06, P5-07a) | ✗ | ✗ | view | DEFERRED B17 "web has no Boss defeated screen", P5-06a "no golden hero fixture carrying `encounters`". |
| F12 | Companions (P5-08a, in build) | ✗ | ✗ | view | Add to `hero_view` when P5-08a is integrated. |
| F13 | Card book / collection, stickers with holo (P5-11 in build, P5-12+13) | ✗ | ½ | view | Connector has the sticker count only. Holo degrades to flat on the web (design). |
| F14 | Trophies / Hall of fame (`Fame.kt`) | ✗ | ✗ | view | |
| F15 | Story reader with spoiler rules (P5-01) | ✗ | ✗ | new data | Story text lives in the phone's StoryDb, not in the hero row. Needs a decision on what story text may go online (G09 re-approval) before P7-06; flag at the D279 card. |
| F16 | Picture galleries | ✗ | ✗ | view + D279 | Non-private pictures only, signed short links (D279 = A). |
| F17 | World / village (P6-05, later) | ✗ | ✗ | view | Phase 6 end state; static map image at most. |
| F18 | Surprises (critical hit, mystery chest) and the hero's event log | ✗ | ✗ | view | `recentSurprises` and `log` are in the hero row; show through `hero_view` only. |

### 3c. Must stay phone-only (checked, no gap)
Private box, habits/prayer/gym (C04, D161), AI Workshop, generation and spending (AM-02, rule 14), backups/restore,
picture library management, release tracking (D90), blocker, car and bedtime automations, widgets, hero writes of any
kind (rule 6, D277): the shop (sticker packs, bought freezes, home upgrades), vault claims, wardrobe changes.

## 4. Findings worth fixing on the way (none blocks; all go to the build that touches the file)
1. **EXECUTION_ORDER labels P7-05 and P7-06 RISKY** (rows 139–140, from the v1.1 index) while the design §4 classifies
   them LOW-RISK under D144 (no backup format, migration, signing or release). D144 wins; the build thread should
   correct the two rows when it starts (not done here, to keep this a pure addition).
2. The connector's writable `ITEM_FIELDS` lacks `tags` and `length`: an `update_item` with them is refused today, which
   is safe (nothing lost). Adding them is T6/T7.
3. Neither web nor connector has a test that proves they never *write* an `rpg/*` row; the design's AC3 adds one.
   Today this holds by inspection (`profile.js` writes only item/log/prefs; connector `get_hero` is read-only).
4. Web `heroCard` reads the words straight from `rpg/hero` `summary`; when `hero_view` lands, keep that as the fallback
   for an old phone (design D278).

## 5. Build plan (shortens P7-05/P7-06; nothing here authorizes a build)
**Wave A: P7-05a, can start as soon as it is authorized, no P7-04 needed** (web + connector repo code only, no
server/migration, no hero reading, no deploy): T1, T2, T3, T4 (shelf only), T6 (show only), T7, T8, T9 (Continue part),
T13 (duplicate check), T14, T15, T16 (hobby time only), T20, T22 (golden cases for what exists), T23 = 15 gaps
(T25 and T27 can join if small). Risk LOW-RISK; tag writes (T7) and the row-id fallback (T23) touch sync/IDs → per rule 19 the sync/IDs ChatGPT review applies (one pack with P7-04). Connector changes live
under `supabase/`, which never auto-merges (D310: servers stay owner-merged): split Wave A into a web PR (auto-merge
once reviewed) and a small connector PR the owner merges. Each feature gets a shared golden
case run by both clients in CI, like `progression-check.mjs`.
**Wave B: P7-05b, needs no server change but needs staging (D280) and the sync review:** JS ports of the phone's
`ProgressRules`/`ProgressOps` plans for T10 undo (plus its reward rule), T11 correction as SET, T12 CAS top insert, T6
length editing (shape validator), and T22's remaining cases (concurrent insert, auth expiry, offline reconnect) on the
disposable DB and staging. P7-04 decides the hero writer and `hero_view`; it does not hold these operation shapes, so
Wave B can follow Wave A directly once staging exists.
**Wave C: P7-06, after `hero_view` (P7-04; D279 = A answered):** T5, T9 recap line, T18 tokens, T24 id kinds, F1–F9, F11–F14 and F18 read-only from
`hero_view`; F3/F16 pictures only under D279 A; F15 story after its own privacy decision; F12/F13 extend `hero_view`
as P5-08a / P5-11 / P5-12+13 integrate.

**Order and timing.** P7-04 itself waits for P6-12 (its design), so Wave C is late in the roadmap; Waves A and B do not
need it and can run earlier, in parallel with the Phase 6 save chain (different files: `web/`, connector; no save format).
Two things to respect: (1) P7-04 moves the wire contract to version 2 (`wireMin` 2 fences old web pages and
connectors), so Wave A/B code must be brought up to WIRE 2 when P7-04 lands (small: the head check already exists in
`profile.js`); (2) Wave B needs the D280 staging project, whose card is asked at P7-04 build start: asking it when Wave B
is authorized instead saves a wait.
**Owner input needed now:** none. D279 is already answered (A). Two questions come later, each at its own build:
D280 staging (Wave B or P7-04, whichever starts first) and whether unlocked story *text* may go online for the web story
reader (F15; `hero_view` carries only story ids), at the P7-06 build.

## 6. Evidence
Read-only file inspection of the files in the header on `integration` `7a2b7ce`; feature presence checked by reading the
render/tool code and by keyword search over `web/*.js` and `supabase/functions/hobbies-mcp/*.ts`. No tests were run
(nothing changed). Two independent reviewers checked this report against the code (§7).

## 7. Review
Two fresh-context reviewers (rule 19; one round, LOW-RISK docs) checked this report against the code: **8.3 and 8.0**.
No privacy leak; no design decision changed; §4.1 confirmed. All findings taken: `length` edits are not a plain field
merge (T6 split: show now, edit in Wave B); the vault is not online (§2, F10); scrolling/pop-up numbers are phone-only
(T16); Wave B needs staging and JS ports, not a P7-04 contract; undo's reward interaction (T10); counts corrected
(15 Wave A gaps; F10 vault phone-only per P7-04 §4.3, so 40 real gaps; T24 moved to Wave C because the phone deliberately leaves those id kinds out until web reads them; 46 rows); connector `get_settings` reads the whole prefs row; F11 connector ✗; more id kinds (T24);
tag write rules (T7); missed rows added (T25–T28, F18, shop in §3c). Fixes applied and checked against the cited code
by the author (D199: LOW-RISK, one round).
