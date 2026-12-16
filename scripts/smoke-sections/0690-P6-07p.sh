# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "P6-07p"; then
step "P6-07p sanctuary proof: sanctuary, memorial and expedition grounds on the village renderer, Hobbies Test only"
# A Hobbies Test-only page (Settings > About > Sanctuary test), synthetic companions in memory only: nothing saved, paid,
# synced or sent. Checks: each place is built (painted puppet pieces present) and draws while on screen, hundreds of
# companions are counted, placed by their lifecycle state (finished in the sanctuary, fallen in the memorial, revived
# back with the hero and still remembered), listed once each and searchable/filterable, the picture rotates and culls
# instead of drawing all of them, a stone tap opens its memorial panel, a tap walks the hero, Motion Off is a still
# frame, viewing every place leaves the hero save file byte-identical, +1 still works. Recordings for the VDES-07 taste
# card go into the log as base64 ("=====MP4 <name>" ... "=====END").
p607p_fail=0
p607p() { if [ "$2" = "$3" ]; then echo "P6-07p ok: $1"; else echo "P6-07p FAILED: $1 (got '$2', expected '$3')"; p607p_fail=$((p607p_fail + 1)); fi; }
sanctuary_route() { timeout 60 adb shell am start -W -n $ACT --es open_route settings/sanctuary > /dev/null; sleep "${1:-6}"; }
for k in animator_duration_scale transition_animation_scale window_animation_scale; do adb shell settings put global $k 1; done
hook --es test_ui set: > /dev/null
# p607p_built <view> <sky> <size>: waits (max ~30 s) until the last successful build is exactly that one; prints the answer.
p607p_built() { local r i; for i in $(seq 1 10); do r=$(hook --es test_p607p get); [ "$(val "$r" SHOWN_VIEW)/$(val "$r" BUILT_SKY)/$(val "$r" BUILT_SIZE)" = "$1/$2/$3" ] && break; sleep 1; done; echo "$r"; }
# Restart so the app reads the animation setting switched on above (the proof's settings live in memory, so set them after).
adb shell am force-stop $PKG
sanctuary_route 8
hook --es test_p607p set:view=SANCTUARY,sky=default,size=600,painted=1,tour=0,style=CINEMATIC,query=,family=all,state=all > /dev/null
# The hero file after start-up has settled: viewing every place below must leave it byte-identical.
sleep 4; sha0=$(val "$(hook --es test_p607p get)" SAVE_SHA)
r=$(p607p_built SANCTUARY dusk 600); echo "$r" | grep -E "^(SHOWN|ERROR|BUILDS|SIZE|IN_SANCTUARY|WITH_HERO|REMEMBERED|FALLEN|REVIVED|TRIPS|PAINTED_READY)="
p607p "the Hobbies Test may show the sanctuary" "$(val "$r" ALLOWED)" "true"
p607p "the sanctuary is built without an error" "$(val "$r" ERROR)/$(val "$r" SHOWN_VIEW)/$(val "$r" BUILT_SIZE)" "none/SANCTUARY/600"
p607p "the painted puppet pieces are loaded" "$(val "$r" PAINTED_READY)" "true"
p607p "600 synthetic companions" "$(val "$r" SIZE)" "600"
p607p "every lifecycle state is placed right (finished/fallen/revived/others)" "$(val "$r" STATES_OK)" "true"
p607p "every companion is one row in the list (reachable without the picture)" "$(val "$r" ROWS)/$(val "$r" ALL_LISTED)" "600/true"
p607p "most companions are not drawn at once (drawn $(val "$r" DRAWN), not in picture $(val "$r" CULLED))" "$([ "$(val "$r" DRAWN)" -ge 2 ] && [ "$(val "$r" DRAWN)" -le 40 ] && [ "$(val "$r" CULLED)" -ge 280 ] && echo yes || echo no)" "yes"
a=$(val "$r" FRAMES); sleep 3; b=$(val "$(hook --es test_p607p get)" FRAMES)
p607p "the sanctuary draws frames while on screen" "$([ "$b" -gt $(( a + 20 )) ] && echo yes || echo "$a -> $b")" "yes"
hook --es test_p607p set:stats=reset > /dev/null; sleep 5
r=$(hook --es test_p607p get)
echo "P6-07p info: sanctuary frame draw time with 600 companions: avg $(val "$r" AVG_MS) ms, p95 $(val "$r" P95_MS) ms, worst $(val "$r" MAX_MS) ms over $(val "$r" STAT_FRAMES) frames"
# Search and filters.
r=$(hook --es test_p607p set:family=MANGA,state=FINISHED); n1=$(val "$r" ROWS)
p607p "family + status filter narrows the list ($n1 rows)" "$([ "$n1" -gt 0 ] && [ "$n1" -lt 600 ] && echo yes || echo no)" "yes"
r=$(hook --es test_p607p set:family=all,state=all,query=title_17); p607p "search 'title 17' finds titles 17 and 170-179" "$(val "$r" ROWS)" "11"
hook --es test_p607p set:query= > /dev/null
# Tap to walk, the camera follows.
r=$(hook --es test_p607p walk:1500); p607p "a tap sets where the hero walks" "$(val "$r" TARGET)" "1500.0"
r=$(hook --es test_p607p probe); p607p "the hero is walking 1.5 s later (moved $(val "$r" MOVED_BY))" "$(awk -v m="$(val "$r" MOVED_BY)" 'BEGIN{print (m + 0 > 50) ? "yes" : "no"}')" "yes"
# The memorial: remembered falls (fallen + revived) are listed, a stone tap opens its panel.
hook --es test_p607p set:view=MEMORIAL > /dev/null; r=$(p607p_built MEMORIAL night 600)
p607p "the memorial is built" "$(val "$r" ERROR)/$(val "$r" SHOWN_VIEW)/$(val "$r" BUILT_SKY)" "none/MEMORIAL/night"
p607p "every remembered fall is a row" "$(val "$r" ROWS)/$(val "$r" ALL_LISTED)" "$(val "$r" REMEMBERED)/true"
r=$(hook --es test_p607p tap:262); p607p "a stone tap opens its memorial panel" "$([ "$(val "$r" SELECTED)" != none ] && echo "$(val "$r" PANEL)")" "3"
# The expedition grounds: read-only history, walkers drawn.
hook --es test_p607p set:view=GROUNDS > /dev/null; r=$(p607p_built GROUNDS day 600)
p607p "the expedition grounds are built" "$(val "$r" ERROR)/$(val "$r" SHOWN_VIEW)/$(val "$r" BUILT_SKY)" "none/GROUNDS/day"
p607p "every expedition is a history row" "$(val "$r" ROWS)/$(val "$r" ALL_LISTED)" "40/true"
# Every sky builds in every place.
for v in SANCTUARY MEMORIAL GROUNDS; do for sk in dawn day dusk night; do
  hook --es test_p607p set:view=$v,sky=$sk > /dev/null; r=$(p607p_built "$v" "$sk" 600)
  p607p "$v at $sk is built" "$(val "$r" ERROR)/$(val "$r" SHOWN_VIEW)/$(val "$r" BUILT_SKY)" "none/$v/$sk"
done; done
hook --es test_p607p set:sky=default,size=120 > /dev/null
# Demo recordings (bigger, sharper screen; reset afterwards).
adb shell wm size 720x1440; adb shell wm density 300; sleep 3
for combo in SANCTUARY:dusk:300 SANCTUARY:day:300 MEMORIAL:night:300 GROUNDS:day:120 GROUNDS:dusk:120; do
  v=${combo%%:*}; rest=${combo#*:}; sk=${rest%%:*}; n=${rest#*:}; name="p607p-$(echo "$v" | tr 'A-Z' 'a-z')-$sk"
  hook --es test_p607p set:view=$v,sky=$sk,size=$n,tour=0,style=CINEMATIC > /dev/null
  hook --es test_p607p walk:300 > /dev/null
  sanctuary_route 5
  for _ in $(seq 1 12); do [ "$(val "$(hook --es test_p607p get)" WALKING)" = false ] && break; sleep 2; done
  hook --es test_p607p set:tour=1 > /dev/null
  adb shell screenrecord --time-limit 16 --bit-rate 3000000 /sdcard/p607p.mp4 > /dev/null 2>&1
  hook --es test_p607p set:tour=0 > /dev/null
  if adb pull /sdcard/p607p.mp4 "smoke/$name.mp4" > /dev/null 2>&1; then
    echo "=====MP4 $name"; base64 -w 4000 "smoke/$name.mp4"; echo "=====END $name"
  else echo "P6-07p info: no recording for $combo"; fi
done
adb shell wm size reset; adb shell wm density reset; sleep 3
hook --es test_p607p set:view=SANCTUARY,sky=default,size=120 > /dev/null
check p607p-looks
# Motion Off: one still frame; a tap moves the hero at once.
hook --es test_ui set:motion=OFF > /dev/null
sanctuary_route 6
r=$(hook --es test_p607p walk:900); p607p "Motion Off: the picture is a still frame" "$(val "$r" STILL)" "true"
p607p "Motion Off: a tap moves the hero at once" "$(val "$r" HERO_X)/$(val "$r" WALKING)" "900.0/false"
a=$(val "$(hook --es test_p607p get)" FRAMES); sleep 4; b=$(val "$(hook --es test_p607p get)" FRAMES)
p607p "Motion Off: no new frames beyond a redraw or two" "$([ "$b" -le $(( a + 3 )) ] && echo yes || echo "$a -> $b")" "yes"
hook --es test_ui set: > /dev/null
# Off screen: another screen open, no frames.
sanctuary_route 5
timeout 60 adb shell am start -W -n $ACT --es open_route settings > /dev/null; sleep 4
a=$(val "$(hook --es test_p607p get)" FRAMES); sleep 3; b=$(val "$(hook --es test_p607p get)" FRAMES)
p607p "off screen: no sanctuary frames" "$([ "$b" -le $(( a + 1 )) ] && echo yes || echo "$a -> $b")" "yes"
# Viewing gave nothing: the hero save file is byte-identical after visiting every place.
p607p "the hero save is unchanged after visiting every place (no grant, no regrant)" "$(val "$(hook --es test_p607p get)" SAVE_SHA)" "$sha0"
sanctuary_route 4
r=$(hook --es test_plus_one 1)
p607p "core: +1 after the sanctuary" "$(val "$r" PLUS)" "ok"
for k in animator_duration_scale transition_animation_scale window_animation_scale; do adb shell settings put global $k 0; done
check p607p
echo "P6-07p device checks failed: $p607p_fail"
crashes=$((crashes + p607p_fail))
fi
