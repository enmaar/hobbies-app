# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "P1-SKIN"; then
step "P1-SKIN Phase 8 P1 (D820): the three skins' own Home, boss view and Hero; moment pick, +1/Undo, timer, fallback, review pictures"
# Hobbies Test only. Made-up titles only (test_p8home: an Ink Wyrm manga, a Paper Oni manga without art). Everything
# this section changes is put back at its end. Each skin's pictures are printed into the job log (=====PNG blocks).
p1_fail=0
p1() { if [ "$2" = "$3" ]; then echo "OK: $1"; else echo "FAILED: $1 (got '$2', expected '$3')"; p1_fail=$((p1_fail + 1)); fi; }
p1_has() { if grep -q -- "$2" "smoke/$3-ui.xml"; then echo "OK: $1"; else echo "FAILED: $1 (not on screen: $2)"; p1_fail=$((p1_fail + 1)); fi; }
p1_bounds() { grep -o "$2[^>]*bounds=\"[^\"]*\"" "smoke/$1-ui.xml" | head -1 | grep -o 'bounds="[^"]*"' | grep -o '[0-9]\+' | tr '\n' ' '; }
p1_tap() { local b; b=$(p1_bounds "$1" "$2"); [ -z "$b" ] && return 1; set -- $b; adb shell input tap $(( ($1 + $3) / 2 )) $(( ($2 + $4) / 2 )); }
p1_hold() { local b; b=$(p1_bounds "$1" "$2"); [ -z "$b" ] && return 1; set -- $b; adb shell input swipe $(( ($1 + $3) / 2 )) $(( ($2 + $4) / 2 )) $(( ($1 + $3) / 2 )) $(( ($2 + $4) / 2 )) 900; }
p1_shot() { adb exec-out screencap -p > "smoke/$1.png"; }
p1_home() { adb shell am force-stop $PKG; timeout 60 adb shell am start -W -n $ACT > /dev/null; sleep 7; }
T="P8 Sanctuary manga"

# A hero must exist for fights to start (as in W1-SANCT); without one every boss check would be vacuous.
r=$(hook --es test_create_hero MONK); echo "$r" | head -1
r=$(hook --es test_p8home wyrm); echo "$r" | head -3
p1 "the made-up manga fights an Ink Wyrm" "$(val "$r" KIND)" "Ink Wyrm"
for s in ARENA ARCHIPELAGO ORBIT; do
  hook --es test_skin "set:$s" > /dev/null
  p1_home
  dump_ui "p1-$s-home" > /dev/null; p1_shot "p1-$s-home"
  # Every Home feature is on the first view, in every skin (D810: nothing dropped).
  p1_has "$s: the Quick place names its title and is picked" "content-desc=\"Quick moments, $T\"" "p1-$s-home"
  p1 "$s: exactly one moment place is picked" "$(grep -o 'content-desc="[A-Za-z ]*, [^"]*"[^>]*selected="true"' "smoke/p1-$s-home-ui.xml" | grep -c 'moments\|car\|Kobo\|Deck\|screen\|Bedtime')" "1"
  p1_has "$s: the boss with its real name and HP" 'content-desc="Boss Ink Wyrm' "p1-$s-home"
  p1_has "$s: Today's fraction" "moments done today" "p1-$s-home"
  p1_has "$s: What now?" 'text="What now?"' "p1-$s-home"
  p1_has "$s: the focus title" "text=\"$T\"" "p1-$s-home"
  p1_has "$s: Up next or Add next" 'text="Up next"\|text="Add next"' "p1-$s-home"
  p1_has "$s: the dock's +1 for the focus title" "content-desc=\"Add 1 chapter to $T\"" "p1-$s-home"
  p1_has "$s: the dock's timer for the focus title" "Start a session timer for $T" "p1-$s-home"
  for tab in Home Hero Library Stats Settings; do p1_has "$s: the $tab tab" "text=\"$tab\"" "p1-$s-home"; done
  # A tap on another moment only moves the focus: the dock follows it, nothing is written.
  r0=$(hook --es test_skin snap)
  p1_home; dump_ui "p1-$s-h2" > /dev/null
  if p1_tap "p1-$s-h2" 'content-desc="Bedtime, '; then
    sleep 2; dump_ui "p1-$s-bed" > /dev/null; p1_shot "p1-$s-bed"
    p1 "$s: Bedtime is now the picked place" "$(grep -o 'content-desc="Bedtime, [^"]*"[^>]*selected="true"' "smoke/p1-$s-bed-ui.xml" | wc -l | tr -d ' ')" "1"
    p1 "$s: the dock left the manga" "$(grep -c "content-desc=\"Add 1 chapter to $T\"" "smoke/p1-$s-bed-ui.xml")" "0"
    r=$(hook --es test_skin snap)
    p1 "$s: picking a moment writes no log" "$(val "$r" LOGS)" "$(val "$r0" LOGS)"
    p1 "$s: picking a moment writes no operation" "$(val "$r" OPS)" "$(val "$r0" OPS)"
  else echo "FAILED: $s: no Bedtime place to tap"; p1_fail=$((p1_fail + 1)); fi
  # +1 on the focus title, then its Undo (the shared feedback lane).
  p1_home; dump_ui "p1-$s-h3" > /dev/null
  if p1_tap "p1-$s-h3" "content-desc=\"Add 1 chapter to $T\""; then
    sleep 2; dump_ui "p1-$s-undo" > /dev/null; p1_shot "p1-$s-undo"
    r1=$(hook --es test_skin snap)
    p1 "$s: +1 wrote one log" "$(val "$r1" LOGS)" "$(( $(val "$r0" LOGS) + 1 ))"
    timeout 60 adb shell am start -n $ACT > /dev/null; sleep 1; dump_ui "p1-$s-undo2" > /dev/null
    if p1_tap "p1-$s-undo2" 'text="Undo"'; then
      sleep 3; r=$(hook --es test_skin snap)
      p1 "$s: Undo takes the +1 back" "$(val "$r" LOGS)" "$(val "$r0" LOGS)"
    else echo "FAILED: $s: no Undo after +1"; p1_fail=$((p1_fail + 1)); fi
  else echo "FAILED: $s: no +1 to tap"; p1_fail=$((p1_fail + 1)); fi
  # The amount sheet (hold the +1).
  p1_home; dump_ui "p1-$s-h4" > /dev/null
  if p1_hold "p1-$s-h4" "content-desc=\"Add 1 chapter to $T\""; then sleep 2; p1_shot "p1-$s-amount"; adb shell input keyevent 4; sleep 1; fi
  # The boss view: the skin's own encounter.
  p1_home; dump_ui "p1-$s-h5" > /dev/null
  if p1_tap "p1-$s-h5" 'content-desc="Boss Ink Wyrm'; then
    sleep 3; dump_ui "p1-$s-boss" > /dev/null; p1_shot "p1-$s-boss"
    p1_has "$s: the boss view's Fight history" 'text="Fight history  ›"' "p1-$s-boss"
    p1_has "$s: the boss view's HP numbers" ' HP"' "p1-$s-boss"
    adb shell input keyevent 4; sleep 1
  else echo "FAILED: $s: no boss to open"; p1_fail=$((p1_fail + 1)); fi
  # A running timer: Save stays in reach.
  hook --es test_skin timer > /dev/null
  p1_home; dump_ui "p1-$s-timer" > /dev/null; p1_shot "p1-$s-timer"
  p1_has "$s: a running session shows its Save" "Session running: $T" "p1-$s-timer"
  hook --es test_skin untimer > /dev/null
  # Hero and Library in the skin.
  for route in hero library; do
    timeout 60 adb shell am start -W -n $ACT --es open_route "$route" > /dev/null; sleep 6
    dump_ui "p1-$s-$route" > /dev/null; p1_shot "p1-$s-$route"
  done
  p1_has "$s: Hero keeps its parts" 'Bosses' "p1-$s-hero"
done
# The missing-picture case: a fight with no art shows the title's cover in the skin's frame, never a box or spinner.
r=$(hook --es test_p8home oni); echo "$r" | head -2
for s in ARENA ORBIT; do
  hook --es test_skin "set:$s" > /dev/null
  p1_home; p1_shot "p1-$s-nopic"
done
hook --es test_skin set:CLASSIC > /dev/null
r=$(hook --es test_p8home clean); echo "$r" | head -2
for s in ARENA ARCHIPELAGO ORBIT; do
  for n in home bed undo amount boss timer hero library; do [ -f "smoke/p1-$s-$n.png" ] && show_png "p1-$s-$n"; done
done
for s in ARENA ORBIT; do [ -f "smoke/p1-$s-nopic.png" ] && show_png "p1-$s-nopic"; done
check p1-skin
echo "P1-SKIN device checks failed: $p1_fail"
crashes=$((crashes + p1_fail))
fi
