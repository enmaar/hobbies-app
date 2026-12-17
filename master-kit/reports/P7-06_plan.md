# P7-06 plan: the hero and the collections on the web and in Claude (Wave C)

**Status:** DESIGN (paper only), written 2026-12-17 by the thread "Plan the web hero and collections". No code, fixture,
build, test, server or spending change. Builds stay **NOT AUTHORIZED** until the owner answers the G09 card (D607) and
gives a GO. This file turns Wave C of the parity audit ([`P7-05-06_parity_audit.md`](P7-05-06_parity_audit.md) §5) into
builds; it follows [`P7-04_design.md`](P7-04_design.md) (D277 one writer, D278 `hero_view`, D279 = A, D281 no live
deploy) and the built contract [`P7-04a.md`](P7-04a.md) (D530–D534) and changes none of their decisions.
**Code read:** `integration` at `211faeff`: `cloud/HeroView.kt`, `rpg/HeroSections.kt`, `rpg/RpgStore.kt` (`cloudJson`),
`rpg/StableRewards.kt`, `rpg/GoalBook.kt`, `rpg/Companions.kt`, `rpg/Cards.kt`, `rpg/Wardrobe.kt`, `web/app.js`,
`web/profile.js`, `supabase/functions/hobbies-mcp/index.ts` (`get_hero`), `p406_ids_wire.sql` (`hobbies_head`),
`scripts/check-private-boundary.sh`, DEFERRED rows P7-04a-1 … -9.
**Kit file read** (private Drive kit, sha256 equal to `v1.1/MANIFEST.tsv`): `prompts/P7-06.md`.
**Gates:** G06 (web look), G09 (privacy re-approval before any reader), G25 (parity scope, no live deployment). All OPEN.
**Contracts:** C01, C04, C06, C08, C11. **I-rows:** I10, I11. **Cases:** B27-T05, B45-T02.
**D-numbers:** D605–D609. **Design criteria:** the recurring-findings checklist R1–R7 (`INDEPENDENT_REVIEW.md`, D319).

## 1. Short answer
- The door is built: since P7-04a the phone writes a small display row, `rpg/hero_view`, next to the hero. But today
  that row holds almost nothing (class, name, 15 summary values, a boss count, time zones). **Every fantasy screen the
  web is missing needs more of the hero in that row first.** So Wave C starts with one phone build that fills the row
  (build C1), and only then the web pages (C2, C3) and the Claude tools (C4).
- **The phone works everything out; the web and Claude only show it** (D605). No reward rule is copied to JavaScript, and
  nothing on the web or in Claude can change the hero (rule 6, D277).
- Everything in the row is **hobby data that is already in the owner's online profile** (the phone already
  uploads the full hero row). Nothing from the private side (prayer, gym, the private box, private XP, strength-stage looks) is an input.
  What is new is that a page and Claude *show* it, which is what G09 asks the owner to re-approve (D607, one card).
- Story text and pictures are **not** in the first builds: they are data that is not online at all today. Story is
  decided on the same card (D608); pictures stay as D279 = A decided them and come last, with their own storage card.
- Six builds, four of them needed for parity: C1 phone row, C2 web hero page, C3 web collections, C4 Claude tools;
  optional C5 story reader, C6 pictures. None is RISKY by D144 (no backup format, migration, signing or release).

## 2. What exists today (checked on `integration` 211faeff)
| Fact | Where | Meaning for Wave C |
|---|---|---|
| `hero_view` v1 keys: `v`, `heroGen`, `epoch`, `heroRev`, `heroFormat`, `heroClass`, `name`, `summary` (15 allow-listed keys), `look`, `bosses` (a count), `zones`, `story` (must be empty), `assets` (must be empty) | `cloud/HeroView.kt:35-44` | Covers F1 partly, F4 partly. Not T5, T18, F5–F9, F11–F14, F18. The strict reader refuses any other key, so more data means a **new view version**. |
| The view leaves out hp, the stats, missed days and the hero's words that the summary has | `HeroView.SUMMARY_KEYS` vs `RpgStore.kt:935-953` | F1 (HP, stats) and F2 (words) need them listed. |
| No reader of `hero_view` exists. Web reads `rpg/hero` directly: `stable.zones` and the P5-04a words | `web/profile.js:206-213`, `web/app.js:480` | C2 replaces this read by the view + labelled fallback. |
| Connector `get_hero` returns the **whole** summary (incl. the worn look id), name and perks from `rpg/hero` | `hobbies-mcp/index.ts:491-501` | C4 moves it to the view; the look id is no longer returned (P7-04 §4.3). |
| Freshness rule and fallback are written and tested on the phone only | `HeroView.shown`, `HeroView.fallback` | C2/C4 port them to JS/TS with shared golden cases. |
| `hobbies_head` gives `epoch` and `heroGen` | `p406_ids_wire.sql:425-427` | Readers have what the freshness rule needs without a server change. |
| The view is a pure function of the hero row as sent | `HeroView.build` KDoc | Some wanted values (next reward bar, quest progress, game master line) also need titles, sessions and the clock: see §3.3. |
| Custom goal names and companion names are the owner's own words, inside `stable.goals` / `stable.companions` | `GoalBook.kt:22-23`, `Companions.kt:56,247` | Shown on the owner's own web login; what Claude gets is picked in §3.5. |
| Card book online = shown parts only (`fav`, `seen`, `spoil`, `cat`) | `Cards.forCloud`, `Cards.kt:482` | F13 can list the collection; how each card was got stays on the phone. |
| Story text and character memories live in the phone's story database, not in the hero | `story/StoryDb.kt`, `story/Memories.kt` | F15 is new online data: D608. |
| Hero, museum, village and story code have no private input | `HistoryIndex.kt:20`, `Memories.kt:25`, `AscensionRanks.kt:5`, `GoalBook.kt:46`, `check-private-boundary.sh` rule 4 | The view inherits this; C1 proves it again for the row itself (AC C1-6). |
| Hobbies Test has no online profile; the live web and connector are older than the repo | rule 3, D281 | All Wave C proof is repo + throwaway database (+ staging when it exists). Nothing goes live before P7-13. |

## 3. Design

### 3.1 The phone works it out, readers show it (D605)
Every number, bar and line a reader shows was computed on the phone and written into `hero_view`. Readers never
compute a reward, XP, level, boss HP, quest progress or streak from titles and sessions themselves, never read these
from the raw `rpg/hero` row, and never write any `rpg/*` row (static check exists: `P704aViewTest.ac10_*`).
Why: one source for reward maths (R3: no second, drifting copy in JavaScript), no 64-bit `seed` near JavaScript
(rule 6), and new hero fields stay hidden until listed (D278).
The honest cost: after a +1 on the web, the hero page updates when the phone next syncs, not at once. The page says so
("Your hero updates when your phone syncs") instead of guessing.

### 3.2 `hero_view` version 2: sections (D606)
The view gets version 2: the v1 keys stay as they are (the "core"), `story` and `assets` stay empty arrays until C5/C6,
and one new key **`sec`** holds named sections. Each section is `{ "v": n, … }` with its own version.

Reader rule (fail closed, per section; R4):
- Top level: unknown view version, a missing or extra top-level key, a wrong type or a number beyond 2^53 − 1 written as
  a number → the whole view is refused (as v1 today) and the labelled fallback is shown.
- Inside `sec`: a section name the reader doesn't know is **not shown** (never rendered generically); a known section
  with another version, or one that fails its own strict check, is hidden with "newer on your phone, update this page".
  The other sections still show. This lets the phone and the web be updated at different times after launch without
  the whole hero page going blank.
- A v1 view (a phone between P7-04a and C1; none exists in the field) reads as "from an older app": fallback only.

The sections (the first list; C1's report fixes the exact fields, each with a golden case):
| Section | Phone source | Holds | Parity rows |
|---|---|---|---|
| core (v1 keys) | hero row + summary | class, name, level, XP, gold, home, weapon, armor, title, sticker counts, worn tiers, `look` ("own look" or nothing), `zones`; **new in the summary allow-list:** hp, the six stats, missed days | F1, F4 |
| `words` | `Identity.summary` | the shown hero's description, personality, relationship (already read by web and Claude today, D194) | F2 |
| `streak` | `stable.tokens`, `tiers`, wins | freeze tokens, streak tier (3/7/30), first win and combo of the game day | T18, F9 |
| `next` | `NextReward` | the next-reward bar: label, progress 0–1, what it gives | F5 |
| `quests` | `stable.assign`, `raids`, `QuestBook` | today's quests and the week's raid with progress and done marks | F6 |
| `goals` | `stable.goals`, `GoalBook` | personal goals with progress; a custom goal carries its name | F7 |
| `gm` | `GameMaster` | today's game master line, or nothing | F8 |
| `bosses` | `stable.bosses`, `encounters` | open fights (title id, stage, HP share), the last wins (newest 50) with date and title id; the last win feeds the web "Boss defeated" page | F11 |
| `runs` | `stable.runs` | per title: finished runs with dates, replay number | T5, T9 (recap line) |
| `companions` | `stable.companions`, expeditions | per title: name, form, born, fell/revived events, memorial mark, expedition state | F12 |
| `cards` | `cards` (shown parts), stickers | owned card ids with copies, favourites, set progress, holo flag; locked cards only as a count | F13 |
| `fame` | Hall of fame, ranks | trophies and rank with dates | F14 |
| `events` | `recentSurprises`, `log` | the newest 50 hero events (critical hit, chest, level up …) | F18 |
| `sets` | museum collections (after the P6-08+09 save part) | completed-set marks | F13/F14 |

Rules for every section:
1. **Allow-list at both ends.** The phone lists each field it sends; the reader lists each field it shows. A field the
   phone adds later stays invisible until the reader is taught it.
2. **Never in any section:** `seed`, `claimed`, the ledger, the vault, `pending`, wardrobe look ids, job ids or the look
   key, the identity anchor, any private-side value, release-tracking data, spending or queue data, picture bytes,
   character memories. (Same list as `HeroView`'s KDoc, extended.)
3. **Only what is unlocked.** The phone sends revealed things only. A locked card, an undefeated boss stage or a future
   story chapter appears as a count ("12 more to find") or not at all, never by id or name, so no reader can spoil
   (P5-01 spoiler rules) and nothing "future" is online to protect.
4. **Only what is switched on.** A section is sent only when its feature is on in the real app (C06). Features that
   exist only in Hobbies Test (village map, museum rooms until their switch-on) have no section yet; F17 (world)
   joins as a section when P6-05 is switched on, as a static picture at most.
5. **Bounded.** Each list has a cap (newest 50 events and wins; all runs, companions, cards) and a `more` count; a test
   builds the view from the largest fixture hero and fails above 256 KB.
6. **Titles by id.** Sections name a title by its item id; readers show the title text from the `item` rows they
   already hold, and show "a title" when the id is unknown or deleted (R5: no new id scheme, nothing re-keyed).
7. **Own classification table, own guard.** A new table `cloud/HeroViewSections.kt` classifies every field of
   `RpgState` and `StableRewards` as SHOWN (in which section) or HIDDEN, with a guard test over the serializer
   descriptors like `P704aGuardTest`. A later save batch that adds a hero field must classify it there too, in the
   same commit; the default for a new field is HIDDEN. It is a separate file from `rpg/HeroSections.kt` so the save
   chain's edits there don't conflict.

### 3.3 Values that need more than the hero row, and their freshness
`next`, `quests`, `goals`, `gm`, and the first win/combo part of `streak` need titles, sessions and today's game day as
well as the hero. They are computed by the code the phone's own screens use and carry the game day they were computed
for: `"day": "2026-12-17"`.
- **Reader:** a day-stamped section whose `day` is not today's game day (the web has the day rules, `web/dayrules.js`)
  is shown greyed with "from <day>; open Hobbies on your phone to refresh", never as today's numbers.
- **Writer:** the view's fingerprint becomes the fingerprint of its own content (minus `heroRev`). When the view
  changed and the hero did not, the existing **view-only write** is used (P7-04a: only while the hero's last
  acknowledged fingerprint equals the current hero; the view names the `heroRev` it describes). No new sync trigger: the
  view goes out with the next normal sync, so a day change alone causes at most one small write when the app next syncs.
- **Freshness** stays exactly P7-04a's rule (`view.rev > hero.rev` or `heroRev == hero.rev`, same `heroGen`, same
  `epoch`). A view that is not fresh shows the fallback summary only; no section is shown from a stale view (R1).
- **R7 (stale calculation):** the view is display only. A view computed before an Undo or a restore can at worst show
  an old number until the next write; nothing reads it back into the hero, on any client, so it can never undo or pay
  anything. The phone never reads `hero_view` except in tests and the strict read-back.

### 3.4 Readers
**Web (C2, C3).** New files `web/heroview.js` (strict reader + freshness rule, a port of `HeroView.read/shown/fallback`
with the phone's golden cases) and `web/hero.js` (pages); `app.js` only gets the two tabs. `profile.js` `applyRow` keeps
`rpg/hero_view` beside `rpg/hero` with both `rev`s.
- **Hero tab (C2):** hero card (F1, F2, F4), streak and tokens (T18, F9), next reward (F5), quests and raid (F6), goals
  (F7), game master line (F8), the finish recap line (T9) and the per-title history on the title sheet (T5).
- **Collection tab (C3):** bosses with the "Boss defeated" page (F11), companions (F12), card book (F13; holo drawn
  flat, keyboard and touch), trophies and ranks (F14), events (F18).
- States every page has: fresh; "updating from your phone" (fallback summary only); "from an older app"; no hero yet;
  offline (last read kept in memory only, never in a service-worker cache; audit T14).
- Pictures before C6: the art the web already ships (icons) and drawn placeholders. No phone picture is fetched.
- Look: the dark, cozy style of the app (rule 10, `UI_UX_SPEC.md`). The page design is a taste choice (G06): C2 starts
  with a mock for the owner before the page is built.
- No hero action and no generate button anywhere (AM-02, rule 14).

**Claude connector (C4).** `get_hero` reads the view through the same reader (shared TS port, golden cases); when the
view isn't fresh it returns the fallback summary with `"state": "updating"`. New read-only tools `get_quests` (quests,
raid, goals, next reward, game master line), `get_collection` (cards, companions, trophies, bosses) and
`get_title_history` (runs). Never returned to Claude: look ids (already the rule), and custom goal names (§3.5).
All `readOnlyHint`. The connector lives under `supabase/`: its PR is owner-merged, and nothing is deployed (rule 8).

**T24 id kinds.** `web/ids.js` and `ids.ts` learn to *recognise* the phone's kinds the sections mention (`hid`, `cmp`,
`cml`, `exp`, …; the exact list is taken from `data/Ids.kt` at build time) so a reader can check an id's shape. They
are never minted off the phone. `ids-check.mjs` gets the golden rows; nothing existing is re-keyed (rule 4).

**One read (DEFERRED P7-04a-7).** The freshness rule is already safe when hero, view and head are read separately; a
single database function only avoids a needless "updating" flash. Readers are written against a small `readHero()`
seam that does the separate reads now and switches to the one-read function when the P7-04b server drafts are
deployed at P7-13. Wave C therefore does **not** wait for P7-04b.

### 3.5 Privacy: what G09 re-approves (D607, owner card)
What the readers would show, by kind of data:
| Kind | Examples | Online today? | Web (owner's login) | Claude |
|---|---|---|---|---|
| Hobby numbers | level, XP, gold, stats, tiers, streak, tokens | yes (hero row) | show | return |
| Hobby progress | quests, raid, goals with a title or hobby, bosses, runs, cards, trophies, events | yes (hero row) | show | return |
| The owner's own words in the hero | hero name and words (D194), companion names | yes (hero row) | show | return (hero words already are, D194) |
| Free text the owner typed | **custom goal names** | yes (hero row) | show | **not returned**: Claude gets "a custom goal" + progress (pick under D198; the owner can widen it) |
| Story text, character memories | chapters, scenes, talk | **no** | D608 | never in the first builds |
| Pictures | hero, companion, card pictures | **no** | C6, as D279 = A | never bytes; names only |
| Private side | prayer, gym, private box, private XP, strength-stage looks, private achievements | no, never | never | never |
| Phone-only by earlier decisions | vault, ledger, release data, spending, picture library, backups | no, never | never | never |

Proof the builds owe before any reader is accepted (C04, I10):
- **No private input (inference test).** The view equals a recomputation whose inputs have no private type at all;
  the same hero with very different private-side activity (private XP, strength stage, private look worn) gives a
  byte-identical view. `check-private-boundary.sh` gets a rule: `cloud/HeroView*.kt` never names the private packages.
- **Appearance.** The only look value is "own look" or nothing; no stage, no look id, no job id (P7-04 §4.3).
- **Cross-profile.** Another login reads neither row (existing RLS test pattern in `supabase/tests`), repeated for
  `hero_view`.
- **Claude output.** A test walks every connector tool's output for the fixture hero and fails on any look id, custom
  goal name, `seed`, `claimed`, or key outside the tool's allow-list.
- **Public repository (rule 16).** Fixtures use invented heroes, titles and names only.

The card (D607) asks one thing: may the web and Claude show this hobby-only hero view? Options and the recommendation
are in §7. G09 itself stays OPEN until the later proof and the owner's explicit closing; the card is its re-approval
step for the readers.

### 3.6 Story on the web (F15, D608; same card)
Story text is not online. Putting it online means: the phone uploads each *unlocked* chapter as its own display row
(the server already accepts further `rpg` rows from the hero writer, no schema change), with the same freshness idea,
a size cap, and deletion when the owner clears story data on the phone; the web gets a reader page with the P5-01
spoiler rules; the story sync contract gets the ChatGPT review (rule 19).
**Recommendation: not in the first release.** The story writer is still the mock one (the real writer waits for
P6-01b), the text is long, and nothing else depends on it. The web lists the unlocked chapter *names* with "read it in
Hobbies on your phone". If the owner wants the reader, it is build C5 and can be added later without redoing C1–C4.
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
| **C1** phone: view v2 | sections, classification table + guard, day-stamped values, content fingerprint, strict v2 reader, golden fixture heroes + expected views in `test-fixtures/p7-06/`, debug hook + smoke section | `cloud/HeroView.kt`, new `cloud/HeroViewSections.kt`, `SyncEngine.pushHero` (fingerprint only), new `P706Hooks.kt`, `smoke-sections/` | LOW-RISK; **touches sync** | 2 internal (high effort) + ChatGPT | auto (D310) with the `ChatGPT:` line | D607 answered; P6-08+09 save part (#210) merged, so `sets` and the hero field list are final for now |
| **C2** web: Hero tab | reader port, freshness, Hero tab, title history, id kinds (T24), mock first (G06) | `web/heroview.js`, `web/hero.js`, `app.js`, `profile.js`, `ids.js`, `scripts/web-parity-check.mjs`, browser test | LOW-RISK; ids → ChatGPT (same pack as C1) | 2 internal + ChatGPT pack | auto | C1 merged; owner picks the mock |
| **C3** web: Collection tab | bosses, companions, cards, trophies, events; keyboard, narrow widths, missing art | `web/hero.js` (or `web/collection.js`), browser test | LOW-RISK | 2 internal | auto | C2 merged |
| **C4** Claude tools | `get_hero` on the view, three read-only tools, output allow-list test | `supabase/functions/hobbies-mcp/*`, `scripts/connector-check.mjs`, `supabase/tests` | LOW-RISK; ids.ts → same ChatGPT pack | 2 internal + ChatGPT pack | **owner** (`supabase/`) | C1 merged; may run beside C2 (other files) |
| C5 story reader (optional) | only if the owner picks it on the card | phone story upload, `web/story.js` | LOW-RISK; sync → ChatGPT | 2 internal + ChatGPT | auto | D608 = yes; P6-01b |
| C6 pictures (last) | D279 = A upload, signed links, galleries, thumbnails | phone upload, bucket rules, web | LOW-RISK in the repo; server setup = owner card, deploy at P7-13 | 2 internal + ChatGPT | **owner** | staging (D280), storage card |

Order: C1 → (C2 ‖ C4) → C3 → [C5] → [C6]. One ChatGPT pack for C1 + C2 + C4 (D198: packs of 2–3 builds).
Conflicts (rule 18): C1 changes the display row of the shared sync contract, so it does not run beside another build
that changes `SyncEngine` or the wire contract (P7-04b's phone part, if any); it edits no `rpg/` file, so it can run
beside the save chain, but it must be brought up to date and re-run its guard when a save batch adds a hero field.
C2/C3 edit `web/` only. C4 edits the connector only. TestHooks: own `P706Hooks.kt` through the registry.
EXECUTION_ORDER still labels P7-06 RISKY (from the v1.1 index); by D144 these builds are LOW-RISK (D609, as the audit
§4.1 found for P7-05).

## 5. Acceptance criteria
**C1 (phone view v2)**
1. **R1** Freshness unchanged: the P7-04a view and database tests pass with v2; a stale view never shows a section; 20
   interleavings incl. a view-only write for a day change, a lost answer and a retry converge.
2. **R2** A kill between snapshot and write, a refused view, a conflict on both rows: the hero is sent, the view
   converges; the hero is never held back by the view (P7-04a tests, re-run on v2).
3. **R3/R7** Nothing reads the view into the hero or the ledger (static check); a view built before an Undo or restore
   changes no reward when it is written after it.
4. **R4** Strict reader: unknown version, missing/extra top-level key, wrong type, big number as a number → refused
   whole; unknown section → not shown; known section with another version or a failed check → that section hidden,
   the others shown. String-exact read-back over 20 chunk patterns.
5. **R5** No id re-keyed; sections carry existing ids only; `ids-check.mjs` green.
6. **R6/C04** Guard test: every `RpgState`/`StableRewards` field classified SHOWN or HIDDEN; the never-list holds on
   the largest fixture; byte-identical view for two heroes that differ only on the private side; locked things only as
   counts; the private-boundary script covers the view files; privacy guard on every commit.
7. Size cap test (256 KB on the largest fixture hero); caps and `more` counts correct.
8. Day stamp: a section computed for another game day is marked so by the reader case; the view-only write happens
   once, with a normal sync, and never when the hero changed (then both go together).
9. Targeted emulator run `[smoke][smoke-only:B03a,B03b,B04a,B04b,P7-04,P7-06]` + core set on the head commit (the hook
   builds the v2 view from the real hero and checks allow-list, never-list and strict read).

**C2/C3 (web)**
10. The JS reader gives the same verdict and the same shown values as the phone on every golden case (fresh, updating,
    older app, none, refused whole, section hidden, other day), run by `web-parity-check.mjs` in CI.
11. No write of kind `rpg` from the web (static check extended to the new files); no reward value computed in JS.
12. Browser test (Playwright, stubbed backend as in `p705b-browser.test.mjs`): every state of §3.4, keyboard-only
    walk through both tabs, widths 360 / 768 / 1280, missing art, a title id the page doesn't know (B45-T02).
13. Same cosmetic choices as the phone for the fixture hero: worn tiers, title, favourites, "own look" (B27-T05).
14. No profile data in a service-worker cache; nothing fetched from outside the profile's own backend.
15. Owner: mock approved before the build (G06); one short look on the phone's browser after it, on staging or a local
    preview (D165: look and feel only).

**C4 (Claude tools)**
16. Tool outputs equal the golden expectations; the output allow-list test of §3.5 passes; `get_hero` never returns a
    look id; no tool writes; `connector-check.mjs` and the connector DB test green. Not deployed.

**All**
17. No live Supabase change, no deploy (rule 8, D281); RELEASE_GATE's pending-deploy list gets the new web/connector
    rows; B04b real-save blocker still listed OPEN.
18. G09 re-approval (D607) recorded before the first reader merges; the kit's P7-06 "prove" clauses each have a result
    or a written disposition in the build reports (parity matrix, scoped links → C6, spoiler safety → rule 3 of §3.2).

## 6. Decisions
| D | Question | Pick | Type |
|---|---|---|---|
| D605 | Who computes what the web and Claude show | The phone computes everything; readers only show `hero_view`. No reward rule in JS/TS, no hero write off the phone | small (D198) |
| D606 | How the view grows | `hero_view` v2: v1 core + `sec` sections with own versions; allow-list at both ends; unlocked and switched-on things only; day-stamped values with a view-only write; own classification table + guard, default HIDDEN | small (D198) |
| D607 | May the web and Claude show the hobby-only hero view (G09 re-approval for readers)? | **A (recommended): yes: hero, quests, bosses, companions, cards, trophies; story text stays on the phone.** B: as A plus the story reader. C: numbers only. D: not now | **OWNER CARD: privacy** |
| D608 | Story text online (F15) | Recommended: not in the first release; chapter names only; C5 later if wanted. Decided by the D607 card (option B = yes) | owner (same card) |
| D609 | Split, labels, small picks | Builds C1–C6 as §4, LOW-RISK by D144 (EXECUTION_ORDER label corrected); custom goal names not returned to Claude; one ChatGPT pack for C1+C2+C4; readers don't wait for the one-read function; pictures last with their own storage card | small (D198) |

## 7. Owner stops
1. **Now: the D607 card** (privacy). Recommended A. Reason: it is all hobby data the owner's login already holds
   online, nothing private is in it, and story text adds a build for little gain now and can be added later.
2. At C2: the web page mock (taste, G06).
3. At C4: merging the connector PR (`supabase/`), and the ChatGPT pack for C1+C2+C4.
4. Only if wanted: C5 story (D607 = B), C6 pictures (storage card; waits for the staging slot).
5. Going live: the P7-13 deploy cards (rule 8), unchanged.

## 8. Traceability
| Source | Where here |
|---|---|
| Audit Wave C: T5, T9 recap, T18, T24, F1–F9, F11–F14, F18 | §3.2 table, §3.4, builds C1–C4 |
| Audit F15 story | §3.6, D608, C5 |
| Audit F3, F16 pictures; D279 = A | §3.7, C6 |
| Audit F10 vault, §3c phone-only | §3.2 rule 2 (never) |
| Audit F17 world | §3.2 rule 4 (joins when switched on) |
| Audit §4.3 "no test proves web/connector never write `rpg/*`" | exists since P7-04a (`ac10`); AC 11 extends it |
| Audit §4.4 old-phone fallback | §3.2 reader rule, §3.4 states |
| Kit P7-06: read-only hero/cards/trophies/story/galleries, no second writer, nothing private | §3.1, §3.2, §3.5 |
| Kit P7-06: scoped links, low bandwidth | C6 |
| Kit P7-06: spoiler safe, protected future assets | §3.2 rule 3 |
| Kit P7-06: keyboard/touch, holo fallback, missing art, reconnect | §3.4, AC 12 |
| Kit P7-06: privacy inference including appearance | §3.5 proof list, AC 6 |
| Kit P7-06: no production deploy | AC 17 |
| B27-T05, B45-T02 | AC 13, AC 12 |
| I10 (private-filtered projection), I11 (versioned wire, manifests) | §3.5; §3.2 versions, C6 asset list |
| DEFERRED P7-04a-7 (one read) | §3.4 "One read" |
| DEFERRED `hid` id kinds (T24) | §3.4, C2/C4 |

## 9. Risks and open points
- **The hero field list is still moving** (save chain: P6-11b, P7-08 …). Mitigation: default HIDDEN + guard test; a
  section for a new feature is a small follow-up, never a blocker for the save batch.
- **Two code paths for one number** (the phone screen and the view). Mitigation: the view calls the same functions the
  screens call (`NextReward`, `QuestBook`, `GoalBook`, `GameMaster`); a test compares view values with the screen
  models on the fixture heroes.
- **Row size and write frequency.** The hero row is already rewritten whole on each change; the view is smaller. Day
  changes add at most one small write per synced day.
- **Web shows a slightly old hero after a web +1.** By design (D605), labelled.
- **After launch, phone and web update at different times.** Covered by per-section versions (§3.2).
- Staging (D280) still waits for a free slot; C1–C4 don't need it (throwaway database + browser stub), C6 does.
