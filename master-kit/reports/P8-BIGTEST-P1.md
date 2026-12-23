# P8 big test, part 1 — the three skins work (D863, LOW-RISK, no save/sync/IDs)

**Authorization:** owner, 2026-12-23 11:46 UTC ("Yes start now": part 1 of the postponed big test of PR #286 + #288;
part 2 = big text, small screens and a recheck, after the Art Director's fixes). Branch `claude/project-thread-cbckrt`
from the Mythic head f1b7b01; the Mythic thread merges it into PR #288 (no rebase).

## 1. CI emulator death on the skin Homes — cause and fix
- Diagnosis section (run 51325489203): host memory steady (~4 GB free, no OOM kill in `dmesg`); the whole guest
  stopped answering ~10 s after an Orbit Home opened (guest log ends mid-draw, "Davey" 2.2 s frame), and the emulator
  exited ~60 s later. Arena was not special: any skin Home did it. The app never crashed.
- Same commit on `-gpu swangle_indirect` (ANGLE over SwiftShader, run 51329192847): all three Homes up 45 s each.
- Fix: `smoke.yml` uses swangle for full runs, any skin section (F1-SKIN, P1-SKIN, P1-LOOK, P1-ORBITC, MYTHIC) and
  `[gpu-swangle]`; other targeted runs keep the old path. Note: the CI emulator has animations off, so Motion is OFF
  there; motion itself is covered by unit tests and phone checks.

## 2. Skin switching and Home actions (run 51333203168 on 4b69a09, ANGLE)
All passed: a running session and a pending Undo survive switching through all three skins and back; switching writes
no log, no operation, claims or takes back no reward; Undo still works after switching. In each skin: picking a
place writes/pays nothing; +1 writes one log **on the focus title** (new check, `LAST_LOG_TITLE`); Undo takes it back
and pays nothing extra (new check); the small bar keeps +1; a running session shows Save. Stale expectations from
before Plus/Mythic were updated (no app change): see the commit "skin checks follow the approved Mythic pages".

## 3. Speed and smoothness (b746fb7, build + unit tests green)
- Entry animations no longer recompose whole pages per frame: Hero C bars, Stats C bars and day columns (no relayout),
  Card book deal read their clocks while drawing.
- `rememberMythicSeconds` stands still in the car and at bedtime (CALM, rule 10, like the current look's boss and
  Sanctuary) and runs at half the frames with battery saver on (PowerSave, D711). Sanctuary asks for frames only for
  Arena's rain; Companions none while still.

## 4. Independent reviews (PR #286: 8.4 / 7.0; PR #288: 8.6 / 8.3, before the fixes)
Fixed here: A2/B7, A3/B6, A4, B9, the CI evidence gap (B3). Owner decision: A1/B1 (art of the owner's own current
title in public debug assets, see below). Rest → DEFERRED ("P8 big test part 1").

## 5. Owner decision needed
`app/src/debug/assets/skins/media_3833…_{arena,archipelago,orbit}.webp`, `bossfig_27c2…webp`,
`bossmedia_27c2…_archipelago.webp` are pictures for the owner's own current title in the public repo (D828 allowed
supplied art in Hobbies Test; both reviewers read rule 16 as not covering a recognisable personal title). Options: keep
(D828 as is) or move to the private-art route. History stays public either way (no force push).

**Owner decision (2026-12-23 14:55 UTC): "keep"** — these pictures stay in the public Hobbies Test assets under D828.

## Part 2 (D864): big text and small screens

- Smoke section `BIG2` (`scripts/smoke-sections/0860-BIG2.sh`): every skin page x 3 looks, small screen + 200 % text, Homes also at 130 % with long titles; layout findings printed as `B2ISSUE` lines (informational), hard checks = app alive + page title shown. Run 51368352872 (on 6ed7de0): 0 failed, 0 app crashes.
- Found and fixed (5701811, Build APK 51375973391 green): Orbit node labels cut to 2 letters (small phone / big text), Arena rail labels, HP numbers, Archipelago media card line, card names split mid-word and card book pockets cut at 200 %. Normal text size unchanged (cap 1.3x, B11 rule).
- Part-1 leftovers fixed: D863 deferred rows 1-3 (boss keyed to title, tab bar, travelBorder); silhouetteLight kept (the light needs its layer).
- Re-test of the fixes: BIG2 run 51375973260 only (owner asked for speed); MYTHIC / P1-SKIN not re-run on the final head.
- Risk: LOW-RISK, no save/sync/IDs.
