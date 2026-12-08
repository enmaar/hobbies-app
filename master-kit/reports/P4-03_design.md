# P4-03 — Tracker eligibility and reversible Kobo deactivation: design and test plan

**Status:** design for owner approval (G02 stage "proposal"). P4-03 AUTHORIZED 2026-12-07 16:39 UTC (RISKY). Nothing
below that changes behaviour is built before the owner approves it. Base: `integration` at `87d6409` (P4-02 folded;
Hobbies Test 231 `7cb744f` = technical baseline). Runs in parallel with P4-08 (DESIGN, read-only) under D99: no shared
code, state or contract.

## 0. Authorization record (C01)
| Field | Value |
|---|---|
| Owner instruction | "Merge PR 1 into `integration`. The real app and main stay untouched. *GO P4-03 + P4-08*" (2026-12-07 16:39 UTC) |
| Gate / stage | G02 (tracker amendments): OPEN → this document is the proposal; implementation starts only after the owner approves it; proof (legacy / re-enable / filter tests) is collected after the work, before acceptance |
| Scope | reversible Kobo switch (default off), archive of unfinished Kobo books, one shared eligibility rule for every place that picks or suggests a title, DEF-27 and DEF-29 fixes, Android / web / connector golden cases, old-client behaviour |
| Out of scope | metadata / IGDB / HttpFetch (P4-04 half of G02), live Supabase (rule 8, D85), `main`, real saves, spending, P4-08 files |
| Spec files (hash-verified against `master-kit/v1.1/MANIFEST.tsv`, 11/11 match) | `prompts/P4-03.md`, `specs/AUDIT_CORRECTIVE_CONTRACTS.md` (C01, C08, C11), `specs/ARCHITECTURE_AND_DATA.md` §§1–6, `DECISIONS_AND_GATES.md` (G02, D01/D55 precedence), `TESTING_AND_ACCEPTANCE.md`, `registers/ORIGINAL_BATCH_CROSSWALK.md` (B26, B28, B31, B45, B46), `registers/ORIGINAL_ACCEPTANCE_CASES.md`, `registers/INTEGRATION_ACTIVATION.md` (I11), `registers/REQUIREMENTS_RECONCILED.md`, `registers/DEFERRED_RECONCILED.md`, `registers/NEW_FEATURES.md` (Idea-A3) |
| Primary original cases | none. B26/B28/B31/B45/B46 cases belong to P4-14, P5-02, P5-03, P7-04…P7-07; this batch only keeps their clauses true (no retroactive loss, quiet mode, no duplicate reward) |
| Trace | B26, B28, B31, B45, B46; O12, O16, A10, A12, A16, Idea-A3, DEF-27, DEF-29; C01, C08, C11; I11 |

## 1. What the code does today (checked on `87d6409`)
1. **Kobo is a full moment** (`Moment.KOBO`, e-books, +5 %). It appears in Home cards, the Continue bar, What now (by day and as one of the two "calm" night moments), the widgets, the quick-action shortcuts, the scroll catcher at night ("I'm grabbing my Kobo"), quick add (every e-book lands on Kobo), the Add screen, Library actions, Up next promotion, the daily quest pool ("Read 10 % of your Kobo book"), the weekly golden day, the Mage class bonus, web (`app.js`) and the Claude connector.
2. **Hiding a moment (B13/D55)** only takes it off Home, the Continue bar and What now. Widgets, quests, golden day, promotion, web and Claude still treat it as active. The kit says hiding is not deactivation (D55).
3. **DEF-27 (real).** When nothing is eligible, three fallbacks can pick a hidden moment or the car:
   - What now sheet: `Suggest.pick(all active moments)` is used when the smart ranker returns nothing, with no hidden/car filter;
   - `Suggest.clockGuess` ends with `?: order.first()`, which can name Bedtime even when Bedtime is hidden or has no pick;
   - `WhatNow.quickPick` with Smart off subtracts hidden moments but **not the car**.
4. **DEF-29 (real).** With Smart What now off, the sheet uses `Suggest.pick(active)` (hidden moments included) while the Continue bar uses `quickPick` (hidden moments removed), so the two can disagree.
5. **Quests and golden day** are already built only from moments that have a current pick (`activeMoments`), and B03a fixes each day's three quests once. So a moment without a current pick never gets new quests or golden days, and today's fixed quests and every claimed reward stay.
6. **Shelves (B18/B21).** `Item.shelf` is free text read only while the status is `ON_HOLD`. Older web / connector / phone code shows an unknown shelf as **Paused** (never suggested, never a current pick). No Room or backup format change is needed for a new shelf value.
7. **Settings sync** is field by field (`ui.*` fields in the settings row); a new field is ignored by older clients and does not change the seal of older backups (`EncodeDefault.NEVER`).
8. Release tracking (B25/D86) has no e-book source, so Kobo books are never followed. Nothing to change there.

## 2. Proposed decisions (to approve)

### D100 — One Kobo switch, off by default, reversible
- New setting **Settings → Home → Kobo reading: On / Off**. Default **Off** for new installs *and* on the update (owner direction A3: "five active moments by default"). Turning it back on is one tap.
- Only Kobo gets this switch (the other moments keep the B13 "hide from Home" option, which stays exactly as it is).
- Stored as one more settings field (`ui.momentOn.KOBO`, true/false) that syncs to the online profile like the other `ui.` fields, travels in backups, and is ignored by older apps.

### D101 — What happens to Kobo books (archive, never delete)
- When Kobo is off, the **current Kobo pick and the Kobo Up next queue move to a new "Archived" shelf** (status `ON_HOLD`, shelf `ARCHIVED_PICK` for the book that was the current pick, `ARCHIVED` for queued books; queue order kept).
- Someday, Paused, Caught up, Abandoned and Finished Kobo books are **not touched**.
- Nothing is deleted or re-keyed; no log is written; progress, notes, ratings, tags, covers, history, stats, completions, XP, gear, stickers and every claimed reward stay exactly as they are. Library shows the books under **Archived** with "Kobo is off" and they stay searchable and exportable.
- Archived books are set aside like Someday: no +1, no new timer, no "Open in". A timer that is already running can always be stopped.
- **Turning Kobo on** puts them back exactly: `ARCHIVED_PICK` → current pick, `ARCHIVED` → Up next in the old order. No log is written, so **no reward, quest, loot or surprise can be paid again** (rule 5).
- **The switch wins:** while Kobo is off, the phone keeps "no Kobo current pick or Up next" true. If one appears anyway (an old backup restored, an older web page or connector, sync), the phone archives it again at the next start / sync / restore finish, in one database transaction, through the normal sync path (so web and Claude see it too). This is the same edit a person could make by hand; it never touches IDs.

### D102 — One eligibility rule, used everywhere
A single function decides which moments may be picked or suggested **right now**. A moment is out when it is: switched off (Kobo), hidden from Home (for Home, Continue and What now only, as today), the car (never suggested, D76), or without a current pick. Every surface uses it:

| Surface | With Kobo off |
|---|---|
| Home moment cards, Continue bar, What now (day and night) | no Kobo card or suggestion; at night only Bedtime is "calm" (D76 night rule and D60 bedtime flow unchanged) |
| Widgets (moment and pick widgets), quick-action shortcuts | no Kobo pick; a Kobo-only widget shows "Kobo is off" |
| Scroll catcher at night | offers putting the phone down / Bedtime, never the Kobo |
| Up next promotion, Start now, Move to Up next, Add, Quick add | no Kobo current pick or queue; a new e-book goes to **Someday** with the note "Kobo is off: saved to Someday"; actions on an archived book say "Turn Kobo on in Settings first" |
| Daily quests, golden day | automatic: Kobo has no current pick, so from the next new day there is no Kobo quest or golden day. Today's already-fixed quests and every claimed ID stay (no change to how rewards are calculated) |
| Stats, Fame, history, completions, recap, Mage bonus text | unchanged: Kobo history stays visible |

### D103 — DEF-27 and DEF-29 fixes
- Every fallback uses the same eligible set. When nothing is eligible, the app shows an **honest empty state** ("Nothing to suggest right now: pick something in Library") instead of guessing a hidden, switched-off or car moment. `clockGuess` no longer returns a moment that has no current pick.
- Smart What now **off**: the sheet shows exactly the Continue bar's pick (same function, same inputs), so they always agree.
- The car stays out of every suggestion in both modes (D76). Bedtime routine D60 and quiet / driving rules are unchanged.

### D104 — Web and Claude, and older clients
- Web and the Claude connector read the switch from the settings row: Kobo is shown as "off", archived books as **Archived**, and while Kobo is off they **refuse** making a Kobo book the current pick, adding one to Up next, or logging on an archived book, with a plain message. Reading history stays allowed.
- Shared golden cases (`test-fixtures/p4-03/eligibility-cases.json`) run on the phone (unit test), web and connector (`scripts/eligibility-check.mjs` in CI): disabled Kobo, re-enabled Kobo, hidden + car + night combinations, empty state, legacy six-moment save, old client and pending outbox.
- **Older clients** (the live web page and connector until the final release, D85; an older phone build): they see archived books as **Paused** (never suggested, never a current pick on their own). If someone deliberately makes one current there, the phone archives it again (D101, the switch wins). No field is lost: older clients keep unknown shelf text unchanged.
- No live server change in this batch (rule 8, D85): the updated web page and connector ship with the final release.

### Rule change needed (owner approval)
Root `CLAUDE.md` rule 10 and the master-kit product identity say "six moments". Proposed new wording of rule 10: *"Keep the dark, cozy look, the moments (one active title each, plus Up next; five on by default, Kobo can be switched on in Settings and its history always stays), the painted hero art and calm behaviour in the car and at bedtime."* The kit's own precedence table already says "D01 six moments vs A3: five default active, reversible Kobo, original history retained".

## 3. Risk and versions
- **RISKY** (writes save data: item status/shelf; settings that sync).
- **No Room schema change, no backup format bump** (shelf is existing text; the new settings field is optional). Older-format refusal stays as it is.
- No reward rule change: archive and re-enable write no logs; quests/golden already depend only on current picks.
- Old-production → candidate and Test 231 → candidate upgrade, restore and refusal are re-run (C08).

## 4. Test plan (proof after the work)
**Unit (Kotlin, run in CI):** eligibility for every combination of Kobo on/off × hidden × car × night × empty; archive / re-enable round trip keeps IDs, order, progress and fields byte-identical except status/shelf; re-enable twice is idempotent; no log written; quests and golden day for a day with Kobo off never contain Kobo, and an already-fixed day keeps its quests; claimed IDs unchanged; legacy six-moment save (P4-02 synthetic v2/v3 + build-192 v9 fixtures) restores and then archives with no new reward; restore of an old backup with an active Kobo book ends archived; DEF-27 cases (nothing eligible → empty state, never hidden/car); DEF-29 (sheet == Continue with Smart off); quick add of an e-book with Kobo off → Someday.
**Shared golden cases:** the same JSON run by phone, web and connector (CI step), including old-client reading of `ARCHIVED` as Paused and a pending outbox edit that tries to make an archived book current.
**Connector DB test (isolated CI database):** refusal of set_current_pick / log on an archived book while off, allowed after re-enable.
**Targeted emulator check (one, at the end, on Hobbies Test):** batch steps (switch off → archived; Home / Continue / widget / What now / quick add show no Kobo; switch on → book back as current pick with the same progress, hero XP and claimed rewards unchanged) plus the core set: install, update over Test 231, startup, +1, backup / restore round trip.
**Owner phone test:** one short checklist on the new Hobbies Test build.

## 5. Estimated time (padded)
Implementation 3–4 h, unit + golden tests 1–2 h, CI + emulator ~40 min, report ~30 min: about **6–8 hours of work after approval**, so READY FOR REVIEW most likely late tonight or tomorrow morning (Brussels time).
