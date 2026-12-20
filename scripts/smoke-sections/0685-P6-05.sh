# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "P6-05"; then
step "P6-05 living world: the village from the save (map + walking village, D258 A), locked places, restore, calm frames, Home preview (Hobbies Test only, G06/G22 open)"
# Route `world` (Hero > Visit your village). The village is derived from the save (read only) and the static catalog;
# made-up facts (set:ach=...) live in memory only. Checks: built from the save (home = the save's worn home), locked
# places nameless with no entry, places open only from achievements / bosses / story (D260 A), every entity is a row
# (500 synthetic spirits, culled), tap and walk, the same world after a backup + restore round trip (derived, nothing
# stored), Motion Off and Reduced give a still frame, the loop stops off screen, the Home preview (off by default), +1.
p605_fail=0
p605() { if [ "$2" = "$3" ]; then echo "P6-05 ok: $1"; else echo "P6-05 FAILED: $1 (got '$2', expected '$3')"; p605_fail=$((p605_fail + 1)); fi; }
world_route() { timeout 60 adb shell am start -W -n $ACT --es open_route world > /dev/null; sleep "${1:-6}"; }
for k in animator_duration_scale transition_animation_scale window_animation_scale; do adb shell settings put global $k 1; done
hook --es test_ui set: > /dev/null
adb shell am force-stop $PKG
world_route 8
# Read before anything is set: a fresh Hobbies Test has the Home preview off (D257).
r=$(hook --es test_p605 get); p605 "the Home preview is off by default" "$(val "$r" PREVIEW)" "false"
hook --es test_p605 set:mode=MAP,crowd=0,motion=FULL,sky=dusk,facts=save,query= > /dev/null; sleep 5
r=$(hook --es test_p605 get); echo "$r" | grep -E "^(LIVE|MODE|SHOWN|ERROR|CATALOG_ERROR|FACTS|HOME_TIER|SAVE_HOME|KILLS|OPEN|CREW|MANIFEST)="
p605 "the Hobbies Test shows the village" "$(val "$r" LIVE)" "true"
p605 "the map opens first, built without an error" "$(val "$r" MODE)/$(val "$r" ERROR)/$(val "$r" CATALOG_ERROR)" "MAP/none/none"
p605 "the map is on screen" "$([ "$(val "$r" SHOWN)" != none ] && echo yes || echo no)" "yes"
p605 "the village home is the save's home (B27-T04)" "$(val "$r" FACTS)/$(val "$r" HOME_TIER)" "save/$(val "$r" SAVE_HOME)"
p605 "your home is always open" "$(val "$r" OPEN | tr '|' '\n' | grep -c '^bld:home$')" "1"
p605 "locked places: no name, no entry" "$(val "$r" LOCKED_NAMED)/$(val "$r" LOCKED_ENTRY)" "0/0"
p605 "every entity is a row" "$(val "$r" ALL_REACHABLE)" "true"
a=$(val "$r" FRAMES); t1=$(val "$r" LOOP_TICKS); sleep 3; r=$(hook --es test_p605 get); b=$(val "$r" FRAMES); t2=$(val "$r" LOOP_TICKS)
p605 "the map draws while on screen" "$([ "$b" -gt $(( a + 20 )) ] && echo yes || echo "$a -> $b")" "yes"
p605 "the frame loop runs while on screen" "$([ "$t2" -gt $(( t1 + 20 )) ] && echo yes || echo "$t1 -> $t2")" "yes"
# D260 A: places open only from real achievements, bosses and story (made-up facts, in memory).
r=$(hook --es test_p605 set:ach=,kills=0,story=0,tier=2)
p605 "nothing earned: only the home is open, 6 silhouettes" "$(val "$r" OPEN)/$(val "$r" LOCKED)/$(val "$r" LOCKED_NAMED)" "bld:home/6/0"
p605 "an old home tier is the village home" "$(val "$r" HOME_TIER)" "2"
r=$(hook --es test_p605 set:ach=first+finish1); p605 "first log + first finish: lanterns and the library" "$(val "$r" OPEN)" "bld:home|bld:library|dec:lantern-1|dec:lantern-2"
r=$(hook --es test_p605 set:kills=1); p605 "a beaten boss opens the treasure vault" "$(val "$r" OPEN | tr '|' '\n' | grep -c '^bld:vault$')" "1"
r=$(hook --es test_p605 set:story=1); p605 "a validated story chapter opens the shrine path" "$(val "$r" OPEN | tr '|' '\n' | grep -c '^rgn:shrine-path$')" "1"
p605 "still no locked name or entry" "$(val "$r" LOCKED_NAMED)/$(val "$r" LOCKED_ENTRY)" "0/0"
sleep 4
# A tap on the home selects it and the camera pushes in; a locked place's row says only "Locked place".
r=$(hook --es test_p605 tap:0.5,0.61); p605 "a tap on your home selects it" "$(val "$r" TAP_HIT)/$(val "$r" SELECTED_ROW)" "bld:home/Your home"
sleep 3; r=$(hook --es test_p605 get)
p605 "the camera zoomed in (zoom $(val "$r" MAP_ZOOM))" "$(awk -v z="$(val "$r" MAP_ZOOM)" 'BEGIN{print (z >= 1.18) ? "yes" : "no"}')" "yes"
r=$(hook --es test_p605 select:bld:observatory); p605 "a locked building's row shows no name" "$(val "$r" SELECTED_ROW)" "Locked place"
hook --es test_p605 select:none > /dev/null
# 500 synthetic spirits: every entity a row, the search finds one.
r=$(hook --es test_p605 set:crowd=500,query=Lantern_spirit_500); sleep 3; r=$(hook --es test_p605 get)
p605 "500 spirits: every entity is a row" "$(val "$r" ALL_REACHABLE)/$([ "$(val "$r" LISTED)" = "$(val "$r" ENTITIES)" ] && echo same)" "true/same"
p605 "the search finds exactly that spirit" "$(val "$r" FILTERED)" "spirit:500"
# The walking village: tap to walk, the camera follows, spirits off screen are skipped.
hook --es test_p605 set:mode=STRIP,query=,stats=reset > /dev/null; sleep 6
r=$(hook --es test_p605 get); p605 "the walking village is built and on screen" "$(val "$r" MODE)/$(val "$r" ERROR)/$([ "$(val "$r" SHOWN)" != none ] && echo shown)" "STRIP/none/shown"
p605 "strip: spirits outside the view are skipped (culled $(val "$r" CULLED), drawn $(val "$r" DRAWN))" "$([ "$(val "$r" CULLED)" -gt 150 ] && [ "$(val "$r" DRAWN)" -lt 400 ] && echo yes || echo no)" "yes"
echo "P6-05 info: strip draw-call time with 500 spirits: avg $(val "$r" AVG_MS) ms, p95 $(val "$r" P95_MS) ms, worst $(val "$r" MAX_MS) ms over $(val "$r" STAT_FRAMES) frames"
hook --es test_p605 set:crowd=0 > /dev/null
r=$(hook --es test_p605 walk:1700); p605 "a tap sets where the hero walks" "$(val "$r" TARGET)" "1700.0"
r=$(hook --es test_p605 probe); p605 "the hero is walking 1.5 s later (moved $(val "$r" MOVED_BY))" "$(awk -v m="$(val "$r" MOVED_BY)" 'BEGIN{print (m + 0 > 50) ? "yes" : "no"}')" "yes"
sleep 9; r=$(hook --es test_p605 get); p605 "the hero arrives exactly" "$(val "$r" HERO_X)/$(val "$r" WALKING)" "1700.0/false"
hook --es test_p605 set:mode=MAP > /dev/null
check p605-world
# AC4: restore rebuilds the identical world (derived from the save; nothing about the world is stored).
hook --es test_p605 set:facts=save > /dev/null; sleep 2
before=$(val "$(hook --es test_p605 get)" WORLD_IDS)
r=$(hook --es test_backup_now 1); p605 "a backup is made" "$(val "$r" BACKUP)" "ok"
newest=$(adb shell "run-as $PKG sh -c 'ls files/backups/'" | tr -d '\r' | grep '^hobbies-.*\.json$' | sort | tail -1)
adb shell "run-as $PKG sh -c 'cp files/backups/$newest files/p605.json'"
r=$(hook --es test_restore_file p605.json); p605 "the backup restores" "$(val "$r" RESTORE)" "Restored"
world_route 6
r=$(hook --es test_p605 get)
p605 "after restore: the same world (same places, same open/locked)" "$(val "$r" WORLD_IDS)" "$before"
p605 "after restore: the village home is still the save's home" "$(val "$r" HOME_TIER)" "$(val "$r" SAVE_HOME)"
# Calm: Motion Off and Reduced (calm hours, car, bedtime) give a still frame; a tap still acts at once.
hook --es test_p605 set:motion=auto > /dev/null
hook --es test_ui set:motion=OFF > /dev/null
world_route 6
r=$(hook --es test_p605 select:bld:home); p605 "Motion Off: a still frame, the selection zooms at once" "$(val "$r" STILL)/$(awk -v z="$(val "$r" MAP_ZOOM)" 'BEGIN{print (z >= 1.18) ? "zoomed" : "no"}')" "true/zoomed"
a=$(val "$(hook --es test_p605 get)" FRAMES); sleep 4; b=$(val "$(hook --es test_p605 get)" FRAMES)
p605 "Motion Off: no new frames beyond a redraw or two" "$([ "$b" -le $(( a + 3 )) ] && echo yes || echo "$a -> $b")" "yes"
hook --es test_ui set:motion=REDUCED > /dev/null
world_route 6
r=$(hook --es test_p605 get); p605 "Reduced motion (calm hours, car, bedtime): a still frame" "$(val "$r" STILL)" "true"
hook --es test_ui set: > /dev/null
hook --es test_p605 select:none > /dev/null; hook --es test_p605 set:motion=FULL > /dev/null
# Off screen: the loop stops with the page.
world_route 5
timeout 60 adb shell am start -W -n $ACT --es open_route settings > /dev/null; sleep 4
r=$(hook --es test_p605 get); a=$(val "$r" FRAMES); t1=$(val "$r" LOOP_TICKS); sleep 3
r=$(hook --es test_p605 get); b=$(val "$r" FRAMES); t2=$(val "$r" LOOP_TICKS)
p605 "off screen: no village frames and the loop is stopped" "$([ "$b" -le $(( a + 1 )) ] && [ "$t2" -le $(( t1 + 1 )) ] && echo yes || echo "$a -> $b, $t1 -> $t2")" "yes"
# The Home preview (off by default, checked above): switched on it shows one still picture on Home. A fresh start opens
# on the Home tab (`open_route home` is not a route); the counter starts again at 0 with the new process.
hook --es test_p605 set:preview=1 > /dev/null
adb shell am force-stop $PKG
timeout 60 adb shell am start -W -n $ACT > /dev/null; sleep 8
# B1a round 2 (F10): optional cards sit after every moment, so scroll to the end of Home first (swipes follow the screen size).
p605z=$(adb shell wm size | grep -o '[0-9]*x[0-9]*' | tail -1); p605w=${p605z%x*}; p605h=${p605z#*x}
for i in 1 2 3 4 5; do adb shell input swipe $((p605w / 2)) $((p605h * 7 / 10)) $((p605w / 2)) $((p605h * 3 / 10)) 400; sleep 1; done; sleep 2
r=$(hook --es test_p605 get); p605 "switched on, Home shows the small village (built without an error)" "$([ "$(val "$r" PREVIEW_BUILDS)" -ge 1 ] && echo yes || echo "$(val "$r" PREVIEW_BUILDS)")/$(val "$r" PREVIEW)/$(val "$r" ERROR)" "yes/true/none"
p605 "the Home preview keeps one flat picture, not the map layers (D671)" "$(val "$r" PREVIEW_FLAT)" "$(val "$r" PREVIEW_BUILDS)"
check p605-home-preview
hook --es test_p605 set:preview=0,motion=auto > /dev/null
r=$(hook --es test_plus_one 1); p605 "core: +1 after the village" "$(val "$r" PLUS)" "ok"
for k in animator_duration_scale transition_animation_scale window_animation_scale; do adb shell settings put global $k 0; done
timeout 60 adb shell am start -W -n $ACT --es open_route settings > /dev/null; sleep 3
check p605
echo "P6-05 device checks failed: $p605_fail"
crashes=$((crashes + p605_fail))
fi
