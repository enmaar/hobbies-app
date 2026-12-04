# Hobbies 🌙

A cozy Android app that replaces mindless scrolling with your own hobbies.

A personal project, public so its builds run for free. Test builds ("Hobbies Test", a separate app) are on the
[releases page](https://github.com/enmaar/hobbies-app/releases). No keys, passwords or personal data live in this
repository: the production signing key exists only as repository secrets (see `CLAUDE.md`, D71).
Six moments, each with exactly one current pick and a queue:

| Moment | What | Opens |
|---|---|---|
| 🚗 In the car | Audiobook | Listen Audiobook Player |
| 📖 Quick moments | Manga | Mihon |
| 📚 Kobo reading | E-books (% read) | |
| 🎮 Steam Deck | An RPG at home | |
| 📺 Big screen | A game from the shelf | |
| 🌙 Bedtime | Anime or series, 1–2 episodes | |

Features: progress per type, quick +1 buttons (app, widgets, notifications, shortcuts, Quick Settings tile)
with Undo, long-press +1 for other amounts, session timer, four home-screen widgets, covers and info filled in
automatically, a "What now?" that learns your habits, streaks with a weekly streak freeze, daily goal, stats with a
calendar heatmap, achievements and milestones, ratings and a Hall of fame, a monthly recap card, On hold, car
Bluetooth trigger with drive-time logging, bedtime reminder with a "two episodes, then sleep" wind-down, a scroll
catcher for social apps, and backups.

## App links

Progress can fill in by itself (Settings › App links):

| App | How |
|---|---|
| Mihon (manga) | Mihon syncs to AniList; Hobbies reads your public AniList list (anime too) |
| Nuvio (series) | Nuvio logs to Trakt; Hobbies connects to Trakt with your own free Trakt app |
| Listen (audiobooks) | Hobbies follows what Listen is playing (notification access) |
| Steam | Free Steam Web API key + public game details: real play hours and achievements |
| PlayStation | Unofficial: the npsso sign-in code from Sony, lasts ~2 months: play time and trophies |

## Install on your phone

1. On your phone, open the **[latest release](../../releases/latest)** and tap **Hobbies.apk** to download it.
2. Open the downloaded file. If Android asks, allow your browser (or Files app) to **install unknown apps**, then tap **Install**.
3. Open **Hobbies**, and allow notifications when asked.
4. Add a widget: long-press an empty spot on your home screen › **Widgets** › **Hobbies**. Pick *All moments* (make it tall to see all six), *Now*, *One moment* or *Streak*.
5. In the app's **Settings**: pick your car's Bluetooth, set the bedtime reminder time, and set up the daily backup file (choose Google Drive).

**Updating:** download the newest Hobbies.apk the same way and install it over the old one. Your data stays.

## Where covers come from

All free, no account needed: AniList (anime & manga), TVmaze (series), Open Library and Google Books
(audiobooks), Steam and Wikipedia (games). An optional free RAWG key in Settings adds more game info.

## Building

Every push to `main` builds the APK on GitHub Actions and attaches it to the `latest` release.
The real app is signed with a fixed personal key so updates install over each other. The key file and its password exist only as the
repository secrets `HOBBIES_KEYSTORE_BASE64` and `HOBBIES_SIGNING_PASSWORD` (B05a); the key is no longer in the repository.
