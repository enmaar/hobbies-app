# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "P7-02"; then
step "P7-02: rituals (Settings › Notifications › Rituals), one gentle nudge a day, pause after 3 ignored, in-app card"
# The real ritual engine and its phone-only files/rituals.json (D271), driven with the hook clock on the SAMPLE titles
# (no logs, so the checks never depend on what the core set logged today). Hobbies Test never posts a ritual
# notification and arms no alarm (no background reminders): "fire" runs the alarm's steps and says what it would post.
# Checks: off until one is made (D274 A), car / bedtime / quiet-hours windows refused, a nudge with the owner's own
# reason, quiet hours / before the window / driving (retry in 30 min) hold it, notifications off = an in-app card that
# is recorded only when drawn and comes back after a restart (AC8), one a day, three ignored in a row pause it, resume and
# "Not today", the owner's titles, logs and hero untouched (AC9). Screenshot (=====PNG) for the owner.
p702_fail=0
p702() { if [ "$2" = "$3" ]; then echo "P7-02 ok: $1"; else echo "P7-02 FAILED: $1 (got '$2', expected '$3')"; p702_fail=$((p702_fail + 1)); fi; }
rituals_route() { timeout 60 adb shell am start -W -n $ACT --es open_route settings/rituals > /dev/null; sleep "${1:-6}"; }
# D437 (P5-15 full run): earlier sections in the same shard can leave big moments / vault lines that the open screen
# takes a moment later (a hero write that is not this section's). Open the app and wait until the hero is quiet first.
# D437: reveal every vault line earlier sections left unseen (a later screen would hand it over mid-section).
hook --es test_p603 settleall > /dev/null
hero_quiet test_p702
# D437 (P5-15 full run, run 49880352921): with the app open on Home, the real Home card draws a ritual at the REAL
# clock when it falls in the sample window (19:00-20:30), recording a shown nudge on today that the day:+1 steps then
# count as ignored. Leave Home before the section's rituals exist; the checks below drive the engine through the hook.
adb shell input keyevent KEYCODE_HOME; sleep 1
r=$(hook --es test_p702 "reset,load,get"); echo "$r" | grep -E "^(RITUALS|DECISION|HOLD|NEXT_ALARM_MIN|FILE|POSTED)="
lib0=$(val "$r" LIB); hero0=$(val "$r" HERO_FIELDS); herof0=$(val "$r" HERO); posted0=$(val "$r" POSTED)
p702 "no ritual made: quiet, no alarm, no file (D274 A)" "$(val "$r" DECISION)/$(val "$r" HOLD)/$(val "$r" NEXT_ALARM_MIN)/$(val "$r" FILE)" "QUIET/NONE_MADE/none/false"
r=$(hook --es test_p702 "add:CAR:all:1140:1230"); p702 "the car can't have a ritual" "$([ "$(val "$r" REFUSED)" != none ] && echo refused || echo made)/$(val "$r" RITUALS)" "refused/none"
r=$(hook --es test_p702 "add:BEDTIME:all:1140:1230"); p702 "bedtime can't have a ritual" "$([ "$(val "$r" REFUSED)" != none ] && echo refused || echo made)/$(val "$r" RITUALS)" "refused/none"
r=$(hook --es test_p702 "add:QUICK:all:1230:1290"); p702 "a window in quiet hours is refused" "$([ "$(val "$r" REFUSED)" != none ] && echo refused || echo made)" "refused"
r=$(hook --es test_p702 "sample,day:+1,clock:19:05,add:QUICK:all:1140:1230"); echo "$r" | grep -E "^(REFUSED|RITUALS|KEYS_OK|CREATED|DECISION|TITLE|TEXT|WHY|CALM|FILE)="
p702 "made with a fresh local rit_ key, saved in the phone-only file" "$(val "$r" REFUSED)/$(val "$r" KEYS_OK)/$(val "$r" FILE)" "none/true/true"
p702 "19:05 inside the window: a nudge with the owner's own reason, calm words" "$(val "$r" DECISION)/$(val "$r" WHY)/$(val "$r" CALM)" "NUDGE/You chose: manga after dinner./true"
r=$(hook --es test_p702 "sample,day:+1,clock:18:30,get"); p702 "18:30 before the window: quiet, the alarm is the window start" "$(val "$r" HOLD)/$(val "$r" NEXT_ALARM_MIN)" "BEFORE_WINDOW/30"
r=$(hook --es test_p702 "sample,day:+1,clock:21:30,get"); p702 "21:30: quiet hours" "$(val "$r" HOLD)" "QUIET_HOURS"
r=$(hook --es test_p702 "sample,day:+1,clock:19:05,drive:1,fire"); p702 "driving: held, tried again in 30 minutes" "$(val "$r" FIRED)/$(val "$r" RETRY_MIN)" "DRIVING/30"
r=$(hook --es test_p702 "sample,day:+1,clock:19:05,notify:0,fire"); p702 "notifications off: an in-app card only, not recorded until drawn" "$(val "$r" FIRED)/$(val "$r" WOULD_POST)/$(val "$r" NUDGES)" "IN_APP/false/none"
r=$(hook --es test_p702 "sample,day:+1,clock:19:05,notify:0,inapp"); p702 "the card is drawn and recorded" "$(val "$r" INAPP)/$(echo "$r" | grep -c "^NUDGES=.*SHOWN:inapp")" "card/1"
adb shell am force-stop $PKG
r=$(hook --es test_p702 "sample,day:+1,clock:19:05,notify:0,inapp"); p702 "after a restart the same card comes back (AC8)" "$(val "$r" INAPP)/$(val "$r" RITUALS)" "card/QUICK:1140-1230:on:0"
r=$(hook --es test_p702 "sample,day:+1,clock:19:10,notify:1,fire"); p702 "the drawn card counts as today's one nudge" "$(val "$r" FIRED)" "ALREADY_NUDGED"
adb shell wm size 720x1440; adb shell wm density 300; sleep 3
rituals_route 8; dump_ui p702-page > /dev/null
p702 "the Rituals page is drawn (Settings › Notifications › Rituals)" "$(grep -c 'text="Rituals"' smoke/p702-page-ui.xml)" "1"
adb exec-out screencap -p > smoke/p702-page.png; show_png p702-page
adb shell wm size reset; adb shell wm density reset; sleep 3
r=$(hook --es test_p702 "reset,sample,day:+1,clock:19:05,add:QUICK:all:1140:1230,fire"); p702 "the alarm saves 'nudged today' and would post one silent nudge" "$(val "$r" FIRED)/$(val "$r" WOULD_POST)/$(echo "$r" | grep -c "^NUDGES=.*:SHOWN")" "NUDGE/true/1"
r=$(hook --es test_p702 "sample,day:+1,clock:19:20,fire"); p702 "a duplicate alarm the same day does nothing" "$(val "$r" FIRED)" "ALREADY_NUDGED"
r=$(hook --es test_p702 "sample,day:+2,clock:19:05,fire"); p702 "day 2: nudge (yesterday's counted as ignored, 1 of 3)" "$(val "$r" FIRED)/$(val "$r" RITUALS)" "NUDGE/QUICK:1140-1230:on:1"
r=$(hook --es test_p702 "sample,day:+3,clock:19:05,fire"); p702 "day 3: nudge (2 of 3)" "$(val "$r" FIRED)" "NUDGE"
r=$(hook --es test_p702 "sample,day:+4,clock:19:05,get"); p702 "three ignored in a row: paused, quiet, no alarm" "$(val "$r" RITUALS)/$(val "$r" HOLD)/$(val "$r" NEXT_ALARM_MIN)" "QUICK:1140-1230:paused:3/ALL_PAUSED/none"
r=$(hook --es test_p702 "sample,day:+4,clock:19:05,resume"); p702 "turned back on: a nudge again" "$(val "$r" RITUALS)/$(val "$r" DECISION)" "QUICK:1140-1230:on:0/NUDGE"
r=$(hook --es test_p702 "sample,day:+4,clock:19:05,nottoday"); p702 "Not today: quiet for the rest of the day (never an ignore)" "$(val "$r" HOLD)/$(val "$r" RITUALS)" "SKIPPED_TODAY/QUICK:1140-1230:on:0"
r=$(hook --es test_p702 "sample,day:+5,clock:19:05,get"); p702 "the next day it's back, still 0 ignored" "$(val "$r" DECISION)/$(val "$r" RITUALS)" "NUDGE/QUICK:1140-1230:on:0"
r=$(hook --es test_p702 "sample,remove,get"); p702 "removing the last ritual: no alarm" "$(val "$r" RITUALS)/$(val "$r" NEXT_ALARM_MIN)" "none/none"
r=$(hook --es test_p702 "reset,load,get")
p702 "nothing was posted (Hobbies Test has no background reminders)" "$(val "$r" POSTED)" "$posted0"
p702 "the owner's titles and logs are untouched" "$(val "$r" LIB)" "$lib0"
# D437: the saved hero (per-field hashes) is what must stay untouched; the in-memory hash is printed for information.
[ "$(val "$r" HERO)" = "$herof0" ] || echo "P7-02 info: in-memory hero hash moved ($herof0 -> $(val "$r" HERO)); saved fields compared below"
p702 "the hero is untouched" "$(val "$r" HERO_FIELDS)" "$hero0"
p702 "cleaned up for later sections" "$(val "$r" RITUALS)/$(val "$r" FILE)" "none/false"
check p702
echo "P7-02 device checks failed: $p702_fail"
crashes=$((crashes + p702_fail))
fi
