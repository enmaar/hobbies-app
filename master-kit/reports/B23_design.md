# B23 — decisions D78–D80 (APPROVED by the owner 2026-12-06, "Approve as proposed")

Batch: B23 Scroll catcher outcome learning (requirements O02, A18 part 2). Baseline: build 218 (`542332e`, docs `7de5627`). Written 2026-12-06.
Classification: **LOW-RISK** (proposed) — no Room change, no backup format change, no sync field, no reward change. The new catch history is a phone-only file, like the completion recap file (D61) and the Continue bar choices (D56). A targeted emulator check (batch checks + core set) is still run at the end of B23, so B23 does not have to wait for a group.

## What the current code does (inspected)
- `system/Scroll.kt` `ScrollCatcherService`: when a picked app opens (not YouTube/Reddit while the Shorts blocker is on) it shows `ui/InterceptActivity` (the calm card), at most once per 20 s and never during "Keep scrolling for 5 min" (`snoozeUntil`). In YouTube/Reddit it blocks Shorts / the video feed and shows `ui/BlockActivity` (unless the typed 2-minute pass `shortsPassUntil` runs).
- Both cards always suggest the current manga (or the top of the manga queue); after bedtime / before 04:00 the Kobo book or "Phone down" (`Suggest.interceptMoment`). Nothing about a catch is saved except three counters in prefs: `caught` (+ this/last week), `blocks`, `choseHobby` (a tap on a hobby button). Stats shows "N× picked a hobby over scrolling"; the weekly recap shows scrolls caught.
- No record of when a catch happened, what was suggested or what you did afterwards; nothing learns.
- Pause for banking (`BlockerSwitch`) switches the accessibility service off: no catches at all while paused. The card does not check driving.

## D78 — Catch history (proposed)
- Every pop-up the catcher actually shows writes **one catch record** in a **phone-only file** (`scroll_catches.json`): an id (`c:<time>:<random>`), the time and time zone, the app (package name), which card (open card / Shorts block), the **suggestion** shown (manga chapter / best fit right now / Kobo / phone down, with the title id) and **your answer** on the card (the hobby button, "Something else", "Keep scrolling 5 min", back to the app, typed unlock, phone down, or nothing / swiped away), with its time.
- **Not** in Hobbies backups and **not** synced (it says which apps you open and when). Android's own system backup of the app may keep it, as with D56. No Room change, no backup format bump.
- Kept 180 days, at most 2,000 records (oldest dropped first).
- **Nothing is recorded** while snoozed, while the 2-minute pass runs, while the blocker is paused for banking or switched off in Android, or when "Learn from pop-ups" is off. Nothing on screen is read or stored beyond what the catcher already uses.

## D79 — What counts as "it worked" (proposed)
- Worked out every time from your history, **never stored**: a catch is **followed by a hobby** when any +1, timer session or finish of yours falls in the **15 minutes after the pop-up** (a timer session counts when its time overlaps those minutes). Logs that arrive later through sync, the web or Claude still count, because their own time is used (integration delays are fine). Undone logs don't count (they are gone).
- **One log, one catch:** when two catches' windows overlap, a log counts only for the latest catch before it. A catch whose 15 minutes are not over yet is "waiting" and not in the rate.
- **Followed by the suggestion** = the log is on the suggested title (or its moment); otherwise "another hobby".
- **Night catches** (bedtime to 04:00, "Phone down") are counted separately and left out of the success rate: putting the phone down can't be seen in your logs.
- Plain wording everywhere: "followed by a hobby within 15 minutes" (correlation, not proof).

## D80 — Learning, Stats and controls (proposed)
- **Learning (daytime cards only):** two suggestion styles: **A** your manga chapter (today's default) and **B** your best fit right now from the B22 ranker (never the car, never hidden or set-aside titles; when B would also be the manga, A is shown). Per part of day (morning 04–12, afternoon 12–17, evening 17–bedtime) the card shows the style with the better rate once **both have at least 5 finished catches** there; until then A, with B tried about 1 time in 5 when B differs. When one style is clearly better (at least 15 points higher with 10+ catches each), it is shown 9 times in 10. Night stays exactly as today (Kobo / phone down, never more screen). No new interruptions, no stronger blocking, same calm card.
- **Time insight:** Stats names the part of day when pop-ups work best (only with enough data). The catcher never skips or adds pop-ups because of it.
- **Stats › "Scroll catcher" card:** success rate with its denominator ("7 of 12 pop-ups were followed by a hobby within 15 minutes · 58 %"), this week and all time, per suggestion style, best part of day, night "phone down" count. Fewer than 10 finished catches: "Not enough pop-ups yet (4 of 10)". The existing counters stay as they are.
- **While driving** (car Bluetooth connected): the card behaves as today, but the catch is not recorded and never learns.
- **Controls** (Settings › Scroll catcher): "Learn from pop-ups" (on by default; off = always style A, nothing new recorded, history kept until deleted) and "Delete pop-up history" (confirm; removes the file only; counters, rewards and achievements untouched).
- No reward, XP, quest, loot or achievement change.

## Not in B23
- Web / Claude: nothing (the history never leaves the phone).
- Weekly recap and measured wellbeing: B24 (it may read this history).
