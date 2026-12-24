# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "TNUDGE"; then
step "TNUDGE forgotten timer (D984-D987): quiet \"Still playing?\" note, Still playing, and \"Save about X\" when stopping"
# Hobbies Test only, a made-up game (test_tnudge) with a timer started 5 hours ago.
tn_fail=0
tn() { if [ "$2" = "$3" ]; then echo "OK: $1"; else echo "FAILED: $1 (got '$2', expected '$3')"; tn_fail=$((tn_fail + 1)); fi; }
tn_has() { if grep -q -- "$2" "smoke/$3-ui.xml"; then echo "OK: $1"; else echo "FAILED: $1 (not on screen: $2)"; tn_fail=$((tn_fail + 1)); fi; }
tn_tap() { local b; b=$(grep -o "$2[^>]*bounds=\"[^\"]*\"" "smoke/$1-ui.xml" | head -1 | grep -o 'bounds="[^"]*"' | grep -o '[0-9]\+' | tr '\n' ' '); [ -z "$b" ] && return 1; set -- $b; adb shell input tap $(( ($1 + $3) / 2 )) $(( ($2 + $4) / 2 )); }
tn_v() { echo "$1" | grep "^$2=" | cut -d= -f2-; }
r=$(hook --es test_tnudge plant)
tn "made-up game with a 5-hour timer" "$(tn_v "$r" PLANT)" "ok"
tn "5 quiet hours need a check" "$(tn_v "$r" NEEDS_CHECK)" "true"
r=$(hook --es test_tnudge nudge)
tn "the timer note asks quietly" "$(tn_v "$r" NOTE)" "🎮 Still playing Nudge test game?"
r=$(hook --es test_tnudge sure)
tn "Still playing brings the normal note back" "$(tn_v "$r" NOTE)" "🎮 Nudge test game"
tn "after Still playing no check is needed" "$(tn_v "$r" NEEDS_CHECK)" "false"
tn "the tap is remembered" "$(tn_v "$r" SURE)" "true"
r=$(hook --es test_tnudge unsure)
tn "without the tap the check is back" "$(tn_v "$r" NEEDS_CHECK)" "true"
# Stopping from the app (the timer note's "check the time" link) asks first, with the "about" offer (no history: 2 h).
timeout 60 adb shell am start -W -n $ACT -a com.hobbies.tracker.TIMER_CHECK > /dev/null; sleep 3
for _ in 1 2 3 4 5; do dump_ui "tn-ask" > /dev/null; grep -q 'text="Did you forget the timer?"' smoke/tn-ask-ui.xml && break; sleep 2; done
tn_has "the question" 'text="Did you forget the timer?"' "tn-ask"
tn_has "save the measured time" 'text="Save 5h' "tn-ask"
tn_has "save about 2 h" 'text="Save about 2h"' "tn-ask"
if tn_tap "tn-ask" 'text="Save about 2h"'; then sleep 3; else echo "FAILED: no Save about button to tap"; tn_fail=$((tn_fail + 1)); fi
r=$(hook --es test_tnudge state)
tn "the timer stopped" "$(tn_v "$r" TIMER)" "none"
tn "2 hours were saved" "$(tn_v "$r" LAST_MINUTES)" "120"
tn "the app is still running" "$([ -n "$(timeout 15 adb shell pidof $PKG | tr -d '\r')" ] && echo yes || echo no)" "yes"
dump_ui "tn-end" > /dev/null; grep -q 'Did you forget' smoke/tn-end-ui.xml && { adb shell input keyevent 4; sleep 1; }
r=$(hook --es test_tnudge clean); echo "$r" | head -1
echo "TNUDGE device checks failed: $tn_fail"
crashes=$((crashes + tn_fail))
fi
