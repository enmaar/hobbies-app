# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "W1-HOME"; then
step "W1-HOME Phase 8 Wave 1 Batch 1 (D786): new Home look, one Save while a session runs, narrow phone and 2x text"
# Look only: the checks read the screen (layout dumps) and the timer state; nothing new is saved by the app.
# 1. Home opens with "Today", the quiet What now? row and a +1. 2. A session started from the focus panel shows ONE
# Save (the dock) and the card's Stop and +1 step aside. 3. Save stops the timer (same Timer.stop as before) and the
# card's timer button returns. 4. On a 360 dp phone with 2x text the dock's Save is still on screen and inside it.
w1_fail=0
w1() { if [ "$2" = "$3" ]; then echo "OK: $1"; else echo "FAILED: $1 (got '$2', expected '$3')"; w1_fail=$((w1_fail + 1)); fi; }
# tap_desc <spoken label prefix>: taps the first node whose content-desc starts with it.
w1_tap_desc() {
  local b
  for attempt in 1 2 3; do
    adb shell rm -f /sdcard/ui.xml
    timeout 30 adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1
    adb shell cat /sdcard/ui.xml > smoke/w1-tap.xml 2>/dev/null
    b=$(grep -oE "content-desc=\"$1[^\"]*\"[^>]*bounds=\"[^\"]*\"" smoke/w1-tap.xml | head -1 | grep -o 'bounds="[^"]*"' | grep -o '[0-9]\+' | tr '\n' ' ')
    if [ -n "$b" ]; then set -- "$1" $b; adb shell input tap $(( ($2 + $4) / 2 )) $(( ($3 + $5) / 2 )); echo "Tapped: $1"; return 0; fi
    sleep 2
  done
  echo "not found: $1"; return 1
}
w1_home() { adb shell am force-stop $PKG; timeout 60 adb shell am start -W -n $ACT --es open_route home > /dev/null; sleep 7; }
w1_home
dump_ui w1-home > /dev/null
w1 "Home says Today" "$(grep -c 'text="Today"' smoke/w1-home-ui.xml)" "1"
# B1a Sanctuary (D788): What now? sits on the "Other moments" row now, which may be just below the first view.
if ! grep -q 'text="What now?"' smoke/w1-home-ui.xml; then
  wsz=$(adb shell wm size | grep -o '[0-9]*x[0-9]*' | tail -1); wsw=${wsz%x*}; wsh=${wsz#*x}
  adb shell input swipe $((wsw / 2)) $((wsh * 7 / 10)) $((wsw / 2)) $((wsh * 3 / 10)) 400; sleep 2; dump_ui w1-home-what > /dev/null
  w1 "Home has the quiet What now? row" "$(grep -c 'text="What now?"' smoke/w1-home-what-ui.xml)" "1"
  w1_home; dump_ui w1-home > /dev/null
else
  w1 "Home has the quiet What now? row" "$(grep -c 'text="What now?"' smoke/w1-home-ui.xml)" "1"
fi
w1 "Home has a +1 on screen" "$([ "$(plus_count w1-home)" -ge 1 ] && echo yes || echo no)" "yes"
adb exec-out screencap -p > smoke/w1-home.png
if w1_tap_desc "Start a session timer"; then
  sleep 4
  dump_ui w1-timer > /dev/null
  adb exec-out screencap -p > smoke/w1-timer.png
  w1 "a running session shows one Save" "$(grep -c 'text="Save"' smoke/w1-timer-ui.xml)" "1"
  w1 "the card's Stop steps aside while the dock shows the session" "$(grep -c 'content-desc="Stop the session timer"' smoke/w1-timer-ui.xml)" "0"
  w1 "the dock names the running session" "$(grep -c 'content-desc="Session running: ' smoke/w1-timer-ui.xml)" "1"
  w1 "the card says the session is running" "$([ "$(grep -c 'Session running · ' smoke/w1-timer-ui.xml)" -ge 1 ] && echo yes || echo no)" "yes"
  # The running title's +1 is on screen exactly once (the dock's; the card's steps aside).
  run_title=$(grep -o 'content-desc="Session running: [^"]*"' smoke/w1-timer-ui.xml | head -1 | sed 's/^content-desc="Session running: //; s/, [0-9]*:[0-9:]*"$//')
  echo "running title: $run_title"
  w1 "+1 for the running title is on screen once (the dock's)" "$(grep -cF "to $run_title\"" smoke/w1-timer-ui.xml)" "1"
  # Back from the village (its own dock) to Home: the card must not bring its Stop back (review A2/B F1).
  timeout 60 adb shell am start -W -n $ACT --es open_route world > /dev/null; sleep 6
  adb shell input keyevent BACK; sleep 5
  dump_ui w1-world-back > /dev/null
  if grep -q 'text="Today"' smoke/w1-world-back-ui.xml; then
    w1 "back from the village: still one Save" "$(grep -c 'text="Save"' smoke/w1-world-back-ui.xml)" "1"
    w1 "back from the village: the card's Stop stays aside" "$(grep -c 'content-desc="Stop the session timer"' smoke/w1-world-back-ui.xml)" "0"
  else
    echo "info: Back from the village did not land on Home here; check skipped"
  fi
  # 4. Narrow phone and 2x text while the session runs: the one-line dock keeps Save on screen.
  W0=$(adb shell wm size | grep -o '[0-9]*x[0-9]*' | tail -1); D0=$(adb shell wm density | grep -o '[0-9]*' | tail -1)
  PW=$(echo "$W0" | cut -dx -f1)
  timeout 20 adb shell wm density $(( PW * 160 / 360 )) > /dev/null; timeout 20 adb shell settings put system font_scale 2.0 > /dev/null; sleep 3
  w1_home
  dump_ui w1-360t200 > /dev/null
  adb exec-out screencap -p > smoke/w1-360t200.png
  w1 "360 dp + 2x text: one Save" "$(grep -c 'text="Save"' smoke/w1-360t200-ui.xml)" "1"
  inside=$(grep -o 'text="Save"[^>]*bounds="[^"]*"' smoke/w1-360t200-ui.xml | grep -o '\]\[[0-9]*' | head -1 | tr -d '][')
  w1 "360 dp + 2x text: Save ends inside the screen" "$([ -n "$inside" ] && [ "$inside" -le "$PW" ] && echo yes || echo no)" "yes"
  timeout 20 adb shell settings put system font_scale 1.0 > /dev/null; timeout 20 adb shell wm density "$D0" > /dev/null; sleep 3
  # 3. Save = the same Timer.stop as before; afterwards the card offers the timer again.
  w1_home
  if tap_text "Save"; then
    sleep 4
    dump_ui w1-saved > /dev/null
    w1 "after Save no session runs" "$(grep -c 'content-desc="Session running: ' smoke/w1-saved-ui.xml)" "0"
    w1 "after Save the dock or card offers the timer again" "$([ "$(grep -c 'content-desc="Start a session timer' smoke/w1-saved-ui.xml)" -ge 1 ] && echo yes || echo no)" "yes"
  else
    w1 "Save tapped" "no" "yes"
    w1_tap_desc "Stop the session timer" || true  # never leave a running timer for later sections
  fi
else
  w1 "the focus panel offers Start a session timer" "no" "yes"
fi
check w1-home
echo "W1-HOME device checks failed: $w1_fail"
crashes=$((crashes + w1_fail))
fi
