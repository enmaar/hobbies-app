# UI/UX specification

## Visual direction
Retain dark cozy fantasy, clean Android typography, softly rounded surfaces, original cover images and painted Monk assets. Suggested baseline tokens from the audit: background #0D0A12, surface #17121F, violet #A78BFA, rose #FF7AB6, amber #FFB454. Moment accents: car #FFB454; quick #FF7AB6; Kobo #9BE38B; Steam Deck #A78BFA; big screen #5EEAD4; bedtime #8EA2FF. Verify exact tokens in Theme.kt/Model.kt. Reserve ornamental fantasy styling for hero, rare rewards, bosses and story, not ordinary controls. Use text + shape as well as color for rarity/status. Support dark contrast and readable labels on cover images. Normal card density default, Compact and Large optional, show live preview. Preserve six moments and one active title per moment.

**Permanent (D57, owner 2026-12-02):** Home and Hero scroll edge to edge; content may pass behind the Android status bar on purpose. No opaque status-bar background, no inset change to stop it, and it is not a visual defect.

## Home wireframe (concept, not current UI)
```
 Cozy night             [1/2 today] [gear]
 [time / streak / wellbeing, clearly labeled]
 [ What now?                         > ]
 [ Bedtime       cover | title          ]
 [ Season progress    +1 episode  timer ]
 [ Up next: ...                          ]
 [ In the car / Quick / Kobo / ... ]
 [ Continue | active title | +1 ]  reserved area
 [ Home | Hero | Library | Collection | Stats ]
```
Continue bar must reserve space, not overlay content. Hide when redundant except active timer; compact, accessible and optional. Smart order vs pinned order; hide unused moments but preserve library access. Progress label distinguishes current season, series and unknown. One-tap log/continue, immediate Undo; use measured performance instead of decorative delays.

## Hero wireframe
```
 Your adventure             gold [gear]
 [ original painted Monk + home + sky ]
 Level / XP / HP / gold / streak
 [ weapon ] [ armor ] [ house ]
 [ next truthful milestone ]
 [ Bosses ]   [ Quests ]
 [ Sticker book ] [ Skills: points ]
 [ Shop ]     [ Trophy Room ]
 [ Story / map / pet, as phased in ]
```
Keep break/freeze reachable, not hidden. Show previous/current/next cosmetics and requirements; stat power independent from appearance. Alternative navigation (Collection instead of Settings) requires explicit owner confirmation after comparison. Settings reachable in one tap via gear. Don't duplicate Collection and Trophy Room destinations unnecessarily.

## Completion and sticker book
```
 BOSS DEFEATED (skippable)
 [ cover ] Title / completed date
 [ XP ] [ gold ] [ gear / card ]
 [ Next queued title / Add something ]
 [ Continue ] [ Rate now or later ]
```
Bedtime: Saved. Goodnight; no automatic start or promotion, deferred recap available later. Rare animation skippable; normal action feedback <=300ms, never delay persistence.
```
 Sticker book    [ filters ] [ search ]
 All | Franchise | Owned | Missing | Favorites
 [ set progress ]
 [ card ] [ card ] [ locked silhouette ]
 [ card ] [ card ] [ card ]
 Detail: name, rarity, acquisition source/date, odds
```
Use actual existing card IDs and rarity colors, verify before styling. Premium full-screen zoom, foil tilt/touch fallback, Off/Soft/Full; no spoiler names/art in locked previews when enabled. No invented acquisition dates.

## Other screen concepts
- Library: All + moment filters, Now & up next / Someday / On hold / Finished / Caught up / Abandoned as appropriate; global search, grid/list, tags, reorder and one-tap move.
- Settings: Profile & sync; Appearance; Home & moments; Goals & RPG; Scroll catcher; Connected apps; Car; Bedtime; Widgets; Backup & data; Advanced & diagnostics.
- Stats: actual/estimated hobby time, measured scrolling, clearly labeled estimate, activity journal, breakdown, goals, recaps, Trophy Room; accessible heatmap legend.
- World: original illustrated map of regions, story pages unlocked by real activities; optional pet/housing cosmetics, no virtual chores. Use original artwork; new assets must be commissioned/generated as separate approved work, not assumed present. Use placeholders clearly labeled in test builds.

## Acceptance targets
48dp touch targets, system font scaling and screen reader support; readable contrast, keyboard web navigation, no content obscured at narrow widths, reduced motion and OS Remove animations respected. One-tap ordinary progress and continue, find title within 3 interactions, open collection within 2, timer start/stop within 2, Undo immediately accessible; target startup under 2s on a representative modern device if baseline supports it. Record actual measured results. Use the actual phone for final visual and interaction checks.
