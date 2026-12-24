# P8 lighter, faster animations: report (D940-D942)

Night job 4 of 23/24 Dec 2026 (owner full auto, 2026-12-23 23:25 and 23:30 UTC). Goal: lower the speed, memory and battery
cost of the animated looks (three skins, Mythic screens, Motion VI.2, Boss Motion 03) **without changing how anything looks
or moves**. D884 stays: animations always move, also at night and while driving; only Android "Remove animations",
in-app Calm/Off and battery saver slow them, as before.
**Risk: LOW-RISK** (drawing only; no save, backup, migration, ID, sync, reward, signing or release change). **Sync/IDs/save format: no.**

## Rule for every change (D940)
Only changes that produce the same pixels: the same float operations in the same order, work skipped only where it
provably writes nothing, and objects (brushes, paths, strokes) made once instead of on every frame. Anything that would
change smoothness, frame rate or look is listed as an owner option instead (D942).

## What was measured (local, D941)
A local meter (`src/testShots/.../MotionCost.kt`, Robolectric NATIVE graphics, only with `MOTION_COST=1`; private art
from a local folder, never in this repo) steps every animated page in each skin through 240 frames of 8 ms and records
draw time, p95, memory thrown away per frame and recompositions per frame. Boss Motion's renderer was timed on the JVM
with the real private rigs (local only).
- Recompositions per frame: about 0 on every page. The animated pages only redraw, as intended.
- The cost is drawing work and short-lived objects (brushes, paths, boxed lookups) made on every frame.
- Boss Motion: almost all time is in the triangle raster; about half of the covered pixels are transparent.

## What changed
1. **Boss raster (`BossRaster.kt`).** Triangles whose painting area is fully transparent are skipped (a summed-area table
   of painted texels, built once per painting, with a 2-texel safety border for bilinear sampling). Only the rows the last
   frame touched are cleared. Per-row maths is hoisted with identical operations. Optional clip box.
2. **Boss frames (`BossMotion.kt`, `BossActorUi.kt`).** Only the changed box is copied into the frame bitmap. On Orbit's
   waist-up figure (its slot already clips at its edges) only the rows it can show are drawn. The Archipelago bust and
   the Arena full figure are always drawn whole (the bust reaches past its panel).
3. **VI.2 lights (`Vi2Fx.kt`, `Vi2Home.kt`).** Halo brushes, strokes and the halo sweep are looked up in small
   allocation-free caches (`ColorCache`, `FloatCache`) instead of boxing a key or making a brush per draw.
4. **Card frames (`CardBookUi.kt`).** The gold frame's gradients, paths and strokes are built once per size
   (`drawWithCache`), drawn in the same order; the tier glow keeps its brush when it does not move.
5. **Archipelago map (`SkinScenes.kt`, `SkinHome.kt`).** Each sea route's curve and measure are made once (small
   exact-key cache); the island shadows and the picked island's glow brushes are made once per size.

## Evidence
- **Same pixels.** 21 page pictures (Home, Hero, Companions, Sanctuary, Village, Card book, Library x 3 skins) after
  warm-up: old vs new identical pixel for pixel. Boss fights recorded per skin (6 styles, light/heavy impacts, 4 endings;
  about 3,400 frames): old vs new identical frame for frame (byte-identical JPEGs). A first version also clipped the
  Archipelago bust and did differ there (a spike of the figure past its panel): caught by this check and removed.
- **Unit tests.** 2,995 run, 0 failed, 21 skipped (local `testDebugUnitTest`, final code; CI repeats them). `BossRasterTest`: the new raster against a verbatim copy of the shipped one (`BossRasterRef`) on moving
  synthetic meshes at 4 sizes and an empty frame; a clipped frame equals the whole frame inside the box and is clear
  outside; small triangles inside, across and just next to transparent areas are skipped and still give the same frames
  (review fix); locally also all 24 real poses x 3 resolutions x idle and hit (bit-identical). `Vi2FxTest`: the caches keep one
  value per key.
- **Numbers (local host, software rendering: a direction, not a phone number).** See the table below.
- **Not measured:** the phone itself (Samsung S26 Ultra), heat and battery. The cloud emulator runs with animations off,
  so it only proves that the app still starts, works and draws the pages.

Boss raster, full 768 x 960 frame, real rigs (JVM, mean of 2,304 frames): **17.8 ms -> 14.0 ms (about 21 % less)**.

Pages (Robolectric host, software rendering). Honest reading: draw times on this host are dominated by software bitmap
drawing and move about ±15 % between runs, so they show no clear change either way (a CPU gain on the pages is not shown here; only the boss raster's is measured); pages without changes (Hero,
Companions) also move ±20 % in thrown-away memory between runs. The clear wins are the boss raster's CPU time and less
throw-away memory on Card book (about 58 % less), Home (15-27 % less), Sanctuary and Village (15-25 % less). Less garbage
means fewer garbage-collection pauses on the phone.

| Page | Draw before | Draw after | Thrown away per frame before | after |
|---|---|---|---|---|
| home_archipelago | 60 ms | 65 ms | 60 KB | 46 KB |
| hero_archipelago | 40 ms | 50 ms | 44 KB | 66 KB |
| companions_archipelago | 48 ms | 52 ms | 100 KB | 95 KB |
| sanctuary_archipelago | 57 ms | 58 ms | 32 KB | 27 KB |
| village_archipelago | 42 ms | 42 ms | 30 KB | 26 KB |
| cardbook_archipelago | 82 ms | 86 ms | 175 KB | 74 KB |
| library_archipelago | 49 ms | 51 ms | 38 KB | 34 KB |
| home_arena | 67 ms | 72 ms | 75 KB | 55 KB |
| hero_arena | 41 ms | 43 ms | 46 KB | 48 KB |
| companions_arena | 49 ms | 53 ms | 107 KB | 109 KB |
| sanctuary_arena | 62 ms | 66 ms | 36 KB | 28 KB |
| village_arena | 43 ms | 49 ms | 35 KB | 27 KB |
| cardbook_arena | 82 ms | 98 ms | 179 KB | 75 KB |
| library_arena | 48 ms | 51 ms | 39 KB | 37 KB |
| home_orbit | 80 ms | 87 ms | 115 KB | 98 KB |
| hero_orbit | 41 ms | 43 ms | 48 KB | 48 KB |
| companions_orbit | 50 ms | 51 ms | 105 KB | 111 KB |
| sanctuary_orbit | 60 ms | 60 ms | 35 KB | 30 KB |
| village_orbit | 43 ms | 44 ms | 36 KB | 27 KB |
| cardbook_orbit | 84 ms | 91 ms | 176 KB | 76 KB |
| library_orbit | 50 ms | 52 ms | 39 KB | 36 KB |

## Owner options, not done (D942; they would change smoothness or look)
1. Draw the ambient lights at 60 fps on a 120 Hz screen (about half the light work; motion slightly less fluid).
2. Boss Motion on the GPU (`Canvas.drawVertices`), as planned for the Blender creatures (D932): much cheaper, but not
   pixel-identical (no depth buffer, different filtering), so it needs a look check.
3. Companions page still throws away about 100 KB per frame (its layered pet art); a cached version needs its own check.

## Reviews (rule 19, LOW-RISK, one round)
- Two fresh-context reviewers: **9.3 / 9.3**, no blocker or major; no data, update, restore, signing, privacy or money risk.
- Fix list applied: the transparent-triangle table is built on the first render (worker thread) instead of while the
  screen is composed; a new CI test exercises the skip with small triangles at transparent edges; the report says the
  page CPU gain is not measured.
- Left as nits: one frame may show the old clip right after Orbit's slot grows; `Player.copy` and the card frame rely on
  the frame-by-frame and page picture comparisons (no own unit test); the local meter does not reset its test switches.
