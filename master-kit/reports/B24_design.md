# B24 — decisions D81–D84 (APPROVED by the owner 2026-12-06, "I approve as proposed")

Batch: B24 Statistics, recaps and measured wellbeing (requirements O03 part 2 = Sunday recap, A19 part 1). Baseline: build 223 (`1d64b3d`, docs `402c472`). Written 2026-12-06.
Classification: **LOW-RISK** (proposed): no Room change, no backup format change, no sync field, no reward change. The one new stored thing (the optional weekly goal) is a phone-only file like D56/D78. A targeted emulator check (batch checks + core set) still runs at the end of B24.

## What the current code does (inspected)
- `data/Stats.kt` `Snapshot`: totals per moment / day; every log's `minutes` is added up as one "hobby time". A TIMER log's minutes are **timed**; a +1 / linked-app (PLUS / SYNC) log's minutes are **estimated** from the title's minutes per step (`ProgressRules.minutesPerUnit`) or what the linked app reported. Nothing tells them apart on screen.
- `ui/screens/Stats.kt`: "This week: X of hobbies · N scrolls caught · about Y saved", "WON BACK FROM SCROLLING" (all-time total), "of hobbies instead of scrolling" (today), B23 scroll catcher card, 20-week heatmap (no month or weekday labels, no legend for "more/less", no screen-reader text), last-14-days bars (no text alternative), time per moment with Week / Month / All time.
- `data/Weekly.kt` `WeekSummary.scrollMinutesSaved = caught × 10 min` — shown as "about Y of scrolling saved" on Stats, the Weekly recap screen and the Sunday notification ("Scroll catcher stopped you N×"). That's a guess presented like a fact.
- `system/Scroll.kt` `ScrollTime.todayMinutes`: real measured time in the picked scrolling apps from Android's usage access, **today only**, Home chip only.
- `system/Services.kt` `WeeklyRecap`: Sunday 19:00 alarm (window 15 min), notification with hobby time, caught count, days, streak; opens the Weekly recap screen. No highlights, best moment or goal.
- `ui/screens/Fame.kt` `Recap`: monthly share image, says "of hobbies instead of scrolling"; contains no scrolling data.
- Achievements "Taking it back / Scroll-free / Life well spent" say "N hours of hobbies instead of scrolling".
- Deferred (B23 review): the Stats scroll-catcher summary only recomputes when the number of logs changes.

## D81 — Honest numbers (proposed)
Three kinds of number, never mixed and always labelled:
1. **Hobby time** = your logs. Split into **timed** (timer sessions) and **estimated from progress** (+1s and linked apps, worked out from each title's length). Shown as "5 h 20 min of hobbies · 1 h 10 min timed, 4 h 10 min estimated from progress".
2. **Scrolling time (measured)** = Android's usage data for your picked scrolling apps, per day, week and month. Without usage access it says "Not measured (needs usage access)" with a button; it is **never** estimated.
3. **Pop-up outcomes** = the B23 result ("7 of 12 pop-ups were followed by a hobby within 15 minutes").
- The old **"catches × 10 min = scrolling saved"** figure is **removed** everywhere (Stats, Weekly recap, Sunday notification). Option B on the card keeps it only on the Weekly recap, labelled "Rough guess, not measured: about 2 h if each pop-up stopped 10 min of scrolling".
- No cause-and-effect wording: "won back", "instead of scrolling", "saved", "stopped you" become neutral ("of hobbies", "pop-ups shown"). Achievement descriptions are reworded ("10 hours of hobbies logged"); their ids, titles, targets and unlocks don't change. The monthly share card says "of hobbies · N active days".
- Hobby time vs scrolling time may be shown side by side (both measured or labelled), never as "instead of".

## D82 — Stats hierarchy (proposed)
- Top of Stats: a **period switch: Week / Month / Year / All time** (calendar week Mon–Sun, calendar month, calendar year; "this" period up to now). It drives one **summary card** (hobby time with the timed / estimated split, active days, finished titles, measured scrolling for that period when available) and the **breakdown** below it: time per moment and the **top 5 titles** by time.
- Order: summary → today and streak → breakdown → scroll catcher (B23) → heatmap → last 14 days → finished → achievements. Weekly recap, Monthly recap and Hall of fame shortcuts stay.
- **Heatmap**: month labels on top, Mon / Wed / Fri on the left, a "Less ▢▢▢▢ More" legend next to the moment colours, and a screen-reader description ("Last 20 weeks: active on 61 of 140 days, most time on Sunday 30 Nov, 2 h 10 min"). **Last 14 days** bars get the same kind of text ("Last 14 days: 9 h 5 min in total, busiest Saturday, 1 h 40 min").
- Days and weeks are calendar days in the phone's time zone (as today); DST days count correctly (23 / 25 h days are still one day).
- The Stats summaries (and the B23 scroll-catcher card, the deferred item) refresh **every minute and on any change to the logs** (contents, not only their count).

## D83 — Sunday recap (proposed)
- Same moment (Sunday 19:00, same Settings switch, opens the Weekly recap). It **never buzzes or makes sound during quiet hours (21:00–04:00) or while driving**; if Android delivers it then, it arrives silently.
- Notification and Weekly recap screen show: **hobby time** (timed / estimated), **days**, the **best moment of the week** (most time; ties: more days, then the moment order), up to **3 highlights** (finished titles first, then the biggest progress, e.g. "📖 14 chapters of Hajime no Ippo"), measured scrolling if available, pop-up outcomes this week.
- **One optional small goal** for next week, suggested from your week and always small: fewer than 5 active days → "Enjoy a hobby on N days" (last week + 1, at least 2); otherwise a moment you skipped that has a current pick → "One Steam Deck session (Final Fantasy …)"; otherwise "Keep it up: N days again". A **"Keep this goal"** button saves it; next week's recap says how it went ("Goal: 4 of 4 days ✓" / "3 of 4 days, nice try"). No reward, XP, streak, reminder or penalty; you can clear it. Stored in a **phone-only file** (`week_goal.json`): not in Hobbies backups, not synced, not in Android's own backup (like D78).
- Monthly recap and its share image stay; the share image never includes scrolling time, pop-up data, app names, tags or notes (as today: month, hobby time per moment, counts, best streak, finished covers and ratings).

## D84 — Format and scope (proposed)
- No Room change (stays v7), no backup format change (stays 11), no sync field, no Supabase change, no reward / XP / quest / loot / achievement-unlock change. Web and Claude: unchanged in B24 (the web Stats page gets these later).
- Usage access stays optional; nothing is asked automatically.

## Not in B24
- Yearly goals / annual review (B42), unified journal (B39), web stats.
