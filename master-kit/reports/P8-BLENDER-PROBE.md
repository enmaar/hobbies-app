# P8 Blender build, step 1: phone speed test (D937, D938)

**Risk:** LOW-RISK (Hobbies Test display only; no save, sync, IDs, backup, money or migration change).
**Owner GO:** card "Yes, start building" (2026-12-25 22:22 UTC): Hobbies Test only, no money, finished parts first.

## What it is
Settings › Look › skin card › "Open Blender speed test" (only on Hobbies Test with the private `blenderprobe/` pack;
public and CI builds show nothing new). A full-screen view draws baked Blender pets and the hero over the Blender Arena
place with the GPU route (D932: `Canvas.drawVertices` + `BitmapShader`), with the place's front cut drawn over them.
Controls: 0/3/6/12 creatures, hero on/off, Full/Calm/Still, and a 60 s test (fps = frames / time, slow-frame share
over 1.5 x the display frame, worst-5 % frame time, smooth verdict at < 2 % slow and >= 90 % of the display rate).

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

## Next (D938)
If the phone passes: step 2 = the one-time private pack import route (D896/D934), because the 45.8 MB Blender packs
can't go inside the APK.
