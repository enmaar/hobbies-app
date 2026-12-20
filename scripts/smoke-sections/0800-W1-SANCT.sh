# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "W1-SANCT"; then
step "W1-SANCT Phase 8 B1a Sanctuary Home (D788): window, 1/2 moments, the boss on the first view, What now beside Other moments"
# Look only: the checks read layout dumps. The made-up manga (test_p8home, Hobbies Test only) gets a real Ink Wyrm fight
# through the app's own +1 and reward round, so the boss strip shows the bundled Ink Wyrm portrait; cleaned up at the end.
# 1. The boss strip (portrait, name, real HP, stage) is on the first view without scrolling, above the dock.
# 2. Today's fraction is one button and opens today's details. 3. What now? sits on the "Other moments" row.
# 4. The strip opens the same boss view as before. 5. Landscape: no window, Today and a +1 still on screen.
sa_fail=0
sa() { if [ "$2" = "$3" ]; then echo "OK: $1"; else echo "FAILED: $1 (got '$2', expected '$3')"; sa_fail=$((sa_fail + 1)); fi; }
# sa_bounds <file> <grep -E pattern on the node>: "x1 y1 x2 y2" of the first matching node.
sa_bounds() { grep -oE "$2[^>]*bounds=\"[^\"]*\"" "smoke/$1" | head -1 | grep -o 'bounds="[^"]*"' | grep -o '[0-9]\+' | tr '\n' ' '; }
sa_tap() { set -- $1; [ $# -eq 4 ] && adb shell input tap $(( ($1 + $3) / 2 )) $(( ($2 + $4) / 2 )); }
r=$(hook --es test_create_hero MONK); echo "$r" | head -1
r=$(hook --es test_p8home wyrm); echo "$r"
sa "the made-up manga's real fight is an Ink Wyrm" "$(val "$r" KIND)" "Ink Wyrm"
sz=$(adb shell wm size | grep -o '[0-9]*x[0-9]*' | tail -1); sw=${sz%x*}; sh=${sz#*x}
adb shell am force-stop $PKG; timeout 60 adb shell am start -W -n $ACT > /dev/null; sleep 7
dump_ui sanct-home > /dev/null
adb exec-out screencap -p > smoke/sanct-home.png
sa "Home says Today" "$(grep -c 'text="Today"' smoke/sanct-home-ui.xml)" "1"
sa "today's fraction is said once" "$(grep -o 'content-desc="[0-9]* of [0-9]* moments done today' smoke/sanct-home-ui.xml | wc -l | tr -d ' ')" "1"
boss=$(sa_bounds sanct-home-ui.xml 'content-desc="Boss Ink Wyrm')
echo "boss strip: $boss (screen $sw x $sh)"
# The dock's top edge from the same dump (its menu button), else the tabs' top: the strip must end above it.
dock=$(sa_bounds sanct-home-ui.xml 'content-desc="Continue bar options"'); set -- $dock; dock_t=${2:-}
[ -z "$dock_t" ] && { tabs=$(sa_bounds sanct-home-ui.xml 'text="Home"'); set -- $tabs; dock_t=${2:-$((sh * 85 / 100))}; }
echo "dock top: $dock_t"
set -- $boss
# The menu button sits ~8 dp inside the dock's top edge: keep a 24 px margin so a slight overlap can't pass.
sa "the boss strip is on the first view, fully above the dock" "$([ $# -eq 4 ] && [ "$4" -le $((dock_t - 24)) ] && echo yes || echo no)" "yes"
echo "boss strip variant: $(grep -q 'content-desc="Boss Ink Wyrm of this title' smoke/sanct-home-ui.xml && echo 'in the top pick panel' || echo 'own strip')"
sa "the strip says the real HP" "$(grep -cE 'content-desc="Boss Ink Wyrm[^"]*HP [0-9]+ of [0-9]+' smoke/sanct-home-ui.xml)" "1"
sa "the strip names its stage" "$(grep -cE 'content-desc="Boss Ink Wyrm[^"]*Stage [0-9]+ of [0-9]+' smoke/sanct-home-ui.xml)" "1"
# 2. The fraction opens today's details (nothing saved).
sa_tap "$(sa_bounds sanct-home-ui.xml 'content-desc="[0-9]* of [0-9]* moments done today')"; sleep 2
dump_ui sanct-detail > /dev/null
sa "the fraction opens today's details" "$([ "$(grep -cE 'resets at|Streak safe until' smoke/sanct-detail-ui.xml)" -ge 1 ] && echo yes || echo no)" "yes"
# 3. What now? on the Other moments row (scroll once if the row is below the first view).
adb shell am force-stop $PKG; timeout 60 adb shell am start -W -n $ACT > /dev/null; sleep 7
dump_ui sanct-row > /dev/null
grep -q 'text="Other moments"' smoke/sanct-row-ui.xml || { adb shell input swipe $((sw / 2)) $((sh * 6 / 10)) $((sw / 2)) $((sh * 3 / 10)) 400; sleep 2; dump_ui sanct-row > /dev/null; }
om=$(sa_bounds sanct-row-ui.xml 'text="Other moments"'); wn=$(sa_bounds sanct-row-ui.xml 'text="What now\?"')
echo "Other moments: $om, What now?: $wn"
set -- $om $wn
sa "What now? sits beside Other moments" "$([ $# -eq 8 ] && [ "$6" -lt "$4" ] && [ "$8" -gt "$2" ] && [ "$5" -gt "$3" ] && echo yes || echo no)" "yes"
# 4. The strip opens the boss view; Back returns to Home.
adb shell am force-stop $PKG; timeout 60 adb shell am start -W -n $ACT > /dev/null; sleep 7
dump_ui sanct-home2 > /dev/null
sa_tap "$(sa_bounds sanct-home2-ui.xml 'content-desc="Boss Ink Wyrm')"; sleep 3
dump_ui sanct-boss > /dev/null
adb exec-out screencap -p > smoke/sanct-boss.png
sa "the strip opens the boss view" "$(grep -c 'text="Close"' smoke/sanct-boss-ui.xml)" "1"
adb shell input keyevent BACK; sleep 2
# 5. Landscape: no window; Today and a +1 stay on screen.
adb shell settings put system accelerometer_rotation 0; adb shell settings put system user_rotation 1; sleep 4
dump_ui sanct-land > /dev/null
adb exec-out screencap -p > smoke/sanct-land.png
sa "landscape: Today on screen" "$(grep -c 'text="Today"' smoke/sanct-land-ui.xml)" "1"
# A landscape phone is only ~320-400 dp tall: the +1 may sit one short scroll down (no window takes room there).
if [ "$(plus_count sanct-land)" -lt 1 ]; then
  lsz=$(adb shell wm size | grep -o '[0-9]*x[0-9]*' | tail -1); lh=${lsz%x*}; lw=${lsz#*x}
  adb shell input swipe $((lw / 2)) $((lh * 7 / 10)) $((lw / 2)) $((lh * 3 / 10)) 400; sleep 2; dump_ui sanct-land > /dev/null
  echo "landscape: +1 found after one scroll"
fi
sa "landscape: a +1 on screen (one scroll at most)" "$([ "$(plus_count sanct-land)" -ge 1 ] && echo yes || echo no)" "yes"
adb shell settings put system user_rotation 0; sleep 3
r=$(hook --es test_p8home clean); echo "$r"
check sanct-home
echo "W1-SANCT device checks failed: $sa_fail"
crashes=$((crashes + sa_fail))
fi
