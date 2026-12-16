# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "P7-09"; then
step "P7-09 save-free hardening (shortcut token, +1 path, gym battery), Hobbies Test only"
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
hook --es test_p709 reset > /dev/null
check p709
echo "P7-09 device checks failed: $p709_fail"
crashes=$((crashes + p709_fail))
fi
