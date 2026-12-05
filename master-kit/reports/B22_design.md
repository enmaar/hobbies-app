# B22 — decisions D74–D77 (APPROVED by the owner 2026-12-05, "Approve as proposed")

Batch: B22 Tags, mood and adaptive What now? (requirements O03 part 1, O19, A18 part 1). Baseline: build 210 (`558efa3`, docs `3f618bc`). Written 2026-12-05.
Classification: **RISKY** (a new saved field on titles: Room migration, backup format and sync). No reward, XP, quest or loot change of any kind.

## What the current code does (inspected)
- `data/Suggest.kt` picks a **moment**, not a title: logs of the last 60 days within ±1 hour of now (weekday/weekend weighted) give a score per moment; at a score of 3 or more it says "You usually … in the evening", otherwise a fixed clock rule (`clockGuess`). The car is never suggested. The shown title is simply that moment's current pick.
- Callers: the What now sheet (`ui/screens/Sheets.kt`), the Home Continue bar (`Home.kt nowPick`, which already leaves out moments hidden from Home), the "What now" app shortcut (`system/QuickActions.kt`) and the Now widget (`widget/MoreWidgets.kt`, shows the car while driving).
- The sheet has "🎲 Surprise me" (a random Up next title, offered with "Swap it in" / "Keep current") and six manual moment chips ("Driving", "Just a few minutes", …).
- Titles have no tags or moods. The Library shows "Mood filters arrive with moods and tags" (B18 placeholder, DEFERRED.md row "Mood filter → B22").
- Lengths (B20 `Item.length`), steps (`stepMinutes`), progress fractions and set-aside places (B18/B21) already exist and are reused.

## D74 — Tags on titles (proposed)
- A title gets **tags**: any short words you like. Starter suggestions, one tap each: **Cozy, Intense, Funny, Emotional, Comfort rewatch, Short**. You can add your own (max 8 tags per title, 24 letters each). Edited in the title's detail page (a "Tags" row), shown as small chips there.
- Stored on the title as a new field `tags` (comma-separated text, lowercase, trimmed, no duplicates), exactly like `quote` / `shelf` / `length` before it: left out of backups and online rows while never set, cleared tags store `""` so the removal also syncs.
- **Library**: the "Mood filters arrive…" placeholder becomes a row of tag filter chips (your tags in use), combinable with the existing search and moment filters.
- Web and Claude keep the field untouched (they don't show or edit tags yet; that joins the B45 parity list).

## D75 — Adaptive What now? (proposed)
**Instant first, questions optional.** Opening What now still shows a suggestion right away (zero taps). Under it, two optional chip rows:
- **Time:** 5 min · 15 min · 30 min · 1 h+
- **Mood:** 😌 Cozy · 🔥 Intense · 😂 Light · 🥱 Tired · ✨ Something new
Tapping a chip re-ranks immediately; tapping it again clears it. Nothing you tap is saved (no mood log, nothing synced).

**What is ranked:** your current picks (one per moment), never more. Each gets a score from these parts, and the top one is shown with **one or two plain reasons** ("Fits 15 minutes · Only 2 chapters left"):
1. **Habit** — the existing 60-day time-of-day/weekday learning, now a score instead of an on/off threshold; the clock rule is used as a weak prior when there is little or no history.
2. **Available time** (only when a time chip is chosen) — compared with the title's step length: a manga chapter (~6 min) fits 5 min; an episode needs its episode length; a game needs 30 min+, a big-screen game 1 h+. A title that doesn't fit drops strongly but is never removed.
3. **Mood** (only when chosen) — matched against the title's tags: Cozy → cozy / comfort rewatch; Intense → intense; Light → funny / short; Tired → cozy / comfort rewatch / short / funny and away from intense, and it also favours short steps; Something new → titles you haven't touched for a while and first sessions. Your own tags count when a tag equals the mood's name.
4. **Momentum** — progress logged in the last 3 days gives a small boost ("You're on a roll").
5. **Almost done** — 85 %+ through, or what's left fits the chosen time, gives a boost ("Only 2 chapters left").
6. **Gentle return** — a pick untouched for 14+ days gets only a tiny nudge, worded kindly ("Been a while — pick it back up?"), never guilt.
- **No forced variety:** nothing pushes you to rotate hobbies. "Something new" is only applied when you ask for it.
- **Reroll:** a new "↻ Another idea" button steps to the next best pick (cycles). The six manual moment chips stay as the manual override and always win.
- **Surprise me** stays random from the queue; with a mood chosen it prefers queued titles with a matching tag. Swapping stays a deliberate tap ("Swap it in"), as now.

## D76 — Where it applies, safety and opt-out (proposed)
- **Everywhere with no questions asked:** the Continue bar, the "What now" shortcut and the Now widget use the same ranker with no chips (so habit, momentum and almost-done count; time and mood don't). The What now sheet adds the chips.
- **Safety unchanged or stricter:** the car is never suggested and the sheet shows no chips for it; the widget keeps showing the car only while driving. Moments hidden from Home are left out everywhere (today only the Continue bar does that). Set-aside titles (Someday, Abandoned, Caught up, Paused) are never candidates. From bedtime until 04:00 only Bedtime and Kobo are ranked (when they have a pick), so night suggestions never push a big-screen game.
- **Opt-out:** Settings › Look & Home gets "Smart What now" (on by default). Off = exactly today's behaviour (moment habit + clock rule, no chips). Saved in the existing look settings (synced like the other look options).

## D77 — Format (proposed)
- **Room 6 → 7**: one new nullable text column `tags` (migration `ALTER TABLE items ADD COLUMN tags TEXT`), exported schema `app/schemas/7.json`. No item or log id changes.
- **Backup format 10 → 11**, so an older app refuses a file with tags instead of silently dropping them. Formats 1–10 still restore unchanged; while no title has tags, the seal of older backups still matches.
- Online rows: `tags` is a known field (like `length`), synced both ways by the phone; web and Claude keep it. **No Supabase or connector change.**

## Tests planned (D32 RISKY gate)
Unit (deterministic, fixed clock): sparse/no history, weekday vs weekend, 5/15/30/60+ min, busy vs quiet hours, night window, car excluded, hidden moments, set-aside/abandoned titles, every mood and mood+tag combination, own tags, almost done, momentum, stalling, reroll order, manual override, "no forced variety" (the same habit wins every time without chips), opt-out = old result, and a **baseline vs new ranking comparison table** on fixtures. Tag parsing/normalising, Room 6→7 migration, backup 10→11 round trip and seal, older formats, sync round trip (`tags` known, cleared tags travel as ""). One emulator check at the end: update from build 210 + core set + B22 checks (tag a title, What now with chips, reroll, Library tag filter, backup round trip keeps tags).
