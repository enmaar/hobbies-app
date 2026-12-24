# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "QUIET"; then
step "QUIET \"Still into it?\" (D980-D983): a long-quiet pick is asked about once on Home; Swap keeps its progress"
# Hobbies Test only, made-up titles (test_quiet). Noon test clock, so the check runs at any CI hour.
qt_fail=0
qt() { if [ "$2" = "$3" ]; then echo "OK: $1"; else echo "FAILED: $1 (got '$2', expected '$3')"; qt_fail=$((qt_fail + 1)); fi; }
qt_has() { if grep -q -- "$2" "smoke/$3-ui.xml"; then echo "OK: $1"; else echo "FAILED: $1 (not on screen: $2)"; qt_fail=$((qt_fail + 1)); fi; }
qt_not() { if grep -q -- "$2" "smoke/$3-ui.xml"; then echo "FAILED: $1 (still on screen: $2)"; qt_fail=$((qt_fail + 1)); else echo "OK: $1"; fi; }
qt_open() { timeout 60 adb shell am start -W -n $ACT --es open_route "$1" > /dev/null; sleep "${2:-3}"; }
qt_tap() { local b; b=$(grep -o "$2[^>]*bounds=\"[^\"]*\"" "smoke/$1-ui.xml" | head -1 | grep -o 'bounds="[^"]*"' | grep -o '[0-9]\+' | tr '\n' ' '); [ -z "$b" ] && return 1; set -- $b; adb shell input tap $(( ($1 + $3) / 2 )) $(( ($2 + $4) / 2 )); }
# The app is stopped first, so planting (noon test clock, the question switched on) happens in the process that then
# opens Home: the question comes a moment after Home first shows (an open_route into a running app leaves its screen).
adb shell am force-stop $PKG; sleep 1
r=$(hook --es test_quiet plant)
plant=$(echo "$r" | grep '^PLANT=' | cut -d= -f2); ask=$(echo "$r" | grep '^ASK=' | cut -d= -f2-)
qt "made-up titles planted" "$plant" "ok"
qt "the check picks the long-quiet title" "$ask" "Quiet test manga"
# D968: hook() opens Home before its broadcast, so Home's own check can run before the plant once start-up is quick:
# leave Home for the Library and go Back to it, so the check runs again on the planted titles ("home" is not an open_route).
qt_open library 2; adb shell input keyevent KEYCODE_BACK; sleep 7; dump_ui "qt-ask" > /dev/null
r=$(hook --es test_quiet state); echo "$r" | grep -E '^(LAST_CHECK|DRIVING)='
grep -q 'Still into' smoke/qt-ask-ui.xml || { echo "On screen:"; grep -o 'text="[^"]\+"' smoke/qt-ask-ui.xml | head -25; }
qt_has "the question names the title" 'Still into Quiet test manga?"' "qt-ask"
qt_has "Keep it" 'text="Keep it"' "qt-ask"
qt_has "Swap names the first Up next title" 'text="Swap for Quiet test next"' "qt-ask"
qt_has "Rest it in Someday" 'text="Rest it in Someday"' "qt-ask"
if qt_tap "qt-ask" 'text="Swap for Quiet test next"'; then sleep 3; else echo "FAILED: no Swap button to tap"; qt_fail=$((qt_fail + 1)); fi
r=$(hook --es test_quiet state)
qt "after Swap the Up next title is the pick" "$(echo "$r" | grep '^PICK=' | cut -d= -f2-)" "Quiet test next"
qt "the old pick waits in Up next" "$(echo "$r" | grep '^OLD=' | cut -d= -f2)" "UP_NEXT"
qt "at the end of Up next" "$(echo "$r" | grep '^OLD_LAST=' | cut -d= -f2)" "yes"
qt "its progress is kept" "$(echo "$r" | grep '^CHAPTER=' | cut -d= -f2)" "12"
# Asked once a day: Home again shows no question.
adb shell am force-stop $PKG; qt_open home 7; dump_ui "qt-again" > /dev/null
qt_not "no second question the same day" 'Still into' "qt-again"
dump_ui "qt-end" > /dev/null; grep -q 'Still into' smoke/qt-end-ui.xml && { adb shell input keyevent 4; sleep 1; }
qt "the app is still running" "$([ -n "$(timeout 15 adb shell pidof $PKG | tr -d '\r')" ] && echo yes || echo no)" "yes"
r=$(hook --es test_quiet clean); echo "$r" | head -1
echo "QUIET device checks failed: $qt_fail"
crashes=$((crashes + qt_fail))
fi
