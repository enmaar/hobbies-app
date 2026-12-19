# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "P6-12"; then
step "P6-12 battery mode of the living scenes (D711): follows Android's battery saver, half the frames, fewer particles; no frames in the background"
# Battery saver is forced through the Hobbies Test hook (in memory, never stored); Android's real switch is checked once
# with `cmd power set-mode` on an "unplugged" emulator. Checks: the village loop runs at 30 fps normally and at 15 with
# battery saver (still moving, about half the tick rate), fewer particles and no light dots, the hero scene follows too,
# the app in the background draws far fewer village frames than a foreground control window, "auto" follows Android.
p612_fail=0
p612() { if [ "$2" = "$3" ]; then echo "P6-12 ok: $1"; else echo "P6-12 FAILED: $1 (got '$2', expected '$3')"; p612_fail=$((p612_fail + 1)); fi; }
# Ticks per 10 s between two readings (UPTIME_MS from the same hook), so unequal hook times don't matter.
rate10() { awk -v t1="$1" -v t2="$2" -v u1="$3" -v u2="$4" 'BEGIN{ d = u2 - u1; if (d <= 0) print 0; else printf "%d", (t2 - t1) * 10000 / d }'; }
for k in animator_duration_scale transition_animation_scale window_animation_scale; do adb shell settings put global $k 1; done
hook --es test_ui set: > /dev/null
hook --es test_p612 set:saver=off > /dev/null
timeout 60 adb shell am start -W -n $ACT --es open_route world > /dev/null; sleep 6
hook --es test_p605 set:mode=MAP,crowd=0,motion=FULL,sky=dusk,facts=save,query= > /dev/null; sleep 4
# Normal: read each answer before the next hook runs (gotcha: later hooks overwrite $r).
r=$(hook --es test_p612 get); a=$(val "$r" LOOP_TICKS); ua=$(val "$r" UPTIME_MS); p_off=$(val "$r" WORLD_PARTICLES); fps_off=$(val "$r" WORLD_FPS)
sleep 5; r=$(hook --es test_p612 get); b=$(val "$r" LOOP_TICKS); ub=$(val "$r" UPTIME_MS)
r_off=$(rate10 "$a" "$b" "$ua" "$ub")
p612 "battery saver off: the village runs at 30 fps" "$fps_off" "30"
# Battery saver on (forced, in memory).
hook --es test_p612 set:saver=on > /dev/null; sleep 2
r=$(hook --es test_p612 get); a=$(val "$r" LOOP_TICKS); ua=$(val "$r" UPTIME_MS); p_on=$(val "$r" WORLD_PARTICLES); bokeh_on=$(val "$r" WORLD_BOKEH)
p612 "battery saver on: the hook sees it and the village runs at 15 fps" "$(val "$r" SAVER)/$(val "$r" WORLD_FPS)" "true/15"
sleep 5; r=$(hook --es test_p612 get); b=$(val "$r" LOOP_TICKS); ub=$(val "$r" UPTIME_MS)
r_on=$(rate10 "$a" "$b" "$ua" "$ub")
echo "P6-12 info: village loop ticks per 10 s: $r_off normal, $r_on battery saver; particles $p_off -> $p_on, light dots on saver $bokeh_on"
# 15 fps caps at 150 per 10 s; the emulator may not reach 30 fps normally, so compare with the cap and with normal.
p612 "battery saver: still moving, at most the 15 fps cap and below normal ($r_off -> $r_on)" "$([ "$r_on" -gt 40 ] && [ "$r_on" -le 165 ] && [ "$r_on" -lt "$r_off" ] && echo yes || echo no)" "yes"
p612 "battery saver: fewer particles, no light dots" "$([ "$p_on" -lt "$p_off" ] && echo fewer)/$bokeh_on" "fewer/0"
# Background vs a foreground control window with the same hook pattern: the hook brings the app back for a few seconds
# before it reads, so the background window may hold some ticks, but far fewer than the control window.
r=$(hook --es test_p612 get); a=$(val "$r" LOOP_TICKS)
sleep 6; r=$(hook --es test_p612 get); b=$(val "$r" LOOP_TICKS); n_ctl=$(( b - a ))
r=$(hook --es test_p612 get); a=$(val "$r" LOOP_TICKS)
adb shell input keyevent KEYCODE_HOME; sleep 6
r=$(hook --es test_p612 get); b=$(val "$r" LOOP_TICKS); n_bg=$(( b - a ))
echo "P6-12 info: village ticks over the same hook pattern: $n_ctl on screen, $n_bg with 6 s in the background"
p612 "in the background the village loop does not run ($n_ctl -> $n_bg)" "$([ $(( n_bg * 100 )) -le $(( n_ctl * 65 )) ] && echo yes || echo no)" "yes"
# The hero scene follows the same switch.
hook --es test_create_hero MONK > /dev/null
timeout 60 adb shell am start -W -n $ACT --es open_route hero > /dev/null; sleep 6
r=$(hook --es test_p612 get); p612 "battery saver: the hero scene runs at 15 fps too" "$(val "$r" HERO_FPS)" "15"
hook --es test_p612 set:saver=off > /dev/null; sleep 2; r=$(hook --es test_p612 get)
p612 "battery saver off again: the hero scene is back at 30 fps" "$(val "$r" HERO_FPS)" "30"
# "auto" follows Android's real switch (PowerManager). Android refuses battery saver while plugged in, so the emulator
# is "unplugged" for this check and reset afterwards.
r=$(hook --es test_p612 set:saver=auto); p612 "auto: back to Android's switch (off on the emulator)" "$(val "$r" FORCED)/$(val "$r" SYSTEM)/$(val "$r" SAVER)" "auto/false/false"
adb shell dumpsys battery unplug > /dev/null 2>&1
if adb shell cmd power set-mode 1 > /dev/null 2>&1; then
  sleep 2; r=$(hook --es test_p612 get)
  p612 "Android's battery saver on: the app follows it" "$(val "$r" SYSTEM)/$(val "$r" SAVER)" "true/true"
  adb shell cmd power set-mode 0 > /dev/null 2>&1; sleep 2; r=$(hook --es test_p612 get)
  p612 "Android's battery saver off again" "$(val "$r" SYSTEM)/$(val "$r" SAVER)" "false/false"
else
  echo "P6-12 info: 'cmd power set-mode' is not available on this emulator; the system switch is checked by the hook's SYSTEM line only"
fi
adb shell cmd power set-mode 0 > /dev/null 2>&1; adb shell dumpsys battery reset > /dev/null 2>&1
# P6-12b speed info (plan AC 2, G18): cold start to the first screen and one +1 (the +1 button's path) with its reward
# round. Info lines only: an emulator is no fair stopwatch, and the owner approves the G18 thresholds (prep §5 item 1);
# the same lines in the Phase 5 / Phase 7 runs give the comparison.
cold=""
for i in 1 2 3; do
  adb shell am force-stop $PKG; sleep 2
  cold="$cold $(timeout 60 adb shell am start -W -n $ACT | tr -d '\r' | grep -E '^TotalTime' | cut -d' ' -f2)"
  sleep 6
done
plus=""; round=""
for i in 1 2 3; do r=$(hook --es test_p612 plus); plus="$plus $(val "$r" PLUS_MS)"; round="$round $(val "$r" ROUND_MS)"; p612 "speed: the timed +1 ($i) is saved" "$(val "$r" PLUS)" "ok"; done
echo "P6-12 info: SPEED cold start TotalTime ms:$cold; +1 saved ms:$plus; reward round ms:$round"
# Phase 6 audit F02: a deleted title's media records (list, cards, entitlements) never pass to a new title after a
# restore on a fresh phone (no number floors, no title counter).
r=$(hook --es test_p6f02 run); echo "$r" | grep -E "^F02_"
p612 "F02: the deleted title had a list and earned cards, which the old claim rule misses" "$(val "$r" F02_EARNED)/$(val "$r" F02_OLD_RULE_MISSES)/$(val "$r" F02_FLOORS_CLEARED)" "true/true/true"
p612 "F02 failing-first: with the old floor rule the next new title gets an already used number (at or below the deleted one)" "$(val "$r" F02_OLD_RULE_REUSES)" "true"
p612 "F02: fresh restore raises the title floor past the deleted title" "$(val "$r" F02_RESTORE)/$(val "$r" F02_FLOOR_SET)" "Restored/true"
p612 "F02: a new title gets a new number and inherits nothing; original save back" "$(val "$r" F02_NEW_ABOVE)/$(val "$r" F02_NO_INHERIT)/$(val "$r" F02_BACK)" "true/true/Restored"
# Leave the emulator as later sections expect it.
hook --es test_p605 set:motion=auto,sky=now > /dev/null
timeout 60 adb shell am start -W -n $ACT --es open_route settings > /dev/null; sleep 3
check p612
for k in animator_duration_scale transition_animation_scale window_animation_scale; do adb shell settings put global $k 0; done
echo "P6-12 device checks failed: $p612_fail"
crashes=$((crashes + p612_fail))
fi
