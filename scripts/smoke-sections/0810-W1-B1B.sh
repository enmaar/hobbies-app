# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "W1-B1B"; then
step "W1-B1B Phase 8 B1b Home (owner card 2026-12-21): the resting dock carries the focus title's +1 and timer; never zero, never two"
# Look only: the checks read layout dumps; nothing is saved by them (the bar choices are phone-only and restored).
# 1. Default: one "Start a session timer" and the focus title's +1 once; the +1 is the dock's. Since D970 a Mihon title's
#    dock opens Mihon (its big button) and its focus panel keeps the timer.
# 2. Bar off on Home, one line, Hide for today: the dock steps aside and the focus panel has its own +1 and timer.
bb_fail=0
bb() { if [ "$2" = "$3" ]; then echo "OK: $1"; else echo "FAILED: $1 (got '$2', expected '$3')"; bb_fail=$((bb_fail + 1)); fi; }
bb_top() { grep -oE "$2[^>]*bounds=\"[^\"]*\"" "smoke/$1" | head -1 | grep -o 'bounds="\[[0-9]*,[0-9]*\]' | grep -o '[0-9]*\]$' | tr -d ']'; }
bb_home() { adb shell am force-stop $PKG; timeout 60 adb shell am start -W -n $ACT > /dev/null; sleep 7; dump_ui "$1" > /dev/null; }
r=$(hook --es test_p8home wyrm); echo "$r" | head -2
T="P8 Sanctuary manga"
hook --es test_ui set: > /dev/null
# The focus is Home's top moment: pin Quick moments on top, so Smart order can't put Bedtime first at night (restored below).
hook --es test_ui "'set:homeOrder=PINNED,momentOrder=QUICK|CAR|KOBO|DECK|BIG_SCREEN|BEDTIME'" > /dev/null
hook --es test_bar set: > /dev/null
bb_home b1b-dock
bb "default: one timer start on screen" "$(grep -c 'content-desc="Start a session timer' smoke/b1b-dock-ui.xml)" "1"
bb "default: the focus title's +1 once" "$(grep -cF "content-desc=\"Add 1 chapter to $T\"" smoke/b1b-dock-ui.xml)" "1"
more_t=$(bb_top b1b-dock-ui.xml 'content-desc="Continue bar options"')
plus_t=$(bb_top b1b-dock-ui.xml "content-desc=\"Add 1 chapter to $T\"")
echo "dock menu top $more_t, +1 top $plus_t"
bb "default: the +1 is the dock's (same row as its menu)" "$([ -n "$more_t" ] && [ -n "$plus_t" ] && [ $((plus_t - more_t)) -le 40 ] && [ $((more_t - plus_t)) -le 40 ] && echo yes || echo no)" "yes"
bb "default: the dock opens Mihon for its title (D970; the panel keeps the timer)" "$(grep -cF "content-desc=\"Open Mihon for $T." smoke/b1b-dock-ui.xml)" "1"
adb exec-out screencap -p > smoke/b1b-dock.png
for c in "onHome=false" "small=true" "hiddenOn=today"; do
  hook --es test_bar "set:$c" > /dev/null
  bb_home b1b-off
  bb "$c: one timer start (the panel's)" "$(grep -c 'content-desc="Start a session timer"' smoke/b1b-off-ui.xml)" "1"
  bb "$c: the focus title's +1 once (the panel's)" "$(grep -cF "content-desc=\"Add 1 chapter to $T\"" smoke/b1b-off-ui.xml)" "1"
  hook --es test_bar set: > /dev/null
done
hook --es test_ui set: > /dev/null
r=$(hook --es test_p8home clean); echo "$r" | head -1
check b1b-dock
echo "W1-B1B device checks failed: $bb_fail"
crashes=$((crashes + bb_fail))
fi
