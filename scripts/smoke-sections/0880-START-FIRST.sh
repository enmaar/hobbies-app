# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "START-FIRST"; then
step "START-FIRST D970-D973 (owner picks 1, 9, 10; 2026-12-24): Home's big button opens Mihon, then \"How far?\" on the way back"
# Uses the made-up manga of test_p8home as the Quick pick. Mihon isn't on the emulator, so test_startfirst notes the trip
# exactly as the button does; the checks then bring the app back and read the screen.
sf_fail=0
sf() { if [ "$2" = "$3" ]; then echo "OK: $1"; else echo "FAILED: $1 (got '$2', expected '$3')"; sf_fail=$((sf_fail + 1)); fi; }
sf_bounds() { grep -o "$2[^>]*bounds=\"[^\"]*\"" "smoke/$1-ui.xml" | head -1 | grep -o 'bounds="[^"]*"' | grep -o '[0-9]\+' | tr '\n' ' '; }
sf_tap() { local b; b=$(sf_bounds "$1" "$2"); [ -z "$b" ] && return 1; set -- $b; adb shell input tap $(( ($1 + $3) / 2 )) $(( ($2 + $4) / 2 )); }
# Back to Hobbies from the launcher: the same resume as coming back from Mihon.
sf_back() { adb shell input keyevent 3; sleep 2; timeout 60 adb shell am start -n $ACT > /dev/null; sleep 6; dump_ui "$1" > /dev/null; }
r=$(hook --es test_p8home wyrm); echo "$r" | head -2
T="P8 Sanctuary manga"
hook --es test_ui "'set:homeOrder=PINNED,momentOrder=QUICK|CAR|KOBO|DECK|BIG_SCREEN|BEDTIME'" > /dev/null
hook --es test_bar set: > /dev/null
hook --es test_startfirst clear > /dev/null
adb shell am force-stop $PKG; timeout 60 adb shell am start -W -n $ACT > /dev/null; sleep 7; dump_ui sf-home > /dev/null
# 1. The dock: the big button opens Mihon for the focus title, +1 sits in the box beside it, the panel keeps the timer.
sf "the big button opens Mihon for the focus title" "$(grep -cF "content-desc=\"Open Mihon for $T." smoke/sf-home-ui.xml)" "1"
sf "the focus title's +1 once" "$(grep -cF "content-desc=\"Add 1 chapter to $T\"" smoke/sf-home-ui.xml)" "1"
sf "one timer start on screen (the panel's)" "$(grep -c 'content-desc="Start a session timer' smoke/sf-home-ui.xml)" "1"
adb exec-out screencap -p > smoke/sf-home.png
# 2. Back after 5 minutes with nothing moved: "How far did you get?"; +1 chapter saves exactly one chapter.
c0=$(hook --es test_startfirst state | grep '^CHAPTER=' | cut -d= -f2)
hook --es test_startfirst away > /dev/null
sf_back sf-ask
sf "coming back asks How far" "$(grep -c 'text="How far did you get?"' smoke/sf-ask-ui.xml)" "1"
adb exec-out screencap -p > smoke/sf-ask.png
if sf_tap sf-ask 'text="+1 chapter"'; then sleep 3; else echo "FAILED: no +1 chapter in How far"; sf_fail=$((sf_fail + 1)); fi
s=$(hook --es test_startfirst state)
c1=$(echo "$s" | grep '^CHAPTER=' | cut -d= -f2)
sf "+1 chapter saved one chapter" "$([ -n "$c0" ] && [ -n "$c1" ] && [ "$c1" = "$((c0 + 1))" ] && echo yes || echo "no ($c0 -> $c1)")" "yes"
sf "the trip is forgotten after the question" "$(echo "$s" | grep '^PENDING=' | cut -d= -f2)" "false"
# 3. Back again with nothing noted: no question.
sf_back sf-none
sf "no trip noted: no question" "$(grep -c 'text="How far did you get?"' smoke/sf-none-ui.xml)" "0"
# 4. Moved meanwhile (as Trakt or AniList would): nothing is asked, nothing is added.
hook --es test_startfirst moved > /dev/null
sf_back sf-moved
sf "already moved: no question" "$(grep -c 'text="How far did you get?"' smoke/sf-moved-ui.xml)" "0"
c2=$(hook --es test_startfirst state | grep '^CHAPTER=' | cut -d= -f2)
sf "already moved: nothing added" "$c2" "$c1"
hook --es test_startfirst clear > /dev/null
hook --es test_ui set: > /dev/null
r=$(hook --es test_p8home clean); echo "$r" | head -1
check sf-home
echo "START-FIRST device checks failed: $sf_fail"
crashes=$((crashes + sf_fail))
fi
