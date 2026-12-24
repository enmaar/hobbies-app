# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "MYTHIC-DONE"; then
step "MYTHIC-DONE the done card at the end of a timed session (D990-D993), in each skin"
# Hobbies Test only, made-up titles (test_p8home). The name contains MYTHIC, so the run uses the swangle emulator of the
# other skin sections. The skin is put back to the current look at the end.
dc_fail=0
dc() { if [ "$2" = "$3" ]; then echo "OK: $1"; else echo "FAILED: $1 (got '$2', expected '$3')"; dc_fail=$((dc_fail + 1)); fi; }
dc_has() { if grep -q -- "$2" "smoke/$3-ui.xml"; then echo "OK: $1"; else echo "FAILED: $1 (not on screen: $2)"; dc_fail=$((dc_fail + 1)); fi; }
dc_not() { if grep -q -- "$2" "smoke/$3-ui.xml"; then echo "FAILED: $1 (on screen: $2)"; dc_fail=$((dc_fail + 1)); else echo "OK: $1"; fi; }
dc_alive() { [ -n "$(timeout 15 adb shell pidof $PKG | tr -d '\r')" ] && echo yes || echo no; }
dc_val() { echo "$1" | grep "^$2=" | head -1 | cut -d= -f2-; }
dc_bounds() { grep -o "$2[^>]*bounds=\"[^\"]*\"" "smoke/$1-ui.xml" | head -1 | grep -o 'bounds="[^"]*"' | grep -o '[0-9]\+' | tr '\n' ' '; }
dc_tap() { local b; b=$(dc_bounds "$1" "$2"); [ -z "$b" ] && return 1; set -- $b; adb shell input tap $(( ($1 + $3) / 2 )) $(( ($2 + $4) / 2 )); }
# The CI emulator starts with every animation scale at 0 (Android then ends each animation at once and the card would be
# still): on for this section, back to 0 at the end (like P6-03). Force-stopped below, so the app reads the new scales.
for k in animator_duration_scale transition_animation_scale window_animation_scale; do adb shell settings put global $k 1; done
r=$(hook --es test_create_hero KNIGHT); echo "$r" | head -1
r=$(hook --es test_p8home wyrm); echo "$r" | head -2
for s in ARENA ARCHIPELAGO ORBIT; do
  hook --es test_skin "set:$s" > /dev/null
  adb shell am force-stop $PKG; timeout 60 adb shell am start -W -n $ACT > /dev/null; sleep 7
  # 1. The full card with a find: Skip while it plays, then the finished card with the two buttons.
  r=$(hook --es test_donecard sample:FULL:found)
  dc "$s full: the card is open" "$(dc_val "$r" OPEN)" "yes"
  dc "$s full: a find plays the victory moment (rare find)" "$(dc_val "$r" ACTION)" "VICTORY"
  dc "$s full: XP, gold, the find and the streak, in that order" "$(dc_val "$r" LINES)" "xp+gold+found+streak"
  sleep 6; dump_ui "dc-$s-full" > /dev/null
  dc "$s full: the app is still running" "$(dc_alive)" "yes"
  dc_has "$s full: what you did" 'text="WHAT YOU DID"' "dc-$s-full"
  dc_has "$s full: the XP line counted to the end" 'text="+120 XP"' "dc-$s-full"
  dc_has "$s full: the find" 'text="Test card"' "dc-$s-full"
  dc_has "$s full: Done for now" 'text="Done for now"' "dc-$s-full"
  dc_has "$s full: One more" 'text="One more"' "dc-$s-full"
  dc_not "$s full: Skip is gone once the card rests" 'text="Skip ›"' "dc-$s-full"
  adb exec-out screencap -p > "smoke/dc-$s-full.png"
  r=$(hook --es test_donecard state); dc "$s full: resting" "$(dc_val "$r" PHASE)" "rest"
  if dc_tap "dc-$s-full" 'text="Done for now"'; then sleep 2; r=$(hook --es test_donecard state); dc "$s full: Done for now closes it" "$(dc_val "$r" OPEN)" "no"
  else echo "FAILED: $s full: no Done for now button"; dc_fail=$((dc_fail + 1)); fi
  # 2. Skip: a tap during the show jumps to the finished card (it stays open until Done).
  # The show runs 10x slower here (34 s), so the tap surely lands during it (no race with the hook's own start-up).
  W=$(adb shell wm size | grep -o '[0-9]*x[0-9]*' | tail -1 | cut -dx -f1)
  hook --es test_donecard slow:10 > /dev/null
  r=$(hook --es test_donecard sample:FULL)
  dc "$s skip: playing before the tap" "$(dc_val "$r" PHASE)" "show"
  skips0=$(dc_val "$r" SKIPS)
  adb shell input tap $((W / 2)) 300; sleep 1
  r=$(hook --es test_donecard state)
  dc "$s skip: still open after the tap" "$(dc_val "$r" OPEN)" "yes"
  dc "$s skip: resting after the tap" "$(dc_val "$r" PHASE)" "rest"
  [ "$(dc_val "$r" SKIPS)" -gt "${skips0:-0}" ] && echo "OK: $s skip: counted" || { echo "FAILED: $s skip: not counted"; dc_fail=$((dc_fail + 1)); }
  hook --es test_donecard slow:1 > /dev/null
  adb shell input keyevent 4; sleep 1; r=$(hook --es test_donecard state); dc "$s skip: Back closes the resting card" "$(dc_val "$r" OPEN)" "no"
  # 3. Night: the calm card, one button, no One more.
  r=$(hook --es test_donecard sample:CALM); sleep 5; dump_ui "dc-$s-calm" > /dev/null
  dc_has "$s night: saved for tonight" 'text="SAVED FOR TONIGHT"' "dc-$s-calm"
  dc_has "$s night: Good night" 'text="Good night"' "dc-$s-calm"
  dc_not "$s night: no One more at night" 'text="One more"' "dc-$s-calm"
  adb exec-out screencap -p > "smoke/dc-$s-calm.png"
  hook --es test_donecard close > /dev/null
done
# 4. One more: the button starts a new timer on the same title (on the app's own scope, so it survives the card closing).
r=$(hook --es test_skin untimer)
r=$(hook --es test_donecard sample:FULL); om0=$(dc_val "$r" ONEMORE); sleep 6; dump_ui "dc-onemore" > /dev/null
if dc_tap "dc-onemore" 'text="One more"'; then
  sleep 3; r=$(hook --es test_donecard state)
  dc "one more: the card closes" "$(dc_val "$r" OPEN)" "no"
  [ "$(dc_val "$r" ONEMORE)" -gt "${om0:-0}" ] && echo "OK: one more: counted" || { echo "FAILED: one more: not counted"; dc_fail=$((dc_fail + 1)); }
  r=$(hook --es test_skin snap)
  [ -n "$(dc_val "$r" TIMER)" ] && [ "$(dc_val "$r" TIMER)" != "none" ] && echo "OK: one more: a timer runs ($(dc_val "$r" TIMER))" || { echo "FAILED: one more: no timer (TIMER=$(dc_val "$r" TIMER))"; dc_fail=$((dc_fail + 1)); }
else echo "FAILED: one more: no One more button"; dc_fail=$((dc_fail + 1)); hook --es test_skin timer > /dev/null; fi
# 5. The real Save: that running timer, saved through the card's own path; nothing pops up in the car
#    (not testable without a drive: the rule is unit-tested), otherwise the card opens with the saved minutes.
r=$(hook --es test_donecard stop)
dc "real save: saved (1 minute at least)" "$(dc_val "$r" SAVED)" "1"
dc "real save: the card opened" "$(dc_val "$r" OPEN)" "yes"
case "$(dc_val "$r" MODE)" in FULL|CALM|STILL) echo "OK: real save: mode $(dc_val "$r" MODE)";; *) echo "FAILED: real save: mode '$(dc_val "$r" MODE)'"; dc_fail=$((dc_fail + 1));; esac
r=$(hook --es test_skin snap); dc "real save: the timer is cleared" "$(dc_val "$r" TIMER)" "none"
hook --es test_donecard close > /dev/null
dc "the app is still running at the end" "$(dc_alive)" "yes"
hook --es test_skin "set:CLASSIC" > /dev/null
for k in animator_duration_scale transition_animation_scale window_animation_scale; do adb shell settings put global $k 0; done
r=$(hook --es test_p8home clean); echo "$r" | head -1
echo "MYTHIC-DONE device checks failed: $dc_fail"
crashes=$((crashes + dc_fail))
fi
