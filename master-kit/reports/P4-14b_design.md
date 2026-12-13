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
  `StableRewards.kt:349`; rate in `Stable.rate`, `StableRewards.kt:340`). The class bonus is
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
| `favs` | list of `{at, moment}` | empty | Each favourite-hobby choice, in time order. Empty = no favourite picked yet. |
| `modes` | list of `{at, cozy}` | empty | Each Cozy on/off switch, in time order. Empty = Adventure since the start. |

Both are written with `EncodeDefault NEVER`, so a hero that never uses them stays byte-identical (same seal, same
backup content, same cloud row) as in P4-07/P4-12. Lists are append-only and capped (keep the last 200 marks; the
current value is always the last mark). Marks are stamped with the phone's clock, like the existing zone marks;
a mark earlier than the previous one is stored at the previous one's time, so the order never breaks.

### 3.2 Favourite hobby
- **Before a favourite is picked** the XP rate is exactly today's (class bonus). So updating the app changes
  nothing at all. The Hero screen shows one calm card: "Pick your favourite hobby: it earns +20 % XP".
- **After a pick** `rate()` gives ×1.2 to the favourite moment and no class bonus. Minutes already booked keep their
  XP (the per-title book), so the level can never go down and nothing is paid twice (claimed IDs untouched).
- **Changing it later:** allowed any time from the Hero screen; it counts from that moment. (The simulation showed
  the +20 % is small; a lock-out period would only add friction.)
- **Kobo:** offered only while Kobo is on (D100). If Kobo is switched off while it is the favourite, the favourite
  stays (no Kobo minutes means no bonus) and the card suggests picking another.
- **New hero:** the creation screen asks for the class (look and title) and the favourite hobby.
- **Class:** keeps its name, art, colour and weapon names; "Change class" becomes a look-only change. Its text
  changes from "+20 % XP from …" to "Look and title" once a favourite exists.
- **Known, accepted behaviour (same as for class and perk changes today):** minutes logged on the web or through
  Claude that reach the phone after a switch are booked at the new rate. Documented, not changed.

### 3.3 Cozy switch
- **Where:** Settings, in the Hero section: "Cozy mode: missed days don't cost HP or XP". Off by default.
- **Which days are cozy:** a game day (hero's own clock, 04:00 rule and zones) is cozy if Cozy was on at any
  moment during that day. So switching on protects today and later; switching off protects today still and counts
  from tomorrow. Days before the switch-on day keep exactly what they had (no retroactive change either way).
- **What a cozy day does:** in `Stable.walk`, the freeze rules run exactly as now (the weekly free freeze and
  bought freezes still save the day, so the **streak counts exactly as in Adventure**). Only the last branch
  changes: a cozy day that no freeze saves is not added to `missed` and costs no HP. Because it is not missed it
  also owes no XP and can't damage the home. Active cozy days heal HP as usual.
- **Not changed by Cozy:** the streak, freezes, quests, gold, loot, levels and break days (they keep working).
- Switching back and forth many times in one day gives the same result as once (the day is cozy).

### 3.4 Save format, backups, restore and sync
- **Backup format 15** (D109 pattern): the hero can now hold `favs` / `modes`; an older app would drop them without
  a word, so older apps refuse a v15 file ("made by a newer version") before anything changes. Files v1–v14 still
  restore exactly (empty marks = today's behaviour; their seal is unchanged because empty lists are not written).
- **Automatic backup first:** the first write of either new field (the first favourite pick or the first Cozy
  switch) makes the automatic safety backup before saving, as every migration does. Nothing is migrated at update
  time: an unchanged hero is not rewritten.
- **Restore / Undo:** a restore brings back the marks exactly as saved. Undo of a log doesn't touch the marks.
- **Ledger (D139–D141):** each pick or switch adds an audit entry (no balance change), so the ledger shows when the
  rate or the difficulty changed; the ledger's three checks must still pass.
- **Sync:** the phone stays the only writer of the hero (rule 6). The cloud row `rpg/hero` carries the new fields
  with the rest of the hero JSON; web and the Claude connector keep reading it and ignore unknown fields. **No web,
  server or Supabase change** (rule 8). "Use my online profile" with an older online hero simply has no marks.

### 3.5 B-F6
Count `goldEarned` in the correction paths P4-07 found; statistic only, never a balance. Test-first.

## 4. Risk label and checks (D144, rule 19, rule 22)
- **RISKY:** new backup format 15 + new hero save fields. Touches the save format and the synced hero row, so:
  2 fresh internal reviewers (≥ 9.0, high effort) + **1 external ChatGPT review** + **owner phone test** on
  Hobbies Test.
- **Unit tests** (run locally, CI is the evidence): see §5.
- **Targeted emulator run:** core set (install, update over the previous build, startup, +1, backup and restore)
  plus a new `P4-14b` section in `scripts/smoke.sh` using Hobbies-Test-only hooks (pick favourite, switch Cozy,
  read back XP rate / missed days, backup v15 round trip, update keeps the marks).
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
4. **Cozy on:** a missed day on or after the switch-on day costs no HP, no XP, no home damage; earlier missed days
   keep their penalties; the streak and freeze use are identical to Adventure on the same history.
5. **Cozy off:** penalties return from the next game day; the cozy days stay forgiven. Many toggles in a day =
   one. Day boundaries follow the hero's clock (04:00 rule, a zone change).
6. **Backups:** v15 round trip exact (marks included); v1–v14 restore exactly; a v15 file is refused by the
   older-format reader before anything changes; automatic backup happens before the first mark is written.
7. **Ledger and rewards:** the audit passes after picks and switches; no reward paid twice or taken away.
8. **Sync:** the hero row carries the marks; the preview line still works; recover-online with an older hero works.
9. B-F6 fixed with a failing-first test.
10. Unit tests green (none skipped or weakened), targeted emulator run green, re-check simulation report, owner
    phone test passed, ChatGPT review ≥ 9.0.

## 6. Out of scope
Challenge mode; any other number change; universal-hero creator art (P5-04); web or connector display of the new
fields; any server change.
