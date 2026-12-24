# P8 widgets and web in the three skins (D945-D950)

**Owner night order 2026-12-23 23:25 UTC** (full auto, job 5 "Restyle the widgets and website"): bring the Android
home-screen widgets and the web version into the approved Mythic look of Arena, Archipelago and Orbit.
**Visual alignment only:** the same widgets, pages, data, taps, +1, Undo and widget looks as before.
**Risk: LOW-RISK** (look only; no save, sync, ID, reward, backup, Room, server or web-security change). **Sync/IDs/save format: no.**
Not merged and not deployed before the owner has seen the looks (no `auto-merge` label).

## What changed
### Widgets (D945-D947)
- Every widget wears the phone's skin: Now, One moment, All moments, Streak, Hero, Hero scene. New file
  `widget/WidgetSkin.kt` turns the skin's own palette and corners (`ui/theme/Skins.kt`, read only) into widget colours.
- **Look of a skin (D946):** the skin's background and row colours, a thin frame in the skin's primary around the
  widget and each row/tile (the Mythic panels' edge), the skin's corners, and **one control colour**: the +1 circle,
  progress bars, moment labels, the daily-goal ring and the week dots take the skin's primary with its dark ink
  (no mixing of skin identities, D820). The streak flame and gold use the skin's gold; HP/"saved" its own red and green.
- **Backdrop (D947):** a skin draws its own public skin scene (`assets/skins/arena_stage.webp`, `archipelago_map.webp`,
  `orbit_smoke.webp`) under a veil of its colours with a soft primary glow, at **the same pixel size as the old
  time-of-day gradient** (120 × 240; 240 × 60 for the streak bar), so no widget update sends more picture bytes than
  before (payload cap, P7-07). No private art is used.
- The four widget looks (Cozy dark, Glass, Minimal, Cover) still work in every skin and keep their meaning.
- **The current look draws exactly what it drew before:** every old constant is the `CLASSIC` value (unit test). The real
  app shows the current look until D895, so **the real app's widgets do not change**.
- **The skin is only read:** widgets read `skin_local` the way `Skins.load` does (the real app never reads it). A
  switch in Settings › Appearance redraws every placed widget (a listener registered once in `HobbiesApp`). Nothing new
  is saved, synced or backed up.
- Not changed: the Blocker widget (its green/red is the switch's state, not decoration); Glance can't use the skins'
  fonts (only system families), so widget text stays in the system sans.

### Web (D948-D950)
- **Skin choice per browser (D948):** Settings › "Look on this computer" with Arena, Archipelago, Orbit and the current
  look. Kept in this browser only (`localStorage` key `hobbies.web.skin`, `web/skin.js`): never sent to or read from the
  online profile, never synced (D812 stays: the phone keeps its own skin). Arena is the default (D810). In a skin its
  own primary replaces the phone's accent choice, as on the phone; the current look still follows the accent.
- **Look (D949):** each skin's colours, corners and type (Arena Montserrat, Archipelago Manrope, Orbit Inter; body
  Inter: the app's bundled OFL fonts, licences beside them in `web/fonts/`), the skin's public scene behind the top of
  every page under a veil, glassy panels with a thin primary edge, filled primary buttons with dark ink, primary tabs
  and chips, primary progress bars, the Hero tab's glow in the skin's colours. Orbit adds its public ring art.
- **Nothing else (D950):** the same pages, data, buttons and rules. No server, Supabase, CSP or sign-in change (fonts and
  pictures come from the site itself: `font-src 'self'`, `img-src 'self'`). The fonts load only for the skin in use.

## Is the website published by a merge?
Checked: **no.** No commit of `enmaar/hobbies-app` carries a Cloudflare Pages status or check, and the repository has no
Pages deployments, so the Cloudflare Pages project is not connected to this repository (project memory: it was set up
on the old private repository's `main`). Merging into `integration` publishes nothing. Publishing the web stays a launch
step (P7-13 L3), owner-pressed.

## Evidence
- Unit tests: `WidgetSkinTest` (current look = old values; skins use their palette; contrast; same key as `Skins`;
  widgets never write the skin; backdrops are public skin art at the old sizes) and the existing widget and `SkinsTest`
  tests. Full results in the PR.
- Web: the existing real-page browser checks pass on the new page (`p705b-browser` 12/12, `p706c2-browser` 8/8,
  `web-signin-check` 47/47, `progression-check`).
- Pictures (local only, never CI): widgets drawn by Glance itself in Robolectric (`testShots/WidgetShots.kt`,
  `-Phobbies.shots=true`); web pages in Chromium on an isolated throwaway database with invented titles. Before = the
  current look on `integration`; after = the three skins. Robolectric draws widget corners square: on a phone Android
  rounds them. The emulator run (below) adds real device captures with rounded corners.
- CI on cb7d537: `Build APK` green (all unit tests). Emulator `[smoke-only:WIDGET-SKIN,P7-07|F1-SKIN]`: part 2
  (F1-SKIN, nothing written by a switch) green; part 1: P7-07 green, WIDGET-SKIN drew every skin without errors or
  fallbacks and the later switches repainted all seventeen widgets, but the first switch counted only the four
  previews the lab had built (it builds a view when its group is shown). Test-script fix f0dcf59 shows all groups first
  and checks each widget by itself; 38dbd91 counts only previews the lab has drawn (one sits below the list edge and never gets a view). Final run
  `[smoke-only:WIDGET-SKIN,P7-07]` on 38dbd91: GREEN, build green (app code unchanged since cb7d537).

## Reviews (rule 19, LOW-RISK: one round)
- Reviewer A 9.2, reviewer B 8.4. Fixed: B F1 (a KDoc named the skin file, which `SkinsTest` forbids outside the theme;
  reworded + a stronger widget test), B F2 (chip text contrast), B F3 (fragile regex), A F2 (no device proof of a
  repaint: new `WIDGET-SKIN` section), A F1 (F1-SKIN in its own part), A F4 (web choice kept in memory when the browser
  blocks storage), nits.
- For the owner, not changed: web default Arena while the real app stays Classic until D895 (follows D810); web
  progress bars and glows use the skin colour, not each moment's colour (D820 direction); widget text uses the system
  font (Glance can't load app fonts); the Blocker widget keeps its look.

## Owner stops
- Visual approval of the widgets and web pages (pictures in the project files, `phase8/widgets-web/`).
- Merge only after that OK; web publishing stays a launch step.

## Follow-up: compact widgets (D955, owner 2026-12-24)
- Owner OK on the pictures ("yes to all") plus a wish: "compacter versions of these, so i can choose which widget i want".
- Five new widgets, each its own entry in the widget list: Now, compact (4×1), All moments, compact (4×2; two columns,
  4 moments at the real 4×2 size, all from ~180 dp tall), Quick +1 (1×1), Streak, compact (2×1), Hero, compact (2×1).
  Same data, taps and rules as the big widgets; follow the phone's skin; no look picker; nothing saved or synced.
- Widget lab: fifth group "Compact" at the real smallest sizes (22 previews); P7-07 and WIDGET-SKIN counts updated, and
  WIDGET-SKIN requires every compact preview to repaint.
- Also from review 2 of the first part: `scripts/web-skin-check.mjs` (L1) and the skin listener retry (L4).
- Reviews (LOW-RISK, rule 19): 9.2 and 8.7, then fixes (list maths on the real size, 1-cell touch targets, shared Undo
  in the list, check exit code), verified 8.6 -> 9.3. Unit tests: full local run green. Emulator: `[smoke-only:WIDGET-SKIN,P7-07]` in CI.
- Pictures: `phase8/widgets-web/13_compact_widgets.jpg` (project files).
