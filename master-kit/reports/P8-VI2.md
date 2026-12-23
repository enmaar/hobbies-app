# P8-VI2 — Motion VI.2 animated look on the 30 skin views (Phase 8 Wave 1, LOW-RISK, D873–D875)

**Authorization:** owner, 2026-12-23 16:17 UTC ("Implement Motion VI.2 Animated from the attached ZIP in Hobbies Test …
No merge or production release before my approval"). **Base:** Mythic branch `claude/project-thread-js1sf6` (PR #288,
media cards up to bcf1ec1) with big test part 2 (`claude/project-thread-cbckrt`, D864) merged in. **Risk:** LOW-RISK,
look only: no save format, sync, IDs, progression, rewards, content or game rules; no migration; no paid calls; no new
artwork. **Gate:** no auto-merge label; the owner approves the look and the merge.

## What changed (Hobbies Test only; the real app is untouched)
- **Switch and fallback (D873).** `Vi2` (Settings > Appearance, "Motion VI.2 look"): on by default when the build
  carries the private VI.2 picture pack, off = the current Mythic look exactly. Kept on this phone only
  (`shared_prefs/vi2_local.xml`), never synced or backed up. A build without the pack (every public CI build) shows the
  current look and no switch. Motion Off, Calm (car, bedtime, quiet hours) and Android's reduced motion keep the
  pictures and draw no VI.2 light; the existing Mythic behaviour is unchanged there.
- **Native recipes (`Vi2Fx.kt`).** The supplied light recipes (halo, line, dot, star, band, torch, snow, reflections,
  glow, stars, falls, sakura, metal) ported to Compose `DrawScope` in the reference's own units; one 8 s loop
  (`loop(sec) = sec mod 8`, exact seam) on the shared Mythic clock (pauses off screen and in the background; half the
  frames in battery saver). Halo brushes are built once per colour and reused; no per-frame decoding.
- **Moment pictures (D874).** The 15 supplied pictures (lossless WebP, pixel-identical to the PNGs) are drawn whole
  into their placement boxes (`FillBounds`, no crop or trim): Arena rail boxes at the placement size × the 709-unit
  screen scale (never larger than the rail slot allows; 13-unit corners), Orbit circles at their placement diameter
  inside the unchanged nodes, Archipelago islands at their placement rectangles in the 709 × 660 map (through the
  stage's own width/height fractions, like the Plus anchors; a picture keeps its proportions when your order puts it
  on another place, and every tap box is at least 48 dp; TV keeps its 4 units off the left edge; Car uses its final 310.25 × 233.75 box once). Place *i* takes
  the reference's *i*-th place (your order decides which moment stands where, as before); Kobo keeps its current art.
  Labels, halo, routes, frames, tap targets, TalkBack and Undo stay live and separate.
- **Homes.** Arena: roof apertures, the painted torches, wet-floor reflections and ripples (clipped to the floor),
  rain left of the rail, mapped through the hall picture's own bottom crop (reference stage 709 × 930), replacing the
  Mythic weather while it runs; tile lights (stereo bars, page-turn atlas, Deck snow and screen sweep, TV spill,
  bedtime moonlight and tablet sweep). Archipelago (reference map): page turns (45-pose sheet, two windows, 4-frame
  smoothstep fades, shadow kept on the book), pink petals, Deck snow and screen streak, TV warm spill and its falls,
  Bedtime drapes (sheet, 0.99 opacity), falls curtain, amber windows and purple leaves, the Car's lit falls (screen
  blend over the shaded ledge), two boats crossing once a loop with wakes and hull shadows (behind the islands),
  the sun's glitter and the halo's travelling light. Orbit: stars with trails along the constellation arcs (they
  replace the older glints riding the paths), a glint circling every stationary node (amber on the picked one), the
  nebula light. Calm/Off: the still pictures.
- **Nine pages** (each its own recipe, clipped to its element; the older generic light sweeps there are replaced):
  Hero (portrait light, the four shortcut tiles, XP/HP light inside the filled bar only), Companions (habitat light
  under the walking/resting actors), Village (lamps, falls, water, weather; Arena rain kept; pins untouched), Wardrobe
  (portrait light and glints; item glint on owned pieces only), Library (story strip light), Card book (foil band and
  edge glint on owned cards, deal and tilt unchanged), Stats (light inside the real bars only; zero stays empty),
  Settings (each skin thumbnail in its own skin's light), Sanctuary (field light; stops with Pause and in the car).
  Every page header gets the sky recipe.

## Unavoidable deviations (D875; also in DEFERRED)
1. Sample-bound glints left out: the reference's star on the sample boss's buckle and the warm spot on its headband
   (Arena), and the star on the sample figure (Orbit), belong to that sample's art. The
   ambient warm halos are kept.
2. Archipelago water: the offline per-pixel swell, foam and tide renderer is replaced by inexpensive local motion
   (sun glitter column, swell highlights, existing route flow), as the brief allows. No per-pixel shoreline foam.
3. Page sheet: the warm paper tint on partly transparent page edges is not reproduced.
4. Petals/leaves are tumbling two-tone ellipses, not the per-pixel notched petal shape.
5. The Car falls' full-strength lower-right corner is approximated by a second, clipped screen pass.
6. Stats day columns: during the 1 s entry growth the top-edge light sits at the column's final top.
7. Calm and Off draw no VI.2 light at all (pictures stay still there).

## Evidence
- Unit tests: see the PR (full `testDebugUnitTest` on the final code) and `Vi2FxTest` (loop seam, recipe order, the
  supplied placement numbers, Orbit rings on the approved nodes).
- Stills (30 views, VI.2 on and off) and recordings (30 views, 8.4 s each = one loop + seam) were made **locally** with
  Robolectric native graphics, stepping the app's own clock (`-Phobbies.shots=true`; never in CI). They are kept in the
  owner's private review pack only (private art). The CI emulator runs with animations off and cannot prove motion.
- **Not checked on a device yet:** frame pacing, memory and battery on the phone, real touch on the new Archipelago
  layout, large text on the phone, the private APK install. These are on the owner's short phone checklist.
