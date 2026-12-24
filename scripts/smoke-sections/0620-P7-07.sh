# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "P7-07"; then
step "P7-07 widget looks (D282/D283/D461-D464): the real widgets in every look they offer, the hero scene by time of day"
# The app hosts its own copies of the REAL widgets (Settings > Widgets > Widget lab, Hobbies Test only) the way a launcher
# does, so the real Glance output is checked and screenshotted. A look lives in each widget's own Glance state (D282):
# nothing is saved by the app, synced, paid or sent. Checks: twenty-two previews bound (seventeen with looks + five compact, D955), every offered look and every time
# of day drawn, opt-in pictures under the cap, a look the widget doesn't offer is refused, a pick changes only its own
# widget and repaints it, flat fallback over the cap, restart reuse, the Settings list leaves lab previews out, no idle
# redraws, the shared wording table.
p707_fail=0
p707() { if [ "$2" = "$3" ]; then echo "P7-07 ok: $1"; else echo "P7-07 FAILED: $1 (got '$2', expected '$3')"; p707_fail=$((p707_fail + 1)); fi; }
# Hosting widgets needs Android's bind permission (on the phone: a one-time "Always allow"; here adb gives it).
adb shell appwidget grantbind --package $PKG --user 0 > /dev/null 2>&1 || adb shell appwidget grantbind --package $PKG > /dev/null 2>&1
r=$(hook --es test_create_hero MONK); echo "$r" | head -1
hook --es test_p707 reset > /dev/null
# Bigger, sharper screen for the owner's screenshots (reset afterwards).
adb shell wm size 1080x2280; adb shell wm density 360; sleep 3
timeout 60 adb shell am start -W -n $ACT --es open_route settings/widgetlab > /dev/null; sleep 12
r=$(hook --es test_p707 get); echo "$r" | grep -E "^(READY|BOUND|CONSENT|RENDERS|PAYLOAD|HERO_SKIES|HERO_ERROR|HOST_ERROR|PLACED|LAB_IDS)="
p707 "the lab exists in Hobbies Test" "$(val "$r" ALLOWED)" "true"
p707 "the page was shown" "$(val "$r" SHOWN)" "true"
p707 "twenty-two real-widget previews are bound (no permission dialog needed; D955 adds the five compact ones)" "$(val "$r" BOUND)/$(val "$r" CONSENT)/$(val "$r" READY)" "22/false/true"
st=$(val "$r" STYLES)
p707 "each preview keeps its own look or time of day" "$(echo "$st" | tr ',' '\n' | grep -cE '^(now|moment|streak|all)-(cozy|glass|minimal|cover):(cozy|glass|minimal|cover)$|^hero-(dawn|day|dusk|night):(dawn|day|dusk|night)$')" "17"
p707 "a preview's look matches its slot" "$(echo "$st" | tr ',' '\n' | grep -cE '^now-glass:glass$|^moment-minimal:minimal$|^all-glass:glass$')" "3"
# Every offered look of every widget is drawn (13 kind:look pairs), and every time of day of the hero scene.
for i in 1 2 3 4 5 6 7 8; do r=$(hook --es test_p707 get); [ "$(val "$r" HERO_SKIES)" = "dawn,day,dusk,night" ] && [ "$(val "$r" RENDERS | tr ',' '\n' | grep -c '=')" = 13 ] && break; sleep 3; done
p707 "every widget drew every look it offers ($(val "$r" RENDERS))" "$(val "$r" RENDERS | tr ',' '\n' | cut -d= -f1 | tr '\n' ' ')" "all:cozy all:glass all:minimal moment:cozy moment:glass moment:minimal now:cover now:cozy now:glass now:minimal streak:cozy streak:glass streak:minimal "
p707 "the hero scene was drawn at dawn, day, dusk and night" "$(val "$r" HERO_SKIES)" "dawn,day,dusk,night"
# An opt-in look sends no more than the cap, or than Cozy dark sends for the same widget (Glass = Cozy's pictures).
over=0
for kv in $(val "$r" PAYLOAD | tr ',' ' '); do
  k=${kv%%=*}; v=${kv#*=}; case "$k" in *:cozy) continue;; esac
  cz=$(val "$r" PAYLOAD | tr ',' '\n' | grep "^${k%%:*}:cozy=" | cut -d= -f2); lim=$(val "$r" CAP); [ "${cz:-0}" -gt "$lim" ] && lim=$cz
  [ "$v" -le "$lim" ] || { echo "P7-07 info: $k sends $v > $lim"; over=$((over + 1)); }
done
p707 "picture payload of every opt-in look stays under the cap or Cozy's own ($(val "$r" PAYLOAD))" "$over" "0"
p707 "the hero scene picture stays under the cap ($(val "$r" HERO_PAYLOAD))" "$([ "$(val "$r" HERO_PAYLOAD)" -gt 0 ] && [ "$(val "$r" HERO_PAYLOAD)" -le "$(val "$r" CAP)" ] && echo yes || echo no)" "yes"
p707 "no flat fallback was needed" "$(val "$r" FALLBACKS)" "0"
p707 "no error while drawing or hosting" "$(val "$r" HERO_ERROR)/$(val "$r" HOST_ERROR)" "none/none"
echo "P7-07 info: a Hobbies Test stand-in cover was used on a lab preview for a title without a cover: $(val "$r" SAMPLE_COVER)"
p707 "the Now widget's Cover look really sends a cover picture (real or stand-in, $(val "$r" PAYLOAD))" "$([ "$(val "$r" PAYLOAD | tr ',' '\n' | grep '^now:cover=' | cut -d= -f2)" -ge 135000 ] 2>/dev/null && echo yes || echo no)" "yes"
p707 "+1 is offered (not driving)" "$([ "$(val "$r" PLUS_SHOWN)" -gt 0 ] 2>/dev/null && echo yes || echo no)" "yes"
p707 "the Settings look list leaves the lab previews out ($(val "$r" LAB_IDS) lab ids)" "$(val "$r" PLACED)/$(val "$r" LAB_IDS)" "0/22"
# Screenshots: Now, tiles, streak + list, hero scene, compact (D955).
for g in 0 1 2 3 4; do
  hook --es test_p707 group:$g > /dev/null
  timeout 60 adb shell am start -W -n $ACT --es open_route settings/widgetlab > /dev/null; sleep 6
  adb exec-out screencap -p > smoke/p707-group-$g.png; show_png p707-group-$g
done
check p707-looks
# A look a widget doesn't offer is refused (the small tile has no Cover look, D462) and nothing is stored.
r=$(hook --es test_p707 set:moment-cozy:cover)
p707 "a look the widget doesn't offer is refused" "$(val "$r" SET)" "false"
p707 "the refused tile kept its look" "$(val "$r" STYLES | tr ',' '\n' | grep -c '^moment-cozy:cozy$')" "1"
# Per instance (D282): the pickers' own path changes only that widget, and the hosted widget really repaints.
hook --es test_p707 group:0 > /dev/null
timeout 60 adb shell am start -W -n $ACT --es open_route settings/widgetlab > /dev/null; sleep 6
u0=$(val "$(hook --es test_p707 get)" HOST_UPDATES | tr ',' '\n' | grep '^now-cozy:' | cut -d: -f2)
r=$(hook --es test_p707 cycle:now-cozy); p707 "the picker gave the Now widget its next look" "$(val "$r" CYCLE)" "glass"
st=$(val "$r" STYLES)
p707 "the picked widget moved to the new look" "$(echo "$st" | tr ',' '\n' | grep -c '^now-cozy:glass$')" "1"
p707 "the other widgets kept theirs" "$(echo "$st" | tr ',' '\n' | grep -cE '^moment-cozy:cozy$|^now-glass:glass$|^streak-minimal:minimal$|^hero-night:night$')" "4"
sleep 5; u1=$(val "$(hook --es test_p707 get)" HOST_UPDATES | tr ',' '\n' | grep '^now-cozy:' | cut -d: -f2)
p707 "the hosted widget received the new look ($u0 -> $u1 updates)" "$([ "${u1:-0}" -gt "${u0:-0}" ] && echo yes || echo no)" "yes"
# Flat fallback (design §3): with a tiny cap the opt-in picture looks fall back to the flat card; then the normal cap again.
# A set-up that changes nothing redraws nothing, so a widget is given a new opt-in look under the tiny cap (a real redraw).
f0=$(val "$(hook --es test_p707 cap:1000)" FALLBACKS)
r=$(hook --es test_p707 set:now-cozy:cover); p707 "a new look under the test cap was stored" "$(val "$r" SET)" "true"
sleep 8
r=$(hook --es test_p707 cap:off)
p707 "over the cap the opt-in looks fall back to the flat card ($f0 -> $(val "$r" FALLBACKS))" "$([ "$(val "$r" FALLBACKS)" -gt "${f0:-0}" ] && echo yes || echo no)" "yes"
hook --es test_p707 setup > /dev/null; sleep 5
# Restart: the previews are reused (not bound again), and the set-up puts every look back.
adb shell am force-stop $PKG
timeout 60 adb shell am start -W -n $ACT --es open_route settings/widgetlab > /dev/null; sleep 12
r=$(hook --es test_p707 get)
p707 "after a restart the twenty-two previews are still bound" "$(val "$r" BOUND)/$(val "$r" READY)" "22/true"
p707 "the set-up put the picked widget back to its own look" "$(val "$r" STYLES | tr ',' '\n' | grep -c '^now-cozy:cozy$')" "1"
# Update budget (C09 slice): nothing redraws on its own while nothing changes (20 s idle on the page).
sleep 6; a=$(val "$(hook --es test_p707 get)" RENDER_TOTAL); sleep 20; b=$(val "$(hook --es test_p707 get)" RENDER_TOTAL)
p707 "no redraws while idle ($a -> $b)" "$b" "$a"
# Shared wording table (fixed sample titles), also used by the progress notifications (D463).
r=$(hook --es test_p707 wording)
p707 "wording: chapters of a total" "$(val "$r" WORD_MANGA)" "12 of 40 chapters"
p707 "wording: an estimate says so" "$(val "$r" WORD_ESTIMATE)" "about 3 h left (estimated)"
p707 "wording: measured playtime says by whom" "$(val "$r" WORD_GAME)" "12 h played · measured by Steam"
p707 "wording: a game keeps its percent" "$(val "$r" WORD_GAME_PCT)" "12 h played · 40%"
p707 "wording: the tier badge" "$(val "$r" WORD_TIER_BADGE)" "🥈 Silver"
p707 "wording: a streak tier from newer rules shows the plain day count" "$(val "$r" WORD_STREAK_NEWER)" "🔥 40 days"
p707 "wording: progress with the time left (rows, tiles, car notification)" "$(val "$r" WORD_LINE)" "4 of 10 chapters · 2 h 5 min left"
# D461 on the real widgets: while the car is driving there is no +1 for the car pick (Now), the car row and the car tile.
r=$(hook --es test_p707 reset)
if [ "$(val "$r" HAS_CAR)" = "true" ]; then
  hook --es test_p707 drive:on > /dev/null; hook --es test_p707 setup > /dev/null; sleep 8
  r=$(hook --es test_p707 get)
  p707 "while driving the car +1 is hidden ($(val "$r" PLUS_HIDDEN) hidden, $(val "$r" PLUS_SHOWN) shown)" "$([ "$(val "$r" PLUS_HIDDEN)" -gt 0 ] 2>/dev/null && echo yes || echo no)" "yes"
  hook --es test_p707 drive:off > /dev/null; sleep 4; hook --es test_p707 reset > /dev/null; hook --es test_p707 setup > /dev/null; sleep 8
  r=$(hook --es test_p707 get)
  p707 "not driving: no +1 is hidden" "$(val "$r" PLUS_HIDDEN)" "0"
else
  echo "P7-07 info: no car pick on this emulator, the driving check is covered by the unit test only"
fi
adb shell wm size reset; adb shell wm density reset; sleep 3
# Core: +1 still works after the lab.
r=$(hook --es test_plus_one 1)
p707 "core: +1 still works" "$(val "$r" PLUS)" "ok"
check p707
echo "P7-07 device checks failed: $p707_fail"
crashes=$((crashes + p707_fail))
fi
