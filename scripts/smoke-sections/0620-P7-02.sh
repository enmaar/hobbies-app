# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "P7-02"; then
step "P7-02 proof: rituals, gentle nudges, minimum adventure (Hobbies Test only, debug page, read only)"
# The page reads the owner's titles, logs and settings READ ONLY and shows what the ritual rules WOULD do. Rituals made
# there live in memory only: nothing is saved, synced, scheduled or posted. Checks: off until one is made (D274 A), the
# car and bedtime refused, a nudge inside the window with the owner's own reason, quiet hours / bedtime / driving /
# "already nudged" hold it, notifications off = in-app card only, "Not today", the practice fortnight's limits, no
# notification posted, the owner's titles and logs untouched. Screenshots (=====PNG) are for the owner.
p702_fail=0
p702() { if [ "$2" = "$3" ]; then echo "P7-02 ok: $1"; else echo "P7-02 FAILED: $1 (got '$2', expected '$3')"; p702_fail=$((p702_fail + 1)); fi; }
rituals_route() { timeout 60 adb shell am start -W -n $ACT --es open_route settings/rituals > /dev/null; sleep "${1:-6}"; }
r=$(hook --es test_p702 "reset,load,get"); echo "$r" | grep -E "^(ALLOWED|RITUALS|IDEAS|DECISION|HOLD|ALARMS|POSTED|MOMENT_|SIM_)"
lib0=$(val "$r" LIB); hero0=$(val "$r" HERO); posted0=$(val "$r" POSTED)
p702 "the proof page is allowed in Hobbies Test" "$(val "$r" ALLOWED)" "true"
p702 "no ritual made: quiet, nothing armed (D274 A)" "$(val "$r" DECISION)/$(val "$r" HOLD)/$(val "$r" ALARMS)" "QUIET/NONE_MADE/0"
p702 "practice fortnight: at most one nudge a day, none at night, paused on day 10, calm words" "$(val "$r" SIM_MAX_PER_DAY)/$(val "$r" SIM_AT_NIGHT)/$(val "$r" SIM_PAUSED_DAY)/$(val "$r" SIM_WORDS_OK)" "1/0/10/true"
r=$(hook --es test_p702 "add:CAR:all:1140:1230"); p702 "the car can't have a ritual" "$([ "$(val "$r" REFUSED)" != none ] && echo refused || echo made)/$(val "$r" RITUALS)" "refused/none"
r=$(hook --es test_p702 "add:BEDTIME:all:1140:1230"); p702 "bedtime can't have a ritual" "$([ "$(val "$r" REFUSED)" != none ] && echo refused || echo made)/$(val "$r" RITUALS)" "refused/none"
r=$(hook --es test_p702 "add:QUICK:all:1230:1290"); p702 "a window in quiet hours is refused" "$([ "$(val "$r" REFUSED)" != none ] && echo refused || echo made)" "refused"
# Review A4/B4: the nudge checks run on the page's SAMPLE titles (no logs), so they always run (never skipped because the
# core set's +1 already logged a moment today). The owner's list is still read and must stay untouched (LIB below).
r=$(hook --es test_p702 "sample,add:QUICK:all:1140:1230,clock:19:05"); echo "$r" | grep -E "^(SAMPLE|RITUALS|KEYS_OK|DECISION|HOLD|TITLE|TEXT|WHY|ALARMS)="
p702 "sample titles, the ritual is made with a local rit_ key" "$(val "$r" SAMPLE)/$(val "$r" REFUSED)/$(val "$r" KEYS_OK)" "true/none/true"
p702 "19:05, inside the window: a nudge with the owner's own reason" "$(val "$r" DECISION)/$(val "$r" WHY)" "NUDGE/You chose: manga after dinner."
p702 "the plan lists the alarms the real build would set (7 days)" "$(val "$r" ALARMS)" "6"
adb shell wm size 720x1440; adb shell wm density 300; sleep 3
hook --es test_p702 "open:nosim" > /dev/null; rituals_route 8
adb exec-out screencap -p > smoke/p702-nudge.png; show_png p702-nudge
r=$(hook --es test_p702 "clock:18:30"); p702 "18:30, before the window: quiet" "$(val "$r" HOLD)" "BEFORE_WINDOW"
r=$(hook --es test_p702 "clock:21:30"); p702 "21:30: quiet hours" "$(val "$r" HOLD)" "QUIET_HOURS"
r=$(hook --es test_p702 "clock:19:05,drive:1"); p702 "driving: held, the window stays open" "$(val "$r" HOLD)" "DRIVING"
r=$(hook --es test_p702 "drive:0,notify:0"); p702 "notifications off: an in-app card only" "$(val "$r" DECISION)" "IN_APP"
rituals_route 8; r=$(hook --es test_p702 "get"); p702 "opening the page keeps the what-if switches" "$(val "$r" DECISION)" "IN_APP"
adb exec-out screencap -p > smoke/p702-inapp.png; show_png p702-inapp
r=$(hook --es test_p702 "notify:1,fire"); p702 "Send marks today first, then a second one is quiet" "$(val "$r" FIRED)/$(val "$r" NUDGED_TODAY)/$(val "$r" HOLD)" "NUDGE/true/ALREADY_NUDGED"
r=$(hook --es test_p702 "fire"); p702 "a duplicate alarm the same day does nothing" "$(val "$r" FIRED)" "ALREADY_NUDGED"
r=$(hook --es test_p702 "reset,sample,add:QUICK:all:1140:1230,clock:19:05,nottoday"); p702 "Not today: quiet for the rest of the day" "$(val "$r" HOLD)" "SKIPPED_TODAY"
# The full page, scrolled through, for the owner.
hook --es test_p702 "reset,sample,add:QUICK:all:1140:1230,clock:19:05,open:sim" > /dev/null; rituals_route 8
adb exec-out screencap -p > smoke/p702-page-0.png; show_png p702-page-0
for i in 1 2 3 4 5 6; do adb shell input swipe 360 1200 360 300 600; sleep 2; adb exec-out screencap -p > "smoke/p702-page-$i.png"; show_png "p702-page-$i"; done
adb shell wm size reset; adb shell wm density reset; sleep 3
r=$(hook --es test_p702 "reset,load,get")
p702 "nothing was posted (C09: the proof never notifies)" "$(val "$r" POSTED)" "$posted0"
p702 "the owner's titles and logs are untouched (read only)" "$(val "$r" LIB)" "$lib0"
p702 "the hero is untouched" "$(val "$r" HERO)" "$hero0"
p702 "cleaned up for later sections" "$(val "$r" RITUALS)/$(val "$r" DECISION)/$(val "$r" SAMPLE)" "none/QUIET/false"
check p702
echo "P7-02 device checks failed: $p702_fail"
crashes=$((crashes + p702_fail))
fi
