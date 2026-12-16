# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "P6-05p"; then
step "P6-05p village proof: the illustrated village map and the walking village (D258 = A) (D255/D256), Hobbies Test only"
# A Hobbies Test-only page (Settings > About > Village test), in memory only: nothing saved, paid, synced or sent.
# Checks: the map (default view, D258 = A) is built from existing painted art (east gate = P4-10 lab picture), it draws while
# on screen and stops off screen, a tap on a place selects it and the camera zooms in, a tap on the sky clears it,
# locked places show no name, every entity is a row in "Who is here" and the search finds one, the walking strip still
# works (walk, camera, 500 spirits culled), Motion Off and calm hours (Reduced) give a still frame, +1 still works.
# Frame times are printed (info). Recordings go into the log as base64 ("=====MP4 <name>" ... "=====END").
p605p_fail=0
p605p() { if [ "$2" = "$3" ]; then echo "P6-05p ok: $1"; else echo "P6-05p FAILED: $1 (got '$2', expected '$3')"; p605p_fail=$((p605p_fail + 1)); fi; }
village_route() { timeout 60 adb shell am start -W -n $ACT --es open_route settings/village > /dev/null; sleep "${1:-6}"; }
for k in animator_duration_scale transition_animation_scale window_animation_scale; do adb shell settings put global $k 1; done
hook --es test_ui set: > /dev/null
# Restart so the app reads the animation setting switched on above (it reads it at start).
adb shell am force-stop $PKG
village_route 8
# The page state lives in the app process: set it after the restart (review), then let it rebuild.
# motion=FULL: the emulator runs at any hour, and quiet hours (21:00-04:00) rightly give a still frame (checked below).
hook --es test_p605p set:mode=MAP,crowd=0,sky=dusk,weather=CLEAR,tour=0,companions=1,gate=1,tier=5,style=CINEMATIC,motion=FULL > /dev/null
hook --es test_p605p select:none > /dev/null; sleep 5
r=$(hook --es test_p605p get); echo "$r" | grep -E "^(MODE|SHOWN|ERROR|BUILDS|GATE_PAINTED|HERO_PAINTED)="
p605p "the Hobbies Test may show the village" "$(val "$r" ALLOWED)" "true"
p605p "the map is the default view" "$(val "$r" MODE)" "MAP"
p605p "the map is built without an error" "$(val "$r" ERROR)" "none"
p605p "the map picture is on screen" "$([ "$(val "$r" SHOWN)" != none ] && echo yes || echo no)" "yes"
p605p "the map hero is the painted monk" "$(val "$r" HERO_PAINTED)" "true"
a=$(val "$r" FRAMES); t1=$(val "$r" LOOP_TICKS); sleep 3; r=$(hook --es test_p605p get); b=$(val "$r" FRAMES); t2=$(val "$r" LOOP_TICKS)
p605p "the map draws frames while on screen" "$([ "$b" -gt $(( a + 20 )) ] && echo yes || echo "$a -> $b")" "yes"
p605p "the frame loop runs while on screen" "$([ "$t2" -gt $(( t1 + 20 )) ] && echo yes || echo "$t1 -> $t2")" "yes"
p605p "hero, 2 companions and 6 places are rows in Who is here" "$(val "$r" ENTITIES)/$(val "$r" LISTED)/$(val "$r" ALL_REACHABLE)" "9/9/true"
# A tap on a place selects it and the camera zooms in; a tap on the sky clears it.
r=$(hook --es test_p605p tap:0.5,0.61); p605p "a tap on your home selects it" "$(val "$r" TAP_HIT)/$(val "$r" SELECTED_ROW)" "bld:home/Your home"
sleep 3; r=$(hook --es test_p605p get)
p605p "the camera zoomed in on it (zoom $(val "$r" MAP_ZOOM))" "$(awk -v z="$(val "$r" MAP_ZOOM)" 'BEGIN{print (z >= 1.18) ? "yes" : "no"}')" "yes"
r=$(hook --es test_p605p tap:0.5,0.04); p605p "a tap on the sky clears the selection" "$(val "$r" TAP_HIT)/$(val "$r" SELECTED)" "none/none"
sleep 3; r=$(hook --es test_p605p get)
p605p "the camera returns to the whole map (zoom $(val "$r" MAP_ZOOM))" "$(awk -v z="$(val "$r" MAP_ZOOM)" 'BEGIN{print (z < 1.03) ? "yes" : "no"}')" "yes"
# The spoiler wall: locked places have no name anywhere; opening the gate shows its name and the lab picture.
r=$(hook --es test_p605p select:rgn:reading-hill); p605p "a locked region's row shows no name" "$(val "$r" SELECTED_ROW)" "Locked place"
p605p "the locked shrine path's row shows no name" "$(val "$r" GATE_ROW)" "Locked place"
hook --es test_p605p set:gate=0 > /dev/null; sleep 4; r=$(hook --es test_p605p get)
p605p "the open shrine path shows its name, built without an error" "$(val "$r" GATE_ROW)/$(val "$r" ERROR)" "Shrine path/none"
p605p "the open shrine path uses the lab region picture" "$(val "$r" GATE_PAINTED)" "true"
hook --es test_p605p set:gate=1 > /dev/null; hook --es test_p605p select:none > /dev/null
# The search in Who is here finds one spirit among 500 (the list is the real way in, not a copy of itself).
hook --es test_p605p set:crowd=500,query=Lantern_spirit_500 > /dev/null; sleep 3; r=$(hook --es test_p605p get)
p605p "500 spirits on the map: all 509 entities are rows" "$(val "$r" ENTITIES)/$(val "$r" LISTED)/$(val "$r" ALL_REACHABLE)" "509/509/true"
p605p "the search finds exactly that spirit" "$(val "$r" FILTERED)" "Lantern spirit 500"
hook --es test_p605p set:query=,crowd=100 > /dev/null
# Every sky and weather builds and draws on the map.
for sk in dawn day night dusk; do
  hook --es test_p605p set:sky=$sk > /dev/null; sleep 3; r=$(hook --es test_p605p get)
  p605p "map sky $sk is built and drawn" "$(val "$r" SKY)/$(val "$r" ERROR)/$([ "$(val "$r" SHOWN)" != none ] && echo shown)" "$sk/none/shown"
done
for w in PETALS MIST RAIN CLEAR; do
  hook --es test_p605p set:weather=$w > /dev/null; sleep 1; r=$(hook --es test_p605p get)
  p605p "map weather $w draws" "$(val "$r" WEATHER)/$(val "$r" ERROR)" "$w/none"
done
# The walking strip (kept as the comparison view): tap to walk, the camera follows, 500 spirits culled.
hook --es test_p605p set:mode=STRIP,crowd=0 > /dev/null; sleep 5
r=$(hook --es test_p605p get); p605p "the strip is built and on screen" "$(val "$r" MODE)/$(val "$r" ERROR)/$([ "$(val "$r" SHOWN)" != none ] && echo shown)" "STRIP/none/shown"
p605p "the strip gate uses the lab picture; the hero the painted monk" "$(val "$r" GATE_PAINTED)/$(val "$r" HERO_PAINTED)" "true/true"
r=$(hook --es test_p605p walk:1700); p605p "a tap sets where the hero walks" "$(val "$r" TARGET)" "1700.0"
r=$(hook --es test_p605p probe); p605p "the hero is walking 1.5 s later (moved $(val "$r" MOVED_BY))" "$(awk -v m="$(val "$r" MOVED_BY)" 'BEGIN{print (m + 0 > 50) ? "yes" : "no"}')" "yes"
sleep 9; r=$(hook --es test_p605p get)
p605p "the hero arrives exactly" "$(val "$r" HERO_X)/$(val "$r" WALKING)" "1700.0/false"
p605p "the camera followed him (cam $(val "$r" CAM), expected 1340)" "$(awk -v c="$(val "$r" CAM)" 'BEGIN{print (c > 1330 && c <= 1340.01) ? "yes" : "no"}')" "yes"
hook --es test_p605p set:crowd=500,stats=reset > /dev/null; sleep 6
r=$(hook --es test_p605p get); echo "$r" | grep -E "^(ENTITIES|LISTED|DRAWN|CULLED|AVG_MS|P95_MS|MAX_MS|STAT_FRAMES)="
echo "P6-05p info: strip draw-call time with 500 spirits: avg $(val "$r" AVG_MS) ms, p95 $(val "$r" P95_MS) ms, worst $(val "$r" MAX_MS) ms over $(val "$r" STAT_FRAMES) frames"
p605p "strip: all 513 entities are rows in Who is here" "$(val "$r" ENTITIES)/$(val "$r" LISTED)/$(val "$r" ALL_REACHABLE)" "513/513/true"
p605p "strip: spirits outside the view are skipped (culled $(val "$r" CULLED), drawn $(val "$r" DRAWN))" "$([ "$(val "$r" CULLED)" -gt 150 ] && [ "$(val "$r" DRAWN)" -lt 400 ] && [ "$(val "$r" DRAWN)" -gt 1 ] && echo yes || echo no)" "yes"
p605p "strip: frames keep coming with 500 spirits" "$([ "$(val "$r" STAT_FRAMES)" -gt 30 ] && echo yes || echo "$(val "$r" STAT_FRAMES)")" "yes"
hook --es test_p605p set:mode=MAP,crowd=500,stats=reset > /dev/null; sleep 6
r=$(hook --es test_p605p get)
echo "P6-05p info: map draw-call time with 500 spirits: avg $(val "$r" AVG_MS) ms, p95 $(val "$r" P95_MS) ms, worst $(val "$r" MAX_MS) ms over $(val "$r" STAT_FRAMES) frames"
# Real frame timing from Android (info only; the numbers above are the draw-call record time).
adb shell dumpsys gfxinfo $PKG reset > /dev/null; sleep 5
adb shell dumpsys gfxinfo $PKG | grep -E "Total frames rendered|Janky frames|50th percentile|90th percentile|99th percentile" | sed 's/^/P6-05p info: gfxinfo (map, 500 spirits) /'
hook --es test_p605p set:crowd=100 > /dev/null
# Demo recordings of the map (bigger, sharper screen; reset afterwards): visit home, the locked gate, the lantern house.
adb shell wm size 720x1440; adb shell wm density 300; sleep 3
for combo in dusk:PETALS night:CLEAR day:CLEAR; do
  sk=${combo%%:*}; w=${combo#*:}; name="p605p-map-$sk-$(echo "$w" | tr 'A-Z' 'a-z')"
  hook --es test_p605p set:mode=MAP,sky=$sk,weather=$w,style=CINEMATIC,crowd=14 > /dev/null
  hook --es test_p605p select:none > /dev/null
  village_route 6
  adb shell screenrecord --time-limit 15 --bit-rate 3000000 /sdcard/p605p.mp4 > /dev/null 2>&1 &
  rec=$!
  sleep 2; hook --es test_p605p select:bld:home > /dev/null
  sleep 4; hook --es test_p605p select:rgn:east-gate > /dev/null
  sleep 4; hook --es test_p605p select:bld:neighbour-east > /dev/null
  sleep 3; hook --es test_p605p select:none > /dev/null
  wait $rec
  if adb pull /sdcard/p605p.mp4 "smoke/$name.mp4" > /dev/null 2>&1; then
    echo "=====MP4 $name"; base64 -w 4000 "smoke/$name.mp4"; echo "=====END $name"
  else echo "P6-05p info: no recording for $combo"; fi
done
adb shell wm size reset; adb shell wm density reset; sleep 3
hook --es test_p605p set:sky=dusk,weather=CLEAR,style=CINEMATIC,crowd=100 > /dev/null
village_route 5
check p605p-looks
# Motion Off: one still frame; a tap selects at once (still reachable, no animation). The app's own level from here.
hook --es test_p605p set:motion=auto > /dev/null
hook --es test_ui set:motion=OFF > /dev/null
village_route 6
r=$(hook --es test_p605p select:bld:home); p605p "Motion Off: the map is a still frame" "$(val "$r" STILL)" "true"
p605p "Motion Off: a selection zooms at once" "$(awk -v z="$(val "$r" MAP_ZOOM)" 'BEGIN{print (z >= 1.18) ? "yes" : "no"}')" "yes"
a=$(val "$(hook --es test_p605p get)" FRAMES); sleep 4; b=$(val "$(hook --es test_p605p get)" FRAMES)
p605p "Motion Off: no new frames beyond a redraw or two" "$([ "$b" -le $(( a + 3 )) ] && echo yes || echo "$a -> $b")" "yes"
# Calm hours, car and bedtime give Reduced motion: also a still frame (review).
hook --es test_ui set:motion=REDUCED > /dev/null
village_route 6
r=$(hook --es test_p605p get); p605p "Reduced motion (calm hours): a still frame" "$(val "$r" STILL)" "true"
hook --es test_ui set: > /dev/null
hook --es test_p605p select:none > /dev/null
# Quiet hours (21:00-04:00 device time) are calm hours too: the app's level gives a still frame then (info only).
r=$(hook --es test_p605p get); echo "P6-05p info: device hour $(adb shell date +%H | tr -d '\r'), app motion level gives STILL=$(val "$r" STILL)"
hook --es test_p605p set:motion=FULL > /dev/null
# Off screen: another screen open, no frames and no loop ticks (the frame loop stops with the page).
village_route 5
timeout 60 adb shell am start -W -n $ACT --es open_route settings > /dev/null; sleep 4
r=$(hook --es test_p605p get); a=$(val "$r" FRAMES); t1=$(val "$r" LOOP_TICKS); sleep 3
r=$(hook --es test_p605p get); b=$(val "$r" FRAMES); t2=$(val "$r" LOOP_TICKS)
p605p "off screen: no village frames" "$([ "$b" -le $(( a + 1 )) ] && echo yes || echo "$a -> $b")" "yes"
p605p "off screen: the frame loop is stopped" "$([ "$t2" -le $(( t1 + 1 )) ] && echo yes || echo "$t1 -> $t2")" "yes"
r=$(hook --es test_plus_one 1)
p605p "core: +1 after the village" "$(val "$r" PLUS)" "ok"
hook --es test_p605p set:motion=auto > /dev/null
for k in animator_duration_scale transition_animation_scale window_animation_scale; do adb shell settings put global $k 0; done
# End on another screen, not on the village (review).
timeout 60 adb shell am start -W -n $ACT --es open_route settings > /dev/null; sleep 3
check p605p
echo "P6-05p device checks failed: $p605p_fail"
crashes=$((crashes + p605p_fail))
fi
