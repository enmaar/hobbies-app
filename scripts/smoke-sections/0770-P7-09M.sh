# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "P7-09M"; then
step "P7-09 measurements (D772): start time, +1 time, frames, rows and file sizes; normal and large made-up library"
# Numbers only (no titles). The same section runs on the commit before the fixes and on the final head; the report
# compares the two. Emulator numbers say "faster or slower than before", not how fast a real phone is.
# The large library (500 made-up manga, 20,000 made-up +1s over the last year) changes the hero, so this section runs
# in targeted runs only and removes the made-up titles at the end.
if [ "$SMOKE_MODE" != targeted ]; then
  echo "P7-09M: measurements run only in targeted runs (they change the hero); skipped here"
else
p709m_fail=0
# Cold start: force-stop, then am start -W, $1 runs; prints the median and the slowest TotalTime (ms).
p709m_cold() {
  local i t ts=""
  for i in $(seq 1 "$1"); do
    timeout 20 adb shell am force-stop $PKG; sleep 2
    t=$(timeout 60 adb shell am start -W -n $ACT 2>/dev/null | tr -d '\r' | grep '^TotalTime' | grep -o '[0-9]*')
    [ -n "$t" ] && ts="$ts $t"
    sleep 4
  done
  ts=$(echo $ts | tr ' ' '\n' | sort -n)
  local n; n=$(echo "$ts" | grep -c .)
  [ "$n" = 0 ] && { echo "COLD_START_RUNS=0"; return; }
  echo "COLD_START_RUNS=$n COLD_START_P50_MS=$(echo "$ts" | sed -n "$(( (n + 1) / 2 ))p") COLD_START_MAX_MS=$(echo "$ts" | tail -1)"
}
# Frames: reset the counters, open a route, swipe through it 8 times, print the frame summary.
p709m_frames() {
  timeout 60 adb shell am start -W -n $ACT --es open_route "$1" > /dev/null; sleep 5
  timeout 20 adb shell dumpsys gfxinfo $PKG reset > /dev/null
  local i; for i in 1 2 3 4 5 6 7 8; do adb shell input swipe 540 1600 540 600 250; sleep 1; done
  for i in 1 2 3 4; do adb shell input swipe 540 600 540 1600 250; sleep 1; done
  local g; g=$(timeout 20 adb shell dumpsys gfxinfo $PKG | tr -d '\r')
  echo "FRAMES $1: total=$(echo "$g" | grep -m1 'Total frames rendered' | grep -o '[0-9]*$')" \
    "janky=$(echo "$g" | grep -m1 'Janky frames:' | sed 's/.*Janky frames: //')" \
    "p50=$(echo "$g" | grep -m1 '^50th percentile' | grep -o '[0-9]*ms')" \
    "p90=$(echo "$g" | grep -m1 '^90th percentile' | grep -o '[0-9]*ms')" \
    "p95=$(echo "$g" | grep -m1 '^95th percentile' | grep -o '[0-9]*ms')" \
    "p99=$(echo "$g" | grep -m1 '^99th percentile' | grep -o '[0-9]*ms')"
}
# Accessibility: clickable nodes on a screen with no text and no spoken label (Compose merges a button's label into it).
p709m_unlabelled() {
  timeout 60 adb shell am start -W -n $ACT --es open_route "$1" > /dev/null; sleep 5
  timeout 30 adb shell uiautomator dump /sdcard/p709m.xml > /dev/null 2>&1
  local x; x=$(timeout 20 adb shell cat /sdcard/p709m.xml 2>/dev/null | tr -d '\r' | sed 's/<node /\n<node /g')
  echo "A11Y $1 (text x$2): clickable=$(echo "$x" | grep -c 'clickable="true"')" \
    "unlabelled=$(echo "$x" | grep 'clickable="true"' | grep 'text=""' | grep -c 'content-desc=""')"
}
echo "--- normal library ---"
p709m_cold 5
r=$(hook --es test_p709m "sizes,snap,plus:6"); echo "$r" | grep -E '^(ITEMS|LOGS|OPS|RPG_KB|SYNC_KB|SNAP_P50_MS|PLUS_N|PLUS_P50_MS|PLUS_MAX_MS)='
for route in home library hero; do p709m_frames $route; done
echo "--- large made-up library ---"
r=$(hook --es test_p709m "seed:500:20000"); echo "$r" | grep -E '^(SEED_ITEMS|SEED_LOGS|REWARD_MS|ERROR)='
[ "$(val "$r" SEED_LOGS)" = 20000 ] || { echo "P7-09M FAILED: the large library was not made"; p709m_fail=$((p709m_fail + 1)); }
p709m_cold 5
r=$(hook --es test_p709m "sizes,snap,plus:6"); echo "$r" | grep -E '^(ITEMS|LOGS|OPS|RPG_KB|SYNC_KB|SNAP_P50_MS|PLUS_N|PLUS_P50_MS|PLUS_MAX_MS|ERROR)='
for route in home library hero stats; do p709m_frames $route; done
echo "--- accessibility (large library) ---"
for route in home library hero habits; do p709m_unlabelled $route 1; done
timeout 20 adb shell settings put system font_scale 2.0 > /dev/null 2>&1; sleep 2
for route in home library hero habits; do p709m_unlabelled $route 2; done
timeout 20 adb shell settings put system font_scale 1.0 > /dev/null 2>&1; sleep 2
echo "--- background work (Hobbies Test schedules none by design) ---"
echo "JOBS=$(timeout 20 adb shell dumpsys jobscheduler 2>/dev/null | grep -c "$PKG/") ALARMS=$(timeout 20 adb shell dumpsys alarm 2>/dev/null | grep -c "$PKG")"
r=$(hook --es test_p709m "clean"); echo "$r" | grep -E '^(CLEAN_ITEMS|ERROR)='
[ "$(val "$r" CLEAN_ITEMS)" = 500 ] || { echo "P7-09M FAILED: the made-up titles were not removed"; p709m_fail=$((p709m_fail + 1)); }
check p709m
echo "P7-09M device checks failed: $p709m_fail"
crashes=$((crashes + p709m_fail))
fi
fi
