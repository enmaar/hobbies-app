# B21 — proposed decisions D66–D70 (for owner approval before any persistent change)

Batch: B21 Ongoing titles, replay and personal history (RISKY). Baseline: build 196 (`53b1d76`). Written 2026-12-04.
Nothing below is implemented yet. No reward rate, multiplier or economy change is introduced without the owner's answer.

## What the current code does (inspected)
- **"Start again"** on a finished title (`Detail.kt:226` → `Repository.makeActive`) sets `finishedAt = null` and keeps the progress. The original completion date is **lost**; rating, note and quote stay on the title and get overwritten by the next finish. There is no run, so the boss stays dead (`kill:<id>` and `drop:<id>:<n>` already claimed) and no new loot can ever come from it.
- **Ongoing titles:** a manga with no `totalChapters` never "reaches the end"; one where the owner typed the latest chapter as total does, and then gets the "Looks finished?" prompt (+1) or the linked-app "Did you finish it?" question → a **false completion**, kill reward and Boss Defeated recap. B20's look-ups already know `length.ongoing`, aired episodes per season and chapters out so far (`Length.kt`, catch-up episodes).
- **Delete** (`Repository.delete`) removes the title **and its logs**. Its XP then drops back out of the XP book (the level floor keeps the level), and its finish is gone for good.
- **Rewards:** XP comes from logged minutes plus "legacy" progress no log covers (`Stable.credited`). Boss loot ids are per title (`drop:<id>:<n>`, `kill:<id>`), boss runs per title (`stable.bosses[<id>]`, D64), boss tier per title (`stable.tiers[<id>]`). Recaps are derived from `itemId:finishedAt` (`CompletionRules`).
- Web and Claude know only the four statuses (ACTIVE, UP_NEXT, ON_HOLD, FINISHED); Someday/Abandoned already ride on ON_HOLD + `shelf` (D62).

## D66 — Caught up (proposed)
- **Caught up = a third shelf of ON_HOLD titles** (`shelf = "CAUGHT_UP"`), exactly like Someday/Abandoned in D62. No new status, no Room change: web, Claude and older phones see it as "On hold" (never actionable, never promoted by D60). Distinct from Finished, Paused, Someday and Abandoned in the phone's Library (its own "Caught up" place and filter).
- **Getting there:** when a +1 or a linked app reaches the last chapter/episode that is **out** on a title known to be ongoing (`length.ongoing == true`, or a manga/series the owner marked ongoing), the phone asks **"Caught up?"** instead of "Looks finished?": *Wait for more* (→ Caught up), *Keep it as my pick*, or *It's really finished*. Also a plain **"I'm caught up"** action in Detail. Never a FINISH log, kill, loot or recap.
- **Queue:** going Caught up frees the moment like Pause does: **no automatic promotion**, the app only suggests the first Up next title (one tap). D60 and D62 unchanged.
- **New content:** a look-up or linked-app report that shows more chapters/episodes out marks the title **"New chapters out"** (badge in Library and Detail). It **never changes the current pick or the queue by itself**. One tap **Resume** puts it on top of Up next (or *Start now* makes it the pick). Repeated or stale reports change nothing once the badge is there.
- Web/Claude parity: they show it as On hold (B45 adds the label). Claude can still deliberately finish it.

## D67 — Runs and immutable completion records (proposed)
- **Where:** in the hero file, `rpg.stable.runs` (phone is the only writer, rule 6). It travels with every backup and the existing cloud hero row, so it survives restart, restore and a recovered online profile **without any Supabase or Room change**. Web and Claude can read it later (B38 Trophy Room, B45).
- **One record per completion**, id `<itemId>:<finishedAt>` (the same key the recaps already use): title, type and moment at that time, run number, started/finished dates, final progress, minutes logged in that run, rating, note, quote, and the reward ids that run earned. Written once; only rating/note/quote of the **latest** completion stay editable (as now). A finish made on the web or in Claude is recorded the same way when the phone sees it.
- **Replay / Reread / Rewatch** (Detail of a finished title, explicit confirm): closes run *n* and opens run *n+1* with progress back to the start; the title becomes the current pick (old pick to top of Up next, as now) or goes to Up next if you choose. Rating, note and quote move into the record; the title starts the new run without them.
- **Not the same as a replay:** Undo, "Put back in the queue", the existing "Start again" (renamed **"Not finished yet"**, a correction) and sync retries never open a new run. A correction marks that completion's record `withdrawn` (kept, hidden from history) instead of deleting it. Replay requests carry an operation id, so a double tap or retry opens one run only.
- **Migration (once, on update):** every title that is Finished now gets a run-1 record from its `finishedAt`, progress, rating, note and quote. Titles that are not finished now are left alone (an older "Start again" already erased their date; FINISH logs are not turned into records, to avoid inventing completions). Item and log ids are never re-keyed.

## D68 — Repeat rewards (choose one; recommended: A)
- XP always: replay minutes earn XP at today's normal rates (nothing new); **earlier XP is never lost** when progress goes back to 0 (the earlier runs' progress stays credited).
- First run keeps its ids (`drop:<id>:<n>`, `kill:<id>`): nothing already earned is touched or paid again.
- The new run gets a **fresh boss at full HP** (new D64 run `<id>:r<n>`, tier fixed at its first loot as now).
- **A (recommended) — same loot, only for real progress:** run *n* uses new ids (`drop:<id>:r<n>:<k>`, `kill:<id>:r<n>`) at the **same rates as the first time**. Loot counts only progress logged during that run (+1, timer, linked app); the kill pays only when the run's logged progress covers at least 90% of the title. "Mark as finished" right after starting a replay records the completion but pays no kill. No surprise multipliers.
- **B — half loot:** as A, at 50%.
- **C — no boss loot on replays:** XP, quests and raids only; the rematch boss is just for show.
Anti-farming in all options: one open run per title, at most one new run per title per day, and every reward id is paid once.

## D69 — Delete and archive retention (proposed)
- **Completion records are kept when a title is deleted** (shown in history as "deleted title"). Delete gets a checkbox **"Also erase its history"** (off by default) for when you really want it gone.
- No new "archive" state: Finished, Abandoned and Caught up already are the archive. Moving titles between places never touches records.
- Logs keep today's behaviour on delete (unchanged, to avoid an XP change).

## D70 — Format (proposed)
- **No Room migration** (Room stays v6): Caught up uses the existing `shelf` text, runs live in the hero.
- **Backup format 9 → 10**: the hero gains `stable.runs` (and per-run boss/tier keys). As with every earlier hero change, the version goes up so an older app refuses the file instead of silently dropping the history. Format 1–9 files still restore (their finished titles get run-1 records once). Unset keys are left out, so older seals still match.
- No Supabase or connector deployment in B21.

## Tests planned (D32 RISKY gate)
Unit: ongoing manga with new chapters, repeated/stale reports, real completion, caught up vs finish prompts, replay/reread/rewatch, double replay request, replay vs Undo/"Not finished yet"/sync retry, interrupted save, abandoned/paused/resume, delete with and without history, migration of finished titles, backup 9 → 10 round trip and seal, recovered hero from cloud, reward ids unchanged and never paid twice, XP never lower after a replay. One emulator check at the end: update from build 196 + core set + B21 checks.
