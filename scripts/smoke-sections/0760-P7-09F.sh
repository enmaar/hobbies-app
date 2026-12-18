# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "P7-09F"; then
step "P7-09F rest of the security pass (lock-screen form of notifications, widget set-up check), Hobbies Test only"
# D717 (owner card "Follow phone setting"): a made-up notification is held by Android as private, with a neutral public
# version that names nothing (what a phone set to hide sensitive content shows). D718: the "One moment" set-up screen,
# started the way another app could (adb, a made-up widget number), closes at once and saves nothing.
# The tile's locked line and the "every notify() passes lockSafe" rule are unit-tested (P709fLockScreenTest).
p709f_fail=0
p709f() { if [ "$2" = "$3" ]; then echo "P7-09F ok: $1"; else echo "P7-09F FAILED: $1 (got '$2', expected '$3')"; p709f_fail=$((p709f_fail + 1)); fi; }
timeout 20 adb shell pm grant $PKG android.permission.POST_NOTIFICATIONS > /dev/null 2>&1
timeout 60 adb shell am start -W -n $ACT > /dev/null; sleep 3
r=$(hook --es test_p709 lock)
p709f "the made-up notification was posted" "$(val "$r" LOCK_POSTED)" "yes"
p709f "it is private on the lock screen" "$(val "$r" LOCK_VIS)" "private"
p709f "its lock-screen form says only Hobbies" "$(val "$r" LOCK_PUBLIC_TITLE)" "Hobbies"
p709f "its lock-screen form names nothing" "$(val "$r" LOCK_PUBLIC_LEAKS)" "false"
a=$(timeout 20 adb shell am start -W -n $PKG/com.hobbies.tracker.widget.MomentWidgetConfigActivity --ei appWidgetId 987654 2>&1); sleep 3
p709f "the outside start really reached the set-up screen" "$(echo "$a" | grep -ciE 'Error|does not exist|not found|Permission Denial')" "0"
resumed=$(timeout 20 adb shell dumpsys activity activities 2>/dev/null | grep -E 'mResumedActivity|topResumedActivity')
# Review F3: the resumed-activity line must exist (a renamed field would otherwise pass the check below for nothing).
p709f "Android names the resumed screen" "$([ -n "$resumed" ] && echo yes || echo no)" "yes"
p709f "the set-up screen closed itself for a made-up widget" "$(printf '%s\n' "$resumed" | grep -c MomentWidgetConfigActivity)" "0"
timeout 60 adb shell am start -W -n $ACT > /dev/null; sleep 3
check p709f
echo "P7-09F device checks failed: $p709f_fail"
crashes=$((crashes + p709f_fail))
fi
