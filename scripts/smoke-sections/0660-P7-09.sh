# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "P7-09"; then
step "P7-09 save-free hardening (shortcut token, +1 path, gym battery, private screens), Hobbies Test only"
# S-2: the invisible shortcut screen only acts for this install's own shortcuts (a random token, never printed). A start
# without it, from inside the app or from adb (a real outside caller), adds nothing; the app's own shortcut still adds one.
# S-3: the boot receiver ignores a broadcast with another action (no crash). A made-up manga only; titles never printed.
p709_fail=0
p709() { if [ "$2" = "$3" ]; then echo "P7-09 ok: $1"; else echo "P7-09 FAILED: $1 (got '$2', expected '$3')"; p709_fail=$((p709_fail + 1)); fi; }
r=$(hook --es test_p709 "reset,add"); p709 "a made-up quick pick" "$(val "$r" ADD)" "ok"
r=$(hook --es test_p709 "own"); p709 "the app's own +1 shortcut still adds one" "$(val "$r" OWN_LOGS)" "1"
r=$(hook --es test_p709 "foreign"); p709 "a shortcut start without the token adds nothing" "$(val "$r" FOREIGN_LOGS)" "0"
before=$(val "$(hook --es test_p709 count)" LOGS)
a=$(timeout 20 adb shell am start -n $PKG/com.hobbies.tracker.system.QuickActionActivity -a com.hobbies.tracker.QUICK_PLUS --es moment QUICK 2>&1); sleep 5
p709 "the outside start really reached the shortcut screen" "$(echo "$a" | grep -ciE 'Error|does not exist|not found')" "0"
r=$(hook --es test_p709 count); p709 "an outside caller (adb) gets no +1" "$(val "$r" LOGS)" "$before"
timeout 20 adb shell am broadcast -n $PKG/com.hobbies.tracker.system.BootReceiver -a com.hobbies.tracker.test.NOT_A_BOOT > /dev/null 2>&1; sleep 2
# Home with the new +1 buttons (48 dp, TalkBack labels) renders.
timeout 60 adb shell am start -W -n $ACT > /dev/null; sleep 5
# PRIV-4: the private Habits screen and the Habits settings page block screenshots and the Recents preview (FLAG_SECURE,
# read from the window manager); leaving them for the Library clears it again (the flag is counted, so it is not left behind).
p709sec() { timeout 20 adb shell dumpsys window windows 2>/dev/null | awk -v p="$PKG/" '/Window #/{inw=index($0,p)>0} inw && /fl=/' | grep -cw SECURE; }
p709on() { [ "$(p709sec)" -gt 0 ] && echo yes || echo no; }
# Each private page is opened from a non-private one, so a failed navigation can't pass on the flag of the page before.
timeout 60 adb shell am start -W -n $ACT --es open_route library > /dev/null; sleep 5
p709 "the Library is not hidden" "$(p709on)" "no"
timeout 60 adb shell am start -W -n $ACT --es open_route settings/habits > /dev/null; sleep 5
p709 "the Habits settings page hides from screenshots" "$(p709on)" "yes"
timeout 60 adb shell am start -W -n $ACT --es open_route library > /dev/null; sleep 5
p709 "the Library after it is not hidden again" "$(p709on)" "no"
timeout 60 adb shell am start -W -n $ACT --es open_route habits > /dev/null; sleep 5
p709 "the Habits screen hides from screenshots" "$(p709on)" "yes"
timeout 60 adb shell am start -W -n $ACT --es open_route library > /dev/null; sleep 5
p709 "the Library after the Habits screen is not hidden" "$(p709on)" "no"
# P7-09e (A11Y-11/5/6): Stats (heatmap and weekday column grow with the text) and the Library render at 2x text size
# without a crash (the crash check below reads the log); the text size is always set back to normal.
timeout 20 adb shell settings put system font_scale 2.0 > /dev/null 2>&1; sleep 2
timeout 60 adb shell am start -W -n $ACT --es open_route stats > /dev/null; sleep 5
timeout 60 adb shell am start -W -n $ACT --es open_route library > /dev/null; sleep 5
timeout 20 adb shell settings put system font_scale 1.0 > /dev/null 2>&1; sleep 2
p709 "the text size is back to normal" "$(timeout 20 adb shell settings get system font_scale | tr -d '\r')" "1.0"
hook --es test_p709 reset > /dev/null
check p709
echo "P7-09 device checks failed: $p709_fail"
crashes=$((crashes + p709_fail))
fi
