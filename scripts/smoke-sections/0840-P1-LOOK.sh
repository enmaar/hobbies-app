# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "P1-LOOK"; then
step "P1-LOOK Phase 8 look rounds (owner 2026-12-22): the Art Director's pictures of the three skins at the S26 Ultra's size"
# Hobbies Test only; made-up titles (test_p8home). A short picture run for the look rounds: the full checks (P1-SKIN,
# F1-SKIN, recordings, 200 % text, small screens) run once, when the look is accepted. Each skin's pictures are printed as
# soon as they are taken (=====PNG blocks), so a slow emulator still leaves the earlier skins' pictures in the log.
# The size is the S26 Ultra's 411 x 891 dp, as 720 x 1560 px at 280 dpi (the emulator shows at most 1920 px in height).
pl_fail=0
pl() { if [ "$2" = "$3" ]; then echo "OK: $1"; else echo "FAILED: $1 (got '$2', expected '$3')"; pl_fail=$((pl_fail + 1)); fi; }
pl_bounds() { grep -o "$2[^>]*bounds=\"[^\"]*\"" "smoke/$1-ui.xml" | head -1 | grep -o 'bounds="[^"]*"' | grep -o '[0-9]\+' | tr '\n' ' '; }
pl_tap() { local b; b=$(pl_bounds "$1" "$2"); [ -z "$b" ] && return 1; set -- $b; adb shell input tap $(( ($1 + $3) / 2 )) $(( ($2 + $4) / 2 )); }
pl_tap_top() { local b; b=$(pl_bounds "$1" "$2"); [ -z "$b" ] && return 1; set -- $b; adb shell input tap $(( ($1 + $3) / 2 )) $(( $2 + 16 )); }
pl_hold() { local b; b=$(pl_bounds "$1" "$2"); [ -z "$b" ] && return 1; set -- $b; adb shell input swipe $(( ($1 + $3) / 2 )) $(( ($2 + $4) / 2 )) $(( ($1 + $3) / 2 )) $(( ($2 + $4) / 2 )) 900; }
pl_shot() { adb exec-out screencap -p > "smoke/$1.png"; }
pl_quick() { # name: Home after a restart with the Quick place picked (Smart order may put another moment first at night)
  adb shell am force-stop $PKG; timeout 60 adb shell am start -W -n $ACT > /dev/null; sleep 6; dump_ui "$1-0" > /dev/null
  pl_tap "$1-0" 'content-desc="Quick moments, ' && sleep 2; dump_ui "$1" > /dev/null
}
pl_above() { # name what pattern: the pattern's bottom edge is above the dock's +1 (the first view shows it whole)
  local b d; b=$(pl_bounds "$1" "$3" | awk '{print $4}'); d=$(pl_bounds "$1" 'content-desc="Add 1 chapter to ' | awk '{print $2}')
  if [ -n "$b" ] && [ -n "$d" ] && [ "$b" -le "$d" ]; then echo "OK: $s: $2 is fully above the dock"; else echo "FAILED: $s: $2 is not fully above the dock ($b vs $d)"; pl_fail=$((pl_fail + 1)); fi
}
T="P8 Sanctuary manga"
r=$(hook --es test_create_hero KNIGHT); echo "$r" | head -1
r=$(hook --es test_p8home wyrm); echo "$r" | head -2
adb shell wm size 720x1560; adb shell wm density 280; sleep 3
for s in ARENA ARCHIPELAGO ORBIT; do
  hook --es test_skin "set:$s" > /dev/null
  pl_quick "pl-$s-home"; pl_shot "pl-$s-home"
  pl "$s: the skin is on" "$(val "$(hook --es test_skin snap)" SKIN)" "$s"
  pl_above "pl-$s-home" "Up next (the quiet row)" 'content-desc="Up next, '
  pl_above "pl-$s-home" "the boss's name and HP" 'content-desc="Boss Ink Wyrm'
  pl_above "pl-$s-home" "the focus title" "text=\"$T\""
  if pl_tap "pl-$s-home" 'content-desc="Bedtime, '; then sleep 2; pl_shot "pl-$s-bed"; fi
  # Plus (D828): every place is one tap that selects it in place (the Archipelago islands' hit areas included).
  if [ "$s" = ARCHIPELAGO ]; then for mm in "In the car" "Quick moments" "Steam Deck" "Big screen" "Bedtime"; do
    if pl_tap "pl-$s-home" "content-desc=\"$mm, "; then sleep 1; dump_ui "pl-$s-isle" > /dev/null
      pl "$s: a tap on the $mm island selects it" "$(grep -o "content-desc=\"$mm, [^>]*" smoke/pl-$s-isle-ui.xml | grep -o 'selected="[a-z]*"' | head -1)" 'selected="true"'
    else pl "$s: the $mm island is on the map" "missing" "found"; fi
  done; fi
  pl_quick "pl-$s-h2"
  if pl_tap "pl-$s-h2" "content-desc=\"Add 1 chapter to $T\""; then
    sleep 1; dump_ui "pl-$s-undo" > /dev/null; pl_shot "pl-$s-undo"
    pl_tap "pl-$s-undo" 'text="Undo"' && sleep 2
  fi
  pl_quick "pl-$s-h3"
  if pl_tap_top "pl-$s-h3" 'content-desc="Boss Ink Wyrm'; then sleep 3; pl_shot "pl-$s-boss"; adb shell input keyevent 4; sleep 1; fi
  pl_quick "pl-$s-h4"
  if pl_hold "pl-$s-h4" "content-desc=\"Add 1 chapter to $T\""; then sleep 2; pl_shot "pl-$s-amount"; adb shell input keyevent 4; sleep 1; fi
  hook --es test_skin timer > /dev/null; pl_quick "pl-$s-h5"; pl_shot "pl-$s-timer"; hook --es test_skin untimer > /dev/null
  for route in hero library; do
    timeout 60 adb shell am start -W -n $ACT --es open_route "$route" > /dev/null; sleep 6
    dump_ui "pl-$s-$route" > /dev/null; pl_shot "pl-$s-$route"
  done
  grep -o '<node [^>]*\(Scene options\|Your hero\)[^>]*>' "smoke/pl-$s-hero-ui.xml" | head -3 | sed 's/^/HERO NODE: /'
  # 2x text: the row and the card reflow, the first view still reaches the dock.
  timeout 20 adb shell settings put system font_scale 2.0 > /dev/null 2>&1; sleep 2
  pl_quick "pl-$s-big"; pl_shot "pl-$s-big"
  timeout 20 adb shell settings put system font_scale 1.0 > /dev/null 2>&1; sleep 2
  for n in home bed undo boss amount timer hero library big; do [ -f "smoke/pl-$s-$n.png" ] && show_png "pl-$s-$n"; done
done
# The missing-picture case (a fight without art: the title's cover in the skin's frame).
r=$(hook --es test_p8home oni); echo "$r" | head -1
for s in ARENA ARCHIPELAGO ORBIT; do hook --es test_skin "set:$s" > /dev/null; pl_quick "pl-$s-nopic"; pl_shot "pl-$s-nopic"; show_png "pl-$s-nopic"; done
adb shell wm size reset; adb shell wm density reset; sleep 3
hook --es test_skin set:CLASSIC > /dev/null
r=$(hook --es test_p8home clean); echo "$r" | head -1
echo "P1-LOOK device checks failed: $pl_fail"
crashes=$((crashes + pl_fail))
fi
