# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "MYTHIC-FIX"; then
step "MYTHIC-FIX screen fixes before launch (D890-D894): shared frame, title page, scroll pop-up, What now, Hero tools in each skin"
# Hobbies Test only, public art only, made-up titles (test_p8home). The skin is put back to the current look at the end.
# (The name contains MYTHIC, so the run uses the same swangle emulator as the other skin sections.)
mf_fail=0
mf() { if [ "$2" = "$3" ]; then echo "OK: $1"; else echo "FAILED: $1 (got '$2', expected '$3')"; mf_fail=$((mf_fail + 1)); fi; }
mf_has() { if grep -q -- "$2" "smoke/$3-ui.xml"; then echo "OK: $1"; else echo "FAILED: $1 (not on screen: $2)"; mf_fail=$((mf_fail + 1)); fi; }
mf_alive() { [ -n "$(timeout 15 adb shell pidof $PKG | tr -d '\r')" ] && echo yes || echo no; }
mf_open() { timeout 60 adb shell am start -W -n $ACT --es open_route "$1" > /dev/null; sleep "${2:-5}"; }
mf_restart() { adb shell am force-stop $PKG; timeout 60 adb shell am start -W -n $ACT > /dev/null; sleep 7; }
mf_bounds() { grep -o "$2[^>]*bounds=\"[^\"]*\"" "smoke/$1-ui.xml" | head -1 | grep -o 'bounds="[^"]*"' | grep -o '[0-9]\+' | tr '\n' ' '; }
mf_tap() { local b; b=$(mf_bounds "$1" "$2"); [ -z "$b" ] && return 1; set -- $b; adb shell input tap $(( ($1 + $3) / 2 )) $(( ($2 + $4) / 2 )); }
T="P8 Sanctuary manga"
W=$(adb shell wm size | grep -o '[0-9]*x[0-9]*' | tail -1 | cut -dx -f1); H=$(adb shell wm size | grep -o '[0-9]*x[0-9]*' | tail -1 | cut -dx -f2)
r=$(hook --es test_create_hero KNIGHT); echo "$r" | head -1
r=$(hook --es test_p8home wyrm); echo "$r" | head -2
for s in ARENA ARCHIPELAGO ORBIT; do
  hook --es test_skin "set:$s" > /dev/null; mf_restart
  # 1. The shared frame: a Settings page in the skin's Mythic header (title, back).
  mf_open settings/goals; dump_ui "mf-$s-frame" > /dev/null
  mf "$s frame: the app is still running" "$(mf_alive)" "yes"
  mf_has "$s frame: the page title" 'text="Goals &amp; streaks"' "mf-$s-frame"
  mf_has "$s frame: the back button" 'content-desc="Back"' "mf-$s-frame"
  # 2. The title page: one screen, +1 in the bottom bar, the rare actions behind the three dots.
  mf_open library; dump_ui "mf-$s-lib" > /dev/null
  if mf_tap "mf-$s-lib" "$T"; then
    sleep 4; dump_ui "mf-$s-title" > /dev/null
    mf "$s title: the app is still running" "$(mf_alive)" "yes"
    mf_has "$s title: +1 in the bottom bar" "content-desc=\"Add 1 chapter to $T\"" "mf-$s-title"
    mf_has "$s title: the timer in the bottom bar" 'content-desc="Start timer"' "mf-$s-title"
    if mf_tap "mf-$s-title" 'content-desc="More actions"'; then
      sleep 2; dump_ui "mf-$s-menu" > /dev/null
      mf_has "$s title menu: Delete is behind the dots" 'text="Delete"' "mf-$s-menu"
      mf_has "$s title menu: a manga says Stop reading" 'text="Stop reading (abandon)"' "mf-$s-menu"
      adb shell input keyevent 4; sleep 1
    else echo "FAILED: $s title: no three dots"; mf_fail=$((mf_fail + 1)); fi
    # The Details row sits below the picture and progress: scroll once, then look for it.
    adb shell input swipe $((W / 2)) $((H * 70 / 100)) $((W / 2)) $((H * 30 / 100)) 800; sleep 2; dump_ui "mf-$s-title2" > /dev/null
    mf_has "$s title: Details in one row" 'text="Details"' "mf-$s-title2"
    mf_has "$s title: +1 stays in the fixed bottom bar" "content-desc=\"Add 1 chapter to $T\"" "mf-$s-title2"
  else echo "FAILED: $s title: $T not in the Library"; mf_fail=$((mf_fail + 1)); fi
  # 3. What now: the answer first, one Start.
  timeout 60 adb shell am start -W -n $ACT -a com.hobbies.tracker.WHAT_NOW > /dev/null; sleep 5
  dump_ui "mf-$s-whatnow" > /dev/null
  mf "$s What now: the app is still running" "$(mf_alive)" "yes"
  mf_has "$s What now: its title" 'text="What now?"' "mf-$s-whatnow"
  mf_has "$s What now: time, mood and moment are small optional buttons" 'Any moment' "mf-$s-whatnow"
  adb shell input keyevent 4; sleep 1
  # 4. Hero tools: four tabs; Back goes straight to the new Hero page (one press).
  mf_open hero; mf_open herotools; dump_ui "mf-$s-tools" > /dev/null
  mf_has "$s tools: Quests tab" 'text="Quests"' "mf-$s-tools"
  mf_has "$s tools: Bosses tab" 'text="Bosses"' "mf-$s-tools"
  if mf_tap "mf-$s-tools" 'text="Bosses"'; then sleep 2; fi
  adb shell input keyevent 4; sleep 3; dump_ui "mf-$s-back" > /dev/null
  mf_has "$s tools: one Back lands on the new Hero page" 'text="Your world"' "mf-$s-back"
  # 5. The scroll pop-up in the skin (the D116 test card): the title, one big button, the two small choices.
  r=$(hook --es test_p404 card); sleep 5; dump_ui "mf-$s-card" > /dev/null
  # Since the pop-up deal (D1000) the two small choices can sit under the big buttons: the card scrolls (D928), so
  # scroll it down once when they are not on screen yet, then look (like 0880-POPUP.sh).
  if ! grep -q 'text="5 more minutes"' "smoke/mf-$s-card-ui.xml"; then
    adb shell input swipe $((W / 2)) $((H * 80 / 100)) $((W / 2)) $((H * 20 / 100)) 600; sleep 2; dump_ui "mf-$s-card" > /dev/null
  fi
  mf_has "$s pop-up: Something else" 'text="Something else"' "mf-$s-card"
  mf_has "$s pop-up: 5 more minutes" 'text="5 more minutes"' "mf-$s-card"
  adb shell input keyevent 4; sleep 1
  mf "$s: the app is still running at the end" "$(mf_alive)" "yes"
done
hook --es test_skin "set:CLASSIC" > /dev/null
r=$(hook --es test_p8home clean); echo "$r" | head -1
echo "MYTHIC-FIX device checks failed: $mf_fail"
crashes=$((crashes + mf_fail))
fi
