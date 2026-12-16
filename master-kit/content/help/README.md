# In-app help and FAQ (draft content)

**Status:** CONTENT DRAFT, not wired into the app. Written 2026-12-16 by the thread "Write help pages and release texts"
(coordinator prep for P7-10 polish and P7-13 release). Docs only: no code, save, sync, ID or app behaviour change.

## What is here

| File | Feature | Where it shows later (suggestion) |
|---|---|---|
| [01_getting_started.md](01_getting_started.md) | First steps, Home, the +1 button, Undo | Settings › About & diagnostics › Help, first-run tips |
| [02_moments.md](02_moments.md) | The moments, current pick, Up next, Kobo switch | "?" on Home |
| [03_hero_and_rewards.md](03_hero_and_rewards.md) | Hero, XP, gold, quests, raids, streaks, first win, combos, reward vault, Cozy mode, game master, wardrobe, your own hero | "?" on Hero › Overview |
| [04_bosses.md](04_bosses.md) | Bosses, stages, catch-up wins, new-season fights | "?" on Hero › Bosses and the boss card on Home |
| [05_companions.md](05_companions.md) | Companions, forms, the sanctuary | "?" on Hero › Companions |
| [06_cards.md](06_cards.md) | Sticker book now, card book later | "?" on Hero › Sticker book |
| [07_backup_and_sync.md](07_backup_and_sync.md) | Backups, restore, online profile, web and Claude | Settings › Backup & recovery, Settings › Online profile |
| [08_private_box.md](08_private_box.md) | The private box and its recovery code | Settings › Private box |
| [09_private_habits.md](09_private_habits.md) | Private habits: prayer and gym visits | Settings › Habits |
| [10_calm_moments.md](10_calm_moments.md) | Car, bedtime, quiet hours, motion | Settings › Car, Bedtime, Appearance |
| [11_ai_pictures.md](11_ai_pictures.md) | AI pictures, the AI Workshop, the monthly limit | Settings › AI Workshop |
| [12_apps_widgets_permissions.md](12_apps_widgets_permissions.md) | Connected apps, widgets, scroll catcher, why each permission | Settings › Connected apps, Widgets & shortcuts, Scroll catcher |

Release texts (privacy policy, release notes, store listing) are in [`../release/`](../release/README.md).

## Writing rules these pages follow

- **Plain, friendly, non-technical English.** Short sentences, "you", no code words, no file names, no ids, no format
  numbers. Menu paths are written as the app shows them: **Screen › Section › Button**.
- **Honest.** Every page describes what the app does today on `integration` (2026-12-16). Parts that are planned but
  not built yet are marked *(coming later)* and must be checked again before the help is wired in (P7-10/P7-11).
- **No numbers that may change.** Reward amounts, odds and thresholds are not quoted (they are owner decisions and can
  be tuned); the pages say what happens, not how much.
- **No reward pressure, no guilt.** Same spirit as the story rules (`../story/README.md`): no "don't lose your streak",
  no "you missed", no countdowns that push.
- **Public repository (rule 0, rule 16).** Only generic feature text. No real titles, library, routines, times,
  places, gym names, prayer settings, saves, screenshots or owner details; no names of the sticker sets' source games.
- **Private habits are described plainly but discreetly** (see open choice H1 below): the help explains how the
  feature works, never anyone's actual use of it.

## Open owner choices (asked on decision cards in the thread)

- **H1 (privacy):** how openly public texts (store listing, release notes) name the private habits. Help pages inside
  the app name them plainly; the public texts use "private habits (like prayer or gym visits)" until the owner picks.
- **H2 (taste):** the voice of the help: warm and cozy with a light game touch (drafted), or plain and neutral.

## Before wiring in (checklist for the P7-10 build)

1. Re-check each page against the final app (menu names, what is on or off by default, *(coming later)* parts).
2. Keep each answer short enough for a phone screen (aim: under 80 words per answer).
3. Run the same reward-word and guilt-word check as the story content on the texts shown in calm moments.
4. Screen-reader check: headings as headings, no meaning carried only by emoji.
