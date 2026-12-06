# B25 — decisions D86–D90 (APPROVED by the owner 2026-12-06 11:56 UTC, decision card "Approve as proposed")

Batch: B25 Release tracking and gentle notifications (requirements O15, A20; closes the B21 deferred item "No background release check"). Last batch of Phase 3. Baseline: build 226 (`dce270b`, docs `b5a0b0a`, D85 carry-over on this branch). Written 2026-12-06.
Classification: **LOW-RISK** (approved): no Room change, no backup format change, no sync field, no reward change, no automatic change to any title. The one new stored thing is a phone-only file like D78 / D83. A targeted emulator check (batch checks + core set) still runs at the end, because B25 closes Phase 3.
Process (B24 review note): nothing is implemented before the owner approves these decisions.

## What the current code does (inspected)
- `data/CaughtUp.kt` (B21, D66): a running manga / show waits on the Caught up shelf. `newOut()` shows "N new chapters / episodes out" **only** from counts already on the title (a B20 look-up you tapped, or your own total). Nothing checks in the background (DEFERRED B21 item).
- `net/Lengths.kt` (B20): look-ups by **title search** (AniList, TVmaze, IGDB / RAWG). They know "still running" and the aired counts, but nothing stores which provider entry a title is. `net/Metadata.kt` (Add search) does store `Item.source` + `Item.externalId` (AniList id, TVmaze id, Steam app id, RAWG id) for titles added from a search; `linkSource` / `linkId` for AniList / Trakt progress links.
- `sync/Sync.kt`: Trakt and AniList read **your progress** only (no calendars, no release dates).
- `system/Notifier.kt` + `system/QuietHours.kt`: quiet hours 21:00–04:00 (milestones and achievements don't buzz then; the Sunday recap arrives silent). No release notifications, no digest, no snooze.
- Facts about the sources (checked): AniList knows the **next airing episode with its exact time** for anime, but gives **no chapter count for manga that are still running**. TVmaze has every episode with its air date and time (no key). The Steam store gives a release date that is sometimes exact ("12 Mar, 2027") and sometimes vague ("Q2 2027", "Coming soon"). Trakt calendars need your Trakt sign-in and only repeat TVmaze-style dates.

## D86 — Sources and linking (approved)
- **Anime**: AniList (no key): episodes that are out + the next episode's exact air time (**confirmed**).
- **Series**: TVmaze (no key): episodes out + next episode's air date (**confirmed**; "announced, no date" = **TBA**).
- **Manga**: MangaUpdates' public API (no key): the latest chapter it has seen reported. No dates, so always labelled **"reported"** (estimated). Option on the card: no manga tracking in B25 (keep using your own total).
- **Games on your Someday / Up next list**: Steam store (no key) when the title is a Steam game; RAWG or IGDB when you have set their keys. Exact day = **confirmed**; month / quarter / year / "coming soon" = **estimated** / **TBA**.
- **Trakt is not used for releases** (it would need your sign-in and adds nothing over TVmaze). The Trakt and AniList progress links stay exactly as they are. (This differs from the original wording "using Trakt and AniList", hence a decision.)
- **Linking**: a title added from a search already has its AniList / TVmaze / Steam id and is linked automatically. Any other title shows **"Find release info"**: a look-up whose matches you see first and tap to confirm (the B19 confirm-first rule). You can unlink or re-pick.
- Audiobooks and e-books: not supported (shown as "Release alerts aren't available for books").

## D87 — What notifies, and when (approved)
- **Off until you turn it on** (Settings → Notifications → "New releases").
- Followed titles: every **Caught up** title, current picks and Up next shows / manga that are still running, and **Someday / Up next games** with a release date in the future. A per-title switch in the title's page ("Release alerts") turns one off or back on.
- It notifies only when something is **actually out**: new episodes / chapters of a followed title, or a wishlist game's release day. Date changes, delays and cancellations show **in the app only**, never as a separate buzz.
- **One daily digest** (default 18:00, you can change the time): at most one release notification a day, listing everything new ("New: The Boys S5 E2 · Hajime no Ippo ch. 1475 (reported) · GTA VI is out"). Never during quiet hours (21:00–04:00) or while driving: it waits for the next allowed digest time.
- **Snooze** a title for 7 days (button on the notification and in the title's page); after the snooze it simply joins the next digest.
- **No duplicates**: every release has a stable id (e.g. `anilist:21:ep:1123`, `tvmaze:1371:s5e2`, `mu:15:ch:1475`, `steam:271590:out`), remembered once notified. The first check of a newly followed title only records what is already out (no alert for old episodes). The same answer twice, a refresh, a reinstall-free restart or a restore never notify again.
- Checks run about every 12 hours on any network, not on low battery; at most a few dozen look-ups a run, spaced out.

## D88 — Caught up titles come back only when you say so (approved)
- When new episodes / chapters are out, a Caught up title shows "2 new episodes out" (the existing badge, now also fed by the release check) and goes to the top of the Releases list. Tapping the notification opens that title; **Resume** (existing) puts it at the top of Up next.
- **Never automatic**: no move to Up next, no current-pick change, no progress, no finish, no reward, nothing played or opened.

## D89 — Where you see it, and when it can't check (approved)
- **Settings → Notifications → New releases**: on/off, digest time, "Check now".
- **Releases screen** (from Settings, the notification, and a small "New releases" chip in the Library when something is new): **Out now**, **Coming up** (each date labelled confirmed / estimated / TBA, in your time zone), **No date yet**, **Can't check** (with the reason and when it last worked).
- **Title page**: one row "Release alerts: on · S5 E3 airs Thu 11 Dec, 03:00 (confirmed)" with the switch, Snooze and Find / change link.
- Graceful states, never a notification about them: offline → tries again next time; not checked for over 3 days → "Couldn't check since Mon"; a key that is rejected or expired (RAWG / IGDB) → "Key not accepted, check Connected apps"; provider changed or removed the title → "Not found any more, pick again"; unsupported → explained.

## D90 — Format and scope (approved)
- New **phone-only file** `files/releases.json` (link per title id, per-title switch and snooze, last answer per title, remembered release ids, digest queue). Not in Hobbies backups, not synced, not in Android's own backup rules (like D78 / D83). After a reinstall or a new phone the switches go back to their defaults; titles added from a search re-link by themselves; the first check is again a silent baseline.
- No Room change (stays v7), no backup format change (stays 11), no sync field, no Supabase or connector change (D85 deploy timing unchanged), no reward / XP / quest / loot / achievement change, no new library.
- Web and Claude: unchanged (DEFERRED B45).
- Hobbies Test keeps its rule "no background reminders": there the check runs only from "Check now" and the test hooks.
- Tests: provider answers parsed from fixtures; simulated release, changed / cancelled date, duplicate answer, rejected key, offline, time zone + quiet hours, caught-up title, opt-out; emulator check through Hobbies Test-only hooks with fake provider answers (no real network needed).
