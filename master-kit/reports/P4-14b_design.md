# P4-14b design: favourite hobby and the Cozy switch (activation of D157)

Status: **DESIGN, waiting for the owner's design card.** No app code is written before the owner approves.
Branch `claude/project-thread-otv9xx` from `integration` `fea7634` (includes P4-14a, #23).
Binding: D04, D20, D30, D64, D100, D109, D139–D141 (ledger), D144, D155, D157; gates G05 and G11 (stay OPEN);
contracts C01, C05, C11; acceptance cases B26-T02 (real difficulty switch) and the P4-14b part of B26-T01 (re-check run).

## 1. Goal
Switch on exactly what the owner chose in D157, and nothing else:
1. **Favourite hobby (+20 % XP).** The owner picks one moment (Car, Quick, Deck, Big screen, Bedtime, or Kobo while
   Kobo is on). New hobby minutes in that moment earn +20 % XP. This replaces today's class bonus for new minutes.
   The class stays as the hero's title, look and weapon names. Nothing already earned changes.
2. **Cozy switch.** Adventure stays the default. A Settings switch turns on Cozy: missed days cost no HP, no XP and
   don't damage the home. It can be switched off again at any time. Nothing that already happened changes.
3. The small deferred statistic fix **B-F6** (`goldEarned` undercounts in some correction paths; statistic only).

No other number changes (XP per minute, levels, gold, loot, perks, freezes, quests stay exactly as they are).

## 2. What the code does today (checked)
- XP is booked **per title** at the rate valid when new minutes are processed (`Stable.advanceXp`,
  `StableRewards.kt:346`; rate in `Stable.rate`, `StableRewards.kt:340`). The class bonus is
  `cls.bonusMoments` × 1.2. Because minutes already booked keep their XP, a new rate only touches minutes booked
  after the change. This is the mechanism the switch uses; no booked XP is recomputed.
- Missed days are found by walking every game day since the hero started (`Stable.walk`, `StableRewards.kt:225`).
  A missed day costs 30 HP (Iron Skin lowers it), 75 XP until 3 active days follow (`RpgEngine.kt:424`), never a
  level (D30), and yesterday's miss damages the home for today (`RpgEngine.kt:432`). The same walk also says which
  days freezes saved, which feeds the visible streak (`RpgEngine.streakInputs`, `RpgEngine.kt:530`).
- A class change today (`RpgStore.changeClass`) is not recorded anywhere.

## 3. Design

### 3.1 New hero fields (inside `RpgState.stable`, the "inputs that must not change after the fact")
| Field | Type | Default (every older file) | Meaning |
|---|---|---|---|
| `favs` | list of `{at, moment, cls}` | empty | Each favourite-hobby choice, in time order, with the class the hero had at that moment (the class → favourite **mapping record**, G11 / D155). Empty = no favourite picked yet. |
| `looks` | list of `{at, cls}` | empty | Each class (look) change from now on (the **class history** D155 asked for). |
| `modes` | list of `{at, cozy}` | empty | Each Cozy on/off switch, in time order. Empty = Adventure since the start. |

- All three are written with `EncodeDefault NEVER`, so a hero that never uses them stays byte-identical (same seal,
  same backup content, same cloud row), as already done for `speedFrom` / `undoShort`.
- Moments and classes are stored as **text** and parsed safely (like `golden`), so an unknown name can never make the
  hero unreadable.
- **`modes` is never trimmed** (the day walk re-reads it from the hero's start; dropping a mark would bring old
  penalties back). Marks are a few bytes each. `favs` and `looks` keep the last 200 (only the last one drives a rule).
- **Time stamps can't go back:** a mark gets `max(now, the latest mark of any list, the latest zone mark)`, like zone
  marks today. Setting the phone clock back therefore can't make a switch count for days already settled.
- Marks are only written on a hero that has finished its one-time B03a set-up (`stable.version >= 1`), and
  `Stable.migrate` is changed to carry them across, so a mark can never be erased by that set-up.
- No ledger entry: the marks themselves are the record, and the ledger keeps balances only (no new D140 class).

### 3.2 Favourite hobby
- **Before a favourite is picked** the XP rate is exactly today's (class bonus). So updating the app changes
  nothing at all. The Hero screen shows one calm card: "Pick your favourite hobby: it earns +20 % XP".
- **The pick is one locked hero update:** first the minutes already logged are booked at the old rate, then the mark
  is added. So minutes from before the pick never get the new rate.
- **After a pick** `rate()` gives ×1.2 to the favourite moment and no class bonus. Minutes already booked keep their
  XP (the per-title book), so the level can never go down and nothing is paid twice (claimed IDs untouched).
- **Changing it later:** allowed any time from the Hero screen; it counts from that moment. (The simulation showed
  the +20 % is small; a lock-out period would only add friction.)
- **Kobo:** offered only while Kobo is on (D100). If Kobo is switched off while it is the favourite, the favourite
  stays (no Kobo minutes means no bonus) and the card suggests picking another.
- **New hero:** the creation screen asks for the class (look and title) and the favourite hobby. The class is saved
  first; the favourite is written right after the hero's first reward round (which books the past progress at the
  class rule, as today), so it can't be erased by the set-up.
- **Heroes that never pick** keep today's class bonus for ever.
- **Class:** keeps its name, art, colour and weapon names; "Change class" becomes a look-only change. Its text
  changes from "+20 % XP from …" to "Look and title" once a favourite exists.
- **Known, accepted behaviour (same as for class and perk changes today):** minutes logged on the web or through
  Claude that reach the phone only after a switch are booked at the new rate. Documented, not changed.

### 3.3 Cozy switch
- **Where:** Settings, in the Hero section: "Cozy mode: missed days don't cost HP or XP". Off by default.
- **Which days are cozy:** a game day (hero's own clock, 04:00 rule and zones) is cozy if Cozy was on at any
  moment during that day. So switching on protects today and later; switching off protects today still and counts
  from tomorrow. Days before the switch-on day keep exactly what they had (no retroactive change either way).
- **What a cozy day does (D157 "break-day rule", as simulated in P4-14a):** a cozy day with no hobby time is
  treated exactly like a break day: no HP or XP lost, no home damage, **no freeze used, and the streak keeps going**.
  Technically the hero's cozy days are added to the break days (`pauseDays`) wherever the hero walk and the visible
  streak read them (`Rpg.hero`, `Rpg.streakInputs`, and the snapshot that Home, Stats and widgets use). A cozy day
  with hobby time counts as a normal active day (heals HP, extends the streak).
- **Not changed by Cozy:** quests, gold, loot, levels, freezes you own and the break days you set yourself.
- **Generous by design:** because a day is cozy if Cozy was on at any moment that day, switching it on late in a
  quiet day and off again forgives that day. Fine for a calm personal app; stated on the card.
- **Only with a hero:** the switch is greyed out while there is no hero yet, while another device is writing the hero
  (read-only hero) and during a restore, with a one-line reason. Same for the favourite-hobby picker.
- Switching back and forth many times in one day gives the same result as once (the day is cozy).

### 3.4 Save format, backups, restore and sync
- **Backup format 15** (D109 pattern): the hero can now hold `favs` / `modes`; an older app would drop them without
  a word, so older apps refuse a v15 file ("made by a newer version") before anything changes. Files v1–v14 still
  restore exactly (empty marks = today's behaviour; their seal is unchanged because empty lists are not written).
- **Automatic backup first:** before the first mark is ever written (first favourite pick, look change or Cozy
  switch), the app writes the safety copy (`Backups.safetyCopy`, tag `p414b`) outside the hero lock, then saves.
  **Fail closed:** if the copy can't be written, nothing changes and the owner sees a short message. Nothing is
  migrated at update time: an unchanged hero is not rewritten.
- **Restoring an older backup (v1–v14) after marks exist** brings the hero back as it was then: no favourite and
  Adventure, so cozy days after that backup lose their protection. That is what a restore means; it is in the phone
  steps.
- **Restore / Undo:** a restore brings back the marks exactly as saved. Undo of a log doesn't touch the marks.
- **Ledger (D139–D141):** unchanged; its three checks must still pass after picks and switches.
- **Sync:** the phone stays the only writer of the hero (rule 6). The cloud row `rpg/hero` carries the new fields
  with the rest of the hero JSON (the phone keeps its own `stable` when merging, `RewardRound.kt:100`); web and the
  Claude connector read only `stable.zones` and the summary, whose HP and missed days simply show the Cozy values.
  **No web, server or Supabase change** (rule 8). "Use my online profile" with an older online hero has no marks.
- **Residual risk (listed, not fixable before the final release):** an *older* app that took the online hero would
  drop the marks. Only one phone writes the hero and old builds are never reinstalled over newer ones.

### 3.5 B-F6
`goldEarned` is the ledger's `earned` balance, so the fix books the missing amount **inside the same ledger entry**
as the correction (otherwise the guard writes a drift entry) and never recomputes old values. Paths checked:
`Surprises.kt:190` (Undo), `RewardRound.kt:47/83`, `StickerMigration.kt:56`. Failing test first.

## 4. Risk label and checks (D144, rule 19, rule 22)
- **RISKY:** new backup format 15 + new hero save fields. Touches the save format and the synced hero row, so:
  2 fresh internal reviewers (≥ 9.0, high effort) + **1 external ChatGPT review** + **owner phone test** on
  Hobbies Test.
- **Unit tests** (run locally, CI is the evidence): see §5.
- **Targeted emulator run:** core set (install, update over the previous build, startup, +1, backup and restore)
  plus a new `P4-14b` section in `scripts/smoke.sh` using Hobbies-Test-only hooks: the hero is byte-identical after
  the update (existing P4-07 compare), pick favourite, switch Cozy, read back the rate / missed days / streak, marks
  survive a forced stop and restart, backup v15 round trip.
- **Re-check simulation:** one small run of the P4-14a simulator with the real new code (favourite + Cozy), about
  the size of P4-14a's quick run; no multi-hour run (asked first if it would take longer than an hour).
- No real save is used (synthetic fixtures only); no spending; no `main`.

## 5. Acceptance criteria
1. **Update changes nothing:** for synthetic heroes of all five classes (incl. a long legacy history and a
   pre-B03a file), XP, level, HP, gold, shards, streak, freezes, quests, claimed IDs and the backup/cloud JSON are
   identical before and after the update while no favourite is picked and Cozy was never on.
2. **Favourite pick:** every title's booked XP is unchanged at the switch; later minutes in the favourite moment
   get exactly ×1.2 (with perks as before), the old class moments get ×1.0; the level is never lower.
3. **Favourite change again** and a **Kobo favourite with Kobo off** behave as in §3.2.
4. **Cozy on:** a quiet day on or after the switch-on day costs no HP, no XP, no home damage, uses no freeze and
   keeps the streak (break-day rule); earlier missed days keep exactly their penalties.
5. **Cozy off:** penalties return from the next game day; the cozy days stay forgiven, also after hundreds of
   toggles. Many toggles in a day = one. Day boundaries follow the hero's clock (04:00 rule, a zone change). A
   phone clock set back can't forgive a settled day.
5b. **Edge cases:** create → pick → first round keeps the mark; pick right after a +1 books that +1 at the old rate;
   controls disabled for a read-only hero and during restore; safety copy fails → no mark written.
6. **Backups:** v15 round trip exact (marks included); v1–v14 restore exactly; a v15 file is refused by the
   older-format reader before anything changes; automatic backup happens before the first mark is written.
7. **Ledger and rewards:** the audit passes after picks and switches; no reward paid twice or taken away.
8. **Sync:** the hero row carries the marks; the preview line still works; recover-online with an older hero works.
9. B-F6 fixed with a failing-first test.
10. Unit tests green (none skipped or weakened), targeted emulator run green, re-check simulation report, owner
    phone test passed, ChatGPT review ≥ 9.0.

## 6. Design check (fresh reviewer, 2026-12-13) and how each finding was handled
High: H1 `modes` cap would revive penalties → never trimmed. H2 marks erased by the B03a set-up → written only after
it, and `migrate` carries them. H3 Cozy differed from D157's break-day rule and the simulation → now the break-day
rule. Medium: M1 class history + mapping record → `looks` and `favs.cls`. M2 safety copy → outside the lock, fail
closed. M3 unbooked minutes → booked at the old rate in the same update. M4 ledger entry → dropped (no D140 change).
M5 clock set back → stamps never go back. M6 read-only/restore → controls disabled. Low: L1 text not enum; L2 smoke
section reworded; L3 B-F6 inside the same ledger entry; L4 residual risk listed; L5/L6 stated on the card and in the
phone steps; L7 default "no marks" = today's rules (tested in AC 1); L8 line number fixed.

## 7. Out of scope
Challenge mode; any other number change; universal-hero creator art (P5-04); web or connector display of the new
fields; any server change.
