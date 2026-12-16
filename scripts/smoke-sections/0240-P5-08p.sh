# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "P5-08p"; then
step "P5-08p companion rig proof: two puppet companions beside the hero (D217), Hobbies Test only"
# Code-drawn pieces on two rig templates (four-legged, bird), moved in code; in memory only (nothing saved, paid or sent).
# Checks: they are drawn while the Hero scene is on screen, every action moves pieces, forms and the evolution clip work,
# Motion Off gives a still pose, +1 still works, no crash. Recordings for the owner's taste card (D222) go into the log.
p508p_fail=0
p508p() { if [ "$2" = "$3" ]; then echo "P5-08p ok: $1"; else echo "P5-08p FAILED: $1 (got '$2', expected '$3')"; p508p_fail=$((p508p_fail + 1)); fi; }
hero_route() { timeout 60 adb shell am start -W -n $ACT --es open_route hero > /dev/null; sleep "${1:-5}"; }
for k in animator_duration_scale transition_animation_scale window_animation_scale; do adb shell settings put global $k 1; done
hook --es test_ui set: > /dev/null
r=$(hook --es test_create_hero MONK); echo "$r" | head -3
hook --es test_scene set:style=CINEMATIC,sky=dusk > /dev/null
r=$(hook --es test_p508p set:on=1,painted=1,action=IDLE,forms=4,form=0)
p508p "the Hobbies Test may show the companions" "$(val "$r" ALLOWED)" "true"
p508p "four forms are set (D222 recommended option)" "$(val "$r" FORMS)" "4"
adb shell am force-stop $PKG
hero_route 7
# P5-08a: the proof is off by default (in memory), so the restart above cleared it; switch it on again.
hook --es test_p508p set:on=1,painted=1,action=IDLE,forms=4,form=0 > /dev/null; sleep 2
a=$(hook --es test_p508p get); sleep 3; b=$(hook --es test_p508p get)
p508p "companions are painted while the Hero scene is shown" "$([ "$(val "$b" FRAMES)" -gt $(( $(val "$a" FRAMES) + 10 )) ] && echo yes || echo "first=$(val "$a" FRAMES) second=$(val "$b" FRAMES)")" "yes"
p508p "the scene itself is built without an error" "$(val "$(hook --es test_scene get)" ERROR)" "none"
reach=$(val "$b" REACH)
p508p "both companions, walk range and final size included, stay inside the picture ($reach)" "$(echo "$reach" | awk -F, '{print (NF == 2 && $1 + 0 >= 0 && $2 + 0 <= 1) ? "yes" : "no"}')" "yes"
# D313 lab part: the painted pieces (Hobbies Test assets) are loaded and drawn; the Code chip switches back.
p508p "the painted pieces are loaded (D313)" "$(val "$b" ART_READY)" "true"
p508p "the companions are drawn with the painted pieces" "$(val "$b" PAINTED_SHOWN)" "true"
hook --es test_p508p set:painted=0 > /dev/null; sleep 1
p508p "Code: back to the code-drawn pieces" "$(val "$(hook --es test_p508p get)" PAINTED_SHOWN)" "false"
hook --es test_p508p set:painted=1 > /dev/null; sleep 1
p508p "Painted again" "$(val "$(hook --es test_p508p get)" PAINTED_SHOWN)" "true"
for act in WALK SIGNATURE JUMP; do
  hook --es test_p508p set:action=$act > /dev/null; sleep 1
  a=$(hook --es test_p508p get); sleep 1; b=$(hook --es test_p508p get)
  p508p "$act: the pieces are in a new pose a second later" "$([ "$(val "$a" POSE)" != "$(val "$b" POSE)" ] && echo yes || echo "same $(val "$a" POSE)")" "yes"
done
r=$(hook --es test_p508p set:action=SLEEP); p508p "sleep can be picked" "$(val "$r" ACTION)" "SLEEP"
# Evolution: the local clip plays (glow and cross-fade), then the next form stays.
hook --es test_p508p set:action=IDLE,form=0 > /dev/null; sleep 1
# (Read inside the app 1 s after Evolve: a hook round trip can take about as long as the 3 s clip.)
r=$(hook --es test_p508p probe)
p508p "evolve moves to form 2" "$(val "$r" FORM)" "1"
p508p "the evolution clip is playing a second later ($(val "$r" MID_CLIP))" "$([ "$(val "$r" MID_CLIP)" != none ] && echo yes || echo no)" "yes"
sleep 4; r=$(hook --es test_p508p get)
p508p "the clip ends by itself after about 3 s" "$(val "$r" CLIP)" "none"
p508p "the new form stays" "$(val "$r" FORM)" "1"
# Skippable (D217): Evolve again while the clip plays ends it at once and keeps the new form.
d0=$(val "$(hook --es test_p508p get)" CLIPS_DONE)
r=$(hook --es test_p508p skip)
p508p "the clip was playing before the skip ($(val "$r" MID_CLIP))" "$([ "$(val "$r" MID_CLIP)" != none ] && echo yes || echo no)" "yes"
p508p "a second Evolve while it plays skips the clip and keeps form 3" "$(val "$r" CLIP_RUNNING):$(val "$r" FORM):$(( $(val "$r" CLIPS_DONE) - d0 ))" "false:2:1"
for n in 3 5 4; do r=$(hook --es test_p508p set:forms=$n); p508p "$n forms can be picked" "$(val "$r" FORMS)" "$n"; done
# Demo recordings (bigger, sharper screen; reset afterwards), printed into the log as base64 ("=====MP4 <name>" … "=====END").
adb shell wm size 720x1440; adb shell wm density 300; sleep 3
rec_started=$(val "$(hook --es test_p508p get)" CLIPS_STARTED)
for combo in IDLE:0 WALK:1 SIGNATURE:3 JUMP:2 SLEEP:0 EVOLVE:0; do
  act=${combo%%:*}; fm=${combo##*:}; name="p508p-$(echo "$act-$fm" | tr 'A-Z' 'a-z')"
  if [ "$act" = EVOLVE ]; then hook --es test_p508p set:action=IDLE,form=0 > /dev/null; else hook --es test_p508p set:action=$act,form=$fm > /dev/null; fi
  hero_route 4
  evo_pid=""
  [ "$act" = EVOLVE ] && { (sleep 1; hook --es test_p508p evolve > /dev/null; sleep 3.6; hook --es test_p508p evolve > /dev/null; sleep 3.6; hook --es test_p508p evolve > /dev/null) & evo_pid=$!; }
  adb shell screenrecord --time-limit $([ "$act" = EVOLVE ] && echo 12 || echo 6) --bit-rate 2500000 /sdcard/p508p.mp4 > /dev/null 2>&1
  # Wait only for this helper: a bare `wait` would also wait for the log readers that run for the whole job.
  [ -n "$evo_pid" ] && wait "$evo_pid"
  if adb pull /sdcard/p508p.mp4 "smoke/$name.mp4" > /dev/null 2>&1; then
    echo "=====MP4 $name"; base64 -w 4000 "smoke/$name.mp4"; echo "=====END $name"
  else echo "P5-08p info: no recording for $combo"; fi
done
adb shell wm size reset; adb shell wm density reset; sleep 3
sleep 4; r=$(hook --es test_p508p get)
p508p "the recording started new evolve clips" "$([ "$(val "$r" CLIPS_STARTED)" -gt "${rec_started:-0}" ] && echo yes || echo "$rec_started -> $(val "$r" CLIPS_STARTED)")" "yes"
p508p "every evolve clip finished (none left running)" "$(val "$r" CLIPS_DONE):$(val "$r" CLIP_RUNNING)" "$(val "$r" CLIPS_STARTED):false"
check p508p-looks
# Motion Off: a still pose (no new frames beyond a redraw or two).
hook --es test_ui set:motion=OFF > /dev/null
hook --es test_p508p set:action=WALK,form=0 > /dev/null
z=$(val "$(hook --es test_p508p get)" FRAMES)
hero_route 6
a=$(hook --es test_p508p get); sleep 4; b=$(hook --es test_p508p get)
p508p "Motion Off: drawn after the screen opened" "$([ "$(val "$a" FRAMES)" -gt "$z" ] && echo yes || echo "before=$z after=$(val "$a" FRAMES)")" "yes"
p508p "Motion Off: the pose stays still" "$([ "$(val "$b" FRAMES)" -le $(( $(val "$a" FRAMES) + 3 )) ] && [ "$(val "$a" POSE)" = "$(val "$b" POSE)" ] && echo yes || echo "first=$a second=$b")" "yes"
hook --es test_ui set: > /dev/null
# Hidden: nothing is painted; then +1 with the companions on screen.
hook --es test_p508p set:on=0 > /dev/null; hero_route 4
a=$(val "$(hook --es test_p508p get)" FRAMES); s1=$(val "$(hook --es test_scene get)" FRAMES); sleep 3
b=$(val "$(hook --es test_p508p get)" FRAMES); s2=$(val "$(hook --es test_scene get)" FRAMES)
p508p "Hidden: the scene keeps drawing (control)" "$([ "${s2:-0}" -gt "${s1:-0}" ] && echo yes || echo "$s1 -> $s2")" "yes"
p508p "Hidden: no companion frames" "$b" "$a"
hook --es test_p508p set:on=1,action=IDLE > /dev/null; hero_route 4
# Off screen (another screen open): no companion frames (the scene's frame loop stops, D146).
timeout 60 adb shell am start -W -n $ACT --es open_route settings > /dev/null; sleep 4
a=$(val "$(hook --es test_p508p get)" FRAMES); sleep 3; b=$(val "$(hook --es test_p508p get)" FRAMES)
p508p "off screen: no companion frames" "$([ "$b" -le $(( a + 1 )) ] && echo yes || echo "$a -> $b")" "yes"
hero_route 4
r=$(hook --es test_plus_one 1)
p508p "core: +1 with the companions on screen" "$(val "$r" PLUS)" "ok"
hook --es test_scene set:style=CINEMATIC,sky=now > /dev/null
for k in animator_duration_scale transition_animation_scale window_animation_scale; do adb shell settings put global $k 0; done
check p508p
echo "P5-08p device checks failed: $p508p_fail"
crashes=$((crashes + p508p_fail))

fi
