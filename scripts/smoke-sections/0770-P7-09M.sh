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
  # Swipes sized to the emulator's screen (fixed coordinates can fall off a small screen and do nothing).
  local W H X i
  W=$(adb shell wm size | grep -o '[0-9]*x[0-9]*' | tail -1 | cut -dx -f1); H=$(adb shell wm size | grep -o '[0-9]*x[0-9]*' | tail -1 | cut -dx -f2)
  [ -z "$W" ] && { W=320; H=640; }
  X=$((W * 97 / 100))
  for i in 1 2 3 4 5 6 7 8; do adb shell input swipe $X $((H * 80 / 100)) $X $((H * 30 / 100)) 250; sleep 1; done
  for i in 1 2 3 4; do adb shell input swipe $X $((H * 30 / 100)) $X $((H * 80 / 100)) 250; sleep 1; done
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
  adb shell rm -f /sdcard/p709m.xml
  timeout 30 adb shell uiautomator dump /sdcard/p709m.xml > /dev/null 2>&1
  timeout 20 adb shell cat /sdcard/p709m.xml > smoke/p709m-$1-$2.xml 2>/dev/null
  # A clickable node is "unlabelled" when neither it nor anything inside it has text or a spoken label (Compose puts a
  # button's words on child nodes in this dump), or when it is smaller than 48 dp on a side ("small"; density from wm).
  python3 -I - "smoke/p709m-$1-$2.xml" "$(adb shell wm density | grep -o '[0-9]*' | tail -1)" "$1" "$2" <<'PY'
import re, sys, xml.etree.ElementTree as ET
path, dpi, route, scale = sys.argv[1], int(sys.argv[2] or 160), sys.argv[3], sys.argv[4]
try: root = ET.parse(path).getroot()
except Exception as e: print(f"A11Y {route} (text x{scale}): no dump ({type(e).__name__})"); sys.exit(0)
def said(n): return any((m.get('text') or m.get('content-desc')) for m in n.iter())
clk = [n for n in root.iter('node') if n.get('clickable') == 'true']
small = 0
for n in clk:
    b = [int(v) for v in re.findall(r'\d+', n.get('bounds', ''))]
    if len(b) == 4 and min(b[2] - b[0], b[3] - b[1]) * 160 / dpi < 47.5: small += 1
print(f"A11Y {route} (text x{scale}): clickable={len(clk)} unlabelled={sum(1 for n in clk if not said(n))} small={small}")
# P7-09 part 2: name the nodes (bounds in px, the words nearest them), so they can be found in the code.
def words(n): return next(((m.get('text') or m.get('content-desc'))[:30] for m in n.iter() if (m.get('text') or m.get('content-desc'))), '')
for n in clk:
    b = [int(v) for v in re.findall(r'\d+', n.get('bounds', ''))]
    sm = len(b) == 4 and min(b[2] - b[0], b[3] - b[1]) * 160 / dpi < 47.5
    if sm or not said(n): print(f"A11Y_NODE {route} x{scale} {'small' if sm else ''}{' unlabelled' if not said(n) else ''} {n.get('bounds')} {n.get('class','').split('.')[-1]} '{words(n)}'")
PY
}
echo "--- normal library ---"
# A hero, so every +1 runs a real reward round (the core set leaves Hobbies Test without one).
if [ "$(hook --es test_p502a get | grep '^SHOWN=' | cut -d= -f2)" = "nohero" ]; then hook --es test_create_hero MONK | head -2; fi
p709m_cold 5
# One made-up title with no history, for the +1 times on the normal library.
r=$(hook --es test_p709m "seed:1:0,sizes,snap,plus:6"); echo "$r" | grep -E '^(REWARD_MS|ITEMS|LOGS|OPS|RPG_KB|SYNC_KB|SNAP_P50_MS|PLUS_N|PLUS_P50_MS|PLUS_MAX_MS|ERROR)='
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
