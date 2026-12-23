# P8-MYTHIC — "Motion V" Mythic screens in the three skins (Phase 8 Wave 1, LOW-RISK, D850)

**Authorization:** owner, 2026-12-23 01:17 UTC (final Motion V selections, full auto overnight; "Mythic for all 30 screen
combinations"; 01:18 UTC: build the nine screens that were not built yet, create Sanctuary). **Base:** P1 branch
`claude/project-thread-oqh85l` at Hobbies Test 1357 (code c4d1cbf, docs 556fa2d; PR #286 still open). **Risk:**
LOW-RISK, look only: no save format, sync, IDs, progression, rewards or game rules; no migration; no paid calls; no new
artwork. **Gate:** no auto-merge label: the owner keeps the final visual approval (and PR #286's postponed big test).

## What changed (Hobbies Test skins only; the real app stays on the current look, `Mythic.on` = a new skin)
- **Shared kit** (`MythicKit.kt`): tokens per skin (canvas, surface, accent, rims), Inter type scale of the V layout
  (23 / 27 / 19 / 15 / 13), page with sky band and header, tabs, panels, buttons, pills, bars; motion helpers: staggered
  arrival (opacity + 14 dp rise, never a scale), diagonal light sweep, travelling borders, figure-masked light, Arena
  rain and roof light. Everything stands still with Motion off (system animator scale) and stops off screen.
- **Homes (frozen layouts, motion only):** HP fills from zero to the real value on every Home entry (170 ms delay,
  1460 ms smoothstep, cancelled on boss change; TalkBack hears the real numbers); Archipelago green media border (6 s)
  and red boss border (6.42 s); Orbit nebula drift (13.1 s) and three constellation groups drifting and twinkling
  (7.8 / 8.52 / 9.24 s), orbit glow and glints; Arena light on the boss silhouette, beams, floor reflections and rain
  without any boss rectangle. Navigation transitions never zoom in the skins.
- **Hero C** (`MythicHero.kt`): portrait, name, level/streak, gold → Shop; XP and HP side by side (no +1 / logging on
  the Hero page); "Your world" tiles Companions, Village, Wardrobe, Card book; next reward line → the rewards sheet;
  "All tools" and ⋯ open the full Hero page (quests, bosses, shop, skills, every part kept).
- **Companions E** (`MythicCompanions.kt`): four scenic portraits walking and resting (8.4 s loop), forms Start / 33 % /
  66 % / Finish with locks, the title that unlocks the final form, Expeditions and Keepsakes sheets, Visit Sanctuary,
  rename (pencil), the full list (list icon). Animation actor registry `MythicActors` keyed by actor id.
- **Village A** (`MythicVillage.kt`): Map / Walk / Regions / Sanctuary; painted map with live catalog pins (Home,
  Library, Vault, Observatory, real locked state), 3.9 s light cycle, Arena rain; the chosen place and its action (Home
  → Open wardrobe). Walk and Regions are today's living village and regions map; every place stays in a list.
- **Wardrobe A** (`MythicWardrobe.kt`): Armour / Weapons / Home / Auras, portrait with light, Wearing / Wear / Locked,
  Follow my power, three pieces around the choice, what unlocks next, home buy with its 2-minute Undo (same rules).
- **Library E** (`MythicLibrary.kt`): search + filters sheet, Now / Up next / Someday, 86 dp story strips (title art,
  scrim, 19 sp title, real progress), cover grid, Paste a list, releases, moment filter and the other places in ⋯;
  Add title, Discover, Museum. Favourite / Up next as TalkBack actions.
- **Card book K** (`MythicCardBook.kt`): the pocket as a fanned hand dealt in (740 ms, 65 ms apart), centre card turning
  ±10° (3.88 s), "2 of 9", Inspect card (the existing card detail), pockets Favourites / Recently collected / All cards
  lifting 6 dp (3.1 s), search and rarity filter; fewer than three cards never repeat a card.
- **Stats C** (`MythicStatsSettings.kt`): This week / Overall, hobby time, four hobby-kind bars, seven day columns,
  Reviews (Recap, Week, Year), Museum in the header, "All stats" → the full statistics page.
- **Settings L:** search, Appearance with the three skins as landscape pictures (Hobbies Test only), four tiles, Backup
  and sync, then every other category as today; ⋯ = all settings list, more appearance, back to the current look, About.
- **Sanctuary A** (`MythicSanctuary.kt`): full-height field, companions roam, rest and look around (the study's rules in
  `SanctuaryWorld`); tap to choose, tap the ground to send, Call, Pet (affection frames), pause / resume; floating panel
  read out by TalkBack; Arena rain only. Sprite sheets (17-frame walk incl. affection, 24-frame idle) are drawn for a
  registered actor; companions without one keep their own art.

## Private art (never in Git or CI)
The supplied study pictures are loaded only from a local folder passed as `-Phobbies.privateArt=<dir>` (debug assets,
names `skins/my_<name>.webp`). Without it (CI, public builds) every screen falls back to the bundled skin art.

## Tests
- `MythicRulesTest` (HP entry, smoothstep, routes/tabs, stats bars, card fan and pockets, wardrobe row, sprite frames,
  actor registry, Sanctuary call / pet / pause / bounds, village light and pins). Guard tests updated on purpose:
  `P708SaveTest` (the three new library readers checked), `SkinsTest` (Settings L may switch skins, Hobbies Test only).
- Local captures (`app/src/testShots`, only with `-Phobbies.shots=true`, never in CI): Robolectric native-graphics
  renders of all 30 views and 25 fps motion clips; compared privately against the 30 approved targets.

## Not done / open
See the deviation list in the private delivery folder; the postponed PR #286 big test stays open.
