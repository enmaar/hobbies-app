# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "P6-10"; then
step "P6-10 year in review proof: twelve lanterns, yearly goals, tales and a share preview, read only (Hobbies Test only)"
# Debug-only proof page (route yearproof, open from Stats). It only reads the history: these checks prove the numbers
# equal the underlying records (B42-T02), measured and estimated stay apart, tales and the share preview hold no ids or
# notes, the save is unchanged after viewing (same fingerprint), Motion Off is still, and +1 still works. Screenshots and
# a recording use the made-up demo year only (no owner data in a public log).
p610_fail=0
p610() { if [ "$2" = "$3" ]; then echo "P6-10 ok: $1"; else echo "P6-10 FAILED: $1 (got '$2', expected '$3')"; p610_fail=$((p610_fail + 1)); fi; }
year_route() { timeout 60 adb shell am start -W -n $ACT --es open_route yearproof > /dev/null; sleep "${1:-5}"; }
for k in animator_duration_scale transition_animation_scale window_animation_scale; do adb shell settings put global $k 1; done
# The motion level is worked out once a minute: restart the app so it sees the animations switched on again at once.
adb shell am force-stop $PKG
hook --es test_ui set: > /dev/null
fp0=$(fp)
# The real (emulator) history first: whatever it holds, the year's totals equal its records.
r=$(hook --es test_p610 set:demo=0,year=0,month=0)
p610 "the Hobbies Test may show the page" "$(val "$r" ALLOWED)" "true"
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
r=$(hook --es test_p610 set:parts=TOTALS+MOMENTS+FINISHED+FAVOURITES+NOTES)
p610 "the demo note appears only once My notes is switched on, still without ids" "$(val "$r" NOTES_IN_SHARE):$(val "$r" SHARE_CLEAN)" "1:true"
hook --es test_p610 set:parts=TOTALS+MOMENTS+FINISHED+FAVOURITES > /dev/null
check p610-page
# Screenshots and a short recording for the owner (demo year only), printed into the log as base64.
# Default screen size: resizing the screen with this page open stopped the emulator in four runs.
year_route 5
adb exec-out screencap -p > smoke/p610-top.png; show_png p610-top
adb shell screenrecord --time-limit 6 --bit-rate 2500000 /sdcard/p610.mp4 > /dev/null 2>&1
if adb pull /sdcard/p610.mp4 smoke/p610-path.mp4 > /dev/null 2>&1; then echo "=====MP4 p610-path"; base64 -w 4000 smoke/p610-path.mp4; echo "=====END p610-path"; fi
# Scrolled by the hook (no swipe gestures): goals/titles, the month's tale, the share preview.
for n in 3 6 7; do
  hook --es test_p610 set:scroll=$n > /dev/null; sleep 2
  adb exec-out screencap -p > smoke/p610-card$n.png; show_png p610-card$n
done
hook --es test_p610 set:scroll=0 > /dev/null
# Read only: viewing the page (both sources) left the save exactly as it was.
p610 "the save is unchanged after viewing (same fingerprint)" "$(fp)" "$fp0"
# Motion Off: one still frame (no endless redraw).
hook --es test_ui set:motion=OFF > /dev/null
year_route 6
a=$(hook --es test_p610 get); sleep 4; b=$(hook --es test_p610 get)
p610 "Motion Off: the year path stays still" "$([ "$(val "$b" FRAMES)" -le $(( $(val "$a" FRAMES) + 3 )) ] && echo yes || echo "first=$(val "$a" FRAMES) second=$(val "$b" FRAMES)")" "yes"
hook --es test_ui set: > /dev/null
hook --es test_p610 set:demo=0,year=0,month=0 > /dev/null
timeout 60 adb shell am start -W -n $ACT --es open_route stats > /dev/null; sleep 3
r=$(hook --es test_plus_one 1)
p610 "core: +1 after the year page" "$(val "$r" PLUS)" "ok"
for k in animator_duration_scale transition_animation_scale window_animation_scale; do adb shell settings put global $k 0; done
check p610
echo "P6-10 device checks failed: $p610_fail"
crashes=$((crashes + p610_fail))

fi
