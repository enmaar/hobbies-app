# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "P4-10m"; then
step "P4-10m free motion test: the living Hero scene (D146)"
# D146: the Hero screen's painted scene, alive (breathing hero, camera drift, light, fireflies or dust), Hobbies Test only,
# in memory only. Checks: it draws new frames while shown, the looks and skies can be picked, Motion Off gives one still
# frame, +1 still works, no crash. Short screen recordings are kept for the owner's demo (smoke/p410m-*.mp4).
p410m_fail=0
p410m() { if [ "$2" = "$3" ]; then echo "P4-10m ok: $1"; else echo "P4-10m FAILED: $1 (got '$2', expected '$3')"; p410m_fail=$((p410m_fail + 1)); fi; }
hero_route() { timeout 60 adb shell am start -W -n $ACT --es open_route hero > /dev/null; sleep "${1:-5}"; }
# "<build>:<frames>": frames are counted per picture, so both readings must come from the same build of the picture.
frames_now() { local x; x=$(hook --es test_scene get); echo "$(val "$x" BUILD):$(val "$x" FRAMES)"; }
frames_moved() { # $1 $2 = two readings; "yes" when the same picture drew more than $3 new frames
  [ "${1%%:*}" = "${2%%:*}" ] && [ "${1%%:*}" != 0 ] && [ "${2##*:}" -gt $(( ${1##*:} + $3 )) ] && echo yes || echo "first=$1 second=$2"; }
# The emulator starts with Android's animations off (= a still frame); switch them on and start fresh so the app sees it.
for k in animator_duration_scale transition_animation_scale window_animation_scale; do adb shell settings put global $k 1; done
hook --es test_ui set: > /dev/null
# A targeted run reaches this point without a hero (the restore checks before it leave none): make the Monk, who has
# the painted art, the same way "Begin the adventure" does.
r=$(hook --es test_create_hero MONK); echo "$r" | head -3
adb shell am force-stop $PKG
hero_route 6
r=$(hook --es test_scene get)
p410m "the Hobbies Test opens with the owner's pick (Cinematic, D146)" "$(val "$r" STYLE)" "CINEMATIC"
sleep 3
p410m "at start the Cinematic scene is the one drawn" "$(val "$(hook --es test_scene get)" SHOWN | cut -d: -f2)" "CINEMATIC"
f1=$(frames_now); sleep 4; f2=$(frames_now)
echo "P4-10m info: Cinematic frames $f1 -> $f2"
p410m "the Cinematic picture draws new frames while it is on screen" "$(frames_moved "$f1" "$f2" 10)" "yes"
r=$(hook --es test_scene set:style=GENTLE,sky=dusk); echo "$r"
p410m "the Hobbies Test may show the living scene" "$(val "$r" ALLOWED)" "true"
p410m "the Gentle look is picked" "$(val "$r" STYLE)" "GENTLE"
hero_route 6
# (Frames are counted per picture; staying on the screen keeps the same picture, so no new route in between.)
f1=$(frames_now); sleep 4; f2=$(frames_now)
echo "P4-10m info: frames $f1 -> $f2"
p410m "the same picture draws new frames while it is on screen (Gentle, dusk)" "$(frames_moved "$f1" "$f2" 10)" "yes"
r=$(hook --es test_scene get)
p410m "the dusk scene is the one shown" "$(val "$r" SHOWN | cut -d: -f2-)" "GENTLE:dusk"
echo "$r" | grep -E "^(COMPOSED|BUILD)="
p410m "the scene was built without an error" "$(val "$r" ERROR)" "none"
adb exec-out screencap -p > smoke/p410m-a.png; sleep 1; adb exec-out screencap -p > smoke/p410m-b.png
show_png p410m-a
# (Information only: whole-screen pictures can differ for other reasons; the frame count above is the real check.)
echo "P4-10m info: two screenshots a second apart differ: $([ "$(md5sum < smoke/p410m-a.png)" != "$(md5sum < smoke/p410m-b.png)" ] && echo yes || echo no)"
check p410m-gentle
# Demo recordings: each look at a few skies (8 s each).
# Recorded on a bigger, sharper screen than the small test screen (reset afterwards).
adb shell wm size 720x1440; adb shell wm density 300; sleep 3
# The recordings are also printed into the log (base64, "=====MP4 <name>" … "=====END"), like the PNGs above.
for combo in GENTLE:dusk LIVELY:dusk CINEMATIC:dusk LIVELY:night CINEMATIC:night LIVELY:day CINEMATIC:day LIVELY:dawn CINEMATIC:dawn; do
  name="p410m-$(echo "$combo" | tr 'A-Z:' 'a-z-')"
  hook --es test_scene "set:style=${combo%%:*},sky=${combo##*:}" > /dev/null
  hero_route 5
  r=$(hook --es test_scene get)
  p410m "$combo: this look and sky are built and shown" "$(val "$r" SHOWN | cut -d: -f2-)" "$combo"
  p410m "$combo: built without an error" "$(val "$r" ERROR)" "none"
  adb shell screenrecord --time-limit 7 --bit-rate 2000000 /sdcard/p410m.mp4 > /dev/null 2>&1
  if adb pull /sdcard/p410m.mp4 "smoke/$name.mp4" > /dev/null 2>&1; then
    echo "=====MP4 $name"; base64 -w 4000 "smoke/$name.mp4"; echo "=====END $name"
  else echo "P4-10m info: no recording for $combo"; fi
done
adb shell wm size reset; adb shell wm density reset; sleep 3
check p410m-looks
# Motion Off (Settings) = one still frame with the same light: no new frames while it stays on screen.
hook --es test_ui set:motion=OFF > /dev/null
hero_route 6
f1=$(frames_now); sleep 4; f2=$(frames_now)
echo "P4-10m info: Motion Off frames $f1 -> $f2"
r=$(hook --es test_scene get)
p410m "Motion Off: the picture is still shown" "$(val "$r" SHOWN | cut -d: -f2-)" "CINEMATIC:dawn"
p410m "Motion Off: it was drawn at least once" "$([ "${f1##*:}" -ge 1 ] && echo yes || echo "$f1")" "yes"
p410m "Motion Off: the same picture stays still (no new frames beyond a redraw or two)" "$([ "${f1%%:*}" = "${f2%%:*}" ] && [ "${f2##*:}" -le $(( ${f1##*:} + 3 )) ] && echo yes || echo "first=$f1 second=$f2")" "yes"
hook --es test_ui set: > /dev/null
# Still picture = the old Hero picture, unchanged.
# +1 while the living scene (the chosen Cinematic look) is on screen.
hook --es test_scene set:style=CINEMATIC,sky=now > /dev/null
hero_route 4
r=$(hook --es test_plus_one 1)
p410m "core: +1 with the living scene on screen" "$(val "$r" PLUS)" "ok"
r=$(hook --es test_scene get)
p410m "after the +1 the living scene is still shown" "$(val "$r" SHOWN | cut -d: -f2)" "CINEMATIC"
r=$(hook --es test_scene set:style=STILL,sky=now)
p410m "the Still look is picked" "$(val "$r" STYLE)" "STILL"
hero_route 4
r=$(hook --es test_scene get)
p410m "Still: the living scene is gone (the old picture is shown instead)" "$(val "$r" SHOWN)" "none"
hook --es test_scene set:style=CINEMATIC,sky=now > /dev/null
for k in animator_duration_scale transition_animation_scale window_animation_scale; do adb shell settings put global $k 0; done
check p410m
echo "P4-10m device checks failed: $p410m_fail"
crashes=$((crashes + p410m_fail))

fi
