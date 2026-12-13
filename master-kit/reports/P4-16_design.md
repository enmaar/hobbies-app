# P4-16 design: Basic-Fit attendance and weekly fitness progression

Status: **APPROVED = D162** (owner card 2026-12-13 17:37 UTC, "Approve, private gym XP (F)": option F and every rule in §6 as proposed; internal checks final 9.1 / 8.8, last fix applied after the two allowed rounds, see §10) (paper only: no app code, fixtures, builds, tests or spending).
Building waits until **P4-15a is accepted and merged** (P4-16 extends its habit engine and is the second feature on the
P4-12b private box).
**Authorization record (C01):** owner card 2026-12-13 17:02 UTC, option "P4-16 design + P4-17 prep" (thread "Find
batches to run alongside P4-15"; `EXECUTION_ORDER.md` row of that time). Gate + stage: **G13** (and G12 for the shared
habit rules), design stage only. Permitted: this read-only design, the G13 read-only feasibility check and one owner
card. Evidence due now: this design and its two independent reviews; due after the build: §5. No spending, no real data,
no server or Supabase change, no Basic-Fit account access, no location reading; G12 and G13 stay **OPEN**.
Branch `claude/project-thread-8imyi3` from `integration` `2f53cec`.
**Owner input (thread, 2026-12-13 17:09 UTC):** visits are easiest to record **automatically when the phone stays at the
gym for a longer time**, and (17:15 UTC) **other gym locations can be added later** in case of a gym change. This design
makes automatic detection the main way (§3.2) with gym spots that can be added, renamed or removed at any time; the
one-tap check stays as the fallback.
Kit files read (read-only, to `/tmp` only, every hash matches `v1.1/MANIFEST.tsv`): `prompts/P4-16.md`,
`specs/AUDIT_CORRECTIVE_CONTRACTS.md` (C01, C05, C06, C09, C11), `specs/ARCHITECTURE_AND_DATA.md` §§1–6,
`specs/PROGRESSION_AND_FEATURES.md` §§1–7 (fitness appears in §§1–3 only), `specs/BEHAVIORAL_DESIGN_BIBLE.md`,
`DECISIONS_AND_GATES.md` (G12, G13), `TESTING_AND_ACCEPTANCE.md`, `ROADMAP_REVISED.md` (P4-16, P5-04, P5-05),
`registers/NEW_FEATURES.md` (A12), `registers/REQUIREMENTS_RECONCILED.md`, `registers/ORIGINAL_BATCH_CROSSWALK.md`,
`registers/ORIGINAL_ACCEPTANCE_CASES.md`, `registers/INTEGRATION_ACTIVATION.md` (I02, I13), and the private
questionnaire register (answers 8.1–8.5, R15, R19, R20: only the approved rules the public kit index already names).
Binding here: D25, D30, D93 (privacy scope), D110, D144, D145, D157, D158, **D159** (private box and its reward
invariant), **D161** (P4-15 habit engine, option R "shown together, saved apart"); gates **G12**, **G13**; contracts C01,
C05, C06, C09, C11; integration rows I02, I13; rules 3–8, 14–16, 20, 24.

**Privacy rule for this file (rule 16, D93).** Generic feature only. No gym, address, coordinates, schedule or real
routine of the owner appears here or anywhere in the repository; the owner saves a gym spot in the app, where it is
stored only in the private box.

## 1. Goal and scope
1. **Count real Basic-Fit visits** (attendance only: no duration, exercises, calories or home workouts), at most one per
   game day, recorded **automatically** when the phone stays at a saved gym spot long enough, or by one tap.
2. **Weekly rule** (owner answers 8.2, 8.3, R19): target **2 visits per RPG week** (Monday 04:00 → next Monday 04:00,
   the hero's existing week, `DayRules.weekStart`); a normal reward per visit; a **large bonus for the 3rd visit**; a
   **fitness streak** of weeks that met the target; a **training bonus** while the streak is alive. A missed week resets
   the streak and switches the training bonus off until a later week meets the target. Nothing earned is taken back, and
   no hobby rule changes.
3. **Verification** (R20, G13): automatic stay detection (§3.2 V6), plus a one-tap check and "Count it anyway" (manual
   confirmation). No Basic-Fit login inside Hobbies.
4. **Hero muscular evolution trigger (I02):** strength stages unlocked by final met weeks, stored as stable once-only,
   versioned triggers; the look comes later (P5-04/P5-05); until then "pending look".

**Not in this batch:** reminders or notifications; any Basic-Fit account connection; hero art (P5-04/05); sync or
projection of fitness numbers (FQ05, P7-04); a readable export (P7-08); server, Supabase, web or connector changes; AI
spending. The Basic-Fit export import (V3) only as a later P4-16b if the owner confirms the export exists.

## 2. What exists today (checked on `integration` `2f53cec` and the P4-15a branch `claude/project-thread-zqw5bk`)
- RPG week = game days Monday–Sunday, 04:00 to 04:00 (`DayRules.weekStart`, `RpgEngine.kt:357`); each log's game day
  uses its own zone (B03b, DST-safe).
- P4-12b private box (merged, #33): `PrivateRecord(id prv_…, kind, body JSON, tombstones)`, `PrivateClaim(eventId, at,
  amount, note)`; restore = records exact + claims union; record kinds and event ids (≤ 200 characters) are open, so new
  kinds need no box change. The box key is wrapped by an Android Keystore key **without an unlock prompt**
  (`PrivateBox.kt:130`), so a background component can write to the box after the phone's first unlock.
- P4-15a habit engine (being built, D161): `habit/Habit.kt` with `HabitIds` (kind `habit.mark`, event id
  `habit:<habitId>:<date>:<slotKey>`, record id `prv_` + SHA-256 of the event id), `HabitRules` (`EDIT_DAYS = 2`),
  `HabitStats`, `HeroDisplay.combined(hero, privateXp)`; mark + claim in one box transaction (`BoxEngine.markWithClaim`);
  P4-15 counts "Σ claims whose mark is live" and repairs a live mark without a claim at start-up. **P4-16 uses the names
  as merged.**
- **P4-16 extends the shared reward evaluator** (rule 18: shared reward contracts change one at a time, so the build
  starts only after P4-15a is merged): it adds claims that belong to a week or a condition instead of one mark (§3.3).
- No location permission, no background location, no Google Play services dependency in the app today; usage access
  (`PACKAGE_USAGE_STATS`) exists for the scroll catcher. No fitness code exists.

## 3. Design

### 3.1 Fitness as a habit
- `habitId = "fitness"`, **one slot per game day**, slot key `visit`. Event id `habit:fitness:<gameDay>:visit`; record id
  derived from it, so a double tap, a retry, automatic and manual at once, or a restore can never make two visits for
  one day.
- A visit's game day comes from its own time and zone (`DayRules.gameDay`): a visit ending at 01:00 belongs to the day
  before. Old visits keep their `at` and `zone`; travelling never moves them.
- **Mark body** (box only): `at`, `zone`, `method` = `auto` (stay detected) | `checked` (one-tap check passed) | `tap`
  ("Count it anyway" or "Forgot to tap?"). Nothing else: no coordinates, club, duration or stay times.
- **Editable days:** today and the previous 2 game days (`EDIT_DAYS`), never the future, never before the first-ever
  switch-on day; older visits read-only. Automatic visits can be removed in the same window (a false detection).
- **Unmark** tombstones the record; claims stay as provenance and stop counting (§3.3).
- **Week states**, always **derived from the records** (no stored "missed" flag, no background job):
  - `met` = 2+ live visits (a rest mark is then ignored);
  - `rest` = a rest mark and fewer than 2 live visits;
  - `off` = fitness was switched off for the **whole** week (Monday 04:00 to the next Monday 04:00; switch history,
    stamped). A week in which fitness was on at any moment is judged normally, so a quick off/on around Monday can't turn
    weeks into pauses; coming back mid-week after a break, the owner can use a rest week (cap) for that week. Whole off
    weeks are an uncapped pause, but only while the feature is really off (no automatic or tapped visits); the card says so;
  - `first` = the week of the **first-ever** switch-on **if it is not met**. The stamp is kept as a 0-XP claim
    `habit:fitness:firston` (claims survive every box restore by union), so switching off/on, "Delete fitness data" or
    restoring an older box copy can never create a new first week;
  - weeks before the first-ever switch-on are **not part of fitness** (neither met nor missed);
  - `missed` = any other ended week with fewer than 2 live visits;
  - a week is **final** once it can no longer change: ended and past the edit window (Wednesday 04:00).
- **Rest week** (`habit:fitness:rest:<monday>`, kind `habit.rest`): illness, holiday, closed gym. Set for the current week
  or the last ended week while it is still inside the edit window; read-only afterwards. It pauses the streak (no +1, no
  reset) and keeps the training bonus. **Proposed cap: 6 rest weeks per calendar year** (the year of the week's Monday;
  a rest mark in a week that ends up `met` doesn't use one up; owner choice, §6; without a cap the missed-week
  consequence becomes optional, because a missed week could be turned into rest afterwards).

### 3.2 Verification (G13 read-only feasibility check, public sources only, 2026-12-13)
| # | Route | Finding | Verdict |
|---|---|---|---|
| V1 | Official public API or partner integration | None published. The Basic-Fit Android app (`com.basicfit.trainingApp`, Play listing "Updated on 9 Dec 2026") shows club visits to the member; its data-safety label says no data is shared with third parties. | Not available |
| V3 | Personal data export (My Basic-Fit → "Export my information", JSON) | A third-party README describes a JSON export with visits; current form not confirmed. A supported route (the member's own data), manual and occasional. | Optional later P4-16b, after the owner checks it once |
| V4 | Unofficial app API (open-source clients reusing the app's own login) | Exists; impersonates the app's OAuth login (behind a browser challenge, rotating refresh tokens), would keep a Basic-Fit credential on the phone, can break any time, not supported. The public README of another unofficial Basic-Fit tool states it stopped after a takedown request. | **Rejected** (C01 supported-only, rule 9) |
| V5 | Health Connect / Google Fit | Nothing found showing the Basic-Fit app writes visits there. | Not available |
| V2 | **One-tap check** ("I'm at the gym") | One current location on request, offline, no account. | **Fallback** |
| V6 | **Automatic stay detection** (owner's preference) | Android framework proximity alerts (`LocationManager.addProximityAlert`, no new library) or Play services geofencing (new library, only if the framework route fails its test). Needs precise + **background location** ("Allow all the time") and C09 rules for any physical background test. | **Main way** |

**V6 automatic stay detection (only while switched on, kill switch in Settings):**
- **Gym spots (owner request: add other gyms later):** as many as needed (up to 20), each with a **stable id** and a
  name, added, renamed or removed at any time in Settings › Habits › Fitness, by "Save this spot (I'm at the gym now)"
  (only with a reading of accuracy ≤ 30 m) or typed. Visits never point to a spot, so changing or removing a gym never
  changes past visits, weeks, streaks or stages; alerts are re-registered at once; an open presence record of a removed
  spot is closed without a visit. Stored only in the box at
  **4 decimals (about 11 m)**, which a 120 m circle needs; this is the one place a position is kept, encrypted, and the
  card asks the owner to agree to it.
- **Circle:** 120 m around each spot (proposal; indoor GPS needs some slack).
- **Stay:** a visit is counted when the phone stays inside a circle for **30 minutes** (owner choice, §6). Android
  delivers background location late or not at all at times, so an event alone never counts: **every count needs a fresh
  confirming reading** (one current location, same accuracy and mock rules as V2, inside the circle).
  - On *enter*: a presence record (kind `habit.presence`, box only: entered-at time, spot id, last confirmed time,
    pending-exit time; **no coordinates**) and one inexact alarm at +30 min.
  - At the alarm: one fresh reading. Inside → the visit is marked; no fix → one retry alarm every 10 min until a fix,
    an exit or the 4-hour expiry; outside → nothing, the record waits for the exit.
  - On *exit*: one fresh reading. Still inside → ignored (jitter); outside → pending-exit time set; an *enter* within
    5 minutes clears it. A visit counts on exit only if a confirmed in-circle reading at least 30 min after entered-at
    exists; the stay is measured from entered-at to the **last confirmed in-circle reading**, never to when a callback
    arrived. So a pass-by with a missed or late exit never counts.
  - **Which day:** the game day (and so the week) of the moment the stay reached 30 minutes (entered-at + 30 min).
  - **Expiry:** a presence record older than 4 hours without a confirmed stay is closed without a visit (phone died at
    the gym and was unlocked at home: no visit). Records are deleted (tombstoned with an empty body) when closed.
  - **Re-arming:** alerts and the pending alarm are registered again on `BOOT_COMPLETED` (sent after the first unlock,
    when the box is readable) and `MY_PACKAGE_REPLACED`, only while switched on and, in Hobbies Test, only while the
    test switch hasn't expired; open presence records are then resumed or closed. The proximity `PendingIntent` is
    mutable on API 31+ (the system adds the entering extra).
  - **Finality tick:** the reconcile also runs on the existing game-day change, so weeks becoming final (Wednesday
    04:00) unlock stages without waiting for the next tap.
- **Fails safe:** no background permission, location off, phone off, battery saver delaying alerts → no automatic visit,
  and the fitness screen shows one calm line "Automatic check is off: tap when you're at the gym". Never a false
  "missed" from the detector: weeks are judged only from marked visits, and the manual routes always work.
- **What the owner sees:** no notification (fitness never appears in notifications); the fitness screen and the optional
  Habits card show "Visit counted automatically" with **Undo** inside the edit window.
- **Box not reachable** (before the first unlock after a reboot): the stay is checked again at the next unlock from the
  presence record; nothing is written outside the box.
- **Permissions:** API 26–28: precise location covers background. API 29: "Allow all the time" in the same dialog.
  API 30+: background asked separately afterwards via Android's settings page. API 31+: precise and approximate requested
  together. Approximate only, denied or revoked at any point → automatic detection off with the calm line; V2 and
  "Count it anyway" still work; a `SecurityException` mid-request is caught and treated as "couldn't confirm".
- **Hobbies Test (C09 under gate G09, rule 3):** Hobbies Test normally runs no background work. Testing V6 on the
  phone needs the owner's explicit permission (G09 test-harness approval, on the card): a **time-limited switch
  (auto-off after 14 days, enforced inside the receiver, so it works even if the app is never opened)**, the kill
  switch, and cleanup on switch-off and auto-off (alerts removed, presence records deleted, **the saved real gym spot
  deleted**). The real spot lives only in Hobbies Test's own box during that window; it never goes into `test_p416`
  output, fixtures, logs, screenshots or the report. Automated runs use the synthetic spot only. No profile, sync or
  background backup.

**V2 one-tap check:** precise location asked on this tap only; one reading (fused provider on API 31+, then network,
then GPS; timeout 20 s); distance computed in memory, then the reading is dropped. **Checked** when accuracy ≤ 100 m,
distance ≤ 150 m and the reading is not a mock location (`isMock` API 31+, `isFromMockProvider` before). Otherwise "Couldn't
confirm the place." with **"Count it anyway"** (`tap`). A late visit ("Forgot to tap?") is always `tap`.
**Counting:** `auto`, `checked` and `tap` visits count the same (owner choice, §6); the method only shows as a small mark.

### 3.3 Rewards (C05 row "Fitness / prayer": habit event, private provenance)
All private claims in the box (D159), amounts **frozen** at first write, **paid once** per event id (rule 5).
**One reconcile step** decides every fitness claim: after every mark, unmark, automatic visit, rest change, switch change
and box restore, and at start-up, it computes the week states (§3.1) from the records and, **in the same box transaction
under the box lock**, writes each claim whose condition holds and that has no claim yet. A claim **counts while its
condition holds now**. So the same records give the same total in any tap order (only a rate change between two writes
can change an amount, prospectively, as everywhere else), an unmark or rest change never keeps a bonus whose reason is
gone, and putting it back never pays twice. Two marks racing each other can't both miss the 3rd visit, because the
reconcile runs inside the same locked transaction as each mark.

| Claim (event id) | Condition (written when it first holds; counts while it holds) | Proposed amount (simulate first) |
|---|---|---|
| `habit:fitness:<day>:visit` | the visit is live | **V** XP (e.g. 40) |
| `habit:fitness:<day>:visit:train` | the visit is live and its week has the training bonus | **+T %** of V (e.g. +25 %) |
| `habit:fitness:week:<monday>:bonus3` | the week has 3+ live visits | **B** XP (e.g. 100) |
| `habit:fitness:week:<monday>:met` | the week is `met` and final | 0 (counter) |
| `habit:fitness:muscle:v1:<n>` | final met weeks ≥ stage n threshold | 0 (I02 trigger; never stops counting) |
| `habit:fitness:milestone:v1:<id>` | live visits 10/25/50/100/250/500, final met weeks 4/12/26/52/104 | 0 (never stops counting) |

- **Training bonus for week W** = the nearest earlier week that is not `rest`, `off` or `first` is `met`. The first-ever
  week therefore never gives a free bonus: it is earned by the first met week. A missed week switches it off for the next
  week; the next met week switches it on for the week after. A late tap or unmark inside the edit window simply changes
  the derived state, and the reconcile follows.
- **Fitness streak** = consecutive `met` weeks back from the last ended week, skipping `rest`, `off` and `first`; the
  running week never breaks it. A missed week resets it to 0: the one approved negative consequence (R19), shown calmly
  ("New week, new start: 2 visits turn the training bonus back on"). No red, no list of missed weeks, no hobby effect.
- **Visits in a rest week** pay V (they are real visits); a rest week with 2+ visits is simply `met`.
- **4th visit and more:** V only.
- **Strength stages (I02 producer, version `v1`):** stage 1–5 at **4 / 12 / 26 / 52 / 104 final met weeks** (counted,
  never reset, never lowered). Only final weeks count, so an unmark inside the edit window can't leave a stage it no longer
  earns. Once unlocked a stage stays, also after "Delete fitness data" (shown only while fitness is on); progress
  toward the **next** stage then restarts from the weeks still on record. The fitness
  screen shows "Strength stage n: the new hero look comes with the hero update" (pending display, C06).
- **What the producer exposes (C06, F3):** one read-only value, `FitnessStage.current(): Int` (0–5), no dates or counts,
  from an allowlisted projection. Whether P5-04/05 may send that stage number outside the phone (an AI hero image) is an
  **FQ05/G09 decision for P5-04/05**, not made here; a phone-only code-drawn look needs no such decision.
- **Private level-up cards:** P4-15a records them per habit as `habit:<habit>:level:<N>` (`HabitIds.levelId`, prayer
  uses `habit:prayer:level:<N>`), so gym XP never triggers a prayer card. P4-16 uses the same pattern,
  `habit:fitness:level:<N>` (no new id scheme), shown on the fitness screen; confirmed against the merged P4-15a code.
- **Numbers V, T, B, the stay time and the stage thresholds** are proposals: before the build, the P4-14a simulation
  tools run fitness profiles (steady 2/week, 3/week, irregular, missed week and recovery, rest weeks, long break) next to
  the hobby and prayer profiles, and the owner picks them on a numbers card (B26-T04, as in P4-15).

### 3.4 Fitness XP and the hero
**Recommended (option F): "private, shown together" (the D161 option R pattern).** Fitness XP is private XP: the Hero
screen on the phone shows `hero.xp + privateXp` (prayer + fitness), the private part shaded, "includes habit XP".
Everything the hero saves, syncs, spends or sends stays hobby-only (hero file, `claimed`, ledger, gold, D30 floor, perks,
armor, titles, notifications, recaps, `rpg/hero` row, widget, AI requests). **So the gym never gives gold, armor or
skill points**; the training bonus boosts gym-visit XP only. No backup-format change, no hero field, no Room change.

**Alternative (option H): "the gym boosts your hobbies".** While the training bonus is on, **all hobby XP** gets +T %
(like the favourite-hobby +20 %, D157). That changes the saved hero: a stamped weekly-result field in `rpg_state.json`,
backup format 17 (RISKY), weekly gym results visible online in the `rpg/hero` row (web, Claude connector), an
**amendment of D159** (box-derived values would enter the hero), and the hero round would depend on the box being open
(at start-up before the box opens, the hobby rate could differ until it opens). Visits stay in the box.

### 3.5 Screens (Ds.kt components, dark cozy look, D57 unchanged)
- **Settings › Habits › Fitness:** switch on (box set-up if prayer hasn't done it), gym spots (add, rename, remove),
  automatic detection on/off (kill switch) with the permission steps, rest weeks, "Delete fitness data" (two-step,
  encrypted safety copy first; tombstones fitness records with empty bodies; prayer untouched). The dialog says plainly:
  **fitness XP leaves the Hero bar; strength stages and milestones stay** (their claims never stop counting). Older
  encrypted box copies keep the old records until they are pruned.
- **Fitness screen** (Habits hub on the Hero tab): this week "1 of 2" with a soft 3rd-visit badge, "Visit counted
  automatically · Undo", the "I'm at the gym" button with "Count it anyway", "Forgot to tap?" for 2 days, streak and
  training-bonus line, strength stage, milestones, a calm month view (dots on visit days only). Calm in the car and at
  bedtime.
- Optional Habits card on Home (P4-15, off by default, box setting): "Gym 1 of 2 this week".
- **Never** on widgets, notifications, recaps, What now, share sheet or shortcuts.

### 3.6 Privacy boundary (G09 inventory, this batch's part)
- Fitness settings, spots, presence records, visits, rest marks, claims, stages and milestones: written only on the
  phone, stored only in the box, copied only as encrypted `.hbox` containers. Never: Room db, DataStore, `UiPrefs`, sync,
  cloud rows, hero file or row (option F), web, connector, AI requests, notifications, widgets, CrashLog, logcat, game
  backup, Android backup.
- A location reading lives only in memory during one check or one proximity callback; never stored (except a deliberate
  "Save this spot"), logged, sent or put into an exception message.
- `scripts/check-private-boundary.sh`: the fitness package, its background receiver and screens join the allowlist with
  the same import bans as `habit/` and `prayer/`; only `FitnessStage` is readable outside it; `CrashLog` hides traces
  naming them.
- The P4-15 non-interference harness gets a fourth run (fitness on: automatic and manual visits, rest weeks, a missed
  week, stage unlocks): every listed channel identical to the run without (option F).

### 3.7 Hobbies Test, backups, IDs
- Automated runs and fixtures use a **synthetic sample gym spot** (a public place far from the owner, never a real
  nearby gym) and synthetic visits; the owner's real spot exists only in Hobbies Test's own box during the G09 window
  (§3.2). Test hook `test_p416` (set clock and zone, inject a location reading, an enter/exit/alarm or a denial,
  mark/unmark, rest, switch, read private XP, streak and stages) never writes spots or readings into its result file. A
  `P4-16` section in `scripts/smoke.sh` (P4-17's full run puts it in shard 3, D164).
- Fixture (G13 "realistic test fixture"): a synthetic 20-week visit history with automatic, checked and tapped visits,
  a missed week, a rest week, a late tap, an unmark and a DST week, under `test-fixtures/`.
- **Option F:** no game backup format change, no hero field, no Room or box schema change. New ID schemes for new record
  kinds only (rule 4): the event ids in §3.3, `habit:fitness:rest:<monday>`, presence and first-switch-on records,
  derived `prv_` ids; an ID-grammar test proves none of them parses as another (`habit:<id>:<date>:<slot>`, milestones).

## 4. Risk label and review route (D144, rule 19)
- **Option F:** no backup format, migration, signing or release → **LOW-RISK** (the kit proposed RISKY; the owner
  confirms the reclassification on the card). New ID schemes, save content in the box and the first background location
  work → 2 internal reviewers at high effort, **one ChatGPT review** (rule 19), a targeted emulator run
  `[smoke][smoke-only:P4-16]` with the core set, and an owner phone test with the time-limited automatic detection (C09)
  and **one real gym visit** (G13 "physical evidence with permission"; the report records only "counted automatically:
  yes/no"). Runs alone (no parallel batch touching persistence, sync or the shared reward evaluator).
- **Option H:** RISKY (backup format 17): the same plus format-restore checks.

## 5. Acceptance criteria (executed evidence for each)
| # | Check | Covers |
|---|---|---|
| 1 | Duplicate: double tap, retry, automatic + manual the same day, two racing marks, restore = one visit and one claim per game day; the 3rd visit always gets bonus3 under racing marks | prompt, C05, rule 5 |
| 2 | Week boundary: Sunday 23:59, Monday 03:59 (Sunday's game day), 04:00; DST weeks; zone change mid-week; a stay crossing 04:00; clock set back (accepted residual: like the rest of the app, the edit window follows the phone clock) | prompt, B31-T02 |
| 3 | **Same records in any tap order give the same total**; late tap and unmark inside the window update met, streak and bonuses; nothing pays twice | C05, rule 5, B42-T02 |
| 4 | Missed week → streak 0, bonus off, earned XP and stages unchanged; next met week → bonus back for the week after; rest pauses; rest cap; first week only once ever (switch off/on and delete can't reset it); an off/on toggle across Monday 04:00 leaves the week judged; clock set back (accepted residual, as row 2) | R19, B26-T02, BDB |
| 5 | Automatic: enter + confirmed 30 min stay → one visit on the right game day; pass-by with a missed exit and a delayed exit → no visit; short stay; jitter exit < 5 min; stay crossing 04:00 and a week boundary; stale presence after 4 h; reboot and app update re-arm; no permission, approximate only, location off, Doze-delayed alarm; adding, renaming and removing spots leaves history unchanged; kill switch, 14-day auto-off in the receiver and cleanup (spot deleted) | G13, C09 |
| 6 | One-tap check: inside radius → checked; denied, revoked mid-request, approximate-only, timeout, too far, mock → "Count it anyway" works | G13, R20 |
| 7 | No reading stored, logged or sent (grep, boundary script, request-log comparison); spots only in the box | prompt, rule 16 |
| 8 | Strength stages unlock once at the approved thresholds from final weeks only, never lower, survive box backup → *Simulate a new phone* → restore and an older game restore; versioned trigger; pending display; only `FitnessStage` exposed | I02, C06 |
| 9 | Privacy: four-run non-interference harness identical on every channel (option F); crash text has no fitness content | G09, C04 |
| 10 | Exact rates and stay time = the owner's numbers card after the simulation | G13, B26-T04 |
| 11 | Unit tests green; targeted emulator run with the core set; owner phone test (§7) | D32, D145 |

Inherited cases: **no primary case** for P4-16. Supporting clauses, each to be reported with its result at the build
(C11, no blanket "mapped"): B26-T02 (recoverable penalties, no retro loss) → rows 3–4; B31-T02 (duplicate/undo,
timezone) → rows 1–2; B42-T02 (totals equal records) → row 3; B27-T01/T02 (hero looks) → P5-04/05 consumer, pending;
B28/B29/B45 clauses → not applicable to fitness (quests, raids, cross-client), disposition recorded in the build report.
**I02:** producer here, consumer P5-04/05, stays PENDING. **I13:** fitness feeds no recommendation or discovery consumer.

## 6. The owner's choices (one card)
**Main choice: how gym XP shows with the hero:** **F. private, shown together (recommended; the gym never gives gold,
armor or skill points)** or H. the gym boosts all hobby XP (RISKY, weekly gym results visible online).

**Rules approved together (change any line):** automatic stay detection as the main way (30 min inside a 120 m circle,
confirmed by a fresh reading; background location "all the time" needed, small battery cost; no notification; Undo for
2 days), one-tap check and "Count it anyway" as fallback; gym spots can be added, renamed or removed any time without
changing history, stored precisely (about 11 m) but only in the encrypted box; all visit kinds count the same; 2
visits per RPG week, one per game day; 3rd visit large bonus, 4th+ normal; numbers on a numbers card after the
simulation; missed week = streak reset + training bonus off until a met week, nothing earned lost; rest weeks capped at 6
a year (a week with fitness switched off the whole week is a pause without limit; on at any moment = judged); "Delete fitness data" removes
fitness XP from the Hero bar but keeps stages; first week counted once ever; strength stages 4/12/26/52/104 final met weeks, look with P5-04/05 (sending the
stage to AI art is decided then); Hobbies Test automatic detection only with your permission (G09 test approval),
14-day auto-off, kill switch, your real gym spot deleted afterwards; V3 export import only if you confirm it exists; V4 rejected; label LOW-RISK with the review route in §4.

## 7. Owner phone test (after the build; Hobbies Test only)
1. Settings › Habits › Fitness: switch on; at the gym, "Save this spot"; switch on automatic detection (allow location
   "all the time"; the test switch turns itself off after 14 days).
2. Stay at the gym as usual: the fitness screen later shows "Visit counted automatically"; Undo works.
3. Elsewhere: "I'm at the gym" → "Couldn't confirm the place" → "Count it anyway" works; a second visit the same day
   does nothing new; "Forgot to tap?" for yesterday.
4. With the test hook clock: 3 visits in a week → bonus; a missed week → streak 0 and bonus off, XP and stage unchanged;
   a rest week keeps the streak.
5. Hero tab: the XP bar includes the private part (F); gold, armor, skill points unchanged.
6. Back up, *Simulate a new phone*, restore the box: visits, streak, stages come back.
7. Turn automatic detection off (kill switch): no more automatic visits, and your saved gym spot and any open stay
   record are gone from Hobbies Test.

## 8. Risks and residual risks
- No supported Basic-Fit data: automatic and checked visits prove place and time spent, not a workout; tapped visits are
  on trust (the owner's own app).
- Background location: Android or the phone maker's battery rules can delay or skip alerts; the detector fails safe (no
  visit, never a penalty), and manual routes always work. Small battery cost while switched on.
- A stay of 30 min near the gym without training (a café next door) could count; Undo covers it.
- The precise gym spot is a stored position, encrypted in the box only, by the owner's choice.
- Option F: the Hero screen level can be higher than the level that pays gold, armor and skill points (as in P4-15).
- Phone and recovery code both lost: fitness history and stages are gone; the hobby hero is unaffected.
- V3 depends on a Basic-Fit export whose current form is unconfirmed.
- Deleted fitness records stay inside older encrypted box copies until those copies are pruned (P4-12b retention).

## 9. Order and dependencies
Build after **P4-15a accepted and merged** (shared reward evaluator, rule 18); first the fitness simulation (P4-14a
tools) and the numbers card. P4-17 (phase finish, D164) after P4-16. No spending, no server or Supabase change, no new
library unless the framework proximity route fails its test (then Play services location only with the owner's
approval, rules 20 and 24), no `main`. G12,
G13 stay **OPEN**.

## 10. Fresh design check (two independent fresh-context reviewers, round 1 on `676ed6e`)
Reviewer A 8.6 BLOCK, reviewer B 8.5 BLOCK (no data-loss, restore or signing risk; paper fixes). All findings applied:
- **Order-dependent training bonus / retro claims** (both, high): one reconcile step for every claim, inside the mark's
  box transaction; "same records, same total" acceptance row (§3.3, row 3).
- **Switch off/on reset the first week and skipped R19** (both): first week stamped once ever; off = whole week only;
  first week not met for the bonus (§3.1, §3.3).
- **Rest week vs bonuses undefined; unlimited rest makes R19 optional** (both): precedence (2+ visits = met), rest only
  inside the window, proposed cap 6/year stated on the card (§3.1).
- **I02 consumer would break the privacy boundary** (A): only `FitnessStage` exposed; sending it to AI art is a P5-04/05
  FQ05/G09 decision (§3.3).
- **Racing marks could miss bonus3/stages** (B): reconcile under the box lock in the same transaction (§3.3, row 1).
- **Producer version and fixture** (B): `v1` in trigger and milestone ids; synthetic 20-week fixture (§3.7).
- **Stages from running weeks** (A): final weeks only (§3.1, §3.3).
- **Prayer level-up ids** (A): neutral id or fitness excluded, settled against the merged P4-15a (§3.3).
- **Engine change understated; ID collisions** (A): named in §2; ID-grammar test (§3.7).
- **Location details** (both): radius rule without accuracy slack, providers, timeout, `SecurityException`, permission
  pairs, spot precision as an explicit consent line, synthetic sample spot (§3.2, §3.7).
- **Clock set back** (B): accepted residual in row 2. **Option H** (B): D159 amendment and box dependency stated (§3.4).
- **Card framing** (A): "the gym never gives gold, armor or skill points" on the card (§6). **Inherited cases** (B):
  per-clause plan (§5). **Kit §§1–7** (B): read (fitness only in §§1–3). **Unverified claims** (A): takedown sourced to
  a public README, Play date from the listing.
- **Owner input after round 1:** automatic stay detection added as the main way (§3.2 V6, C09 for the test build).

**Round 2 (corrective, on `5cc7159`):** reviewer A 8.8 BLOCK, reviewer B 9.0 ACCEPT WITH MINOR FOLLOW-UP (no
double pay or retro grant left; gaps in the new automatic detection). Applied:
- **Missed or late exit could count a pass-by**: every count needs a fresh confirming reading; stay measured to
  the last confirmed in-circle reading; pending-exit time for the jitter rule; acceptance row 5 (§3.2).
- **Re-arming after reboot/update; stale presence**: `BOOT_COMPLETED` / `MY_PACKAGE_REPLACED`, mutable intent,
  4-hour expiry, day rule for stays crossing 04:00 (§3.2).
- **Real gym spot in Hobbies Test vs "synthetic only"**: real spot only in Test's own box during the C09 window,
  deleted at cleanup, never in hook output or reports (§3.2, §3.7).
- **Delete-data effect and tombstone bodies**: stated on the dialog and the card; residual in §8.
- **Weeks becoming final with the app open**: reconcile on the game-day change (§3.2).
- **Week-state edges**: weeks before the first switch-on excluded; `off` = off at the week's start (no mid-week
  bypass, no harsh mid-week re-enable); uncapped forward pause stated on the card; first-week stamp kept as a claim so
  an older box restore can't reset it; rest cap year and met-week rule (§3.1).
- **Gate for the C09 test**: G09 named. **Play services**: owner approval. **Permission flow per API level and
  approximate-only**. **Stable spot ids**, which also serve the owner's 17:15 request to add other gyms later.

**Round 3 (second corrective verification, on `e873399`):** reviewer A 9.1 ACCEPT WITH MINOR FOLLOW-UP, reviewer B 8.8
BLOCK: all round-2 findings verified fixed; one new bypass (N1: "off at the week's start" let a quick off/on around
Monday pause every week). Both allowed internal corrective rounds are used (rule 19), so the last fixes below are applied
without another internal round and the owner is told on the card: `off` = off for the **whole** week again (any moment on
→ judged; a returning week can use a rest week); retry alarm when the +30 min reading has no fix; open presence record of
a removed spot closed; next-stage progress after a delete; §3.7 wording on the real spot; acceptance row 4 updated;
phone-test cleanup step.
