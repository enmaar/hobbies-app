# P7-13 owner checklist: settings for the real app (launch day)

**Status:** PREP (paper only), 2026-12-16, D492 (the list sketched in D288, rebuilt from the release docs and the
real app's Settings pages). For the owner, on the phone. Part A is done **before** launch day, part B right after the
restore in runbook step L5 (`P7-13_launch_prep.md`). Write nothing private here or anywhere in this public repository:
no keys, codes, e-mail addresses, places or times. At P7-11 this list is checked against the release candidate once
more (pages or switches that changed are updated here). **Refreshed 2026-12-18 (D753)** after P7-01/02, P7-08, P7-09f
and the Phase 6 builds; new lines are marked *new*.

**Why this list exists:** the new app can't update over the old one (new signing key, D71), so the phone gets a
backup → uninstall → install → restore. A restore brings back your titles, history, hero and most settings. It does
**not** bring back anything Android grants to an installed app, nor the app's keys and passwords (every backup leaves
the `secrets` store out on purpose), nor your online sign-in.

## Part A — before launch day (gather, don't change anything)
- [ ] **Keys and sign-ins** you will need again, kept somewhere safe (password manager or paper), never in a chat or
  file in the project: RAWG key (if used), IGDB client id + secret (if used), Steam Web API key + your SteamID, your
  Trakt app's client id + secret, your AniList username, a fresh PlayStation sign-in code (it lasts about two months,
  so get it close to launch day).
- [ ] **E-mail** of the online profile opens on the phone (the sign-in link arrives there).
- [ ] **Old app file:** the 1.0.77 `Hobbies.apk` saved on Drive (only way back, rollback R4).
- [ ] **Drive:** enough free space for backups with pictures; know which folder will be the backup folder.
- [ ] **Recovery code place:** decide where the private box recovery code will live (paper or password manager,
  never only on the phone).
- [ ] **Blocker pause widget:** have Shizuku / aShell ready on the phone (its special permission must be granted again).

## Part B — after the restore (tap by tap)
Tick each line. "Check" = it came back with the restore, just look. "Set again" = it never survives a reinstall.

### 1. Backups first (most important)
- [ ] **Set again:** Settings › Backup & recovery › Automatic backups › **Choose** (or **Choose another folder**) › pick
  the real Google Drive backup folder › allow. Do this even if a folder name is shown: Android drops the folder
  permission when the old app is uninstalled. Picture backups need this folder too.
- [ ] Settings › Backup & recovery › **Create backup now** › wait until it says the copy was **checked**.
- [ ] **Set again:** Android Settings › Apps › Hobbies › Battery › **Unrestricted** (so automatic backups and reminders
  run on time).

### 2. Online profile, web and Claude
- [ ] **Set again:** Settings › Online profile › your email › **Send link** › tap the link in the email (or type the
  code). Then the choice the launch rehearsal proved (runbook L4).
- [ ] Web version: sign in again if it asks; a +1 there shows on the phone.
- [ ] Claude: the connector still answers. If the release notes say so (B05a log check), make a **new Claude link** on
  the web version and paste it into Claude's connector settings; turn the old link off. *new:* this is expected at
  launch, because the connector secret moves out of the link address and is replaced (runbook L3).

### 3. Notifications and alarms
- [ ] **Set again:** allow **notifications** when Hobbies asks (Android Settings › Apps › Hobbies › Notifications).
- [ ] **Set again:** Android Settings › Apps › Hobbies › **Alarms & reminders** › allowed (on-time reminders).
- [ ] Check: Settings › Notifications › New releases on/off as before; digest time as before.
- [ ] Check: Settings › Bedtime › Bedtime reminder and Reminder time as before; Episodes per night; Goodnight nudge.
- [ ] *new* Check: Settings › Notifications › **Rituals**: your rituals came back; each one's reminder as before.
- [ ] *new* Check: Android Settings › Notifications › Notifications on lock screen. Hobbies follows this phone setting
  (D717): with "Hide sensitive content" the lock screen and the Quick Settings tile show no title.
- [ ] **Set again (if you use it):** Settings › Bedtime › **Do Not Disturb until 7:00** › tap to allow Do Not Disturb
  access › switch on.

### 4. Car
- [ ] **Set again:** Settings › Car › Car Bluetooth › **Choose** › allow **Nearby devices** › pick your car.
- [ ] **Set again (if you use it):** Settings › Car › **Open Listen automatically** › allow **Display over other apps**.
- [ ] Check: **Ask after the drive** as before.

### 5. Connected apps (Settings › Connected apps)
- [ ] **Set again:** Listen › **Allow** notification access (Android: Notification access › Hobbies › on).
- [ ] Check: Listen and Mihon package names (only if you changed them before).
- [ ] **Set again:** AniList username (Mihon manga and anime).
- [ ] **Set again:** **Connect Trakt** (Nuvio series) with your Trakt app's id and secret, approve the code.
- [ ] **Set again:** Steam key + SteamID; PlayStation sign-in code.
- [ ] **Set again (if used):** IGDB id + secret › **Check key** says Works; RAWG key.
- [ ] Check: the overview card shows each service as connected.

### 6. Scroll catcher and blocker
- [ ] **Set again (if you use it):** Settings › Scroll catcher › **Allow** accessibility, **Allow** usage access, pick
  your apps again if the list is empty.
- [ ] **Set again:** blocker pause widget permission through Shizuku / aShell (as you did before for the old app).

### 7. Widgets and shortcuts
- [ ] **Set again:** the old app's widgets disappeared with it. Long-press the home screen › Widgets › **Hobbies** › put
  back the ones you use (All moments, Now, One moment, Hero, Hero scene, Streak, Blocker); pick each widget's look in
  Settings › Widgets & shortcuts.
- [ ] **Set again:** the Quick Settings tile (pull down twice › edit › drag **Hobbies** back) and any home-screen
  shortcut. Make sure they open the **real** Hobbies, not Hobbies Test.

### 8. Habits and the private box (new in this release)
- [ ] Only if you want them: Settings › Habits › switch prayer and/or gym on and enter your own settings there.
- [ ] When the private box is set up, the **recovery code** shows once: store it in the place chosen in part A.
- [ ] Gym automatic visits only: location **Allow all the time**; otherwise leave location off.

### 9. Look, goals and calm (check, they come back with the restore)
- [ ] Settings › Appearance: look, motion, Continue bar, celebration sound and buzz as before.
- [ ] Settings › Home & moments: Home order, hidden moments, **Kobo reading** switch as you want it.
- [ ] Settings › Goals & streaks: moments per day, Streak freeze, Cozy mode, Weekly recap.

### 10. AI pictures and paid AI text (D493)
- [ ] Nothing to do at launch: AI pictures stay off in the real app until you give the monthly limit (EUR 10, at most
  EUR 20) in its own card. Then the provider's own monthly limit is set to match and the AI Workshop appears in Settings.
- [ ] *new* Same for paid AI text: the story writer and the media-card lists stay off until their own cards.

### 10b. New things that need nothing at launch (*new*, check only if you want)
- [ ] Settings › Data › **Import & export history**: an import of your Goodreads or MyAnimeList list is optional, any
  time later; imported titles come in as quiet history and pay no rewards.
- [ ] Discover and rituals came back with the restore; living scenes slow down by themselves when Android battery
  saver is on (no setting).
- [ ] The village, story, character talk, museum, ranks and media cards show only what you switched on in their own
  approvals (P7-11 lists which are on at launch).

### 11. Last look
- [ ] Settings › About & diagnostics shows the new version; no new crash note.
- [ ] Next day: Settings › Backup & recovery shows a new checked automatic copy in the Drive folder.
- [ ] Hobbies Test is still installed and untouched (it is a separate app with its own data).

## In plain words
Before launch: gather your keys and codes. After installing the new app and restoring your backup: pick the Drive
backup folder again, sign in again, give Android's permissions again (notifications, car Bluetooth, Listen, scroll
catcher, alarms, battery), type your app keys again, put the widgets back, and just look over the rest. AI pictures stay
off until you set the monthly limit. *2026-12-18:* also make the new Claude link, and glance at rituals and the lock
screen setting; importing your old lists is optional and can wait.
