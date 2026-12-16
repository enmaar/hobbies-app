# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "P6-10"; then
step "P6-10 year in review: twelve lanterns, yearly goals, tales, share card (D268 defaults) and Welcome back switch"
# Stats > Year in review (route year, every build; the demo year only in Hobbies Test). Viewing only reads the history:
# these checks prove the numbers equal the underlying records (B42-T02), measured and estimated stay apart, tales and the
# share hold no ids or notes, habits and notes are off by default and back off after the page closes (D268), the share
# picture is drawn from the preview lines, the save is unchanged after viewing (same fingerprint), Motion Off is still,
# Home opens with the Welcome back switch on, and +1 still works. Screenshots and a recording use the made-up demo year
# only (no owner data in a public log).
p610_fail=0
p610() { if [ "$2" = "$3" ]; then echo "P6-10 ok: $1"; else echo "P6-10 FAILED: $1 (got '$2', expected '$3')"; p610_fail=$((p610_fail + 1)); fi; }
year_route() { timeout 60 adb shell am start -W -n $ACT --es open_route year > /dev/null; sleep "${1:-5}"; }
for k in animator_duration_scale transition_animation_scale window_animation_scale; do adb shell settings put global $k 1; done
# The motion level is worked out once a minute: restart the app so it sees the animations switched on again at once.
adb shell am force-stop $PKG
hook --es test_ui set: > /dev/null
fp0=$(fp)
# The real (emulator) history first: whatever it holds, the year's totals equal its records.
r=$(hook --es test_p610 set:demo=0,year=0,month=0)
p610 "the Hobbies Test may show the demo year" "$(val "$r" ALLOWED)" "true"
p610 "D268: habits and notes are off by default" "$(val "$r" DEFAULT_PARTS)" "FAVOURITES+FINISHED+MOMENTS+TOTALS"
p610 "the Welcome back card is off by default" "$(val "$r" WELCOME_ON)" "false"
p610 "my history: the year total equals the months and the records ($(val "$r" TOTAL))" "$(val "$r" MONTH_SUM):$(val "$r" LOG_SUM)" "$(val "$r" TOTAL):$(val "$r" TOTAL)"
p610 "my history: measured minutes equal the timer and linked-app records" "$(val "$r" MEASURED)" "$(val "$r" MEASURED_LOGS)"
p610 "my history: tales and share hold no titles, ids or notes" "$(val "$r" TALE_CLEAN):$(val "$r" SHARE_CLEAN):$(val "$r" SHARE_NOTES_OFF)" "true:true:true"
year_route 5
r=$(hook --es test_p610 get)
p610 "my history: the page shows the same total" "$(val "$r" SHOWN_TOTAL)" "$(val "$r" TOTAL)"
# The made-up demo year (last calendar year: a whole year, so every kind is in it).
last=$(( $(adb shell date +%Y | tr -d '\r') - 1 ))
r=$(hook --es test_p610 "set:demo=1,year=$last,month=0,parts=TOTALS+MOMENTS+FINISHED+FAVOURITES")
p610 "demo: year $last" "$(val "$r" YEAR):$(val "$r" DAYS | cut -d/ -f1)" "$last:$(val "$r" DAYS | cut -d/ -f2)"
p610 "demo: the year total equals the months and the records ($(val "$r" TOTAL))" "$(val "$r" MONTH_SUM):$(val "$r" LOG_SUM)" "$(val "$r" TOTAL):$(val "$r" TOTAL)"
p610 "demo: measured and estimated both there and apart" "$([ "$(val "$r" MEASURED)" -gt 0 ] && [ "$(val "$r" ESTIMATED)" -gt 0 ] && echo yes || echo "$(val "$r" MEASURED)/$(val "$r" ESTIMATED)")" "yes"
p610 "demo: 5 first finishes, 1 replay, 1 typed in" "$(val "$r" FIRSTS):$(val "$r" REPLAYS):$(val "$r" IMPORTED)" "5:1:1"
p610 "demo: the monthly tales hold no title or id" "$(val "$r" TALE_CLEAN)" "true"
p610 "demo: measured minutes equal the timer and linked-app records" "$(val "$r" MEASURED)" "$(val "$r" MEASURED_LOGS)"
p610 "demo: share preview without ids or notes (notes off by default)" "$(val "$r" SHARE_CLEAN):$(val "$r" SHARE_NOTES_OFF):$(val "$r" NOTES_IN_SHARE)" "true:true:0"
year_route 5
a=$(hook --es test_p610 get); sleep 3; b=$(hook --es test_p610 get)
p610 "the year path is painted while the page is open" "$([ "$(val "$b" FRAMES)" -gt $(( $(val "$a" FRAMES) + 10 )) ] && echo yes || echo "first=$(val "$a" FRAMES) second=$(val "$b" FRAMES)")" "yes"
p610 "all twelve lanterns of the demo year are lit" "$(val "$b" LIT)" "12"
p610 "the page shows the demo total" "$(val "$b" SHOWN_TOTAL)" "$(val "$b" TOTAL)"
r=$(hook --es test_p610 set:parts=TOTALS+MOMENTS+FINISHED+FAVOURITES+HABITS+NOTES)
p610 "the demo note appears only once My notes is switched on, still without ids" "$(val "$r" NOTES_IN_SHARE):$(val "$r" SHARE_CLEAN)" "1:true"
p610 "the share picture is drawn with every preview line" "$(val "$r" SHARE_IMG) $(val "$r" SHARE_LINES_DRAWN)" "1080x1350 $(val "$r" SHARE_LINES_DRAWN | cut -d/ -f2)/$(val "$r" SHARE_LINES_DRAWN | cut -d/ -f2)"
hook --es test_p610 set:parts=TOTALS+MOMENTS+FINISHED+FAVOURITES > /dev/null
check p610-page
# Motion Off: one still frame (no endless redraw). The screenshots are taken in this still state: a screenshot while the
# path was moving stopped the CI emulator (software GPU) on this page, so there is no recording either.
hook --es test_ui set:motion=OFF > /dev/null
year_route 6
a=$(hook --es test_p610 get); sleep 4; b=$(hook --es test_p610 get)
p610 "Motion Off: the year path stays still" "$([ "$(val "$b" FRAMES)" -le $(( $(val "$a" FRAMES) + 3 )) ] && echo yes || echo "first=$(val "$a" FRAMES) second=$(val "$b" FRAMES)")" "yes"
# Screenshots for the owner (demo year only), printed into the log as base64. Default screen size: resizing the screen
# with this page open stopped the emulator in four runs. Scrolled by the hook (no swipe gestures).
adb exec-out screencap -p > smoke/p610-top.png; show_png p610-top
for n in 4 6 7; do
  hook --es test_p610 set:scroll=$n > /dev/null; sleep 2
  adb exec-out screencap -p > smoke/p610-card$n.png; show_png p610-card$n
done
r=$(hook --es test_p610 set:parts=TOTALS+MOMENTS+FINISHED+FAVOURITES+HABITS+NOTES); sleep 2; r=$(hook --es test_p610 get)
p610 "the share card on the page shows exactly the shared text" "$(val "$r" PAGE_SHARE_SAME)" "true"
# D268: leaving the page (Back) puts the share choices back to the defaults (habits and notes off) for the next opening.
adb shell input keyevent KEYCODE_BACK; sleep 3
r=$(hook --es test_p610 get)
p610 "closing the page puts habits and notes back off" "$(val "$r" PARTS)" "$(val "$r" DEFAULT_PARTS)"
hook --es test_ui set: > /dev/null
# Read only: viewing the page (both sources) left the save exactly as it was.
p610 "the save is unchanged after viewing (same fingerprint)" "$(fp)" "$fp0"
# Welcome back on Home: switched on, with a pretend break of 8 days (Hobbies Test only). It shows unless it is night or
# the phone is in the car (then it must stay away).
# The switch is kept on the phone; the pretend break lives in memory, so it is set after the restart (Home recomposes).
hook --es test_p610 set:demo=0,year=0,month=0,welcome=1 > /dev/null
adb shell am force-stop $PKG
timeout 60 adb shell am start -W -n $ACT > /dev/null; sleep 6
hook --es test_p610 set:breakdays=8 > /dev/null; sleep 3
r=$(hook --es test_p610 get)
p610 "the Welcome back switch is still on after a restart" "$(val "$r" WELCOME_ON)" "true"
p610 "Welcome back shows after a week's break (hidden at night or driving: quiet=$(val "$r" QUIET))" "$(val "$r" WELCOME_SHOWN)" "$([ "$(val "$r" QUIET)" = "true" ] && echo false || echo true)"
check p610-home
hook --es test_p610 set:breakdays=0 > /dev/null; sleep 2
r=$(hook --es test_p610 get)
p610 "no break, no Welcome back card" "$(val "$r" WELCOME_SHOWN)" "false"
r=$(hook --es test_p610 set:welcome=0)
p610 "the Welcome back switch turns off again" "$(val "$r" WELCOME_ON)" "false"
r=$(hook --es test_plus_one 1)
p610 "core: +1 after the year page" "$(val "$r" PLUS)" "ok"
for k in animator_duration_scale transition_animation_scale window_animation_scale; do adb shell settings put global $k 0; done
check p610
echo "P6-10 device checks failed: $p610_fail"
crashes=$((crashes + p610_fail))

fi
