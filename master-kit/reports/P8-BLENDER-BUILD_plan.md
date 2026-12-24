# P8 Blender build: plan (D930-D936)

Plan only (thread "Plan the Blender build in the app", 2026-12-23/24 night). No code, art, spending, merge or release.
Building starts only after **save point 2 is complete and checked** and the owner gives the word (owner's build prompt
for Claude, kept with the private package). The package, its paintings and its films are private and stay out of this
repository; only what this plan says about structure is written here.

**Risk: LOW-RISK** for steps 1-7 (look only: no save, backup, migration, ID, sync, reward or rule change).
Step 8 touches the money gateway and a server recipe: owner money card, owner server approval, external ChatGPT review.

## 1. What arrived and what is still moving

| Part | What it adds | Format |
|---|---|---|
| 1 | Proof: one pet body, one winged boss body, tailor, spirit/shadow | HBR2 (JSON header + int16 tracks) |
| 2A | Existing pet sheets on a 2D solver, first Director rules | HBR3 (2D channels) |
| 2B | 25 procedural 3D bodies (`Forms.make`), solver `Motion.pose`, pose caches | HBR4 |
| 2C | Paintings on 9 bodies (`Weave.bind`), fit levels (`Safety.check`) | HBR4, newer `motion.js` |
| 2D | Six pets in four ages, temperament/age settings, pairs, seated/walking hero | HBR4 |
| 2E | Region people, villagers, front hero (`cast.js`) | HBR4 |
| 2F | Side hero (`field.js`), 20 actions in two outfits, companion contact | HBR5 (new) |

The JavaScript programs are small (about 100 KB per part, no libraries). ChatGPT is merging 2A onwards into one
version. Everything marked **[merge]** below waits for that version; everything else does not depend on it.

Known open points in save point 2 (checked by the thread "Write the one-time Blender master prompt", not repeated
here): one `motion.js` and one cache format, three hero skeletons, 16 bodies without a proven painting, look-alike
actions, about 163 of the 300 requested distinct actions, pairs between any two bodies, ground effects.

## 2. Measured tonight (throwaway, outside the repo)

The 2C reference code was run in Node on this 4-core cloud machine with real 2C paintings (dog, owl, drake, hero):

| Step | Cost | Meaning for the phone |
|---|---|---|
| Fit one painting (`Weave.bind`) | 280-400 ms | plus `Safety.check` 170-460 ms: about 0.5-0.9 s, well inside the 2 s target. Runs once per painting, in the background |
| Pose + skin, one creature, one frame | 0.7-2.4 ms | cheap: six pets at 24 poses a second is a few percent of one core |
| Software drawing, one creature | 4-7 ms at 360 px, 14-26 ms at 720 px | too slow for six pets at 60 fps on the CPU |

So the drawing must go to the GPU: Android `Canvas.drawVertices` with the painting as a `BitmapShader` draws the same
triangles, in the same layer order, with filtering and alpha. It is hardware accelerated from Android 10 (API 29). The
app supports Android 8 (minSdk 26), so Android 8-9 get the still pictures and today's code-drawn companions
(the package itself asks for a simpler fallback on old phones). Phone speed is **not proven** until step 1's probe.

## 3. What Boss Motion 03 gives us (in `integration`)

| Reused as is | Changed or added |
|---|---|
| Private pack route: a script builds a private asset folder, `-Phobbies.privateArt`, never in the public repo or CI (`scripts/boss-motion-pack.py`) | One more pack script for the Blender package (same rules: digests, sizes, counts checked) |
| Validation then fallback: any bad file = the current still picture for that slot only (`Rig.parse`, registry checks) | The same checks for the new formats (HBR4/HBR5 readers, maps, catalog) **[merge]** |
| Settings > Appearance switch per system, still version always kept | One switch per step, each a way back |
| Hit, heavy hit, stage-only shake, four endings, event routing (hit/finish "once") | New boss bodies answer the same events; the six current title bosses keep their Boss Motion 03 fits (owner rule) |
| Parity tests against the kit's reference output (`samples.csv`) | Same idea: Node runs the package's JS, the Kotlin port must match its numbers |
| Robolectric stepped-clock recordings per skin for review films | Same, per batch |
| `BossRaster` (software skinning + depth raster) | Kept for the six old bosses; the new player draws on the GPU. Moving Boss Motion 03 to the GPU later is optional |

The code-drawn companion rig (`CompanionRig`, `CompanionPainter`, used by `SanctuaryScene` and `VillageScene`) stays as
the fallback for every pet until its new body is proven.

## 4. How each Blender part maps onto the app

| Blender part | In the app | Depends on merge |
|---|---|---|
| Bodies (`Forms`, 13 pet + 10 boss + hero + bust, build, age, damage) | Pure Kotlin port, parity-tested; a body is picked per creature from its permanent ID by the rule tables (nothing saved) | port: [merge] |
| Moves (`Motion`, catalog clips, markers, rest pose, calm = 1.5x slower at 48 %) | Kotlin solver for calm, eyes following a finger and blending; caches only where they save time | [merge] (one format) |
| Temperament and age settings (`director.js` profile) | Pure Kotlin, seeded by the permanent pet or boss ID, no save | small |
| Fitting new paintings (`Tailor`, `Weave.bind`, `Safety.check` A-D) | Background job once per painting, cached in the app's cache folder by picture hash + kit version (not in saves or backups, rebuilt if lost). Never during a tap. Level D = still figure with living light. A failed fit keeps the spirit or shadow, never a broken creature | port: [merge] |
| Spirit of light and shadow (`Light` preview materials) | The same mesh drawn with vertex colours (lit by its normals) plus the app's own glow code. Needs no painting and no internet | small |
| Drawing | New GPU mesh drawer (`drawVertices`, one call per layer, buffers reused, no allocation per frame) | no |
| Markers (foot down, landing, wing beat ...) and ground recipes | Drive the app's existing effects (dust, ripples, glow) through one small event bus | [merge] |
| Pairs (`company.js`: greet, ride, gift ...) | One pair active at a time, others quiet | [merge] (arbitrary pairs still open) |
| Hero (`cast.js` front, `tableau.js` seated/walking, `field.js` side) | One hero actor with up to three views; the catalog must say which plate each action needs **[merge]**. Hero paintings are private (look pack) | [merge] |
| Moments (templates with open places) | Hooked only to results already saved (celebration, reveal, finish, evolution events). Skip lands on the same last picture. "Seen" flags are local display notes, never in the save | save point 3 |
| Places (layers, separate lights, masks, named spots) | The existing depth/parallax scene code (`SceneMotion`, `SanctuaryScene`, `VillageScene`, `VillageMapScene`) reads layers and named spots instead of fixed positions | save point 4 |
| Director (`catalog.json` + `director.json`) | Pure Kotlin chooser: same event = same animation (seeded), never the same twice in a row (compared with the event before, kept in memory only), one big action then 8-20 quiet seconds | save point 5 |
| Statue maker, scene maker, manhwa look, year and week film | Pure Kotlin ports on top of the same drawer | save point 5 |

## 5. Night and car (conflict settled, D931)

The Blender prompt says "at night the whole world is calm and everyone sleeps". The owner later decided D884 ("always
move, even when driving"). **D884 wins.** Concretely:
- Idle movement of pets, bosses, the hero, villagers and places keeps moving at night (21:00-04:00), at Bedtime and
  while driving. Only Android "Remove animations" and the app's own Motion setting make it still.
- What D884 kept stays: big moments (arrivals, evolutions, the big finish, ceremonies, celebrations, talk) still wait
  at night and in the car (`Motion.level` / `nightOrDriving`), and pets take their night sleeping pose. A sleeping pet
  still breathes. Villagers go to sleep at night but the place keeps its light and water moving.
- The Blender calm version is used where the app asks for calm (the Motion setting, battery saver), not because it is
  night.

## 6. Build steps (after save point 2 and the owner's word)

The owner's build order is kept. Each step is a small LOW-RISK batch with its own switch in Settings > Appearance,
one private Hobbies Test APK, a short film per skin, and at most five things to look at.

| # | Step | What it needs | Main risk | Mitigation |
|---|---|---|---|---|
| 0 | Freeze the merged kit version; build the private pack script; parity exporter (Node runs the package JS, writes reference numbers for the Kotlin tests) | merged save point 2 | formats change again later | readers keyed by magic + version; a pack with an unknown version = still pictures |
| 1 | **Player + catalog + speed probe.** Kotlin solver, readers, GPU drawer; the six existing pets move in Companions and the Sanctuary; still version kept; a probe screen that shows frame time with six pets | [merge] | phone speed, memory with six sheets | pose 24 times a second, draw at screen rate; paintings decoded at display size; one shared bitmap cache with a hard cap and release when the screen is left (the VI.2 lesson); probe numbers decide how many pets move at once |
| 2 | **New boss bodies.** Same events as Boss Motion 03 (idle, hits, shake, endings); old bosses keep their fits | 1 | two boss systems side by side | one boss interface, two implementations, same event routing tests |
| 3 | **Spirit and shadow** for every title without its own painting | 1 | none big | needs no art: works offline at once |
| 4 | **The tailor** on the phone | 1, [merge] | a bad fit shown as a creature | only `Safety.check`'s measured level decides; failures keep the spirit; cache by picture hash |
| 5 | **Every day with me:** pet on the pause card (still first, then movement; must open as fast as today), quiet company during the timer, the "Surprise me" race (winner = the app's existing pick, known before the race), welcome back | 1-3 | slower pause card | the still is the same picture as today; the movement starts after the card is shown |
| 6 | **Moments** (save point 3) | save point 3 | a moment that suggests a result that isn't saved | hooks only on saved results; skip = same last picture |
| 7 | **Places, Sanctuary, village, museum, widget stills, story scenes, manhwa look, films, Director** (save points 4-5) | save points 4-5 | size, battery | per-place budget (about 450 KB), layers at 1080 px, lights and masks at quarter size; scenes pause when not visible |
| 8 | **Automatic paintings for new titles** (switched off) | 4, owner money card, owner server approval | money, privacy | one money gateway only; never a title name or personal data to the image service (only the creature's own earlier pictures); without card or budget the spirit and shadow stay |

Steps 2 and 3 can run in parallel after step 1 (rule 29); 5 after 3. Steps 6 and 7 wait for their save points.

## 7. Size (D934)

The package's own limit is 40 MB on the phone. The private test APK is already 53 MB and the owner's phone refused
57 MB. So the Blender content does **not** go inside the APK: it travels as a separate private pack that Hobbies Test
imports once (same route as the parked look pack, D896: Settings > Appearance, all-or-nothing, digests checked,
outside saves, backups and sync), in parts of at most 28 MB. The APK only gains the code (well under 1 MB). For the
real app the same pack route is used at launch (decided with D896 when launch is near). Parts of the package marked
"original, safe to publish" may later move into the public APK after a file-by-file privacy check; that is not needed
for building.

## 8. How it is tested

- Unit tests (plain JUnit, every step): readers reject bad files; solver, tailor, director and drawer maths match the
  Node reference numbers (fixtures only from original, non-private test bodies); same event = same choice; calm and
  still frames; skip = last frame.
- Robolectric recordings per skin for the review films (private).
- Emulator: public CI has no private pack, so the screens there must stay exactly as today; each step adds a smoke
  section that checks the fallback path and the switch (rule 22, targeted run).
- Phone: the step 1 probe measures frame time and memory with six pets on the owner's phone; then only look and feel
  (D165).
- Reviews: two internal reviewers per step (rule 19); step 8 also ChatGPT (money path).

## 9. A new title from start to finish

| Moment | Today | After steps 1-5 | After step 8 (money card) |
|---|---|---|---|
| Title starts | code-drawn companion, generic boss | body, build and temperament picked from its permanent ID; spirit of light and shadow appear and move at once | same |
| Paintings | none for new titles | none: spirit and shadow stay (never empty) | about 10 pictures through the money gateway, about EUR 0.30-0.60 per title (estimate) |
| Fit | - | - | tailor in the background, level A-D, one automatic second try at C/D |
| Arrival | - | big start (no painting needed) | the spirit becomes the pet, the shadow becomes the boss |
| Logging | boss loses HP | boss poses follow damage, pet evolves at 33 % and 66 % with a body change | with its own paintings |
| Finish | celebration | big finish (waits at night and in the car), statue in the museum | same, with its own paintings |

## 10. Decisions

- **D930** plan accepted as the route; building needs the owner's word after save point 2.
- **D931** D884 wins over the Blender "calm at night" rule (section 5).
- **D932** GPU drawing with `drawVertices` (Android 10+); Android 8-9 keep stills and today's companions.
- **D933** port the package's JavaScript programs to pure Kotlin with parity tests; caches are optional speed-ups.
- **D934** Blender content travels as a separate private pack, not inside the APK (section 7).
- **D935** fit results are cached by picture hash in the cache folder, outside saves and backups.
- **D936** the six current title bosses keep Boss Motion 03; new boss bodies share its events.
- D937-D939 free.

## 11. Update 2026-12-24: merged save point 2 ("2o")

Checked by the thread "Write the one-time Blender master prompt"; what it changes here:
- **One format (HBR6), one `motion.js`, one catalogue** (139 tracks, 2,548 selections, 218 banks). The [merge]
  marks above now point at HBR6; HBR2-HBR5 readers are not needed. Phone subset measured by ChatGPT at 7.9 MB.
- **Entry point `code/runtime.js`** (`Runtime.create(db, lib, read)`, `select(key).draw(frame, mode)`): step 1 ports
  this runtime as the one player interface, with `Motion.library` and its adapters.
- **Fit and grade = `code/admit.js`.** It gave grade A to 8 of 8 pictures from the app's own image AI, 0.1-0.6 s in
  Node. Step 4 ports `admit.js` (it replaces the separate tailor/weave/safety port of D933).
- **460 "score" movements have no bank and are solved live, also in full mode:** the solver port in step 1 is
  required, not optional (D933 stands).
- All 25 bodies now have a painting.
- Still to come: a small repair part 2P (sleep poses, snakes, loose parts for hydra, spider and ghost) will change
  `motion.js`, banks and some guides once more, and the studio archive with the 366 painting guides. Step 0 freezes the
  kit only after 2P. Phone speed is still unmeasured (step 1 probe).
