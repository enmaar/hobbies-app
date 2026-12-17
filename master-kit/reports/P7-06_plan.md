# P7-06 plan: the hero and the collections on the web and in Claude (Wave C)

**Status:** DESIGN (paper only), written 2026-12-17 by the thread "Plan the web hero and collections". No code, fixture,
build, test, server or spending change. **Owner answered the G09 card (D607) on 2026-12-17 00:53 UTC: A, "Web and Claude, no story".** By D198 the
approved plan is the build GO for C1–C4 in the order of §4 (each after the one before it merged); C5 is not built. This file turns Wave C of the parity audit ([`P7-05-06_parity_audit.md`](P7-05-06_parity_audit.md) §5) into
builds; it follows [`P7-04_design.md`](P7-04_design.md) (D277 one writer, D278 `hero_view`, D279 = A, D281 no live
deploy) and the built contract [`P7-04a.md`](P7-04a.md) (D530–D534). It changes one earlier small pick, said openly in
§3.2 (D534: the hero's words were left out of the view; version 2 lists them).
**Code read:** `integration` at `211faeff`: `cloud/HeroView.kt`, `cloud/SyncEngine.kt` (`heroPushNow`, `viewFp`),
`rpg/HeroSections.kt`, `rpg/RpgStore.kt` (`cloudJson`, `cloudExact`, `hero`), `rpg/StableRewards.kt`, `rpg/RpgModel.kt`,
`rpg/GoalBook.kt`, `rpg/Companions.kt`, `rpg/Cards.kt`, `rpg/Wardrobe.kt`, `rpg/GameMaster.kt`, `rpg/DayWins.kt`,
`ui/screens/Fame.kt`, `web/app.js`, `web/profile.js`, `supabase/functions/hobbies-mcp/index.ts` (`get_hero`),
`p406_ids_wire.sql` (`hobbies_head`), `scripts/check-private-boundary.sh`, `scripts/auto-merge-check.py`, DEFERRED rows
P7-04a-1 … -9.
**Kit file read** (private Drive kit, sha256 equal to `v1.1/MANIFEST.tsv`): `prompts/P7-06.md`.
**Gates:** G06 (web look), G09 (privacy re-approval before any reader), G25 (parity scope, no live deployment). All OPEN.
**Contracts:** C01, C04, C06, C08, C11. **I-rows:** I10, I11. **Cases:** B27-T05, B45-T02.
**D-numbers:** D605–D609. **Design criteria:** the recurring-findings checklist R1–R7 (`INDEPENDENT_REVIEW.md`, D319).

## 1. Short answer
- The door is built: since P7-04a the phone writes a small display row, `rpg/hero_view`, next to the hero. But today
  that row holds almost nothing (class, name, 15 summary values, a boss count, time zones). **Every fantasy screen the
  web is missing needs more of the hero online in display form first.** So Wave C starts with one phone build (C1) that
  fills that row and adds a second small row for today's numbers; only then come the web pages (C2, C3) and the
  Claude tools (C4).
- **The phone works everything out; the web and Claude only show it** (D605). No reward rule is copied to JavaScript, and
  nothing on the web or in Claude can change the hero (rule 6, D277).
- Everything shown is **hobby data that is already in the owner's online profile** (the phone already uploads the
  full hero row, and titles and sessions). Nothing from the private side (prayer, gym, the private box, private XP, a
  strength stage) is in it; a worn look of any kind shows only as "own look". What is new is that a page and Claude
  *show* it, which is what G09 asks the owner to re-approve (D607, one card).
- Story text and pictures are **not** in the first builds: they are not online at all today. Story is decided on the
  same card (D608); pictures stay as D279 = A decided them and come last, with their own storage card.
- Six builds, four of them needed for parity: C1 phone rows, C2 web hero page, C3 web collections, C4 Claude tools;
  optional C5 story reader, C6 pictures. None is RISKY by D144 (no backup format, migration, signing or release).

## 2. What exists today (checked on `integration` 211faeff)
| Fact | Where | Meaning for Wave C |
|---|---|---|
| `hero_view` v1 keys: `v`, `heroGen`, `epoch`, `heroRev`, `heroFormat`, `heroClass`, `name`, `summary` (15 allow-listed keys), `look`, `bosses` (a count), `zones`, `story` (must be empty), `assets` (must be empty) | `cloud/HeroView.kt:35-44` | Covers F1 partly, F4 partly. The strict reader refuses any other key, so more data means a **new view version**. |
| The view is a pure function of the hero row; a view sent alone is built from the hero row **as read online**, never from data recomputed on the phone (ChatGPT closeout F03) | `HeroView.build`, `SyncEngine.kt:855-861` | Kept as it is (§3.3). Values that need titles, sessions or the clock can't live in this row. |
| The hero is sent only when its saved state changed (`fingerprintSource` = the saved state). The `summary` (level, XP, hp, stats, missed days) is worked out from titles, sessions and the clock at that moment | `RpgStore.kt:929-953, 998`, `SyncEngine.kt:849-850` | The online summary is "as of the last hero save" and can lag (already true today). Today's numbers need their own row (§3.3). |
| No reader of `hero_view` exists. Web reads `rpg/hero` directly: `stable.zones` and the P5-04a words | `web/profile.js:206-213`, `web/app.js:480` | C2 replaces this read by the view + labelled fallback. |
| Connector `get_hero` returns the whole summary (incl. the worn look id), name, perks and `lastUpdated` from `rpg/hero`; it uses `stable.zones` internally for the day rules and does not return them | `hobbies-mcp/index.ts:411, 491-501` | C4 moves it to the view; the look id is no longer returned (P7-04 §4.3). |
| `hobbies_head` gives `epoch` and `heroGen`; the server accepts any `rpg` row id from the hero writer | `p406_ids_wire.sql:425-427, 166` | Readers and one more display row need no server change. |
| The hero's event `log` is a list of ready-made text lines (newest 60), with title names inside, no ids or dates | `RpgModel.kt:126`, `RewardRound.kt:109` | F18 can only show these lines as they are (§3.2 `events`). |
| The Hall of fame is worked out on the screen from finished titles; it is not in the hero | `ui/screens/Fame.kt:82-86` | F14 trophies come from the `item` rows the web already holds (§3.4), not from the view. |
| The game master line is silent when the phone is in quiet hours or the car, and can carry story ids | `GameMaster.kt:46-58` | The online line must not mirror that (§3.3). |
| Custom goal names and companion names are the owner's own words, inside `stable.goals` / `stable.companions`; a companion also has a `seed` number | `GoalBook.kt:22-23`, `Companions.kt:55-56,247` | Shown on the owner's own web login; what Claude gets is on the card (§3.5). The seed is never sent to a reader. |
| Card book online = shown parts only (`fav`, `seen`, `spoil`, `cat`) | `Cards.kt:482` | F13 can list the collection; how each card was got stays on the phone. |
| Story text and character memories live in the phone's story database, not in the hero | `story/StoryDb.kt`, `story/Memories.kt` | F15 is new online data: D608. |
| Hero, journal and story code take no private input | `museum/HistoryIndex.kt:20`, `story/Memories.kt:25`, `rpg/AscensionRanks.kt:5`, `rpg/GoalBook.kt:46`, `check-private-boundary.sh` rule 4 | The display rows inherit this; C1 proves it again for the rows themselves (AC 6). |
| Everything under `supabase/` and `.github/` is owner-merged | `auto-merge-check.py:36-38` | Decides the merge route of each build (§4). |
| Hobbies Test has no online profile; the live web and connector are older than the repo | rule 3, D281 | All Wave C proof is repo + throwaway database + JVM tests with the fake remote. Nothing goes live before P7-13. |

## 3. Design

### 3.1 The phone works it out, readers show it (D605)
Every number, bar and line a reader shows about the hero was computed on the phone and written into a display row.
Readers never compute a reward, XP, level, boss HP, quest progress or streak tier from titles and sessions, never read
these from the raw `rpg/hero` row, and never write any `rpg/*` row (static check exists: `P704aViewTest.ac10_*`).
Why: one source for reward maths (R3: no second, drifting copy in JavaScript), no 64-bit `seed` near JavaScript
(rule 6), and new hero fields stay hidden until listed (D278).
One exception, because it is not hero data: the **trophy list** (Hall of fame) is a plain list of finished titles with
ratings and dates. The web builds it from the `item` rows it already reads, like the tracker's other lists, with a
shared golden case; no reward or XP is involved.
The honest cost: after a +1 on the web, the hero page updates when the phone next syncs, not at once. The page says so
("Your hero updates when your phone syncs") instead of guessing.

### 3.2 `hero_view` version 2: sections (D606)
The view gets version 2 and **stays a pure function of the hero row as sent** (so P7-04a's write and freshness rules
hold unchanged). The v1 keys stay (the "core"), `story` and `assets` stay empty arrays until C5/C6, and one new key
**`sec`** holds named sections, each `{ "v": n, … }` with its own version.

Reader rule (fail closed, per section; R4):
- Top level: unknown view version, a missing or extra top-level key, a wrong type or a number beyond 2^53 − 1 written as
  a number → the whole view is refused (as v1 today) and the labelled fallback is shown.
- Inside `sec`: a section name the reader doesn't know is **not shown** (never rendered generically); a known section
  with another version, or one that fails its own strict check, is hidden with "newer on your phone, update this page".
  The other sections still show. This lets the phone and the web be updated at different times after launch.
- A v1 view (a phone between P7-04a and C1; none exists in the field) reads as "from an older app": fallback only.

Sections of the view (all from the hero row; C1's report fixes the exact fields, each with a golden case):
| Section | Hero-row source | Holds | Parity rows |
|---|---|---|---|
| core (v1 keys) | row + `summary` | class, name, the 15 summary values, `look` ("own look" or nothing), `zones`, boss count | F1, F4 |
| `words` | `summary` hero words (`Identity.summary`) | the shown hero's description, personality, relationship. Web and Claude read these today (D194); D534 left them out of v1, v2 lists them. They are not in the fallback, so they are hidden while the page says "updating" | F2 |
| `perks` | `perks`, `stable.tokens` | perk levels, streak freeze tokens | T18 |
| `quests` | `stable.assign`, `raids` | the assigned quests and the week's raid (what they ask, their day/week); progress is in the today row | F6 |
| `goals` | `stable.goals` | personal goals (kind, title or hobby, amount, period, target date); a custom goal carries its name | F7 |
| `fights` | `stable.bosses`, `encounters` | open fights (title id, stage, state) and the last 50 wins with title id and date; the last win feeds the web "Boss defeated" page | F11 |
| `runs` | `stable.runs` | per title: finished runs with dates, replay number | T5 |
| `companions` | `stable.companions` | per title: name, body plan, form, born, fell/revived events, memorial mark, expedition state. Never the companion's `seed` | F12 |
| `cards` | `cards` (shown parts), `stickers` | owned card ids with copies, favourites, set progress, holo flag; locked cards only as a count | F13 |
| `events` | `log` | the newest 50 event lines exactly as the phone wrote them (opaque text, shown escaped, never parsed) | F18, T9 (the finish line) |
| `sets` | museum set marks, once the P6-08+09 save part stores them in the hero | completed-set marks | F13 |

Rules for every section:
1. **Allow-list at both ends.** The phone lists each field it sends; the reader lists each field it shows. A field the
   phone adds later stays invisible until the reader is taught it.
2. **Never in any row for readers:** `seed` (hero or companion), `claimed`, the ledger, the vault, `pending`, wardrobe
   look ids, job ids or the look key, the identity anchor, any private-side value, release-tracking data, spending or
   queue data, picture bytes, character memories, whether the phone is in quiet hours, at bedtime or in the car.
3. **Only what is unlocked.** The phone sends revealed things only. A locked card, an undefeated boss stage or a future
   story chapter appears as a count ("12 more to find") or not at all, never by id or name, so no reader can spoil
   (P5-01 spoiler rules) and nothing "future" is online to protect.
4. **Only what is switched on.** A section is sent only when its feature is on in the real app (C06). Features that
   exist only in Hobbies Test (village map, museum rooms until their switch-on) have no section yet; F17 (world)
   joins as a section when P6-05 is switched on, as a static picture at most.
5. **Bounded, also on the phone.** Lists have caps (newest 50 events and wins) and a `more` count. If a real hero's
   view would pass 256 KB, the phone drops the oldest entries of the largest list until it fits and sets `more`; the
   hero itself is never held back. A test builds the view from the largest fixture hero.
6. **Titles by id in structured fields.** Sections name a title by its item id; readers show the title text from the
   `item` rows they hold, and "a title" when the id is unknown or deleted (R5: no new id scheme, nothing re-keyed).
   Ready-made lines (`events`, the game master line) may contain a title's name; they are shown as text only.
7. **Own classification table, own guard.** A new table `cloud/HeroViewSections.kt` classifies every field of
   `RpgState` and `StableRewards` as SHOWN (in which section) or HIDDEN, with a guard test over the serializer
   descriptors like `P704aGuardTest`. A later save batch that adds a hero field classifies it there in the same
   commit; the default is HIDDEN. It is a separate file from `rpg/HeroSections.kt`.

### 3.3 Today's numbers: a second display row `rpg/hero_today` (D606)
Some wanted values need titles, sessions and today's game day as well as the hero: level and XP right now, hp, the
six stats, missed days, rank, streak tier (`DayWins.tier`), first win and combo of the day, quest/raid/goal **progress**, the next-reward
bar and the game master line. They cannot go in `hero_view` without breaking its "built from the hero row as online"
rule, so they get their own small row, written only by the phone, display only:
`{ v, heroGen, epoch, heroRev, day, sec: { numbers, streak, progress, next, gm } }`.
- **Built from one local read.** `RpgStore.cloudExact` is extended to return the hero row, its fingerprint and the
  today row from **one** hero state and **one** repository snapshot taken together (through the hero book's ordered
  read, so no round can run between them), using the functions the phone's own screens use (`Rpg.hero`, `NextReward`,
  `QuestBook`, `GoalBook`, `DayWins`, `GameMaster`). They are called with **one** `now` and **one** time zone passed in
  (never their `System.currentTimeMillis()` / system-zone defaults), and no value derived from `now` other than the
  game day is on the row's allow-list (for example not `Hero.asOf`).
- **Cheap when nothing changed.** Before any snapshot, the sync compares a key with the key of the last acknowledged
  today row; equal → nothing is computed or sent, as today's early return. The key is a **content hash of the title
  and session rows the sync already loads on every run** (so an edited, deleted or pulled row changes it; a plain
  count would not), plus every setting the snapshot reads (streak freeze, break days, day-rule stamp, switched-off
  moments, replay records, the pinned pick), the time zone, the game day and the hero fingerprint. Only a changed key
  costs one snapshot and one hero computation.
- **When it is sent.** (a) With the hero and the view in the same atomic call when the hero changed (hero, view,
  today, in that order). (b) Alone, when its content fingerprint differs from the last acknowledged one **and** the
  local hero fingerprint equals the acknowledged one **and** the online hero's `rev` equals the one this phone
  recorded (the same check a view-only write makes); it then names that `heroRev`. Otherwise nothing is sent.
- **No write loop.** The row holds no clock value except `day` (the game day it was computed for); its recorded
  fingerprint is that of exactly the content sent (without `heroRev`). Same inputs → same content → no write.
  Acceptance: two syncs with nothing changed send nothing.
- **Never ahead of the rewards.** The row is built only if a dry run of the reward round's event derivation on that
  same snapshot finds nothing left to pay (no unclaimed event): the pure `RewardRound.prepare` with the same inputs
  `RpgStore.process` gives it (same unlocked set and freeze setting, nothing saved, nothing paid), fed the same hero
  state as the snapshot. There is no such signal today (a pulled session's
  round result is discarded and a local log starts its round asynchronously), so C1 adds this check; if it finds
  unpaid events, no today row is built this sync (it would mix new progress with old rewards) and it goes out with
  the next sync after the round. Acceptance case included (R7).
- **A refused row is not retried forever.** If the server refuses or tombstones the today row, the phone remembers
  that content fingerprint and tries again only when the content or the hero changes.
- **Never while blocked.** Like the view: nothing while another device writes the hero, while `heroNewer` is set, the
  hero row is set aside, or there is no class. A refused today row never holds the hero or the view back.
- **Reader freshness.** Exactly the view's rule (`HeroView.shown`) plus the day: `heroGen` and `epoch` equal the
  head's; a row **sent alone** (it names `heroRev`) counts only if `heroRev == hero.rev`; a row **sent with its hero**
  (`heroRev` null) counts if `today.rev > hero.rev`; **and** `day` is today's game day (the web has the day rules, `web/dayrules.js`). Wrong day → greyed, "from <day>; open Hobbies on your phone
  to refresh". Anything else → not shown; the page falls back to the view's summary labelled "as of the last hero
  save", and to the hero-row fallback labelled "updating from your phone" when the view isn't fresh either.
- **Game master line.** Computed with "calm" off and without story input, so the row says nothing about quiet hours,
  bedtime or driving and carries no story id or text; only the line. When all quests are done it is the phone's
  "all done" line. (The phone's own screen keeps its calm rules.)
- **A new game day before the round assigned its quests.** Progress entries name the quest ids they belong to; a
  reader shows progress only for a quest that the view's `quests` section lists for the same day.
- **Next-reward bar.** The bar the phone shows (its pinned pick if the owner pinned one, else the default).
- **Restore, "Replace my online profile".** A new epoch makes both display rows "not shown" until the phone writes
  them again with the hero (same as the view today; DEFERRED P7-04a-2 notes the old rows stay until then).
- **R7 (stale calculation):** both rows are display only. A row computed before an Undo or a restore can at worst show
  an old number until the next write; no client reads them back into the hero, so they can never undo or pay
  anything. The phone reads them only in tests and the strict read-back.
`rpg/hero_view`'s own write rule is unchanged, except that its fingerprint also covers the view version 2.

### 3.4 Readers
**Web (C2, C3).** New files `web/heroview.js` (strict readers + freshness rules, a port of `HeroView.read/shown/
fallback` and the today-row rule, with the phone's golden cases) and `web/hero.js` (pages); `app.js` only gets the two
tabs. `profile.js` `applyRow` keeps `rpg/hero_view` and `rpg/hero_today` beside `rpg/hero` with their `rev`s.
- **Hero tab (C2):** hero card (F1, F2, F4), streak, tokens and perks (T18, F9), next reward (F5), quests and raid
  (F6), goals (F7), game master line (F8), the last event lines incl. the finish line (T9, F18) and the per-title
  history on the title sheet (T5).
- **Collection tab (C3):** fights with the "Boss defeated" page (F11), companions (F12), card book (F13; holo drawn
  flat, keyboard and touch), trophies from the title rows and the rank (F14), set marks.
- States every page has: fresh; "as of the last hero save" / "from <day>"; "updating from your phone" (fallback
  summary only); "from an older app"; no hero yet; offline (last read kept in memory only, never in a service-worker
  cache; audit T14).
- `zones` is used for the day rules only (as today) and is not displayed.
- Pictures before C6: drawn placeholders and the icons the web already ships. No phone picture is fetched.
- Look: the dark, cozy style of the app (rule 10, `UI_UX_SPEC.md`). The page design is a taste choice (G06): C2 starts
  with a mock for the owner before the page is built.
- No hero action and no generate button anywhere (AM-02, rule 14).

**Claude connector (C4).** `get_hero` reads the display rows through the same reader (shared TS port, golden cases)
and, when the rows are fresh, returns what it returns today (incl. perks, the stats and `lastUpdated`) minus the look
id. It has the web's states: fresh; view fresh but today row from another day → the view's values plus the today
values marked `"asOf": "<day>"`; view fresh but no usable today row → the view's values with `"today": "updating"`;
view not fresh → the fallback summary only (15 values and the name; no hp, stats, perks or words until the phone
syncs) with `"state": "updating"`. That last state returns less than today's tool does, on purpose (D278). New read-only tools `get_quests` (quests, raid, goals, next reward, game master line),
`get_collection` (cards, companions, fights) and `get_title_history` (runs). Each tool has a written output allow-list.
Never returned to Claude under any card option: look ids, `zones` (used internally for the day rules, as today),
custom goal names, and the `events` lines (opaque text that can't be vetted field by field). What else Claude gets is
the card's choice (§3.5). All `readOnlyHint`; nothing is deployed (rule 8).

**T24 id kinds.** `web/ids.js` and `ids.ts` learn to *recognise* the phone's kinds the sections mention (`hid`, `cmp`,
`cml`, `exp`, …; the exact list is taken from `data/Ids.kt` at build time) so a reader can check an id's shape. They
are never minted off the phone. `ids-check.mjs` gets the golden rows; nothing existing is re-keyed (rule 4).

**One read (DEFERRED P7-04a-7).** The freshness rules are safe when hero, display rows and head are read separately;
a single database function only avoids a needless "updating" flash. Readers are written against a small `readHero()`
seam that does the separate reads now and switches to the one-read function when the P7-04b server drafts are
deployed at P7-13. Wave C therefore does **not** wait for P7-04b. The P7-04b drafts should also refuse `rpg` deletes
from non-writers (DEFERRED P7-04a-4) for the new row ids; a deleted display row only ever hides the page section.

### 3.5 Privacy: what G09 re-approves (D607, owner card)
What the readers would show, by kind of data:
| Kind | Examples | Online today? | Web (owner's own login) | Claude (an AI service) |
|---|---|---|---|---|
| Hobby numbers | level, XP, gold, stats, tiers, streak, tokens, perks | yes | show | card |
| Hobby progress | quests, raid, goals about a title or hobby, fights, runs, cards, set marks | yes | show | card |
| The owner's own words in the hero | hero name and words, companion names | yes | show | **card** (hero name and words are returned today, D194; companion names would be new) |
| Free text the owner typed | **custom goal names** | yes | show | never ("a custom goal" + progress) |
| Ready-made event lines | "Defeated <title> · +N gold" | yes | show | never |
| Time-zone history | `zones` (where the phone's clock was, with dates) | yes (D279) | used for the day rules, not displayed | never |
| Story text, character memories | chapters, scenes, talk | **no** | D608 | never in the first builds |
| Pictures | hero, companion, card pictures | **no** | C6, as D279 = A | never bytes |
| Phone state | quiet hours, bedtime, driving | no, never | never | never |
| Private side | prayer, gym, private box, private XP, strength stage, private achievements | no, never | never | never |
| Phone-only by earlier decisions | vault, ledger, release data, spending, picture library, backups | no, never | never | never |

"card" = decided by the owner on D607: option A returns these to Claude, option B keeps Claude at today's hero numbers
and words only (then C4 shrinks to moving `get_hero` onto the allow-list).

Proof the builds owe before any reader is accepted (C04, I10):
- **No private input (inference test).** Both display rows equal a recomputation whose inputs have no private type.
  Three pairs of fixture heroes must give byte-identical rows: private XP very different; strength stage very
  different; a strength-stage look worn vs. a gear look worn (both "own look"). `check-private-boundary.sh` gets a
  rule: `cloud/HeroView*.kt` and `cloud/HeroToday.kt` never name the private packages.
- **Phone state.** The today row is byte-identical with quiet hours, bedtime or driving on and off.
- **Cross-profile.** Another login reads neither display row (existing RLS test pattern), added in C4's PR.
- **Claude output.** A test walks every connector tool's output for the fixture hero and fails on any look id,
  `zones`, custom goal name, event line, `seed`, `claimed`, or key outside the tool's written allow-list.
- **Event lines.** A phone test proves no custom goal name can reach a `log` line.
- **Public repository (rule 16).** Fixtures use invented heroes, titles and names only.

G09 itself stays OPEN until the later proof and the owner's explicit closing; the card is its re-approval step for
the readers. Options and the recommendation are in §7.

### 3.6 Story on the web (F15, D608; same card)
Story text is not online. Putting it online means: the phone uploads each *unlocked* chapter as its own display row
(no schema change), with a size cap, the same freshness idea, and removal when the owner clears story data on the
phone; the web gets a reader page with the P5-01 spoiler rules; the story upload gets the ChatGPT review (rule 19).
**Recommendation: not in the first release.** The story writer is still the mock one (the real writer waits for
P6-01b), the text is long, and nothing else depends on it. Without C5 **nothing of the story goes online, not even
chapter names** (the hero row holds none); the web shows one line, "Your story is in Hobbies on your phone". If the
owner wants the reader, it is build C5, which first gets its own short design and card (what is uploaded, stale story
rows after a restore, removal when the phone can't delete; DEFERRED P7-04a-2/-4) and can be added later without
redoing C1–C4.
Character memories never go online in either case (P6-04a keeps them on the phone, with "forget").

### 3.7 Pictures (F3, F16; D279 = A stands)
Unchanged from P7-04 §4.5 / the early design: own non-private pictures through a private bucket and short signed
per-profile links, uploaded by asset id + checksum, size cap below the free storage limit, cross-profile and expired
link tests. It needs a storage bucket on a server (rule 8, provider setup), so it is the **last** build (C6), starts
with its own owner card (storage setup and cap) and is proven on staging, which waits for the owner's free slot.
Until then the web shows drawn placeholders, and the missing-art case of B45-T02 is covered by that fallback.

## 4. Builds
| Build | What | Files (main) | Risk (D144) | Review | Merge | Needs |
|---|---|---|---|---|---|---|
| **C1** phone: display rows | view v2 sections, today row, classification table + guard, strict readers, golden fixture heroes + expected rows in `test-fixtures/p7-06/`, debug hook + smoke section | `cloud/HeroView.kt`, new `cloud/HeroViewSections.kt`, new `cloud/HeroToday.kt`, `cloud/SyncEngine.kt` (`heroPushNow`, fingerprints, settle/adopt for the third row), `cloud/AndroidSync.kt` (local interface), `rpg/RpgStore.kt` (`cloudExact`), new `P706Hooks.kt`, `smoke-sections/`, `supabase/tests/hero-readback.test.mjs` (the new rows) | LOW-RISK; **touches sync** | 2 internal (high effort) + ChatGPT | **owner** (the read-back test is under `supabase/`) | D607 answered; P6-08+09 save part (#210) merged |
| **C2** web: Hero tab | reader port, freshness, Hero tab, title history, id kinds (T24), browser test in a new `web/tests/` with its CI step, mock first (G06) | `web/heroview.js`, `web/hero.js`, `app.js`, `profile.js`, `ids.js`, `scripts/web-parity-check.mjs`, `web/tests/`, `.github/workflows/build.yml` (one step) | LOW-RISK; ids → ChatGPT (same pack as C1) | 2 internal + ChatGPT pack | **owner** (`.github/`) | C1 merged; owner picks the mock |
| **C3** web: Collection tab | fights, companions, cards, trophies, set marks; keyboard, narrow widths, missing art | `web/hero.js` (or `web/collection.js`), `web/tests/` | LOW-RISK | 2 internal | auto (D310) | C2 merged |
| **C4** Claude tools | `get_hero` on the display rows, read-only tools per the card, output allow-list test, cross-profile test | `supabase/functions/hobbies-mcp/*`, `scripts/connector-check.mjs`, `supabase/tests` | LOW-RISK; ids.ts → same ChatGPT pack | 2 internal + ChatGPT pack | **owner** (`supabase/`) | C1 merged; may run beside C2 (other files) |
| C5 story reader (optional) | only if the owner picks it on the card | phone story upload, `web/story.js` | LOW-RISK; sync → ChatGPT | 2 internal + ChatGPT | by its files | D608 = yes; P6-01b |
| C6 pictures (last) | D279 = A upload, signed links, galleries, thumbnails | phone upload, bucket rules, web | LOW-RISK in the repo; server setup = owner card, deploy at P7-13 | 2 internal + ChatGPT | **owner** | staging (D280), storage card |

Order: C1 → (C2 ‖ C4) → C3 → [C5] → [C6]. One ChatGPT pack for C1 + C2 + C4 (D198: packs of 2–3 builds).
Conflicts (rules 18, 29):
- C1 changes the hero's sync path (`SyncEngine`, `RpgStore.cloudExact`), a shared sync contract: it runs alone against
  P7-04b's phone part and any other `SyncEngine` change, and **not beside a save-chain batch that edits
  `rpg/RpgStore.kt`**; the coordinator slots it between two save-chain batches. When a later save batch adds a hero
  field, the guard forces its classification (default HIDDEN).
- C2/C3 edit `web/app.js`, `profile.js`, `ids.js`: check for other open web work at build start (Waves A and B are
  merged). C4 edits the connector only. TestHooks: own `P706Hooks.kt` via the registry.
- Per-sync cost of C1: the key comparison of §3.3 on every sync; one snapshot and one hero computation only when
  the key changed; no extra network read unless a row is actually sent alone (then the one `get` of the hero row the view-only write makes).

**Risk label (D609).** `EXECUTION_ORDER.md` showed P7-06 as RISKY (copied from the v1.1 index). Under the owner's
D144 definition (RISKY = new backup format, data migration, signing or release) none of C1–C6 is RISKY, and the
roadmap plan `ROADMAP_PLAN_P5-07_to_P7-13.md` already lists "P7-06 web fantasy: LOW, 2 + ChatGPT". This plan
applies the owner's D144 definition (as D342 did for P7-05) and corrects the register column; the sync builds keep
their ChatGPT review. It is stated on the owner's list in §7 so the owner sees it. If a build turns out
to need a backup format or migration, it is reclassified at once and goes to the owner (rule 19).

## 5. Acceptance criteria
**C1 (phone display rows)** — sync proofs run as JVM tests with the fake remote and the throwaway database (Hobbies
Test has no online profile); the emulator hook builds the rows without a network.
1. **R1** P7-04a's view and database tests pass with v2; a stale view or today row never shows as fresh; 20
   interleavings incl. a today-only write, a view-only write, a hero write racing them, a lost answer and a retry
   converge. **Two syncs with nothing changed send no row**, also with the clock advanced inside one game day; a
   new game day sends exactly one today row; a time-zone change sends at most one (one when the content changed).
   Each of these alone sends exactly one: a session edited, a session deleted, a title edited, a break day toggled,
   a pulled row that changes progress. A permanently refused today row is not resent
   until its content or the hero changes. A today-only write applied late, after a newer hero write, is not shown as
   fresh.
2. **R2** A kill between snapshot and write, a refused view or today row, a conflict on any of the three rows: the
   hero is sent, the display rows converge; the hero is never held back by a display row.
3. **R3/R7** Nothing reads a display row into the hero or the ledger (static check); a row built before an Undo or
   restore changes no reward when written after it; sessions pulled or logged whose round has not paid yet (incl. a
   round that failed) → no today row this sync, one after the round.
4. **R4** Strict readers: unknown version, missing/extra top-level key, wrong type, big number as a number → refused
   whole; unknown section → not shown; known section with another version or a failed check → that section hidden,
   the others shown. String-exact read-back of all three rows over 20 chunk patterns.
5. **R5** No id re-keyed; sections carry existing ids only; `ids-check.mjs` green; the new fixed row id passes the
   writer gate and other devices are refused.
6. **R6/C04** Guard test: every `RpgState`/`StableRewards` field classified SHOWN or HIDDEN; the never-list holds on
   the largest fixture; the three byte-identical pairs of §3.5; the phone-state pairs; no custom goal name in a `log`
   line; locked things only as counts; the private-boundary script covers the new files; privacy guard on every commit.
7. Size: the 256 KB rule trims a synthetic oversized hero and sets `more`; caps correct.
8. Not sent while another device writes the hero, with `heroNewer`, with the hero row set aside, or without a class;
   after "Replace my online profile" both rows are rewritten with the hero.
9. Today-row values equal the phone screens' models on the fixture heroes (same functions, one test).
10. Targeted emulator run `[smoke][smoke-only:B03a,B03b,B04a,B04b,P7-04,P7-06]` + core set on the head commit (the hook
    builds both rows from the real hero and checks allow-list, never-list and strict read).

**C2/C3 (web)**
11. The JS reader gives the same verdict and shown values as the phone on every golden case (fresh, as of last save,
    other day, a new day whose quests are not assigned yet, updating, older app, none, refused whole, section hidden,
    a today row sent alone for an older hero row), run by `web-parity-check.mjs` in CI.
12. No write of kind `rpg` from the web (static check extended to the new files); no reward value computed in JS; the
    trophy list equals the phone's Hall of fame on the golden titles.
13. Browser test (Playwright, stubbed backend): every state of §3.4, keyboard-only walk through both tabs, widths
    360 / 768 / 1280, missing art, a title id the page doesn't know (B45-T02).
14. Same cosmetic choices as the phone for the fixture hero: worn tiers, title, favourites, "own look" (B27-T05).
15. No profile data in a service-worker cache; nothing fetched from outside the profile's own backend.
16. Owner: mock approved before the build (G06); one short look in the phone's browser after it, on a local preview or
    staging (D165: look and feel only).

**C4 (Claude tools)**
17. Tool outputs equal the golden expectations; the output allow-list test and the cross-profile test of §3.5 pass;
    `get_hero` never returns a look id; no tool writes; `connector-check.mjs` and the connector DB test green. Not
    deployed.

**All**
18. No live Supabase change, no deploy (rule 8, D281); RELEASE_GATE's pending-deploy list gets the new web/connector
    rows; B04b real-save blocker still listed OPEN.
19. G09 re-approval (D607) recorded before the first reader merges; the kit's P7-06 "prove" clauses each have a result
    or a written disposition in the build reports (parity matrix, scoped links → C6, spoiler safety → rule 3 of §3.2).

## 6. Decisions
| D | Question | Pick | Type |
|---|---|---|---|
| D605 | Who computes what the web and Claude show | The phone computes everything about the hero; readers only show the display rows. No reward rule in JS/TS, no hero write off the phone. Trophies are a plain list from title rows | small (D198) |
| D606 | How the display data grows | `hero_view` v2 (still a pure function of the hero row): core + `sec` sections with own versions, allow-list at both ends, unlocked and switched-on things only, own classification table + guard (default HIDDEN). New phone-written row `rpg/hero_today` for values that need titles, sessions and the day: one local read, sent alone only while the online hero is this phone's confirmed one, day-stamped, no clock value, never ahead of the reward round | small (D198) |
| D607 | May the web and Claude show the hobby-only hero and collections (G09 re-approval for readers)? | **OWNER CHOSE A (2026-12-17 00:53 UTC): web and Claude; story text stays on the phone.** B: web only (Claude keeps today's hero numbers and words). C: as A plus the story reader on the web. D: not now | **OWNER CARD: privacy** |
| D608 | Story text online (F15) | Recommended: not in the first release; nothing of the story online (one line pointing to the phone); C5 later if wanted, with its own design and card. Decided by the D607 card (option C = yes) | owner (same card) |
| D609 | Split, labels, small picks | Builds C1–C6 as §4; LOW-RISK by the existing D144 classification; never to Claude under any option: custom goal names, event lines, `zones`, look ids; one ChatGPT pack for C1+C2+C4; readers don't wait for the one-read function; pictures last with their own storage card; v2 lists the hero's words (changes the D534 small pick) | small (D198) |

## 7. Owner stops
1. **Now: the D607 card** (privacy), one question, four options:
   - **A (recommended) Web and Claude, no story.** The web shows the hero, quests, fights, companions, cards and
     trophies. Claude can read the same. New for Claude compared with today: quests and raid, personal goals (amounts
     and target dates, not custom names), the next-reward bar and game master line, fights, title history, cards, and
     companions with their names and life events. Never to Claude: custom goal names, event lines, time zones, look
     ids. Nothing of the story goes online.
   - **B Web only.** As A on the web. Claude keeps only the hero numbers and words it reads today, when fresh (pick this to keep companion
     names and the rest of the list above away from Claude).
   - **C A plus the story reader.** Unlocked story text is also uploaded for a web story page: one more build, after
     its own short design and a second card, and only once the real story writer exists (P6-01b).
   - **D Not now.** Nothing new is shown; Wave C stops.
   Why A: it is all hobby data the owner's login already holds online, nothing private is in it, Claude already reads
   titles, sessions and the hero's words, and story text adds a build for little gain now and can be added later.
2. For information: Wave C runs as LOW-RISK under the owner's D144 definition (no backup format, migration, signing
   or release); its sync builds keep the ChatGPT review.
3. At C2: the web page mock (taste, G06).
4. Merges: C1, C2 and C4 are owner-merged by their files (one tap each); the ChatGPT pack for C1+C2+C4.
5. Only if wanted: C5 story (D607 = C), C6 pictures (storage card; waits for the staging slot).
6. Going live: the P7-13 deploy cards (rule 8), unchanged.

## 8. Traceability
| Source | Where here |
|---|---|
| Audit Wave C: T5, T9 recap, T18, T24, F1–F9, F11–F14, F18 | §3.2 and §3.3, §3.4, builds C1–C4 |
| Audit F15 story | §3.6, D608, C5 |
| Audit F3, F16 pictures; D279 = A | §3.7, C6 |
| Audit F10 vault, §3c phone-only | §3.2 rule 2 (never) |
| Audit F17 world | §3.2 rule 4 (joins when switched on) |
| Audit §4.3 "no test proves web/connector never write `rpg/*`" | exists since P7-04a (`ac10`); AC 12 extends it |
| Audit §4.4 old-phone fallback | §3.2 reader rule, §3.4 states |
| Kit P7-06: read-only hero/cards/trophies/story/galleries, no second writer, nothing private | §3.1, §3.2, §3.5 |
| Kit P7-06: scoped links, low bandwidth | C6 |
| Kit P7-06: spoiler safe, protected future assets | §3.2 rule 3 |
| Kit P7-06: keyboard/touch, holo fallback, missing art, reconnect | §3.4, AC 13 |
| Kit P7-06: privacy inference including appearance | §3.5 proof list, AC 6 |
| Kit P7-06: no production deploy | AC 18 |
| B27-T05, B45-T02 | AC 14, AC 13 |
| I10 (private-filtered projection), I11 (versioned wire, manifests) | §3.5; §3.2 versions, C6 asset list |
| DEFERRED P7-04a-2, -4, -7 | §3.3 restore, §3.4 "One read" |
| DEFERRED `hid` id kinds (T24) | §3.4, C2/C4 |

## 9. Risks and open points
- **The hero field list is still moving** (save chain: P6-11b, P7-08 …). Mitigation: default HIDDEN + guard test; a
  section for a new feature is a small follow-up, never a blocker for the save batch.
- **Two code paths for one number** (the phone screen and the today row). Mitigation: the row calls the same functions
  the screens call; AC 9 compares them.
- **The view's summary can lag** (it is from the last hero save; true today). Mitigation: the today row carries the
  current numbers; the page labels which one it shows.
- **A third synced row** adds cases to the hero push. Mitigation: it reuses the view-only write's checks and never
  blocks the hero; AC 1, 2, 8; ChatGPT sync review.
- **Web shows a slightly old hero after a web +1.** By design (D605), labelled.
- **After launch, phone and web update at different times.** Covered by per-section versions (§3.2).
- Staging (D280) still waits for a free slot; C1–C4 don't need it, C6 does.

## 10. Review
Two fresh-context reviewers (rule 19, DESIGN), round 1 on commit `455eb075`: **8.4 and 8.2**, no open privacy or data
risk in the repository (nothing is built), 13 + 11 findings, all taken in this text:
- Sync: day- and session-dependent values can't be in `hero_view` without breaking P7-04a's "built from the hero row
  as online" rule and would loop or show stale numbers as fresh → own row `rpg/hero_today`, one local read, strict
  send conditions, no clock value, "no change = no write" criterion, reward-round ordering case (§3.3); C1's real file
  list and its conflict with the save chain (§4).
- Privacy: the card now separates web and Claude and names the free text Claude would get (§3.5, §7); `zones` row
  added (never returned to Claude, not displayed); event lines are opaque phone text, web only; the game master line
  never mirrors quiet hours or driving and carries no story; the inference test compares look against look; companion
  `seed` on the never-list.
- Sources corrected: streak tier from `DayWins`, trophies from title rows, events from the `log` lines, `fights`
  renamed (no clash with the core boss count), pinned next-reward pick, perks and `lastUpdated` kept for Claude.
- Process: merge routes by files (C1, C2, C4 owner-merged); the risk label cites the existing D144 classification;
  D534's "no hero words in the view" change stated; runtime size rule; where each sync proof runs.

Corrective round (fresh reviewers on `c3bfab13`): **9.0 and 8.8**; every round-1 finding fixed or partly fixed; nine
further text-level findings, all taken: the today row's reader rule is now exactly the view's rule (a row sent alone
counts only for the hero row it names); the "reward round has paid" check is named as a dry run C1 adds; one `now` and
zone for every computation, no clock-derived field; a cheap change key so an unchanged sync computes nothing; a
refused row is not retried forever; quest progress matched to the listed quests by day; without C5 nothing of the
story goes online (no chapter names); the stats and three reader states for Claude; the card names what is new for
Claude; C5 needs its own design and card; the register's risk column corrected and shown to the owner.

Final check (fresh reviewers on `534b8fab`): **9.1 and 9.0, accepted**, no open privacy, security, data-loss or
financial risk. Their short fix list is applied in this text without another round (D199): the change key is a
content hash of the rows the sync loads plus the settings the snapshot reads, with its acceptance cases; the dry run
is pinned to the round's own inputs; the Claude tool's four states are written out; option C names its extra design
and card; stale sentences corrected.
