# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "WIDGET-SKIN"; then
step "WIDGET-SKIN widgets in the phone's skin (D945-D947): a skin switch repaints the real widgets, each skin drawn, look only"
# The Widget lab (Hobbies Test only) hosts the REAL widgets like a launcher (P7-07). A skin switch (the same call as
# Settings > Appearance > Skin) must repaint every hosted widget without the app restarting, draw them without errors and
# under the picture cap. Nothing is saved by the widgets (they only read the skin). Screenshots per skin for the owner.
ws_fail=0
ws() { if [ "$2" = "$3" ]; then echo "WIDGET-SKIN ok: $1"; else echo "WIDGET-SKIN FAILED: $1 (got '$2', expected '$3')"; ws_fail=$((ws_fail + 1)); fi; }
ws_sum() { val "$1" HOST_UPDATES | tr ',' '\n' | cut -d: -f2 | awk '{s+=$1} END {print s+0}'; }
adb shell appwidget grantbind --package $PKG --user 0 > /dev/null 2>&1 || adb shell appwidget grantbind --package $PKG > /dev/null 2>&1
r=$(hook --es test_create_hero MONK); echo "$r" | head -1
ws_first=$(val "$(hook --es test_skin snap)" SKIN); echo "WIDGET-SKIN info: skin before: $ws_first"
hook --es test_p707 reset > /dev/null
adb shell wm size 1080x2280; adb shell wm density 360; sleep 3
timeout 60 adb shell am start -W -n $ACT --es open_route settings/widgetlab > /dev/null; sleep 12
r=$(hook --es test_p707 get); echo "$r" | grep -E "^(READY|BOUND|HOST_UPDATES)="
ws "seventeen real-widget previews are bound" "$(val "$r" BOUND)/$(val "$r" READY)" "17/true"
prev=$(ws_sum "$r")
for s in ARENA ARCHIPELAGO ORBIT; do
  r=$(hook --es test_skin "set:$s"); ws "the skin is $s" "$(val "$r" SKIN)" "$s"
  # Read each answer before the next hook (gotcha: later steps overwrite $r).
  for i in 1 2 3 4 5 6; do sleep 3; r=$(hook --es test_p707 get); now=$(ws_sum "$r"); [ "$now" -ge $((prev + 17)) ] && break; done
  ws "a switch to $s repaints every hosted widget (host updates $prev -> $now)" "$([ "$now" -ge $((prev + 17)) ] && echo yes || echo no)" "yes"
  ws "$s: no error while drawing or hosting" "$(val "$r" HERO_ERROR)/$(val "$r" HOST_ERROR)" "none/none"
  ws "$s: no flat fallback was needed (pictures under the cap)" "$(val "$r" FALLBACKS)" "0"
  prev=$now
  for g in 0 1 2 3; do
    hook --es test_p707 group:$g > /dev/null
    timeout 60 adb shell am start -W -n $ACT --es open_route settings/widgetlab > /dev/null; sleep 6
    adb exec-out screencap -p > "smoke/ws-$s-$g.png"; show_png "ws-$s-$g"
  done
  r=$(hook --es test_p707 get); prev=$(ws_sum "$r")
done
# Back to the skin the run started with (a switch only changes the look, D812).
r=$(hook --es test_skin "set:${ws_first:-CLASSIC}"); ws "the first skin is back" "$(val "$r" SKIN)" "${ws_first:-CLASSIC}"
adb shell wm size reset; adb shell wm density reset; sleep 2
check widget-skin
echo "WIDGET-SKIN device checks failed: $ws_fail"
crashes=$((crashes + ws_fail))
fi
