# P4-16 design: Basic-Fit attendance and weekly fitness progression

Status: **DESIGN, waiting for the owner's card** (paper only: no app code, fixtures, builds, tests or spending).
Building waits until **P4-15a is accepted and merged** (P4-16 reuses its habit engine and is the second feature on the
P4-12b private box).
**Authorization record (C01):** owner card 2026-12-13 17:02 UTC, option "P4-16 design + P4-17 prep" (thread "Find
batches to run alongside P4-15"; `EXECUTION_ORDER.md` row of that time). Gate + stage: **G13** (and G12 for the shared
habit rules), design stage only. Permitted: this read-only design, the G13 read-only feasibility check and one owner
card. Evidence due now: this design and its two independent reviews; evidence due after the build: §5. No spending, no
real data, no server or Supabase change, no Basic-Fit account access, no location reading; G12 and G13 stay **OPEN**.
Branch `claude/project-thread-8imyi3` from `integration` `2f53cec`.
Kit files read (read-only, to `/tmp` only, every hash matches `v1.1/MANIFEST.tsv`): `prompts/P4-16.md`,
`specs/AUDIT_CORRECTIVE_CONTRACTS.md` (C01, C05, C06, C11), `specs/ARCHITECTURE_AND_DATA.md` §§1–6,
`specs/PROGRESSION_AND_FEATURES.md` §§1–3, `specs/BEHAVIORAL_DESIGN_BIBLE.md`, `DECISIONS_AND_GATES.md` (G12, G13),
`TESTING_AND_ACCEPTANCE.md`, `ROADMAP_REVISED.md` (P4-16, P5-04, P5-05), `registers/NEW_FEATURES.md` (A12),
`registers/REQUIREMENTS_RECONCILED.md`, `registers/ORIGINAL_BATCH_CROSSWALK.md`, `registers/ORIGINAL_ACCEPTANCE_CASES.md`,
`registers/INTEGRATION_ACTIVATION.md` (I02, I13), and the private questionnaire register (answers 8.1–8.5, R15, R19,
R20: nothing copied here beyond the approved rules the public kit index already names).
Binding here: D25, D30, D93 (privacy scope), D110, D144, D145, D157, D158, **D159** (private box and its reward
invariant), **D161** (P4-15 habit engine, option R "shown together, saved apart", 8 XP per salat); gates **G12**, **G13**;
contracts C01, C05, C06, C11; integration rows I02, I13; rules 4–8, 14–16, 20, 24.

**Privacy rule for this file (rule 16, D93).** Generic feature only. No gym address, club, coordinates, schedule or
real routine of the owner appears here or anywhere in the repository; the owner enters a gym spot in the app, where it is
stored only in the private box.

## 1. Goal and scope
1. **Count real Basic-Fit visits** (attendance only: no duration, exercises, calories or home workouts), at most one per
   game day.
2. **Weekly rule** (owner answers 8.2, 8.3, R19): target **2 visits per RPG week** (Monday 04:00 → next Monday 04:00,
   the hero's existing week, `DayRules.weekStart`); normal reward per visit; a **large bonus for the 3rd visit**; a
   **fitness streak** of weeks that met the target; a **training bonus** while the streak is alive. A missed week resets
   the streak and switches the training bonus off until the next week that meets the target. Nothing earned is ever
   taken back, and no hobby rule changes.
3. **Verification** (R20, G13): the owner confirms a visit with one tap; an optional one-tap location check marks it as
   "checked" (§3.2). No Basic-Fit login inside Hobbies.
4. **Hero muscular evolution trigger (I02):** strength stages unlocked by met weeks, stored as stable once-only triggers;
   the hero art that shows them comes later (P5-04/P5-05); until then the stage shows as "pending look".

**Proposed split:** P4-16 is one build (call it P4-16a only if the owner adds the Basic-Fit export import later as a
P4-16b, §3.2 V3). No reminders, no background work.

**Not in this batch:** reminders or automatic gym detection (C09 background work; P7-02 rituals); any Basic-Fit account
connection; hero art (P5-04/05); sync or projection of fitness numbers (FQ05, P7-04); a readable export (P7-08); server,
Supabase, web or connector changes; AI spending; a new library.

## 2. What exists today (checked on `integration` `2f53cec` and the P4-15a branch `claude/project-thread-zqw5bk`)
- RPG week = game days Monday–Sunday, 04:00 to 04:00 (`DayRules.weekStart`, `RpgEngine.kt:357`); game day per log uses
  its own zone (B03b, DST-safe).
- P4-12b private box (merged, #33): `PrivateRecord(id prv_…, kind, body JSON, tombstones)`, `PrivateClaim(eventId, at,
  amount, note)`, box restore = records exact + claims union; D159: private claims never enter the hero's `claimed`,
  ledger or XP.
- P4-15a habit engine (being built, D161): `habit/Habit.kt` with `HabitIds` (kind `habit.mark`, event id
  `habit:<habitId>:<date>:<slotKey>`, record id `prv_` + SHA-256 of the event id), `HabitRules` (`EDIT_DAYS = 2`),
  `HabitStats`, `HeroDisplay.combined(hero, privateXp)`; marks and claims written in one box transaction
  (`BoxEngine.markWithClaim`); settings history by "applies from" date; "Habits" hub on the Hero tab. **P4-16 uses the
  names as merged**, not this paragraph.
- The app already holds usage access (`PACKAGE_USAGE_STATS`, scroll catcher). No location permission on `integration`
  (P4-15a may add approximate location for "use my location once").
- No fitness, gym or training code exists.

## 3. Design

### 3.1 Fitness as a habit (reuses the P4-15 engine)
- `habitId = "fitness"`, **one slot per game day**, slot key `visit`. Event id `habit:fitness:<gameDay>:visit`; record id
  derived from it, so a double tap, a retry, two coroutines or a restore can never make two visits for one day.
- The visit's game day comes from the tap time and zone (`DayRules.gameDay`), so a visit after midnight but before 04:00
  belongs to the day before, like a late episode. Old visits keep their own `at` and `zone`; travelling never moves them.
- **Mark body** (box only): `at`, `zone`, `method` = `tap` | `checked` (location check passed) | later `import` (V3).
  Nothing else: no coordinates, no club name, no duration.
- **Editable days:** today and the previous 2 game days (`EDIT_DAYS`), never the future; older visits read-only. A late
  visit is never "checked".
- **Unmark** tombstones the record; its claims stay as provenance and stop counting (§3.3), exactly as in P4-15.
- **Rest week:** a box record `habit:fitness:rest:<monday>` (kind `habit.rest`) for illness, holiday or a closed gym,
  allowed for the current week or the last ended week inside the edit window. A rest week is neither met nor missed: the
  streak pauses (no +1, no reset), the training bonus carries over, no bonus is earned in it. No limit and no message
  about it beyond a calm "Rest week" label (owner choice, §6).
- **First week:** the week in which fitness is switched on never counts as missed. Weeks while fitness is off are paused
  like rest weeks.
- Week results are **derived from the records whenever they are needed** (no background job, no stored "missed" flag):
  `met` = 2+ live visits; `missed` = an ended, non-rest, non-first week with fewer; so a late tap or an unmark inside the
  edit window always gives the right answer, and a box restore reproduces everything.

### 3.2 Verification (G13 read-only feasibility check)
Checked 2026-12-13 from public sources only (no login, no API call):

| # | Route | Finding | Verdict |
|---|---|---|---|
| V1 | Official public API or partner integration | None published. The Basic-Fit Android app (`com.basicfit.trainingApp`, Play listing updated 9 Dec 2026) shows club visits to the member and lists "connecting your devices"; its data-safety label says no data is shared with third parties. | Not available |
| V2 | **Tap + optional one-tap location check** | Works offline on the phone, no account, no background permission; Android gives one current location on request (`getCurrentLocation` API 30+, single update with timeout on 26–29). | **Recommended** |
| V3 | Basic-Fit personal data export (My Basic-Fit → "Export my information", JSON) | A third-party README describes a JSON export containing visits; not confirmed current. A supported route (the member's own GDPR data), manual and occasional. | Optional later: the owner checks once whether the export exists and lists visits; if yes, a small P4-16b "import visits from the export file" can be designed |
| V4 | Unofficial app API (open-source clients reusing the app's own login) | Exists, but impersonates Basic-Fit's app login (OAuth + PKCE behind a browser challenge, rotating refresh tokens), would keep a Basic-Fit credential on the phone, can break at any time and is not a supported integration; Basic-Fit has sent takedown requests to other unofficial tools. | **Rejected** (C01 supported-only, rule 9 secrets) |
| V5 | Health Connect / Google Fit | Nothing found showing the Basic-Fit app writes visits there; Google Fit is being retired for Health Connect. | Not available |
| V6 | Automatic geofence | Needs "all the time" background location, C09 background approval, battery cost; Hobbies Test has no background work. | Not now (P7-02 may revisit) |

**V2 in detail (only on the owner's tap):**
- **Gym spots:** up to 5, saved in the box only (4 decimals, about 11 m), set by "Save this spot (I'm at the gym now)"
  or typed. A gym is a public place, but it is still kept private.
- **"I'm at the gym":** asks precise location only on this tap (Android 12+ may grant approximate only), takes **one**
  reading, computes the distance to the nearest spot **in memory**, then drops the reading. Checked when accuracy ≤ 150 m
  and distance − accuracy ≤ 150 m and the reading is not a mock location (`isMock` / `isFromMockProvider`). Only
  `method = checked` is stored.
- **Not checked** (no spot, denied, approximate only, timeout, too far, mock): a calm line "Couldn't confirm the place."
  with **"Count it anyway"** (manual confirmation, R20) → `method = tap`. Permission denied or revoked never blocks a
  visit.
- **Counting:** a checked and a tapped visit count the same (owner choice, §6); the check only adds a small "checked"
  mark in the list. Honest by design: it is the owner's own app.
- Optional extra (off by default, owner choice §6): because usage access exists, Hobbies could show a gentle "Were you
  at the gym today?" on the fitness card when the Basic-Fit app was opened that game day. It reads only "opened today:
  yes/no" for that one package, locally. Not proposed for this build unless the owner wants it.

### 3.3 Rewards (C05 row "Fitness / prayer": habit event, private provenance; option F below)
All private claims in the box (D159), amounts **frozen** at claim time, **paid once** per event id (rule 5). A claim
**counts while its condition holds** (same idea as P4-15's "Σ claims whose mark is live"), so an unmark or a rest-week
change can never keep a bonus whose reason is gone, and putting it back never pays twice.

| Claim (event id) | Paid when | Counts while | Proposed amount (simulate first) |
|---|---|---|---|
| `habit:fitness:<day>:visit` | visit marked | the visit is live | **V** XP (e.g. 40) |
| `habit:fitness:<day>:visit:train` | visit marked while the training bonus is on | the visit is live **and** the bonus would still be on for that week | **+T %** of V (e.g. +25 %) |
| `habit:fitness:week:<monday>:bonus3` | the 3rd live visit of the week is marked | the week has 3+ live visits | **B** XP (e.g. 100) |
| `habit:fitness:week:<monday>:met` | 2nd live visit of the week | the week has 2+ live visits | 0 (milestone marker) |
| `habit:fitness:muscle:<n>` | total met weeks reach stage n's threshold | always (never revoked) | 0 (I02 trigger) |
| `habit:fitness:milestone:<id>` | visits 10/25/50/100/250/500, met weeks 4/12/26/52/104 (counted, not in a row) | always | 0 |

- **Training bonus on** = the most recent ended non-rest week met the target (rest weeks are skipped when looking back;
  the first week counts as met for this purpose). **Off** after a missed week; back on once a later week meets the target
  (from that week's end). Only future visits are affected; past claims are untouched.
- **Fitness streak** = consecutive met weeks back from the last ended week, skipping rest and off weeks; the running week
  never breaks it before it ends. A missed week resets it to 0: the one approved negative consequence (R19), shown calmly:
  "New week, new start: 2 visits turn the training bonus back on." No red, no "missed" list, no hobby effect.
- **4th visit and more** in a week: the normal visit amount V (no extra bonus).
- **Muscle stages (I02 producer):** stage 1–5 at **4 / 12 / 26 / 52 / 104 met weeks** (counted, never reset, never
  lowered). Each unlock is one claim; the fitness screen shows "Strength stage n: new hero look arrives with the hero
  update" (pending display, C06). P5-04/05 read the claims and show the look **exactly once**; no retro grant for weeks
  before fitness was switched on.
- Numbers V, T, B and the stage thresholds are **proposals**: before the build, the P4-14a simulation tools run fitness
  profiles (steady 2/week, 3/week, irregular, missed week and recovery, rest weeks, long break) next to the hobby and
  prayer profiles, and the owner picks the numbers on a numbers card (B26-T04, as in P4-15).

### 3.4 Fitness XP and the hero
**Recommended (option F): "private, shown together" (the D161 / option R pattern).** Fitness XP is private XP: the Hero
screen on the phone shows `hero.xp + privateXp` (prayer + fitness), with the private part shaded and "includes habit XP".
Everything the hero saves, syncs, spends or sends stays hobby-only and unchanged (hero file, `claimed`, ledger, gold,
D30 floor, perks, armor, titles, notifications, recaps, `rpg/hero` row, widget, AI requests). The training bonus boosts
**gym visit XP** only. No backup-format change, no hero field, no Room change.

**Alternative (option H): "the gym boosts your hobbies".** While the training bonus is on, **all hobby XP** gets
+T % (like the favourite-hobby +20 %, D157). That changes the saved hero: a new stable field of weekly results (like
`favs`/`modes`, stamped, never back in time) in `rpg_state.json`, a backup format bump (17), `RpgStore` reading the box
week results into the hero round, and weekly gym results going online in the `rpg/hero` row (visible to the web and the
Claude connector). Label RISKY (new backup format), longer build, ChatGPT review, and a FQ05-style decision that fitness
weeks may be visible online. Visits themselves still stay in the box.

### 3.5 Screens (Ds.kt components, dark cozy look, D57 unchanged)
- **Settings › Habits › Fitness:** switch on (box set-up if not done by prayer), gym spots, "Delete fitness data"
  (two-step, encrypted safety copy first; tombstones fitness records only, claims stay, prayer untouched).
- **Fitness screen** (from the "Habits" hub on the Hero tab): this week "1 of 2" with a soft 3rd-visit badge, the big
  "I'm at the gym" button (plus "Count it anyway"), "Forgot to tap?" for 2 days, rest week, streak and training bonus
  line, strength stage, milestones, a calm month view (dots on visit days only). Calm in the car and at bedtime.
- Optional Home card (P4-15's "Habits" card, off by default, box setting): "Gym 1 of 2 this week".
- **Never** on widgets, notifications, recaps, What now, share sheet or shortcuts.

### 3.6 Privacy boundary (G09 inventory, this batch's part)
- Fitness settings, gym spots, visits, rest weeks, claims, stages and milestones: written only by the phone, stored
  only in the P4-12b box, copied only as encrypted `.hbox` containers. Never: Room db, DataStore, `UiPrefs`, sync, cloud
  rows, hero file or row (option F), web, connector, AI requests, notifications, widgets, CrashLog, logcat, game backup,
  Android backup.
- A location reading exists only in memory during one check; never stored, logged, sent or put in an exception message.
- `scripts/check-private-boundary.sh`: the fitness package and screens join the allowlist with the same import bans as
  `habit/` and `prayer/` (no network, sync, cloud, generation, `Log`, `CrashLog`); `CrashLog` hides traces naming them.
- The P4-15 non-interference harness gets a fourth run: fitness on with visits, checks, rest weeks, a missed week and
  stage unlocks; every listed channel identical to the run without (option F).

### 3.7 Hobbies Test, backups, IDs
- Fitness works in Hobbies Test with a **public sample gym spot** and synthetic visits. Test hook `test_p416` (set clock
  and zone, inject a fake location reading or a denial, mark/unmark, rest week, read private XP, streak and stages)
  never writes spots or readings into its result file. A `P4-16` section in `scripts/smoke.sh`.
- **Option F:** no game backup format change, no hero field, no Room or box schema change (box records already carry any
  kind). New ID schemes only for new record kinds (rule 4): the event ids in §3.3, `habit:fitness:rest:<monday>`, derived
  `prv_` ids.

## 4. Risk label and review route (D144, rule 19)
- **Option F:** adds no backup format, migration, signing or release → **LOW-RISK** (the kit proposed RISKY; the owner
  confirms the reclassification on the card). It adds new ID schemes and save content in the encrypted box, so it gets:
  2 internal reviewers at high effort, **one ChatGPT review** (rule 19: IDs and save content), a targeted emulator run
  `[smoke][smoke-only:P4-16]` with the core set, and an owner phone test including **one real gym check** (G13 "physical
  evidence with permission"; the report records only "checked: yes/no"). Runs alone (no parallel batch touching
  persistence or sync, rule 18).
- **Option H:** RISKY (backup format 17): the same plus an individual phone test and the format-restore checks.

## 5. Acceptance criteria (executed evidence for each)
| # | Check | Covers |
|---|---|---|
| 1 | Duplicate visit: double tap, retry, concurrent taps, restore = one record and one claim per game day; unmark/re-mark pays once | prompt, C05, rule 5 |
| 2 | Week boundary: Sunday 23:59, Monday 03:59 (still Sunday's game day) and 04:00; DST weeks; zone change mid-week never moves old visits; late tap for last week inside the edit window updates met/streak/bonus correctly | prompt, B31-T02 |
| 3 | Missed week → streak 0, training bonus off, earned XP and stages unchanged; next met week → bonus back for later visits only; rest week pauses; first week never missed; switching off pauses | R19, B26-T02, BDB |
| 4 | Claims count only while their condition holds: unmark the 3rd visit removes bonus3 from the total, marking it again restores it without a new payment; training-bonus claims follow the previous week's state | C05, rule 5 |
| 5 | Verification: checked inside the radius; denied, revoked, approximate-only, timeout, too far and mock → "Count it anyway" works; no reading stored, logged or sent (grep + boundary script + request-log comparison) | G13, R20 |
| 6 | Muscle stages unlock once at the approved thresholds, never lower, survive box backup → *Simulate a new phone* → restore; no retro grant before switch-on; P5-04/05 pending display | I02, C06 |
| 7 | Privacy: four-run non-interference harness identical on every channel (option F); boundary script green; crash text has no fitness content | G09, C04 |
| 8 | Totals equal records (week counts, streak, XP) after edits and restore | B42-T02 |
| 9 | Exact rates = the owner's numbers card after the simulation | G13, B26-T04 |
| 10 | Unit tests green; targeted emulator run with the core set; owner phone test (§7) | D32, D145 |

Inherited cases: **no primary case** for P4-16; the B26/B27/B28/B29/B31/B42/B45 clauses that touch it (recoverable
penalties, no retro loss, duplicate/undo, timezone, totals equal records) are covered by rows 1–4 and 8; the rest belong
to their own batches (P5-02/03/04/05, P6-10, P7-05/06). **I02:** producer done here, consumer P5-04/05, stays PENDING
until then. **I13:** fitness feeds no recommendation or discovery consumer now.

## 6. The owner's choices (one card)
**Main choice: how gym XP shows with the hero:** **F. private, shown together (recommended)** or H. the gym boosts all
hobby XP (RISKY, weekly gym results online).

**Rules approved together (change any line):** 2 visits per RPG week (Monday 04:00 week); one visit per game day; 3rd
visit large bonus, 4th+ normal; numbers V/T/B and stage thresholds on a numbers card after the simulation; missed week =
streak reset + training bonus off (until a met week), nothing earned lost; rest weeks without limit; first week never
missed; "Forgot to tap?" for 2 days; verification V2 (tap + optional location check; checked and tapped count the same);
V3 export only if the owner confirms it exists; V4 rejected; no Basic-Fit app hint for now; muscle stages 4/12/26/52/104
met weeks, look arrives with P5-04/05; label LOW-RISK with the full review route in §4.

## 7. Owner phone test (after the build; Hobbies Test only)
1. Settings › Habits › Fitness: switch on; save a gym spot (or use the sample spot).
2. At the gym: "I'm at the gym" → "checked". Elsewhere: "Couldn't confirm the place" → "Count it anyway" works.
3. Second tap the same day does nothing new; "Forgot to tap?" for yesterday.
4. 3 visits in a week (test hook clock) → bonus; a missed week → streak 0 and bonus off, XP and stage unchanged; a rest
   week keeps the streak.
5. Hero tab: XP bar includes the private part (F); gold, armor, skill points unchanged.
6. Back up, *Simulate a new phone*, restore the box: visits, streak, stages come back.

## 8. Risks and residual risks
- Tapped visits are on trust (no supported Basic-Fit data); the location check proves place, not a workout.
- GPS indoors can be off by more than 150 m; then "Count it anyway" is one tap.
- Option F: the Hero screen level can be higher than the level that pays gold, armor and skill points (as in P4-15).
- Phone and recovery code both lost: fitness history and stages are gone; the hobby hero is unaffected.
- V3 depends on a Basic-Fit export whose current form is unconfirmed.

## 9. Order and dependencies
Build after **P4-15a accepted and merged**; first the fitness simulation (P4-14a tools) and the numbers card. P4-17
(phase finish) after P4-16. No spending, no server or Supabase change, no new library, no `main`. G12, G13 stay **OPEN**.

## 10. Fresh design check
(two independent fresh-context reviewers; results added here)
