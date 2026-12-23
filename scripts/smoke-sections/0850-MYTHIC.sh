# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "MYTHIC"; then
step "MYTHIC Mythic V screens (D850): every screen opens in each skin, a skin switch on an open screen, 200 % text, a denser screen, entry speed"
# Hobbies Test only, public art only (CI never has the private study art: every screen shows its bundled fallback).
# Made-up titles (test_p8home). Pictures are made smaller before they go into the log. Everything is put back at the end.
my_fail=0
my() { if [ "$2" = "$3" ]; then echo "OK: $1"; else echo "FAILED: $1 (got '$2', expected '$3')"; my_fail=$((my_fail + 1)); fi; }
my_alive() { [ -n "$(timeout 15 adb shell pidof $PKG | tr -d '\r')" ] && echo yes || echo no; }
my_open() { timeout 60 adb shell am start -W -n $ACT --es open_route "$1" > /dev/null; sleep "${2:-4}"; }
my_restart() { adb shell am force-stop $PKG; timeout 60 adb shell am start -W -n $ACT > /dev/null; sleep 7; }
# A small JPEG of the screen into the log (about 60 KB instead of 1 MB).
my_shot() {
  adb exec-out screencap -p > "smoke/$1.png"
  if python3 -I -c "import PIL" 2> /dev/null; then
    python3 -I - "smoke/$1.png" "smoke/$1.jpg" <<'PY'
import sys
from PIL import Image
im = Image.open(sys.argv[1]).convert("RGB"); im.thumbnail((540, 1200)); im.save(sys.argv[2], quality=72)
PY
    echo "=====JPG $1"; base64 -w0 "smoke/$1.jpg"; echo; echo "=====END $1"
  else show_png "$1"; fi
}
r=$(hook --es test_create_hero KNIGHT); echo "$r" | head -1
r=$(hook --es test_p8home wyrm); echo "$r" | head -2
timeout 15 adb logcat -b crash -c > /dev/null 2>&1
# route | words the screen must show (its title)
# (a space inside the words is written "_": the list is split on spaces; big test part 1 found "Card book" split in two)
MY_SCREENS="home|Home hero|Hero m/companions|Companions world|Village m/wardrobe|Wardrobe library|Library m/cards|Card_book stats|Stats settings|Settings m/sanctuary|Sanctuary m/libraryall|Library m/statsall|Your_stats m/settingsall|Settings herotools|Quests herodetails|Hero_details"
for s in ARENA ARCHIPELAGO ORBIT; do
  hook --es test_skin "set:$s" > /dev/null
  my_restart
  for e in $MY_SCREENS; do
    route=${e%%|*}; want=${e#*|}; want=${want//_/ }; n=$(echo "$route" | tr '/' '-')
    [ "$route" = home ] && my_restart || my_open "$route"
    a=$(my_alive); my "$s $route: the app is still running" "$a" "yes"
    [ "$a" = yes ] || { traces "MYTHIC-$s-$n"; my_restart; continue; }
    dump_ui "my-$s-$n" > /dev/null
    c=$(grep -c "text=\"$want\"\|content-desc=\"$want\"" "smoke/my-$s-$n-ui.xml")
    my "$s $route: shows \"$want\"" "$([ "$c" -ge 1 ] && echo yes || echo no)" "yes"
    case $route in m/libraryall|m/statsall|m/settingsall|herotools|herodetails) ;; *) my_shot "my-$s-$n" ;; esac
  done
done
# The way to every full current list stays one tap away on the Mythic screens (no feature lost, D850): Stats' "All stats",
# Settings' menu "All settings (list)", Library's menu "Full list and Up next order", each tapped like a person would.
my_bounds() { grep -o "$2[^>]*bounds=\"[^\"]*\"" "smoke/$1-ui.xml" | head -1 | grep -o 'bounds="[^"]*"' | grep -o '[0-9]\+' | tr '\n' ' '; }
my_tap() { local b; b=$(my_bounds "$1" "$2"); [ -z "$b" ] && return 1; set -- $b; adb shell input tap $(( ($1 + $3) / 2 )) $(( ($2 + $4) / 2 )); sleep 3; }
for s in ARENA ARCHIPELAGO ORBIT; do
  hook --es test_skin "set:$s" > /dev/null; my_restart
  my_open stats; dump_ui "my-e-$s-stats" > /dev/null
  # "All stats" sits in the Reviews row at the foot of the page; on the CI emulator's small screen (and with the big-text
  # fixes, D864) it can be below the first view: scroll down up to 3 times, like the Backup row below.
  for k in 1 2 3; do grep -q 'text="All stats"' "smoke/my-e-$s-stats-ui.xml" && break
    adb shell input swipe 160 500 160 160 400; sleep 1; dump_ui "my-e-$s-stats" > /dev/null; done
  if my_tap "my-e-$s-stats" 'text="All stats"'; then dump_ui "my-e-$s-statsall" > /dev/null
    my "$s Stats: All stats opens the full statistics" "$(grep -c 'text="Your stats"' "smoke/my-e-$s-statsall-ui.xml")" "1"
  else my "$s Stats shows All stats" "no" "yes"; fi
  my_open settings; dump_ui "my-e-$s-settings" > /dev/null
  if my_tap "my-e-$s-settings" 'content-desc="More settings options"'; then dump_ui "my-e-$s-setmenu" > /dev/null
    if my_tap "my-e-$s-setmenu" 'text="All settings (list)"'; then dump_ui "my-e-$s-settingsall" > /dev/null
      # The Backup row can sit below the first view on the CI emulator's small screen: scroll down up to 3 times.
      for k in 1 2 3; do grep -q 'Backup' "smoke/my-e-$s-settingsall-ui.xml" && break
        adb shell input swipe 160 500 160 160 400; sleep 1; dump_ui "my-e-$s-settingsall" > /dev/null; done
      my "$s Settings: All settings opens the full list (Backup and sync row)" "$([ "$(grep -c 'Backup' "smoke/my-e-$s-settingsall-ui.xml")" -ge 1 ] && echo yes || echo no)" "yes"
    else my "$s Settings menu has All settings (list)" "no" "yes"; fi
  else my "$s Settings has its menu" "no" "yes"; fi
  my_open library; dump_ui "my-e-$s-library" > /dev/null
  if my_tap "my-e-$s-library" 'content-desc="More library options"'; then dump_ui "my-e-$s-libmenu" > /dev/null
    if my_tap "my-e-$s-libmenu" 'text="Full list and Up next order"'; then dump_ui "my-e-$s-libraryall" > /dev/null
      my "$s Library: the full list opens (its search field)" "$([ "$(grep -c 'Search\|search' "smoke/my-e-$s-libraryall-ui.xml")" -ge 1 ] && echo yes || echo no)" "yes"
    else my "$s Library menu has Full list and Up next order" "no" "yes"; fi
  else my "$s Library has its menu" "no" "yes"; fi
  my "$s: still running after the full lists" "$(my_alive)" "yes"
done
# 200 % text: the busiest screens stay usable (no crash; the title is still read out).
my_scale=$(timeout 20 adb shell settings get system font_scale | tr -d '\r'); case $my_scale in ''|null) my_scale=1.0 ;; esac
timeout 20 adb shell settings put system font_scale 2.0 > /dev/null 2>&1; sleep 2; my_restart
for e in "hero|Hero" "library|Library" "m/cards|Card book" "m/sanctuary|Sanctuary" "settings|Settings" "m/wardrobe|Wardrobe"; do
  route=${e%%|*}; want=${e#*|}; want=${want//_/ }; n=$(echo "$route" | tr '/' '-')
  my_open "$route"; my "200 % text, $route: still running" "$(my_alive)" "yes"
  dump_ui "my-big-$n" > /dev/null
  my "200 % text, $route: shows \"$want\"" "$([ "$(grep -c "text=\"$want\"" "smoke/my-big-$n-ui.xml")" -ge 1 ] && echo yes || echo no)" "yes"
  my_shot "my-big-$n"
done
timeout 20 adb shell settings put system font_scale "$my_scale" > /dev/null 2>&1; sleep 2
# A denser screen (fewer dp: like a small phone), drawn at 1.35 x the density.
DEN=$(adb shell wm density | grep -o '[0-9]*' | tail -1); [ -z "$DEN" ] && DEN=420
adb shell wm density "$((DEN * 135 / 100))"; sleep 3; my_restart
for e in "hero|Hero" "stats|Stats" "m/cards|Card book" "m/wardrobe|Wardrobe"; do
  route=${e%%|*}; n=$(echo "$route" | tr '/' '-')
  my_open "$route"; my "small screen, $route: still running" "$(my_alive)" "yes"; my_shot "my-small-$n"
done
adb shell wm density reset; sleep 3
# Entry speed (informational; an emulator without a GPU is slower than a phone): frames of each entry animation.
my_restart
for route in home hero m/cards stats m/sanctuary; do
  timeout 15 adb shell dumpsys gfxinfo $PKG reset > /dev/null 2>&1
  my_open "$route" 3
  echo "SPEED $route: $(timeout 15 adb shell dumpsys gfxinfo $PKG | grep -E 'Total frames rendered|Janky frames|90th percentile' | tr -d '\r' | tr '\n' ' ')"
done
# Last (a skin switch has made the CI emulator's graphics host exit before, D840 / F1-SKIN): a switch while a Mythic
# screen is open (the Sanctuary's animals roam): the screen follows, the app keeps running.
hook --es test_skin set:ARENA > /dev/null; my_restart; my_open m/sanctuary
for s in ORBIT ARCHIPELAGO CLASSIC ARENA; do
  hook --es test_skin "set:$s" > /dev/null; sleep 3
  my "switch to $s on the open Sanctuary: still running" "$(my_alive)" "yes"
done
dump_ui my-switch > /dev/null
my "after the switches the Sanctuary is on screen" "$([ "$(grep -c 'text="Sanctuary"' smoke/my-switch-ui.xml)" -ge 1 ] && echo yes || echo no)" "yes"
my_shot my-switch
# Only this app's crashes count (as in BIG2): the emulator's own launcher can crash when the text size changes.
fatal=$(timeout 15 adb logcat -b crash -d 2> /dev/null | grep -A1 "FATAL EXCEPTION" | grep -c "Process: $PKG")
my "no app crash recorded during the section" "$fatal" "0"
[ "$fatal" != 0 ] && timeout 15 adb logcat -b crash -d 2> /dev/null | head -60
hook --es test_skin set:CLASSIC > /dev/null
r=$(hook --es test_p8home clean); echo "$r" | head -1
echo "MYTHIC device checks failed: $my_fail"
crashes=$((crashes + my_fail))
fi
