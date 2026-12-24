# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "WIDGET-SKIN"; then
step "WIDGET-SKIN widgets in the phone's skin (D945-D947): a skin switch repaints the real widgets, each skin drawn, look only"
# The Widget lab (Hobbies Test only) hosts the REAL widgets like a launcher (P7-07). A skin switch (the same call as
# Settings > Appearance > Skin) must repaint every hosted widget without the app restarting, draw them without errors and
# under the picture cap. Nothing is saved by the widgets (they only read the skin). Screenshots per skin for the owner.
ws_fail=0
ws() { if [ "$2" = "$3" ]; then echo "WIDGET-SKIN ok: $1"; else echo "WIDGET-SKIN FAILED: $1 (got '$2', expected '$3')"; ws_fail=$((ws_fail + 1)); fi; }
# Hosted previews that got no new picture since $2 (both HOST_UPDATES lines "slot:n,...") among those the lab has drawn
# before (a preview scrolled below the list's edge never gets a view, so it can't be counted): "stale/counted".
ws_stale() { awk -v a="$1" -v b="$2" 'BEGIN { n = split(b, B, ","); for (i = 1; i <= n; i++) { split(B[i], kv, ":"); old[kv[1]] = kv[2] }
  m = split(a, A, ","); s = 0; c = 0; for (i = 1; i <= m; i++) { split(A[i], kv, ":"); if (old[kv[1]] + 0 > 0) { c++; if (kv[2] + 0 <= old[kv[1]] + 0) s++ } }
  print (m == 22 ? s "/" c : "99/0") }'; }
adb shell appwidget grantbind --package $PKG --user 0 > /dev/null 2>&1 || adb shell appwidget grantbind --package $PKG > /dev/null 2>&1
r=$(hook --es test_create_hero MONK); echo "$r" | head -1
ws_first=$(val "$(hook --es test_skin snap)" SKIN); echo "WIDGET-SKIN info: skin before: $ws_first"
hook --es test_p707 reset > /dev/null
adb shell wm size 1080x2280; adb shell wm density 360; sleep 3
timeout 60 adb shell am start -W -n $ACT --es open_route settings/widgetlab > /dev/null; sleep 12
r=$(hook --es test_p707 get); echo "$r" | grep -E "^(READY|BOUND|HOST_UPDATES)="
ws "twenty-two real-widget previews are bound (D955: with the five compact ones)" "$(val "$r" BOUND)/$(val "$r" READY)" "22/true"
# The lab only builds a preview's view once its group was shown: show all five first, so every preview can be counted.
for g in 0 1 2 3 4; do hook --es test_p707 group:$g > /dev/null; sleep 3; done
hook --es test_p707 group:0 > /dev/null; sleep 4
r=$(hook --es test_p707 get); prev=$(val "$r" HOST_UPDATES)
for s in ARENA ARCHIPELAGO ORBIT; do
  r=$(hook --es test_skin "set:$s"); ws "the skin is $s" "$(val "$r" SKIN)" "$s"
  # Read each answer before the next hook (gotcha: later steps overwrite $r).
  for i in 1 2 3 4 5 6 7 8; do sleep 3; r=$(hook --es test_p707 get); now=$(val "$r" HOST_UPDATES); stale=$(ws_stale "$now" "$prev"); [ "${stale%/*}" = 0 ] && break; done
  echo "WIDGET-SKIN info: host updates $prev -> $now"
  ws "a switch to $s repaints every drawn hosted widget (not repainted)" "${stale%/*}" "0"
  ws "$s: at least nineteen of the twenty-two previews were counted (a preview below the list edge has no view)" "$([ "${stale#*/}" -ge 19 ] && echo yes || echo "no (${stale#*/})")" "yes"
  # Review B F5: the compact previews (all on screen in their group) must be counted, so a missed repaint can't hide there.
  ws "$s: every compact preview was counted" "$(awk -v b="$prev" 'BEGIN { n = split(b, B, ","); c = 0; for (i = 1; i <= n; i++) { split(B[i], kv, ":"); if (kv[1] ~ /^compact-/ && kv[2] + 0 > 0) c++ }; print c }')" "5"
  ws "$s: no error while drawing or hosting" "$(val "$r" HERO_ERROR)/$(val "$r" HOST_ERROR)" "none/none"
  ws "$s: no flat fallback was needed (pictures under the cap)" "$(val "$r" FALLBACKS)" "0"
  for g in 0 1 2 3 4; do
    hook --es test_p707 group:$g > /dev/null
    timeout 60 adb shell am start -W -n $ACT --es open_route settings/widgetlab > /dev/null; sleep 6
    adb exec-out screencap -p > "smoke/ws-$s-$g.png"; show_png "ws-$s-$g"
  done
  r=$(hook --es test_p707 get); prev=$(val "$r" HOST_UPDATES)
done
# Back to the skin the run started with (a switch only changes the look, D812).
r=$(hook --es test_skin "set:${ws_first:-CLASSIC}"); ws "the first skin is back" "$(val "$r" SKIN)" "${ws_first:-CLASSIC}"
adb shell wm size reset; adb shell wm density reset; sleep 2
check widget-skin
echo "WIDGET-SKIN device checks failed: $ws_fail"
crashes=$((crashes + ws_fail))
fi
