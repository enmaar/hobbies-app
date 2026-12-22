# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "P1-ORBITC"; then
step "P1-ORBITC Orbit Constellation (D840): the Orbit Home stage only, at the S26 Ultra's size"
# Hobbies Test only; made-up titles (test_p8home). Pictures: Ink Wyrm with Quick picked and with Bedtime picked, the
# +1 feedback with Undo, 2x text, and a fight without art. Checks: the five places, the picked one, the boss's name
# and the Up next row above the dock (the lower interface is unchanged).
oc_fail=0
oc() { if [ "$2" = "$3" ]; then echo "OK: $1"; else echo "FAILED: $1 (got '$2', expected '$3')"; oc_fail=$((oc_fail + 1)); fi; }
oc_bounds() { grep -o "$2[^>]*bounds=\"[^\"]*\"" "smoke/$1-ui.xml" | head -1 | grep -o 'bounds="[^"]*"' | grep -o '[0-9]\+' | tr '\n' ' '; }
oc_tap() { local b; b=$(oc_bounds "$1" "$2"); [ -z "$b" ] && return 1; set -- $b; adb shell input tap $(( ($1 + $3) / 2 )) $(( ($2 + $4) / 2 )); }
oc_shot() { adb exec-out screencap -p > "smoke/$1.png"; }
oc_home() { adb shell am force-stop $PKG; timeout 60 adb shell am start -W -n $ACT > /dev/null; sleep 6; dump_ui "$1-0" > /dev/null
  oc_tap "$1-0" 'content-desc="Quick moments, ' && sleep 2; dump_ui "$1" > /dev/null; }
T="P8 Sanctuary manga"
r=$(hook --es test_create_hero KNIGHT); echo "$r" | head -1
r=$(hook --es test_p8home wyrm); echo "$r" | head -2
adb shell wm size 720x1560; adb shell wm density 280; sleep 3
hook --es test_skin set:ORBIT > /dev/null
oc_home oc-home; oc_shot oc-home
for mm in "In the car" "Quick moments" "Steam Deck" "Big screen" "Bedtime"; do
  oc "the $mm place is on the stage" "$(grep -c "content-desc=\"$mm, " smoke/oc-home-ui.xml)" "1"
done
oc "Quick is the picked place" "$(grep -o 'content-desc="Quick moments, [^>]*' smoke/oc-home-ui.xml | grep -o 'selected="[a-z]*"' | head -1)" 'selected="true"'
b=$(oc_bounds oc-home 'content-desc="Up next, ' | awk '{print $4}'); d=$(oc_bounds oc-home "content-desc=\"Add 1 chapter to $T\"" | awk '{print $2}')
if [ -n "$b" ] && [ -n "$d" ] && [ "$b" -le "$d" ]; then echo "OK: the Up next row is above the dock"; else echo "FAILED: Up next row vs dock ($b vs $d)"; oc_fail=$((oc_fail + 1)); fi
oc "the boss's name is shown" "$(grep -c 'content-desc="Boss Ink Wyrm' smoke/oc-home-ui.xml)" "1"
show_png oc-home
if oc_tap oc-home 'content-desc="Bedtime, '; then sleep 2; dump_ui oc-bed > /dev/null; oc_shot oc-bed; show_png oc-bed
  oc "a tap on Bedtime picks it" "$(grep -o 'content-desc="Bedtime, [^>]*' smoke/oc-bed-ui.xml | grep -o 'selected="[a-z]*"' | head -1)" 'selected="true"'; fi
oc_home oc-h2
if oc_tap oc-h2 "content-desc=\"Add 1 chapter to $T\""; then sleep 1; oc_shot oc-log; show_png oc-log; dump_ui oc-log > /dev/null; oc_tap oc-log 'text="Undo"' && sleep 2; fi
timeout 20 adb shell settings put system font_scale 2.0 > /dev/null 2>&1; sleep 2
oc_home oc-big; oc_shot oc-big; show_png oc-big
timeout 20 adb shell settings put system font_scale 1.0 > /dev/null 2>&1; sleep 2
r=$(hook --es test_p8home oni); echo "$r" | head -1
oc_home oc-nopic; oc_shot oc-nopic; show_png oc-nopic
adb shell wm size reset; adb shell wm density reset; sleep 3
hook --es test_skin set:CLASSIC > /dev/null
r=$(hook --es test_p8home clean); echo "$r" | head -1
echo "P1-ORBITC device checks failed: $oc_fail"
crashes=$((crashes + oc_fail))
fi
