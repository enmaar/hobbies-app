# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "P7-07"; then
step "P7-07 widget looks proof (D282/D283): four looks, two sizes, the hero-only scene by time of day, Hobbies Test only"
# The app hosts its own lab widgets (Settings > Widgets > Widget lab) the way a launcher does, so the real Glance output is
# checked and screenshotted. The live widgets are unchanged; nothing is saved by the app, synced, paid or sent.
# Checks: twelve previews bound, every look and every time of day drawn, picture payload under the cap without fallback,
# the look chip changes only its own widget (per-instance state, D282), the set-up survives a restart, no busy redraws.
p707_fail=0
p707() { if [ "$2" = "$3" ]; then echo "P7-07 ok: $1"; else echo "P7-07 FAILED: $1 (got '$2', expected '$3')"; p707_fail=$((p707_fail + 1)); fi; }
# Hosting widgets needs Android's bind permission (on the phone: a one-time "Always allow"; here adb gives it).
adb shell appwidget grantbind --package $PKG --user 0 > /dev/null 2>&1 || adb shell appwidget grantbind --package $PKG > /dev/null 2>&1
r=$(hook --es test_create_hero MONK); echo "$r" | head -1
hook --es test_p707 reset > /dev/null
# Bigger, sharper screen for the owner's screenshots (reset afterwards).
adb shell wm size 1080x2280; adb shell wm density 360; sleep 3
timeout 60 adb shell am start -W -n $ACT --es open_route settings/widgetlab > /dev/null; sleep 10
r=$(hook --es test_p707 get); echo "$r" | grep -E "^(READY|BOUND|CONSENT|RENDERS|PAYLOAD|HERO_SKIES|ERROR|HOST_ERROR)="
p707 "the lab exists in Hobbies Test" "$(val "$r" ALLOWED)" "true"
p707 "the page was shown" "$(val "$r" SHOWN)" "true"
p707 "twelve previews are bound (no permission dialog needed)" "$(val "$r" BOUND)/$(val "$r" CONSENT)/$(val "$r" READY)" "12/false/true"
st=$(val "$r" STYLES)
p707 "each preview keeps its own look or time of day" "$(echo "$st" | tr ',' '\n' | grep -cE '^(wide|small)-(cozy|glass|minimal|cover):(cozy|glass|minimal|cover)$|^hero-(dawn|day|dusk|night):(dawn|day|dusk|night)$')" "12"
p707 "a wide preview's look matches its slot" "$(echo "$st" | tr ',' '\n' | grep -c '^wide-glass:glass$')" "1"
# Every look is drawn (Glance session per preview), and every time of day of the hero scene.
for i in 1 2 3 4 5 6; do r=$(hook --es test_p707 get); [ "$(val "$r" HERO_SKIES)" = "dawn,day,dusk,night" ] && [ "$(val "$r" RENDERS | tr ',' '\n' | grep -c ':')" = 4 ] && break; sleep 3; done
p707 "all four looks were drawn ($(val "$r" RENDERS))" "$(val "$r" RENDERS | tr ',' '\n' | cut -d: -f1 | tr '\n' ' ')" "cover cozy glass minimal "
p707 "the hero scene was drawn at dawn, day, dusk and night" "$(val "$r" HERO_SKIES)" "dawn,day,dusk,night"
p707 "picture payload of every look stays under the cap ($(val "$r" PAYLOAD_MAX) <= $(val "$r" CAP))" "$([ "$(val "$r" PAYLOAD_MAX)" -le "$(val "$r" CAP)" ] && echo yes || echo no)" "yes"
p707 "the hero scene picture stays under the cap ($(val "$r" HERO_PAYLOAD))" "$([ "$(val "$r" HERO_PAYLOAD)" -gt 0 ] && [ "$(val "$r" HERO_PAYLOAD)" -le "$(val "$r" CAP)" ] && echo yes || echo no)" "yes"
p707 "no flat fallback was needed" "$(val "$r" FALLBACKS)" "0"
p707 "no error while drawing or hosting" "$(val "$r" ERROR)/$(val "$r" HOST_ERROR)" "none/none"
echo "P7-07 info: a Hobbies Test stand-in cover was used for a title without a cover: $(val "$r" SAMPLE_COVER)"
p707 "the Cover look really sends a cover picture (real or stand-in, $(val "$r" PAYLOAD))" "$([ "$(val "$r" PAYLOAD | tr ',' '\n' | grep '^cover:' | cut -d: -f2)" -ge 135000 ] 2>/dev/null && echo yes || echo no)" "yes"
p707 "+1 is offered on the lab widgets (not driving)" "$([ "$(val "$r" PLUS_SHOWN)" -gt 0 ] 2>/dev/null && echo yes || echo no)" "yes"
# Screenshots for the owner's look card (D283): wide, small, hero scene.
for g in 0 1 2; do
  hook --es test_p707 group:$g > /dev/null
  timeout 60 adb shell am start -W -n $ACT --es open_route settings/widgetlab > /dev/null; sleep 6
  adb exec-out screencap -p > smoke/p707-group-$g.png; show_png p707-group-$g
done
check p707-looks
# Per instance (D282): the look chip's own action changes only that preview, and the hosted preview really repaints.
hook --es test_p707 group:0 > /dev/null
timeout 60 adb shell am start -W -n $ACT --es open_route settings/widgetlab > /dev/null; sleep 6
u0=$(val "$(hook --es test_p707 get)" HOST_UPDATES | tr ',' '\n' | grep '^wide-cozy:' | cut -d: -f2)
r=$(hook --es test_p707 cycle:wide-cozy); p707 "the look chip's action ran" "$(val "$r" CYCLE)" "ok"
st=$(val "$r" STYLES)
p707 "the tapped preview moved to the next look" "$(echo "$st" | tr ',' '\n' | grep -c '^wide-cozy:glass$')" "1"
p707 "the other previews kept theirs" "$(echo "$st" | tr ',' '\n' | grep -cE '^small-cozy:cozy$|^wide-glass:glass$|^hero-night:night$')" "3"
sleep 5; u1=$(val "$(hook --es test_p707 get)" HOST_UPDATES | tr ',' '\n' | grep '^wide-cozy:' | cut -d: -f2)
p707 "the hosted preview received the new look ($u0 -> $u1 updates)" "$([ "${u1:-0}" -gt "${u0:-0}" ] && echo yes || echo no)" "yes"
# Flat fallback (design §3): with a tiny cap the picture looks fall back to the flat card; then the normal cap again.
f0=$(val "$(hook --es test_p707 cap:1000)" FALLBACKS)
hook --es test_p707 setup > /dev/null; sleep 8
r=$(hook --es test_p707 cap:off)
p707 "over the cap the looks fall back to the flat card ($f0 -> $(val "$r" FALLBACKS))" "$([ "$(val "$r" FALLBACKS)" -gt "${f0:-0}" ] && echo yes || echo no)" "yes"
hook --es test_p707 setup > /dev/null; sleep 5
# Restart: the previews are reused (not bound again), and the set-up puts every look back.
adb shell am force-stop $PKG
timeout 60 adb shell am start -W -n $ACT --es open_route settings/widgetlab > /dev/null; sleep 10
r=$(hook --es test_p707 get)
p707 "after a restart the twelve previews are still bound" "$(val "$r" BOUND)/$(val "$r" READY)" "12/true"
p707 "the set-up put the tapped preview back to its own look" "$(val "$r" STYLES | tr ',' '\n' | grep -c '^wide-cozy:cozy$')" "1"
# Update budget (C09 slice): nothing redraws on its own while nothing changes (20 s idle on the page).
sleep 6; a=$(val "$(hook --es test_p707 get)" RENDER_TOTAL); sleep 20; b=$(val "$(hook --es test_p707 get)" RENDER_TOTAL)
p707 "no redraws while idle ($a -> $b)" "$b" "$a"
# Shared wording table (fixed sample titles).
r=$(hook --es test_p707 wording)
p707 "wording: chapters of a total" "$(val "$r" WORD_MANGA)" "12 of 40 chapters"
p707 "wording: an estimate says so" "$(val "$r" WORD_ESTIMATE)" "about 3 h left (estimated)"
p707 "wording: measured playtime says by whom" "$(val "$r" WORD_GAME)" "12 h played · measured by Steam"
p707 "wording: a streak tier from newer rules shows the plain day count" "$(val "$r" WORD_STREAK_NEWER)" "🔥 40 days"
adb shell wm size reset; adb shell wm density reset; sleep 3
# Core: +1 still works after the lab.
r=$(hook --es test_plus_one 1)
p707 "core: +1 still works" "$(val "$r" PLUS)" "ok"
check p707
echo "P7-07 device checks failed: $p707_fail"
crashes=$((crashes + p707_fail))
fi
