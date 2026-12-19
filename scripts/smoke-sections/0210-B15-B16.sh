# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "B15-B16"; then
step "B15-B16 Hero navigation and motion"
# 11. B15: the Hero parts are tiles with their counts (no clipped sideways row), deep links open a part, Back returns
#     to the overview first, the break is one tap away, and at the largest text every tile stays inside the screen.
#     B16: screens change with Motion Full (animations switched on for this part), Motion Off and Remove animations
#     without a crash, and the core +1 still works. (Sound, buzz, weapon flight and house crossfade: owner phone test.)
b15_fail=0
W=$(adb shell wm size | grep -o '[0-9]*x[0-9]*' | tail -1 | cut -dx -f1); H=$(adb shell wm size | grep -o '[0-9]*x[0-9]*' | tail -1 | cut -dx -f2)
[ -z "$W" ] && { W=320; H=640; }
hook --es test_ui set: > /dev/null
r=$(hook --es test_ui get); PAUSED_BEFORE=$(val "$r" PAUSED); echo "B15 info: break state before: $PAUSED_BEFORE"
timeout 60 adb shell am start -W -n $ACT --es open_route hero > /dev/null; sleep 6
# The painted hero card fills a small emulator screen: one slow swipe brings the tiles into view.
adb shell input swipe $((W / 2)) $((H * 70 / 100)) $((W / 2)) $((H * 30 / 100)) 1200; sleep 2
dump_ui b15-hero > /dev/null
# P5-15: since P5-05a/P5-08a there are eight tiles (four rows of two on the emulator) and more lines above them
# (companions, talk), so the last rows can sit below the fold after one swipe. A second slow swipe dumps the rest;
# the tiles of both dumps count (each tile found, never guessed), and both must stay inside the screen width.
cp smoke/b15-hero-ui.xml smoke/b15-hero-more-ui.xml
if [ "$(tiles_found b15-hero)" -lt 6 ]; then
  adb shell input swipe $((W / 2)) $((H * 70 / 100)) $((W / 2)) $((H * 40 / 100)) 1500; sleep 2
  dump_ui b15-hero-more > /dev/null
fi
b15_seen=0
for t in "Overview" "Bosses" "Quests" "Sticker book" "Skills" "Shop"; do
  cat smoke/b15-hero-ui.xml smoke/b15-hero-more-ui.xml | grep -q "content-desc=\"$t, " && b15_seen=$((b15_seen + 1))
done
# Phase 6 full runs: with the Phase 6 lines above the tiles, the first swipe can show no tile at all (then only the
# second dump has them): "inside" is judged on every dump that shows tiles, and any tile outside the width fails.
b15_inside=$(tiles_inside b15-hero); b15_more=$(tiles_inside b15-hero-more)
[ "$b15_inside" = none ] && b15_inside=$b15_more
[ "$b15_more" = no ] && b15_inside=no
b15 "B15: all six Hero parts are tiles on screen" "$b15_seen" "6"
b15 "B15: the tiles stay inside the screen" "$b15_inside" "yes"
b15 "B15: the sticker book tile shows its count" "$(cat smoke/b15-hero-ui.xml smoke/b15-hero-more-ui.xml | grep -o 'content-desc="Sticker book, [0-9]* of [0-9]*' | sort -u | grep -c .)" "1"
b15 "B15: the overview is open first" "$(cat smoke/b15-hero-ui.xml smoke/b15-hero-more-ui.xml | grep -o 'content-desc="Overview, Stats &amp; titles, showing"' | sort -u | grep -c .)" "1"
adb exec-out screencap -p > smoke/b15-hero.png
timeout 60 adb shell am start -W -n $ACT --es open_route hero/stickers > /dev/null; sleep 6
dump_ui b15-stickers > /dev/null
# The deep link scrolls to the part, so the sticker book's own heading is on screen.
b15 "B15: hero/stickers opens the card book (P5-12)" "$(grep -c 'text="Card book: [0-9]* of [0-9]*"' smoke/b15-stickers-ui.xml)" "1"
adb shell input keyevent BACK; sleep 3
dump_ui b15-back > /dev/null
b15 "B15: Back returns to the Hero overview first (still on Hero)" "$(grep -c 'content-desc="Overview, Stats &amp; titles, showing"' smoke/b15-back-ui.xml)" "1"
timeout 60 adb shell am start -W -n $ACT --es open_route hero > /dev/null; sleep 5
# The break link sits right under the tiles: swipe slowly until it is on screen (no fling past it).
link=""
for attempt in 1 2 3 4; do
  [ $attempt -gt 1 ] && { adb shell input swipe $((W / 2)) $((H * 65 / 100)) $((W / 2)) $((H * 40 / 100)) 1500; sleep 2; }
  dump_ui b15-break-link > /dev/null
  link=$(grep -o 'text="[^"]*Break &amp; streak freezes"[^>]*bounds="[^"]*"' smoke/b15-break-link-ui.xml | head -1 | grep -o 'bounds="[^"]*"' | grep -o '[0-9]\+' | tr '\n' ' ')
  [ -n "$link" ] && break
done
echo "B15 info: break link bounds: ${link:-not found}"
if [ -n "$link" ]; then set -- $link; adb shell input tap $(( ($1 + $3) / 2 )) $(( ($2 + $4) / 2 )); sleep 3; fi
dump_ui b15-break-dialog > /dev/null
b15 "B15: the break is one tap away (its dialog opens)" "$(grep -c 'text="Take a break"' smoke/b15-break-dialog-ui.xml)" "1"
adb exec-out screencap -p > smoke/b15-break-dialog.png
adb shell input keyevent BACK; sleep 2
r=$(hook --es test_ui get)
b15 "B15: closing the dialog changes no look" "$(val "$r" UI)" "{}"
b15 "B15: closing the dialog leaves the break (pause) state unchanged" "$(val "$r" PAUSED)" "$PAUSED_BEFORE"
b15 "B15: the break state was read" "$( [ -n "$PAUSED_BEFORE" ] && echo yes || echo no)" "yes"
hook --es test_ui set:textSize=LARGEST > /dev/null
adb shell am force-stop $PKG
timeout 60 adb shell am start -W -n $ACT --es open_route hero > /dev/null; sleep 7
# Review fix: all six tiles must be found (one tile per row at this size, so they may need a few slow swipes; each
# dump adds the tiles it sees) and every tile must end inside the screen width. Zero tiles can never pass.
seen=""; inside=yes
for attempt in 1 2 3 4 5; do
  adb shell input swipe $((W / 2)) $((H * 70 / 100)) $((W / 2)) $((H * 40 / 100)) 1500; sleep 2
  dump_ui b15-hero-largest > /dev/null
  for t in "Overview" "Bosses" "Quests" "Sticker book" "Skills" "Shop"; do
    grep -q "content-desc=\"$t, " smoke/b15-hero-largest-ui.xml && case "|$seen|" in *"|$t|"*) ;; *) seen="$seen|$t";; esac
  done
  [ "$(tiles_inside b15-hero-largest)" = no ] && inside=no
  [ "$(echo "$seen" | tr '|' '\n' | grep -c .)" -ge 6 ] && break
done
n_seen=$(echo "$seen" | tr '|' '\n' | grep -c .)
echo "B15 info: tiles seen at the largest text: $seen"
b15 "B15: largest text: all six tiles reachable" "$n_seen" "6"
b15 "B15: largest text: every tile stays inside the screen" "$inside" "yes"
adb exec-out screencap -p > smoke/b15-hero-largest.png
hook --es test_ui set: > /dev/null
# B16: Motion Full needs Android's animations on (the emulator starts with them off).
for k in animator_duration_scale transition_animation_scale window_animation_scale; do adb shell settings put global $k 1; done
adb shell am force-stop $PKG
# Tab and detail screen changes (hero, a Hero part, Week, a Settings page) and Back, with full motion.
for route in hero hero/stickers week settings/appearance hero; do
  timeout 60 adb shell am start -W -n $ACT --es open_route $route > /dev/null; sleep 3
done
adb shell input keyevent BACK; sleep 1; adb shell input keyevent BACK; sleep 1
check b16-full
timeout 60 adb shell am start -W -n $ACT --es open_route settings/appearance > /dev/null; sleep 4
scroll_to "Celebration sound" > /dev/null 2>&1
dump_ui b16-sound > /dev/null
b15 "B16: Settings › Appearance has the Celebration sound switch" "$(grep -c 'text="Celebration sound"' smoke/b16-sound-ui.xml)" "1"
scroll_to "Celebration buzz" > /dev/null 2>&1
dump_ui b16-buzz > /dev/null
b15 "B16: Settings › Appearance has the Celebration buzz switch" "$(grep -c 'text="Celebration buzz"' smoke/b16-buzz-ui.xml)" "1"
r=$(hook --es test_plus_one 1)
b15 "B16 core: +1 with animations on" "$(val "$r" PLUS)" "ok"
hook --es test_ui set:motion=OFF > /dev/null
for route in hero hero/stickers week settings/appearance; do timeout 60 adb shell am start -W -n $ACT --es open_route $route > /dev/null; sleep 3; done
check b16-motion-off
for k in animator_duration_scale transition_animation_scale window_animation_scale; do adb shell settings put global $k 0; done
hook --es test_ui set: > /dev/null
for route in hero hero/stickers week; do timeout 60 adb shell am start -W -n $ACT --es open_route $route > /dev/null; sleep 3; done
r=$(hook --es test_plus_one 1)
b15 "B16 core: +1 with Remove animations" "$(val "$r" PLUS)" "ok"
check b16-remove-animations
check b15
echo "B15-B16 device checks failed: $b15_fail"
crashes=$((crashes + b15_fail))

fi
