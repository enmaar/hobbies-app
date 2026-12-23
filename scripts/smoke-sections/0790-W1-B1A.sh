# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "W1-B1A"; then
step "W1-B1A Phase 8 Wave 1 B1a: one-tap Up next on Home, fraction said once, unit +1 labels, dock gaps"
# Look only: the checks read layout dumps; taps open screens and go Back, nothing is saved by them.
# 1. Every Home title has its own queue line ("Up next · <title>" or "Add next"); tapping it opens that moment's queue
#    (Library) or the add screen, and Back returns to Home. 2. Today's fraction is said once (the ring). 3. Short +1s
#    carry their unit (never a bare "+1"). 4. With a session running, +1, Save and ⋮ have separate touch areas.
b1a_fail=0
b1a() { if [ "$2" = "$3" ]; then echo "OK: $1"; else echo "FAILED: $1 (got '$2', expected '$3')"; b1a_fail=$((b1a_fail + 1)); fi; }
# b1a_tap_desc <spoken label prefix>: taps the first node whose content-desc starts with it.
b1a_tap_desc() {
  local b
  for attempt in 1 2 3; do
    adb shell rm -f /sdcard/ui.xml
    timeout 30 adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1
    adb shell cat /sdcard/ui.xml > smoke/b1a-tap.xml 2>/dev/null
    b=$(grep -oE "content-desc=\"$1[^\"]*\"[^>]*bounds=\"[^\"]*\"" smoke/b1a-tap.xml | head -1 | grep -o 'bounds="[^"]*"' | grep -o '[0-9]\+' | tr '\n' ' ')
    if [ -n "$b" ]; then set -- "$1" $b; adb shell input tap $(( ($2 + $4) / 2 )) $(( ($3 + $5) / 2 )); echo "Tapped: $1"; return 0; fi
    sleep 2
  done
  echo "not found: $1"; return 1
}
# b1a_tap_text <text prefix>: taps the first node whose text starts with it (the queue line ends with the title).
b1a_tap_text() {
  local b
  for attempt in 1 2 3; do
    adb shell rm -f /sdcard/ui.xml
    timeout 30 adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1
    adb shell cat /sdcard/ui.xml > smoke/b1a-tap.xml 2>/dev/null
    b=$(grep -oE "text=\"$1[^\"]*\"[^>]*bounds=\"[^\"]*\"" smoke/b1a-tap.xml | head -1 | grep -o 'bounds="[^"]*"' | grep -o '[0-9]\+' | tr '\n' ' ')
    if [ -n "$b" ]; then set -- "$1" $b; adb shell input tap $(( ($2 + $4) / 2 )) $(( ($3 + $5) / 2 )); echo "Tapped: $1"; return 0; fi
    sleep 2
  done
  echo "not found: $1"; return 1
}
b1a_home() { adb shell am force-stop $PKG; timeout 60 adb shell am start -W -n $ACT --es open_route home > /dev/null; sleep 7; }
b1a_home
dump_ui b1a-home > /dev/null
adb exec-out screencap -p > smoke/b1a-home.png
b1a "Home shows a queue line for its titles" "$([ "$(grep -c -e 'text="Up next · ' -e 'text="Add next"' smoke/b1a-home-ui.xml)" -ge 1 ] && echo yes || echo no)" "yes"
b1a "today's fraction is not repeated as a sentence" "$(grep -c 'moments done"' smoke/b1a-home-ui.xml)" "0"
b1a "the ring reads today's fraction once" "$(grep -o 'content-desc="[0-9]* of [0-9]* moments done today' smoke/b1a-home-ui.xml | wc -l | tr -d ' ')" "1"
if grep -q 'text="Up next · ' smoke/b1a-home-ui.xml; then
  next_title=$(grep -o 'text="Up next · [^"]*"' smoke/b1a-home-ui.xml | head -1 | sed 's/^text="Up next · //; s/"$//')
  echo "first queued title: $next_title"
  if b1a_tap_text "Up next · "; then
    sleep 4; dump_ui b1a-queue > /dev/null
    echo "PROBE queue texts:"; grep -oE 'text="[^"]+"' smoke/b1a-queue-ui.xml | head -25 | tr '\n' ' '; echo
    b1a "Up next opens the moment's queue (Library, Now & up next)" "$(grep -c 'text="Now & up next"' smoke/b1a-queue-ui.xml)" "1"
    b1a "the queue shows that queued title" "$([ -n "$next_title" ] && grep -qF "$next_title" smoke/b1a-queue-ui.xml && echo yes || echo no)" "yes"
    adb shell input keyevent BACK; sleep 4; dump_ui b1a-back > /dev/null
    b1a "Back from the queue returns to Home" "$(grep -c 'text="Today"' smoke/b1a-back-ui.xml)" "1"
  else b1a "Up next line tapped" "no" "yes"; fi
else
  if b1a_tap_text "Add next"; then
    sleep 4; dump_ui b1a-add > /dev/null
    b1a "Add next opens the add screen (nothing saved)" "$(grep -c 'text="Today"' smoke/b1a-add-ui.xml)" "0"
    adb shell input keyevent BACK; sleep 4
  else b1a "Add next tapped" "no" "yes"; fi
fi
# 4. A running session: the dock's +1, Save and ⋮ never share a touch edge.
b1a_home
if b1a_tap_desc "Start a session timer"; then
  sleep 4; dump_ui b1a-timer > /dev/null
  adb exec-out screencap -p > smoke/b1a-timer.png
  save_l=$(grep -o 'text="Save"[^>]*bounds="\[[0-9]*' smoke/b1a-timer-ui.xml | head -1 | grep -o '[0-9]*$')
  save_r=$(grep -o 'text="Save"[^>]*bounds="[^"]*"' smoke/b1a-timer-ui.xml | head -1 | grep -o '\]\[[0-9]*' | head -1 | tr -d '][')
  more_l=$(grep -o 'content-desc="Continue bar options"[^>]*bounds="\[[0-9]*' smoke/b1a-timer-ui.xml | head -1 | grep -o '[0-9]*$')
  echo "Save $save_l..$save_r, options from $more_l"
  b1a "Save and the dock menu don't overlap" "$([ -n "$save_r" ] && [ -n "$more_l" ] && [ "$save_r" -le "$more_l" ] && echo yes || echo no)" "yes"
  # The dock's +1 = the "Add …" node on Save's row (the list's +1s sit higher up).
  save_t=$(grep -o 'text="Save"[^>]*bounds="[^"]*"' smoke/b1a-timer-ui.xml | head -1 | grep -o 'bounds="[^"]*"' | grep -o '[0-9]\+' | sed -n 2p)
  plus_r=""
  for bb in $(grep -o 'content-desc="Add [^"]*"[^>]*bounds="[^"]*"' smoke/b1a-timer-ui.xml | grep -o 'bounds="[^"]*"' | grep -o '[0-9]\+' | paste -sd' ' | xargs -n4 | tr ' ' ','); do
    IFS=, read -r x1 y1 x2 y2 <<< "$bb"
    [ -n "$save_t" ] && [ "$y2" -gt "$save_t" ] && plus_r=$x2
  done
  echo "dock +1 ends at $plus_r"
  b1a "the dock +1 ends before Save" "$([ -n "$plus_r" ] && [ -n "$save_l" ] && [ "$plus_r" -le "$save_l" ] && echo yes || echo no)" "yes"
  tap_text "Save" > /dev/null || b1a_tap_desc "Stop the session timer" || true  # never leave a running timer behind
  sleep 3
else
  b1a "the focus panel offers Start a session timer" "no" "yes"
fi
check b1a-home
echo "W1-B1A device checks failed: $b1a_fail"
crashes=$((crashes + b1a_fail))
fi
