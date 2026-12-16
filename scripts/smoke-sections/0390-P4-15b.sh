# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "P4-15b"; then
step "P4-15b prayer reminders (D166), Hobbies Test only"
# A public sample place and a VIRTUAL clock (no waiting); the hook never prints settings, places, times or dates. Reminders
# go through the real alarm code, notification and private box: off by default and nothing scheduled in Hobbies Test
# without the 14-day test switch, one discreet reminder at the start of a switched-on prayer's time, none once marked,
# silent while driving, re-armed after a box restore, nothing after the test window ends, the kill switch cancels the real
# system alarm.
p415b_fail=0
p415b() { if [ "$2" = "$3" ]; then echo "P4-15b ok: $1"; else echo "P4-15b FAILED: $1 (got '$2', expected '$3')"; p415b_fail=$((p415b_fail + 1)); fi; }
adb shell pm grant $PKG android.permission.POST_NOTIFICATIONS 2>/dev/null
r=$(hook --es test_p412b "reset,on"); p415b "the private box is on" "$(val "$r" BOX_ON)" "true"
r=$(hook --es test_p415 "setup"); p415b "prayer tracking on (sample place)" "$(val "$r" PRAYER_ON)" "true"
r=$(hook --es test_p415b "realclock,rearm"); p415b "off by default: no reminder, nothing scheduled" "$(val "$r" REM_ON)/$(val "$r" ARMED)/$(val "$r" ALARM_REGISTERED)/$(val "$r" SHOWN)" "false/false/false/false"
r=$(hook --es test_p415b "clock:dhuhr:-60,driving:off,remind:dhuhr-maghrib,expect:dhuhr"); echo "$r" | grep -E "^(REMIND|CLOCK|REM_ON|TEST_WINDOW|ARMED)"
p415b "two reminders on: the 14-day test window opens, saving sets the alarm for the first one" "$(val "$r" REMIND)/$(val "$r" REM_ON)/$(val "$r" TEST_WINDOW)/$(val "$r" ARMED_MATCH)" "OK/true/true/true"
r=$(hook --es test_p415b "clock:dhuhr:1,fire,expect:maghrib"); echo "$r" | grep -E "^(FIRED|SHOWN|NEUTRAL|SECRET|LOCAL_ONLY|SILENT|ARMED)"
p415b "at the start of the time: one discreet reminder, then the next alarm" "$(val "$r" FIRED)/$(val "$r" SHOWN)/$(val "$r" NEUTRAL)/$(val "$r" ARMED_MATCH)" "true/true/true/true"
p415b "hidden on the lock screen and never mirrored to a watch" "$(val "$r" SECRET)/$(val "$r" LOCAL_ONLY)" "true/true"
p415b "daytime, not driving: with its normal sound" "$(val "$r" SILENT)" "false"
r=$(hook --es test_p415b "mark:dhuhr"); p415b "marking the prayer removes the shown reminder" "$(val "$r" MARK)/$(val "$r" SHOWN)" "OK/false"
r=$(hook --es test_p415b "clock:dhuhr:2,fire"); p415b "a marked prayer is never reminded again" "$(val "$r" FIRED)/$(val "$r" SHOWN)" "false/false"
r=$(hook --es test_p415b "clock:maghrib:0,mark:maghrib,fire"); p415b "already marked when its time starts: no reminder" "$(val "$r" FIRED)/$(val "$r" SHOWN)" "false/false"
r=$(hook --es test_p415b "remind:asr,clock:asr:1,driving:on,fire"); p415b "while driving: shown silently" "$(val "$r" FIRED)/$(val "$r" SHOWN)/$(val "$r" SILENT)" "true/true/true"
hook --es test_p415b "driving:off" > /dev/null
r=$(hook --es test_p412b "backup,newphone"); p415b "a new phone without the box" "$(val "$r" NEWPHONE)" "true"
r=$(hook --es test_p415b "clock:asr:-30,afterchange"); p415b "no box: the alarm is cancelled and the reminder removed" "$(val "$r" ARMED)/$(val "$r" SHOWN)" "false/false"
r=$(hook --es test_p412b "restore:right"); p415b "the box is restored with the code" "$(val "$r" RESTORE_CODE)" "OK"
r=$(hook --es test_p415b "clock:asr:-30,afterchange,expect:maghrib"); p415b "after the restore the reminders come back and the alarm is set again (the reminder already shown is not repeated)" "$(val "$r" REM_ON)/$(val "$r" ARMED_MATCH)" "true/true"
r=$(hook --es test_p415b "clockexpired,rearm"); p415b "after 14 days Hobbies Test schedules nothing" "$(val "$r" TEST_WINDOW)/$(val "$r" REM_ON)/$(val "$r" ARMED)" "false/false/false"
r=$(hook --es test_p415b "fire"); p415b "and shows nothing" "$(val "$r" FIRED)/$(val "$r" SHOWN)" "false/false"
r=$(hook --es test_p415b "realclock,remind:isha"); p415b "real clock: saving registers a real system alarm" "$(val "$r" ARMED)/$(val "$r" ALARM_REGISTERED)" "true/true"
# Notification permission taken away (Android restarts the app): nothing shows, the reminders keep going.
adb shell pm revoke $PKG android.permission.POST_NOTIFICATIONS 2>/dev/null; sleep 2
r=$(hook --es test_p415b "clock:isha:1,fire"); p415b "no notification permission: nothing shown, the next alarm still set" "$(val "$r" FIRED)/$(val "$r" SHOWN)/$(val "$r" ARMED)" "false/false/true"
adb shell pm grant $PKG android.permission.POST_NOTIFICATIONS 2>/dev/null
r=$(hook --es test_p415b "realclock,testin,off"); p415b "the kill switch cancels the system alarm and a pending test reminder" "$(val "$r" REM_ON)/$(val "$r" TEST_WINDOW)/$(val "$r" ARMED)/$(val "$r" ALARM_REGISTERED)/$(val "$r" TEST_ALARM_REGISTERED)" "false/false/false/false/false"
r=$(hook --es test_p415b "testreminder"); p415b "the Hobbies Test sample reminder shows the same discreet note" "$(val "$r" TEST_REMINDER)/$(val "$r" NEUTRAL)" "true/true"
r=$(hook --es test_p415 leakcheck); echo "$r" | grep -E "^LEAK"
p415b "no prayer id, record kind or setting in any backed-up or shared place" "$(val "$r" LEAKS)" "0"
# The settings page with the reminder switches and the notification's target (the Habits screen) render, no crash.
timeout 60 adb shell am start -W -n $ACT --es open_route settings/habits > /dev/null; sleep 6
check p415b-settings
timeout 60 adb shell am start -W -n $ACT --es open_route habits > /dev/null; sleep 6
check p415b-habits
hook --es test_p415b "clear,realclock" > /dev/null
hook --es test_p412b reset > /dev/null
check p415b
echo "P4-15b device checks failed: $p415b_fail"
crashes=$((crashes + p415b_fail))
fi
