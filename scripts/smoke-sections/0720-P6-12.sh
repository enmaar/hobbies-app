# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "P6-12"; then
step "P6-12 battery mode of the living scenes (D701): follows Android's battery saver, half the frames, fewer particles; no frames in the background"
# Battery saver is forced through the Hobbies Test hook (in memory, never stored); the real switch is read through
# PowerManager and checked once with `cmd power set-mode`. Checks: the village loop runs at 30 fps normally and at 15
# with battery saver (still moving), fewer particles and no light dots, the hero scene follows too, the app in the
# background draws no village frames, and "auto" goes back to Android's switch.
p612_fail=0
p612() { if [ "$2" = "$3" ]; then echo "P6-12 ok: $1"; else echo "P6-12 FAILED: $1 (got '$2', expected '$3')"; p612_fail=$((p612_fail + 1)); fi; }
for k in animator_duration_scale transition_animation_scale window_animation_scale; do adb shell settings put global $k 1; done
hook --es test_ui set: > /dev/null
hook --es test_p612 set:saver=off > /dev/null
timeout 60 adb shell am start -W -n $ACT --es open_route world > /dev/null; sleep 6
hook --es test_p605 set:mode=MAP,crowd=0,motion=FULL,sky=dusk,facts=save,query= > /dev/null; sleep 4
# Ticks over a fixed 5 s, read before the next hook runs (gotcha: later hooks overwrite $r).
r=$(hook --es test_p612 get); a=$(val "$r" LOOP_TICKS); p_off=$(val "$r" WORLD_PARTICLES); fps_off=$(val "$r" WORLD_FPS)
sleep 5; r=$(hook --es test_p612 get); b=$(val "$r" LOOP_TICKS)
n_off=$(( b - a ))
p612 "battery saver off: the village runs at 30 fps" "$fps_off" "30"
r=$(hook --es test_p612 set:saver=on); sleep 2
r=$(hook --es test_p612 get); a=$(val "$r" LOOP_TICKS); p_on=$(val "$r" WORLD_PARTICLES); bokeh_on=$(val "$r" WORLD_BOKEH)
p612 "battery saver on: the hook sees it and the village runs at 15 fps" "$(val "$r" SAVER)/$(val "$r" WORLD_FPS)" "true/15"
sleep 5; r=$(hook --es test_p612 get); b=$(val "$r" LOOP_TICKS)
n_on=$(( b - a ))
echo "P6-12 info: village loop ticks per ~7.6 s: $n_off normal, $n_on battery saver; particles $p_off -> $p_on, light dots on saver $bokeh_on"
p612 "battery saver: about half the frames, still moving ($n_off -> $n_on)" "$([ "$n_on" -gt 20 ] && [ $(( n_on * 100 )) -le $(( n_off * 70 )) ] && echo yes || echo no)" "yes"
p612 "battery saver: fewer particles, no light dots" "$([ "$p_on" -lt "$p_off" ] && echo fewer)/$bokeh_on" "fewer/0"
# The app in the background: the village draws nothing (Compose pauses its frame clock). The hook brings the app back
# for ~3 s before it reads, so at 15 fps a running loop would show ~110 ticks over the 6 s away; allow the ~3 s back.
r=$(hook --es test_p612 get); a=$(val "$r" LOOP_TICKS)
adb shell input keyevent KEYCODE_HOME; sleep 6
r=$(hook --es test_p612 get); b=$(val "$r" LOOP_TICKS)
echo "P6-12 info: ticks across 6 s in the background (+ the hook's return): $(( b - a ))"
p612 "in the background the village loop does not run" "$([ $(( b - a )) -le 60 ] && echo yes || echo "$(( b - a )) ticks")" "yes"
# The hero scene follows the same switch.
hook --es test_create_hero MONK > /dev/null
timeout 60 adb shell am start -W -n $ACT --es open_route hero > /dev/null; sleep 6
r=$(hook --es test_p612 get); p612 "battery saver: the hero scene runs at 15 fps too" "$(val "$r" HERO_FPS)" "15"
r=$(hook --es test_p612 set:saver=off); sleep 2; r=$(hook --es test_p612 get)
p612 "battery saver off again: the hero scene is back at 30 fps" "$(val "$r" HERO_FPS)" "30"
# "auto" follows Android's real switch (PowerManager), checked once with the system battery saver on and off.
r=$(hook --es test_p612 set:saver=auto); p612 "auto: back to Android's switch (off on the emulator)" "$(val "$r" FORCED)/$(val "$r" SYSTEM)/$(val "$r" SAVER)" "auto/false/false"
if adb shell cmd power set-mode 1 > /dev/null 2>&1; then
  sleep 2; r=$(hook --es test_p612 get)
  p612 "Android's battery saver on: the app follows it" "$(val "$r" SYSTEM)/$(val "$r" SAVER)" "true/true"
  adb shell cmd power set-mode 0 > /dev/null 2>&1; sleep 2; r=$(hook --es test_p612 get)
  p612 "Android's battery saver off again" "$(val "$r" SYSTEM)/$(val "$r" SAVER)" "false/false"
else
  echo "P6-12 info: 'cmd power set-mode' is not available on this emulator; the system switch is checked by the hook's SYSTEM line only"
fi
hook --es test_p612 set:saver=auto > /dev/null
timeout 60 adb shell am start -W -n $ACT --es open_route settings > /dev/null; sleep 3
check p612
echo "P6-12 device checks failed: $p612_fail"
crashes=$((crashes + p612_fail))
fi
