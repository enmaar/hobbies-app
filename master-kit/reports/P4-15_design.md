# P4-15 design: shared habit engine and private prayer tracking

Status: **APPROVED** = **D161** (owner card 2026-12-13 13:18 UTC, "Approve, shown together (R)": option R + the rules package, the P4-15a/P4-15b split and the LOW-RISK label with full reviews, all as proposed). Paper only:
no app code, fixtures, builds, tests or spending. Building waits until **P4-12b is accepted and merged** (P4-15 stores
everything private in the P4-12b box and is the first feature that switches the box on in the real app). P4-14b is
merged (#31), P4-13b is merged (#30).
**Authorization record (C01):** owner instruction "Go p4-13 to p4-15" (2026-12-12 05:25 UTC, `EXECUTION_ORDER.md` row of
that time), a D110 bounded sequence; this step = P4-15 **design only** (gates G09 and G12, design stage); started by the
coordinator 2026-12-13 12:58 UTC as the next step of that sequence. Evidence due now: this design and its fresh check;
evidence due after the build: §4. No spending, no real data, no server change; all gates stay OPEN.
Branch `claude/project-thread-zqw5bk` from `integration` `e32b462`.
Kit files read (read-only, to `/tmp` only, every hash matches `v1.1/MANIFEST.tsv`): `prompts/P4-15.md`,
`specs/AUDIT_CORRECTIVE_CONTRACTS.md` (C01, C04, C05, C08, C09, C11), `specs/ARCHITECTURE_AND_DATA.md` §§1–6,
`specs/PROGRESSION_AND_FEATURES.md` §§1–2, `specs/ANDROID_UX_AND_QUALITY.md`, `specs/BEHAVIORAL_DESIGN_BIBLE.md`,
`DECISIONS_AND_GATES.md` (G09, G12, FQ05), `TESTING_AND_ACCEPTANCE.md`, `registers/NEW_FEATURES.md` (Idea-A1, FQ05, A1),
`registers/REQUIREMENTS_RECONCILED.md` (A06), `registers/ORIGINAL_BATCH_CROSSWALK.md`, `registers/ORIGINAL_ACCEPTANCE_CASES.md`,
`registers/INTEGRATION_ACTIVATION.md` (I10, I13), and the private questionnaire register (nothing copied here).
Binding here: D25, D30, D37, D93 (privacy scope), D110, D139, D144, D145, D157, D158, **D159** (the private box and its
reward invariant); gates **G09**, **G12**; contracts C01, C04, C05, C08, C09, C11; FQ05; rules 4–8, 14–16, 20, 24.

**Privacy rule for this file (rule 16, D93; kit: no public owner religious specifics in committed code or config).** This
public file describes only the generic feature, for any user anywhere. The owner's own setup (which prayers, how they are
grouped, the method, the place) is not written here or anywhere in the repository: it is in a private note in the project
files and, once built, is entered by the owner in the app and stored only in the private box.

## 1. Goal and scope
1. A small **shared habit engine** (generic, public code): a habit is a set of *slots* on a date (or a week, for P4-16);
   a slot can be marked once and unmarked; each mark is one stable private event; the engine works out what is open, what
   counts and the totals. P4-16 (gym visits) reuses it with its own screen and rules.
2. **Prayer tracking**, the first habit: prayer times worked out on the phone (no network), salats marked on a calm
   separate screen, tiny private XP per salat, private stats, milestones and phone-only cosmetics. No spiritual score, no
   guilt, no penalty and no list of missed prayers.
3. **Privacy**: every prayer record, setting, place, milestone, cosmetic and reward provenance lives only in the P4-12b
   private box (phone + its encrypted copies in the backup folder). Nothing prayer-derived reaches sync, the online hero,
   the web, the Claude connector, AI requests, notifications, widgets, logs or crash reports.
4. **The hero**: prayer XP is shown with the hero on the phone without changing anything the hero saves, syncs or spends
   (§3.5, the owner's choice in §5).

**Proposed split (C11/A16; owner approves on the card, then the registers are updated):**
- **P4-15a (this design, to build next):** engine, prayer screen, times, marks, private rewards and stats, hero display.
- **P4-15b (later, own short design):** optional reminders. They are background work (C09: Hobbies Test has no
  background reminders; a physical background test needs the owner's explicit permission, a time limit and a kill
  switch), the notification wording is a privacy question of its own, and they overlap with P7-02 (rituals and reminders).
  P4-15a adds no alarm, no reminder and no notification.

**Not in this batch:** reminders (P4-15b); fitness (P4-16); any sync or projection of private-derived numbers (FQ05,
P7-04..06); a readable private export (P7-08); any server, Supabase, web or connector change; AI spending; a new library.

## 2. What the code does today (checked on `integration` `e32b462`, plus P4-12b at `9e169fd` on its branch)
- Hero XP is worked out from hobby history in `Rpg.hero` (`rpg/RpgEngine.kt:388`), then the D30 floor and `levelFor`.
  Level drives armor (`:494`), level titles (`:498`), skill points (`:513`), level gold `level:N` (`:650`, into `claimed`
  and the D139 ledger), the level-up moment and notification (`RpgStore.kt:186–246`) and recaps (`RecapRewards.kt`).
- The hero file plus a `summary` from `hero()` goes online as row `rpg/hero` (`RpgStore.kt:457–475`; `SyncEngine.kt` push,
  first upload, replace-online and recovery paths); a hero fingerprint change triggers a sync (`CloudSync.kt:332`). The web
  and the connector's `get_hero` read that row; "use online" (D37) restores it. The hero widget shows level, XP, gold and
  armor (`widget/HeroWidget.kt`).
- `rpg_state.json` is in every game backup and in Android's own backup; the sync state file is not, and is reset on a new
  sign-in (`SyncEngine.kt:241`).
- `CrashLog.lastCrash` / `lastError` go online with the phone status and reach the connector (`CloudSync.kt:145–146`).
- UI choices such as Home order and start tab sync online (`UiPrefs.kt`, `AndroidSync.kt:126`).
- P4-12b box: generic `PrivateRecord(id prv_…, kind, body JSON, tombstones)` and `PrivateClaim(eventId, at, amount, note)`;
  a box restore replaces records exactly and unions claims; dormant in the real app until a private feature switches it
  on; `scripts/check-private-boundary.sh` allowlists who may use it; `CrashLog` hides traces that mention the box package.
  The **D159 invariant**: private claims only in the box, never in the hero's `claimed` set, ledger or XP; the phone may
  show *hero XP + private XP*.
- No location permission and no prayer code exist today; `minSdk 26`.

## 3. Design

### 3.1 The habit engine (package `habit`, pure Kotlin, unit-tested without Android)
- `HabitDef(id, kind, slots, groups)`. A **slot** has a **fixed key** that names what it is (for prayer: one fixed key
  per named prayer; never a position number), so changing which slots are tracked or how they are grouped never remaps an
  old mark. A **group** is a period shown together; it holds one or more slots and has its own open and close time.
- **Open rule:** a slot opens at its own time, or, when its group is set to *combined*, at the group's start (so slots
  done together can be marked together). It closes at the group's close time. Marks before a slot opens are refused.
- `Mark(habitId, date, slotKey, at, zone)`: one per habit, date and slot. **Event id** = `habit:<habitId>:<date>:<slotKey>`.
  The **record id is derived from it** (`prv_` + the first 32 hex of SHA-256 of the event id), so two quick taps, two
  coroutines, a retry or a restore can never make two records for one event.
- **Mark** writes the record (or revives its tombstone) **and**, the first time, its claim **in one box transaction**
  (a small addition to the P4-12b box engine: `markWithClaim`). **Unmark** tombstones the record; the claim stays. Start-up
  repairs a live mark without a claim (pays it once). A mark started before a box restore is dropped if the restore
  committed in between (a generation check like P4-14b's `MarkGuard`).
- Editable dates: today and the previous 2 dates ("Forgot to tap?"); older dates are read-only; future slots never. This
  uses the phone clock (a wrong clock can open the wrong window: accepted, like the rest of the app).
- **Settings history:** the habit settings record keeps each version with the date it applies from, so stats for a date
  (for example "every tracked slot marked") always use the setup that applied **on that date**, and later setup changes
  never change past days or milestones.
- Storage is a small interface with one implementation, `BoxHabitStore`, on the P4-12b box: marks are records
  `kind = "habit.mark"`, settings `kind = "habit.settings"`; display choices (Home card, cosmetic shown) are box settings
  too, **never** `UiPrefs`, `HomeOrder`, `EXTRA_UI` or anything that syncs or goes into the game backup.

### 3.2 Prayer times (package `prayer`, generic, no network, no library)
- A standard astronomical calculation (sun declination and equation of time, as used by common prayer-time apps) for
  dawn, sunrise, noon, afternoon (shadow factor selectable), sunset, Maghrib, Isha and "midnight" (middle of
  sunset → sunrise or of sunset → dawn, per method).
- **Methods:** the usual published parameter sets (twilight angles, Maghrib angle or minutes, midnight rule) of the main
  institutions, Sunni and Shia; plus custom angles. The choice is stored only in the box.
- **High latitudes:** where a twilight angle is never reached, a selectable adjustment (angle-based by default,
  one-seventh of the night, middle of the night) always gives a time.
- **Close times (generic):** a dawn slot closes at sunrise; any other group closes at the start of the next group, and
  the last group at the method's midnight.
- **Place:** latitude/longitude only, stored only in the box, rounded to 0.05°. Typed by hand, or "Use my location once"
  (approximate location permission, asked only on that tap; one reading via `LocationManager` (`getCurrentLocation` on
  API 30+, a single-update request with a timeout on API 26–29), never in the background, never stored unrounded).
- **Time zone and DST:** times per date in the phone's current zone with `java.time` (DST days right by construction).
  If the zone looks far from the saved longitude (travel), one line: "Times are for your saved place. Update the place?".
  Old marks keep their own `at` and `zone`.
- **Calculated, not an authority:** the settings say "Check them against your local timetable"; a ± minutes offset per
  time aligns them with a local timetable.

### 3.3 Prayer as a habit
- Any user chooses which daily prayers to track and how they are grouped (each alone, or several combined in a group).
  Untracked prayers are not shown; their times are still used where a method needs them.
- **Prayer date vs game day:** a mark belongs to the date whose times it falls in (a late evening group can run past
  civil midnight and still belongs to the evening's date). Prayer stats use the prayer date.
- **Prayer never touches hobby rules:** not activity for the hero's day, streak, HP, missed days, Cozy days, quests,
  raids, surprises, first-win, combos, golden day, moment stats or What now; not a moment and not a log.

### 3.4 Private rewards (C05 row "Fitness / prayer": habit event, private provenance)
- **Private XP per salat: 8** (owner numbers card 2026-12-13 15:58 UTC after `reports/P4-15_simulation.md`; D161 amendment). First proposal was 5 (the same as 5 minutes of hobby time), to be **simulated before the build**
  with the P4-14a tools on the same profiles (busy week, ordinary, high volume) and given to the owner as 2–3 rates on a
  numbers card (A1/G12, B26-T04 style). Flat: no class, favourite, perk or streak multiplier; no gold, loot, surprise or
  sticker.
- **Paid once** (rule 5, D159): the first mark of an event writes `PrivateClaim(eventId, at, amount)` with the amount
  **frozen**; rate changes apply only to new marks. **Private XP = Σ claims whose mark is live.** Unmark → stops counting;
  mark again → the same claim counts again. A box restore (records exact, claims union) can't pay twice; a game restore
  doesn't touch the box.
- **No daily bonus** for now (undecided by the owner; can be added later with its own claim ids, prospectively).
- **Milestones** (counted, never reset, no streaks that break), ids `habit:<habitId>:milestone:<id>`: slots marked
  10 / 50 / 100 / 250 / 500 / 1000 / 2500; days with every tracked slot marked 7 / 30 / 100 / 365 (counted, not in a
  row). Each is one private claim (amount 0) the first time it is reached and stays unlocked.
- **Private level-ups:** each time the *combined* level shown on the phone (§3.5) passes a level that the hobby level
  hasn't reached, the box records `habit:prayer:level:<N>` once (amount 0); it shows a calm private card on the prayer
  screen, never a notification, recap line or gold.
- **Cosmetics** (phone-only, code-drawn, no AI): milestone tiers unlock small effects for the hero scene in the approved
  HD-2D style (warm lantern glow, slow fireflies, soft light ray). Shown only on the Hero screen of the phone, chosen in
  the box settings; the looks are approved at the phone test (taste).
- **Stats** (prayer screen only): this week / month / all time slots marked; days with every tracked slot marked this
  month; a calm month view with soft dots on marked days and nothing on others. No "missed" counts, no red, no streak.
- **Delete prayer data:** tombstones every prayer record (claims stay as provenance, so a later box restore of an older
  copy can't pay them again); private XP from them stops counting; milestones stay unlocked but hidden while prayer is
  off; fitness records (P4-16) are untouched.

### 3.5 Prayer XP and the hero: shown on the phone, never saved into the hero
**Recommended (owner option R): "shown together, saved apart".** This is the D159 invariant as written:
- `Rpg.hero` and everything it feeds stay **hobby-only and unchanged**: the hero file, `claimed`, ledger, gold,
  `peakLevel` / D30 floor, `lastLevel`, skill points, perks, armor, titles, level gold, level-up notifications, recaps,
  the online `rpg/hero` row and its summary, the hero widget, sync triggers and every AI request. So nothing the hero
  saves, syncs, spends or sends ever depends on prayer.
- Only the **Hero screen on the phone** draws the XP bar and level number from `hero.xp + privateXp` (one display
  function `HeroDisplay.combined(hero, privateXp)`), with the private part in a slightly different shade and a line
  "includes habit XP" when it is not zero. Armor, titles and skill points keep following the hobby level (the screen
  labels them as such). Private level-ups give private cards and cosmetics only (§3.4).
- `privateXp` comes from a box `StateFlow` (no lock nesting). While the box is not open yet (start-up, new phone before
  recovery) the bar shows the hobby part only and **no** "XP paused" banner; the private part appears when the box opens.
- Because nothing outward changes, the online hero keeps syncing normally: no hold, no stale web or Claude hero, and "use
  online" (D37) keeps working for everything.
- **FQ05 / I10 disposition:** I10's fallback "full local XP" is met on the phone's Hero screen; letting private XP also
  buy gold, perks or gear is left to the FQ05 projection decision (P7-04), because those values are saved and synced.
  This is a deliberate, owner-approved deferral (the owner picks it on the card), not a silent exclusion.

**Alternative (owner option B): private level only.** Prayer XP builds its own private level shown on the prayer screen
only; the Hero screen is unchanged. Simplest; the hero doesn't show prayer progress until P7-04.

**Not offered (reasons in §10):** letting prayer XP change the saved hero (levels, gold, perks) now. It would put
prayer-derived values (with timestamps, in the ledger) into the game backup, Android's backup and the online hero, so the
online hero would have to stop updating and that hold could be lost on a new phone or sign-in (fail-open). It also needs
a D159 amendment and a backup-format change. It belongs to the FQ05 decision in P7-04.

### 3.6 Screens (Ds.kt components, dark cozy look, D57 unchanged)
- **Settings › Habits › Prayer:** switch on (first time: the P4-12b box set-up with its recovery code, then the prayer
  set-up: tracked prayers, grouping, method, Asr factor, high-latitude rule, place, offsets); switch off (data kept);
  "Delete prayer data" (§3.4; two-step; encrypted safety copy first).
- **Habits** entry: a neutral "Habits" tile on the Hero tab, only when a habit is on, opening a small hub (Prayer now,
  Fitness in P4-16). Optional "Show on Home" (off by default; stored in the box): a neutral "Habits" card with the next
  open slot.
- **Prayer screen:** today's groups as cards with their salat chips (tap to mark; tap again to unmark with a calm Undo),
  the next time, "Forgot to tap?" for the last 2 dates, stats, milestones, private level cards, cosmetics. Calm in the car
  and at bedtime (no animation while driving).
- **Never** on widgets, shortcuts, notifications, the share sheet, recaps or What now.

### 3.7 Privacy boundary and the C04 adversary test (G09, this batch's part)
- **Boundary script:** `habit/`, `prayer/` and the prayer screens join the allowlist; new checks: they import no network,
  sync, cloud, generation, `Log` or `CrashLog`; nothing outside the allowlist imports them; `web/` and `supabase/` never
  name them; `RpgEngine`, `RpgStore`, `SyncEngine`, `CloudSync`, widgets and `generation/` never import `habit`, `prayer` or
  the box (only the Hero screen's display function may read `privateXp`).
- **Crash and error text:** `CrashLog` hides any trace that mentions the `habit` or `prayer` packages or the prayer
  screens (as P4-12b does for the box); exception messages in that code never contain values (no times, places, dates);
  errors are logged only as fixed codes.
- **Non-interference test (JVM harness, the C04 adversary test).** An observer who knows the public hobby log, the XP
  rates and every online sample. The harness drives `RpgStore`, `SyncEngine` and `CloudSync` with fakes and an injected
  clock, id source and random, through one scripted history: hobby logs, level-ups, spending skill points, a sync round,
  first upload, replace-online, use-online recovery, a restore, an AI queue run, a forced crash, a sign-out/sign-in and a
  "new phone". It runs **three times**: prayer off; prayer on with no marks; prayer on with many marks, unmarks, private
  level-ups and milestones at varied times. For each channel the outputs must be **identical after normalizing only the
  injected values**: every sync request (body, **count and order and time**), every `rpg/hero` row and summary, the phone
  status row, AI request bodies, `CrashLog` / `Redact` output, widget data, notification and recap texts, the game backup
  JSON and the connector-readable rows. Differences are allowed only on the phone's own screens and in the box and its
  encrypted copies. (Under option R even run 1 vs run 2 is identical: switching the feature on reveals nothing online.)
- **On-device evidence** (Hobbies Test): a debug-only request log of every outgoing request (normalized) for a session
  with prayer on, compared with one without; logcat grep for marker strings; the connector's tool output on the test
  server.

### 3.8 Hobbies Test
- Prayer is available in Hobbies Test with a **public sample place** and a standard method, plus synthetic marks. Test
  hooks `test_p415` (set clock and zone, mark/unmark, read private XP, run the request-log comparison) never write box
  settings, places or times into the hook result file. A `P4-15` section in `scripts/smoke.sh`.
- Reference-table fixtures use public sample places and dates spread over latitudes about 0°–65° in both hemispheres.

### 3.9 Backups, formats and IDs
- **No game backup format change, no hero field, no Room schema change, no box schema change.** Prayer data is box
  records; the P4-12b container already carries any record kind; the game backup keeps only the P4-12b pointer. Whatever
  format number P4-12b ends with, P4-15 changes nothing there.
- **New ID schemes** (rule 4: new kinds of records only): event ids `habit:<habitId>:<date>:<slotKey>`, milestone and
  private level ids, and derived `prv_` record ids. Existing ids are untouched.
- Under option R the D159 invariant is unchanged (no amendment).

## 4. Acceptance criteria (executed evidence for each)
| # | Check | Covers |
|---|---|---|
| 1 | Times: each method reproduces published reference tables for public sample places and dates (±1 min); DST start/end days; dates either side of civil midnight; latitudes 0°–65° both hemispheres, summer and winter, always give a time | G12 |
| 2 | Prayer date vs 04:00 game day vs zone change: a late evening mark after civil midnight counts for the evening's date; a zone change never moves old marks; the hero's day, streak, HP, missed and Cozy days are identical with and without marks | G12 |
| 3 | Marks: before-open refused; combined group opens all its slots at the group start; double tap and concurrent marks = one record and one claim; unmark/re-mark = one claim; "Forgot to tap?" only for 2 dates; future refused; a mark racing a box restore is dropped; start-up repairs a claim-less mark | prompt "duplicate/undo/recovery" |
| 4 | Rewards: amount frozen per claim; rate change only for new marks; private XP = live claims; older box restore pays nothing twice; game restore leaves the box identical; setup changes never change past days or milestones | C05, D159, rule 5 |
| 5 | No guilt: no missed-prayer message, colour, count or penalty anywhere; stats only positive counts | B-bible, G12 |
| 6 | Encrypted round trip: marks → backup → *Simulate a new phone* → box restore with the code → identical records, claims, stats and private XP; wrong code changes nothing; Hero screen before the box opens shows the hobby part without a banner | G09, prompt |
| 7 | Non-interference (§3.7): three-run harness identical on every listed channel, incl. request count/order/time; boundary script green; forced crash text has no prayer content | C04, G09, I10 |
| 8 | Hero (option R): `Rpg.hero`, the hero file, ledger, gold, perks, widget, notifications and the online row identical with and without marks; Hero screen shows the combined bar; private level cards only on the prayer screen | FQ05, I10, D159 |
| 9 | Permissions: location denied, revoked or never asked → typed place works; API 26–29 and 30+ paths | prompt |
| 10 | v1–v15 game backups restore exactly; the real app with prayer off has no box, key or pointer (P4-12b dormancy) | C08 |
| 11 | Unit tests green; targeted emulator run `[smoke][smoke-only:P4-15]` with the core set; owner phone test (§7) | D32, D145 |

Inherited cases: the kit lists **no primary case** for P4-15; the B26/B28/B29/B31/B42/B45/B47 clauses that touch this
batch (duplicate/undo, timezone, no retroactive loss, totals equal records) are covered by rows 2–4. **I10 stays PENDING**
(no remote projection). **I13:** prayer feeds no I13 consumer (no recommendations, stats or discovery outside the box);
only the generic engine is the habit producer that P4-16 and later batches may use for their own non-private habits.
Forward rule for later batches (P5-04, P6-04): anything triggered by the hero's level uses the saved (hobby) hero, which
under option R is automatic.

## 5. The owner's choices
**Main choice (G09/FQ05 + G12): how prayer XP shows with the hero.**
| Option | What you see | Trade-off |
|---|---|---|
| **R. Shown together, saved apart (recommended)** | The Hero screen's XP bar and level number include your prayer XP; private level-ups give private cards and cosmetics | Gold, skill points, armor and titles keep coming from hobbies only until the Phase 7 privacy decision. Nothing changes online. |
| B. Private level only | Prayers build their own level on the prayer screen; the Hero screen is unchanged | Simplest; the hero shows no prayer progress until Phase 7. |

**Rules approved together (change any line):** private XP per salat proposed 5, final rate on a numbers card after the
simulation; flat, no gold; no daily bonus for now; milestones and private level-ups as in §3.4; phone-only code-drawn
cosmetics (looks at the phone test); no missed-prayer penalty or list; "Forgot to tap?" for 2 dates; combined groups open
together; method, prayers, grouping and place set by you in the app (default proposal in your private note); offsets for a
local timetable; split P4-15a now / P4-15b reminders later.

**Label and reviews:** under D144 this batch adds no backup format, migration, signing or release, so the label is
**LOW-RISK** (the kit proposed RISKY; the owner confirms the reclassification on the card). Because it is the first real
use of the private box and adds new ID schemes and record kinds in the encrypted save, it gets the full set anyway:
2 internal reviewers at high effort, **one ChatGPT review** (rule 19: IDs and save content), a targeted emulator run, an
owner phone test, and it runs alone (no parallel batch touching persistence or sync, rule 18).

### 5.1 Mandatory activation requirements from the P4-12b ChatGPT closeout (owner, 2026-12-13 15:04 UTC, F05)
P4-15 is the first feature that switches the box on in the real app, so these must be done and tested in P4-15a before
that switch exists (added to the acceptance rows 6 and 10):
- **Recovery code screen fully protected:** the code is shown only on a full-screen, `FLAG_SECURE` screen (no
  screenshot, screen recording, recents thumbnail, clipboard, autofill or accessibility text), and setup is confirmed by
  typing **two code groups** back before the box is used.
- **Bounded-memory candidate processing:** looking for and checking box containers (restore candidates, pruning, "new
  phone" recovery) reads them with a fixed size limit and one candidate at a time, so a large or hostile folder can't
  exhaust memory.
- Every record and claim P4-15 writes must also pass the box's restore validation (same checks on write and on restore).
- Also from the P4-12b closeout (`DEFERRED.md` "P4-12b closeout", PR #33): the real UI shows start-up recovery results,
  the rotation-rollback notice and the BOX-E40 pause; the key choice after an older-copy restore is settled (restoring an
  older copy and later the newest must not keep the old key as current); a total size limit for the box; and the explicit
  "Restore the older copy" choice (BOX-E44, allowOlderKey) is shown in the real restore flow. P4-15 writes use the box's
  `recordProblem` / `claimProblem` checks (BOX-E43). Combined restores are game first, then the box under its lock (not
  atomic): prayer marks racing a box restore are dropped by the generation check (§3.1).
- The P4-12b closeout fixes (F01 key-file replacement, F02 pruning, F03 rotation recovery, F04 start-up recovery) must be
  in the merged P4-12b that P4-15 builds on.

## 6. Order and dependencies
- Build after **P4-12b accepted and merged**. Before the build: the XP simulation and its numbers card.
- P4-16 (fitness) after P4-15a. P4-15b (reminders) after P4-15a with its own short design and the C09 permission.
- No spending, no server or Supabase change, no new library, no `main`. G09, G12, FQ05 stay **OPEN**.

## 7. Owner phone test (after the build; Hobbies Test only)
1. Settings › Habits › Prayer: switch on (save the box code); set up with the sample place; check the screen. Optionally
   type your own place to compare today's times with your local timetable, then adjust an offset if needed.
2. Mark an open salat; a salat that hasn't started is refused; in a combined group both can be marked at its start;
   unmark and mark again (the XP changes once).
3. "Forgot to tap?" for yesterday; stats and month view show nothing about missed prayers.
4. Hero tab: the XP bar includes the prayer part (R) or the prayer screen shows its own level (B); gold, armor and skill
   points unchanged.
5. The cosmetics a test milestone unlocked: say which looks to keep.
6. Back up, *Simulate a new phone*, restore the box with the code: marks and private XP come back.

## 8. Risks and residual risks
- Calculated times can differ from a local timetable by a few minutes (offsets; no religious claims).
- Option R: the Hero screen's level number can be higher than the level that gives gold, armor and skill points; the
  screen labels this. Option B: no hero display at all.
- The box metadata of P4-12b (a box exists, backup schedule, size steps) is unchanged by this batch.
- An unlocked phone shows the prayer screen like the rest of the app; the Home card is off by default.
- Phone and recovery code both lost: prayer history, milestones and cosmetics are gone; the hero is unaffected.

## 9. Data flow (G09 inventory, this batch's part)
Prayer settings, place, marks, claims, milestones, private level cards and cosmetic choices: written only by the phone,
stored only in the P4-12b box (`noBackupFilesDir/private/`), copied only as encrypted `.hbox` containers into the
owner-chosen backup folder. Read only by `habit/`, `prayer/`, the box, the prayer screens and the Hero screen's display
function (one number and one cosmetic choice). Never: main Room db, DataStore, `UiPrefs`, sync outbox, cloud rows, the
hero file or row, web, connector, AI requests, notifications, widgets, shortcuts, share sheet, recaps, CrashLog, logcat,
the game backup, Android backup or device transfer.

## 10. Fresh design check (one fresh-context reviewer, high effort)
Result: 1 critical, 6 high, 10 medium, 9 low. All applied:
- **C1** (first draft let prayer XP into the saved hero and paused the online hero by a flag in the sync state, which is
  lost on a new phone or sign-in, so the inflated hero could go online: fail-open) and **H1** (that draft also paid level
  gold and perks from prayer XP into `claimed` and the ledger, against D159, and the backups would hold timestamps) and
  **H2/H3** (widget, notifications, summary, sync timing and several upload paths) → the saved hero stays hobby-only;
  prayer XP is display-only on the Hero screen (option R, §3.5); the old approach is "not offered" (FQ05, P7-04).
- **H4** non-interference test → JVM three-run harness with injected clock/ids, request count/order/time, full channel
  list (§3.7). **H5** combined groups open together (§3.1). **H6** CrashLog markers and value-free messages (§3.7).
- **M1** fair options and FQ05/I10 disposition (§3.5, §5). **M2/M3** no hold any more. **M4** display settings only in
  the box. **M5** derived record id, mark + claim in one transaction, start-up repair, restore guard. **M6** fixed slot
  keys, settings history per date, namespaced milestone ids. **M7** display-only formula; no banner before the box opens.
  **M8** XP simulation + numbers card before the build. **M9** label kept LOW-RISK per D144 but full reviews incl.
  ChatGPT and no parallel persistence/sync work. **M10** sample place, hooks never print settings, public fixtures.
- **L1** generic wording (any grouping, 0°–65° both hemispheres). **L2** dawn closes at sunrise. **L3** phone clock
  accepted. **L4** "Delete prayer data" defined. **L5** authorization record. **L6** I13 stated. **L7** API 26–29 location.
  **L8** forward rule for level-triggered features. **L9** split needs the owner's approval and register updates.
