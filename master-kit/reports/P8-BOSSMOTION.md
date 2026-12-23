# P8 Boss Motion 03: report

Owner prompt 2026-12-23 18:56 UTC. Branch `claude/project-thread-4ejlcb` (on the Motion VI.2 branch), PR 295. Decisions D880-D883.
**Risk: LOW-RISK** (display only; no save, backup, migration, ID, sync, reward, signing or release change). No spending, merge or release.

## What was built
- A reusable boss actor on the existing VI.2 Home boss slots of Arena, Archipelago and Orbit (same slot, crop, name, HP, taps and TalkBack; only the picture moves).
- Renderer: a pure-Kotlin port of the kit's reference player (linear-blend skinning, depth raster, bilinear painting sampling), timeline (6 styles, 4 poses each, idle, light and heavy impacts, contact burst) and the 4 endings (ember ash, stardust, crystal shatter, eclipse), ported from the kit's sources.
- Stage-only shake: Arena hall, floor lights, weather and contact shadow; Archipelago coast inside the card; Orbit actor only. Text and controls never shake.
- Reuse for future boss art: private `templates.json` + `bind.json` + rigs + art, built by `scripts/boss-motion-pack.py`. A new painting is bound to an existing template by its art key; no Blender per boss. Validation: digests, sizes, bounded counts, indices, joints, finite values, a cut-out with a matching silhouette (alpha IoU >= 0.84). Any failure = the existing still picture for that pose only.
- Switch: Settings > Appearance > "Boss Motion 03" (Hobbies Test, on by default when the private pack is present). Calm motion: restrained hit, no shake, burst or ending; Off: the still art.

## Evidence
- Unit tests: 2,973 run, 0 failed (local, final code). BossMotionTest includes: rig validation, timeline and kick tables, raster, registry and fallback, preflight, event routing (hit/finish predicates, once), endings; with the private kit present also exact parity with the kit's `samples.csv` and all 24 poses + 4 endings rendered.
- Private Hobbies Test APKs (owner's private repo, never this repo): 1410, then 1411 with the review fixes (the later recorder-only change, test fixture fields as Compose state, does not change the app).
- Local recordings (Robolectric, stepped clock) per skin: 6 styles, impacts (light, light, heavy, heavy), 4 endings; kept privately with side-by-side clips against the kit's reference videos.
- Reviews (rule 19, LOW-RISK, one round): A 8.5, B 8.5 -> all major findings fixed in 61d9307 (ending time limit, hit continues across a painting step, bedtime, actor over the still figure, one live slot, render race, routing tests) -> verified on the final code 9.2.
- Emulator: not run. Public CI has no private pack, so the screens there are unchanged; motion can only be proven on the phone (D881 device evidence is in DEFERRED).

## Remaining deviations (also in DEFERRED)
1. Endings and sparks use a grid of at most 3/4 of the reference frame: same design, not pixel-identical particles.
2. Calm shows no ending; Archipelago shows no ending when the finished title has no next boss; Bedtime titles show no hits or ending.
3. The boss view and encounter circle stay still; only the three Homes animate.
4. Pose 4 (defeated) only appears through the existing selector (a dead boss), so it is seen in captures, rarely on Home.
5. Reuse is proven with the kit's cross-art fixture and mismatch cases only; no genuinely new boss painting was available.
6. Frame time, memory and battery on the phone are not measured yet.
