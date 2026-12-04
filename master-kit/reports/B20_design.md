# B20 design proposal — needs the owner's OK (persistent fields, migration, backup format, boss-HP rule)

Branch `claude/project-thread-rto7xi`, baseline build 187 (`eb26f4b`). B20 is **RISKY** (save data, backup format, sync, hero state).

## What the app does today (inspected)
- Lengths come only from existing fields: chapters (`totalChapters`), audiobook/e-book minutes (`totalMinutes`, `minutesLeft`), episodes per season (`seasonEpisodes`) and minutes per episode (`episodeMinutes`). **Games have no length field at all**, so the B18 length filter shows every game as "Unknown length".
- Boss HP (`RpgEngine.boss`) = estimated length × 10, recomputed every time. A guessed or edited length therefore changes the HP and the loot milestone (`drop:<id>:<n>`, n = every 10 % of progress). Claimed ids mean nothing is paid twice, but a longer estimate visibly **gives a boss HP back** and pushes the next milestone further away; a shorter one jumps the bar forward. The tier is already frozen (B03a).
- Hidden guesses: games are sized as 50 h (Steam Deck) / 35 h (Big screen) for bosses only. They stay internal (boss sizing) and are never shown as a duration.

## Proposal

### D63 — Duration estimates (new optional field on titles)
- One new optional field on a title: `length` = `{ minutes, low, high, source, confidence, at }` (all whole minutes; `source` = `manual`, `igdb`, `rawg`, `anilist`, `tvmaze`, `pages`, `listen`; `at` = when it was looked up or typed). Stored as one text column.
- **Room v5 → v6** (one `ALTER TABLE items ADD COLUMN length TEXT`, nothing else touched, every id kept). **Backup format 8 → 9** (an older app would drop the field silently, so it must refuse the file; v1–v8 still restore). The field is left out of backups and online rows while it was never set, so old seals and rows stay byte-identical. It syncs like `shelf` (web and Claude keep it untouched).
- **Manual override always wins** and is never replaced by a look-up. "Unknown" stays unknown (never 0, never a made-up default on screen).
- Where lengths come from (all official, no scraping):
  - Games: **IGDB "time to beat"** (hastily / normally / completely → low / mid / high; needs a free Twitch developer key that you'd paste in Settings, optional) and the **RAWG average playtime** you can already enable with a RAWG key (rough). HowLongToBeat has **no official API**, so it is not used.
  - Anime / manga: AniList (episodes × minutes per episode, chapters). Series: TVmaze (episodes per season × runtime, whether it is still running). Audiobooks: the length the Listen app reports, else a rough range from the page count. E-books: page count (Open Library / Google Books) → a reading-time range.
  - A look-up is only offered on the title page ("Find length") and shown before it is saved (same confirm-first rule as B19). Older than 180 days = "may be out of date".

### D64 — Stable boss HP per run (hero state)
- New map in the hero's stable rewards: per title, its **boss run** `{ maxHp, hp at the last length change, progress at that moment, length at that moment }`. Created once, on the first reward round after the update, from **today's** values, so every boss looks exactly as it does now and **no loot milestone moves** at the switch-over.
- From then on HP only follows **your progress**. When the length estimate changes, the remaining HP stays where it is and is spread over the new remaining work: no HP regained, no jump forward.
- Loot milestones (every 10 % of HP) keep their ids `drop:<id>:1…9`. Already claimed ones are never paid again and never taken away (claimed ids unchanged). Undo / corrections of progress still move HP back, as now.
- No change to rates, gold, tiers or the economy (B26). Lives in the hero file, so it travels with backups and the hero row like all B03a data.

### D65 — Pace and expected finish (no stored data)
- Pace = your recorded activity on that title in the last 28 days (minutes per calendar day). A finish date is shown only with **at least 3 sessions on 3 different days and 1 hour in total**, and with a known length. Otherwise: "Not enough history yet".
- No activity for 14 days → "No recent activity" (no date). Paused / Someday / Abandoned → no date. Finished → nothing.
- Finish shown as a range at week precision ("around mid-January", "in 2–4 weeks"), never a deadline or an exact day. Games with a completion % also use your own speed (hours ÷ %).
- Home: one short line on the card only when there is a date. Title page: length, source, confidence, time left, pace and finish. Library: the length filter and sort use the new lengths (games included).
- Series: three separate lines: this season left, whole series left, and for running shows "catch-up time" to the latest known episode.
