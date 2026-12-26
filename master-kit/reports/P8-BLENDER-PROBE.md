# P8 Blender build, step 1: phone speed test (D937, D938)

**Risk:** LOW-RISK (Hobbies Test display only; no save, sync, IDs, backup, money or migration change).
**Owner GO:** card "Yes, start building" (2026-12-25 22:22 UTC): Hobbies Test only, no money, finished parts first.

## What it is
Settings › Look › skin card › "Open Blender speed test" (only on Hobbies Test with the private `blenderprobe/` pack;
public and CI builds show nothing new). A full-screen view draws baked Blender pets and the hero over the Blender Arena
place with the GPU route (D932: `Canvas.drawVertices` + `BitmapShader`), with the place's front cut drawn over them.
Controls: 0/3/6/12 creatures, hero on/off, Full/Calm/Still, and a 60 s test (fps = frames / time, slow-frame share
over 1.5 x the typical frame time, worst-5 % frame time; smooth = < 2 % missed, >= 90 % of the rate the screen runs at,
and at least 55 Hz; the screen's maximum is shown next to it).

The vertex positions are baked off the phone from the Blender package's own player (private baker in the project
files, not in the repo); no package code runs on the phone. Walk speed = the baked feet's backward speed on the floor
(`ProbeClip.groundSpeed`, no sliding); the walk path is continuous (no jump at its start or end).

## Not shown yet (honest list)
- CPU skinning and the move solver (the port, plan D933): the probe draws baked frames only.
- Place light mixing, snow, effects, moments, the Director.
- The pets are there to measure speed; their movement is **not approved** (only Fighting Dog 1's standing picture is).
- The actor turns round with a one-frame flip at the lane ends.
- Android 8-9 draw without the GPU route (the note says so); the real app gives them stills.

## Evidence
- Unit tests (local, VERSION_CODE=1497): 3116 run, 21 skipped, 0 failed; `BlenderProbeTest` 7/7.
- Two independent reviews (rule 19): A 8.7, B 8.8 before fixes; every medium and low finding fixed in the second commit
  (hero-only spot crash, memory cap incl. clips + length check before allocation, frames >= 2, continuous walk,
  per-frame allocation, cancel-while-loading recycle, average fps, "record" label, controls locked during the 60 s
  test, nav-bar padding, extra tests). LOW-RISK = one round.
- Private test APK 1497: file A 55.2 MB (all private art), file B 44.6 MB (same, without Boss Motion art). Same
  package `com.hobbies.tracker.test`, same test certificate as 1484, identical files apart from `assets/bossmotion/`.
- Emulator: the probe needs the private pack, which CI never has; the group's targeted run covers the core set and
  that the Settings card shows no probe entry without it.

## Owner phone result (build 1497, 2026-12-26)
- 3 pets + hero, Full: 120 fps of 120, 0.0 % slow, worst-5 % 8 ms, 158 MB (live line).
- 12 pets + hero, Full: a steady 60 fps on the 120 Hz screen, worst-5 % 17 ms, 140 MB (live line). Because 3 pets reach
  120, the 60 is probably the drawing load halving the rate, not a system cap. The build judged it against 120 Hz, so its
  "slow 100 %" only says that every frame took two screen beats.
- Owner: "no stutter at all" (written while looking at the 3-pet run).
- **Not measured:** the finished 60 s result and the sustained speed with 12 pets (the owner skipped it), heat, and battery.
- Consequence for the build: normal scenes (up to about 6 creatures) are the target; crowds must be measured again in the
  real player, which also has to move the bodies itself.
- Fixed after this run (goes into the next private build): the last button row was below the visible screen, so the panel
  now sits at the top; the window asks for the fastest screen rate; the verdict uses the rate the screen really runs at.

## Step 2: the pack import (D938, D939)
- **Risk:** LOW-RISK (Hobbies Test only; app-private pictures; no save, backup format, sync, IDs, money or signing change).
- **What:** `scripts/blender-pack.py` makes the private part files; `ui/blender/BlenderPackFiles.kt` checks and stores them;
  `BlenderPack.kt` is the card in Settings › ⋯ › More appearance options, with a viewer for the painted places.
- **Acceptance:** used only when complete; a bad, foreign or half part never changes the pack in use; crash-safe switch;
  outside every backup; no program code accepted; works after a restart; can be removed.
- **Evidence:** all unit tests 3130 run, 21 skipped, 0 failed (`BlenderPackTest` 14, `BlenderProbeTest` 7); script self-test; the real pack (2 parts, 47 MB,
  623 files, 28 places) imported by the same code on the build machine. Emulator section `BLENDER-PACK` (made-up pack).
- **Reviews (one LOW-RISK round, whole PR at eb5e92b):** A 9.0, B 8.7. Every finding was fixed afterwards: files synced
  before the switch, a damaged part repaired by loading it again, an unfinished import kept when another file is refused,
  leftovers of a kill tidied up, wrapping buttons and a scrolling panel for large text, the speed-test button right after
  a restart, script checks, and the smoke section's swipes.
- **Verification of the fixes (83bf2ab): 8.7**, then its points were fixed too: a foreign part that claims to belong to the
  pack in use is refused before anything is written, and sets are taken away in one step, so no half set is left.
- **Emulator, first run (eb5e92b):** the import checks passed; "Settings shows the loaded pack" failed because the section
  swiped outside the small screen. The swipes now follow the screen size.
- **Final reviews (b935193):** A 9.1, B 8.9; the open points (full storage, a kill during Remove, leftovers, bottom padding)
  were fixed in the commit after it.
- **Not done yet:** nothing in the app plays the pack except the speed test and the still place viewer. The mover (D933) is step 3.
