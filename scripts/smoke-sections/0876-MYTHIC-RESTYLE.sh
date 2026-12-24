# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "MYTHIC-RESTYLE"; then
step "MYTHIC-RESTYLE remaining old screens (D905-D911): add a title, one Recap page, Discover, Connected apps, Museum, gold coin, in each skin"
# Hobbies Test only, public art only, made-up titles (test_p8home). Nothing is added or changed: the checks only look.
# The skin is put back to the current look at the end. (The name contains MYTHIC: the swangle emulator, like the others.)
mr_fail=0
mr_has() { if grep -q -- "$2" "smoke/$3-ui.xml"; then echo "OK: $1"; else echo "FAILED: $1 (not on screen: $2)"; mr_fail=$((mr_fail + 1)); fi; }
mr_not() { if grep -q -- "$2" "smoke/$3-ui.xml"; then echo "FAILED: $1 (still on screen: $2)"; mr_fail=$((mr_fail + 1)); else echo "OK: $1"; fi; }
mr_alive() { if [ -n "$(timeout 15 adb shell pidof $PKG | tr -d '\r')" ]; then echo "OK: $1"; else echo "FAILED: $1 (the app stopped)"; mr_fail=$((mr_fail + 1)); fi; }
mr_open() { timeout 60 adb shell am start -W -n $ACT --es open_route "$1" > /dev/null; sleep "${2:-5}"; }
mr_restart() { adb shell am force-stop $PKG; timeout 60 adb shell am start -W -n $ACT > /dev/null; sleep 7; }
mr_tap() { local b; b=$(grep -o "$2[^>]*bounds=\"[^\"]*\"" "smoke/$1-ui.xml" | head -1 | grep -o 'bounds="[^"]*"' | grep -o '[0-9]\+' | tr '\n' ' '); [ -z "$b" ] && return 1; set -- $b; adb shell input tap $(( ($1 + $3) / 2 )) $(( ($2 + $4) / 2 )); }
r=$(hook --es test_create_hero KNIGHT); echo "$r" | head -1
r=$(hook --es test_p8home wyrm); echo "$r" | head -2
for s in ARENA ARCHIPELAGO ORBIT; do
  hook --es test_skin "set:$s" > /dev/null; mr_restart
  # D905: Add a title: the search first, every kind at once, the kind filter optional; Paste a list at the bottom.
  mr_open "add?moment=QUICK"; dump_ui "mr-$s-add" > /dev/null
  mr_alive "$s add: the app is still running"
  mr_has "$s add: its title" 'text="Add a title"' "mr-$s-add"
  mr_has "$s add: one search line for any title" 'Search any title' "mr-$s-add"
  mr_has "$s add: Everything is the default kind" 'text="Everything"' "mr-$s-add"
  mr_has "$s add: Paste a list at the bottom" 'text="Paste a list"' "mr-$s-add"
  mr_not "$s add: no moment chips before the search" 'text="Add to"' "mr-$s-add"
  adb shell input keyevent 4; sleep 1
  # D908: one Recap page with a Week | Month | Year switch; the switch swaps the part in place.
  mr_open week; dump_ui "mr-$s-week" > /dev/null
  mr_has "$s recap: one Recap page" 'text="Recap"' "mr-$s-week"
  mr_has "$s recap: the Month part" 'text="Month"' "mr-$s-week"
  mr_has "$s recap: the week's hobby time" 'text="HOBBY TIME"' "mr-$s-week"
  if mr_tap "mr-$s-week" 'text="Year"'; then
    sleep 4; dump_ui "mr-$s-year" > /dev/null
    mr_alive "$s recap: Year opens"
    mr_has "$s recap: still the Recap page" 'text="Recap"' "mr-$s-year"
    mr_has "$s recap: the Week part to go back" 'text="Week"' "mr-$s-year"
    # Back leaves the Recap page at once (the switch replaced the part, it did not stack it).
    adb shell input keyevent 4; sleep 2; dump_ui "mr-$s-recapback" > /dev/null
    mr_not "$s recap: Back leaves the Recap page" 'text="Recap"' "mr-$s-recapback"
  else echo "FAILED: $s recap: no Year switch"; mr_fail=$((mr_fail + 1)); fi
  # D909: Discover: titles first, its settings and feedback folded into one row.
  mr_open discover; dump_ui "mr-$s-discover" > /dev/null
  mr_alive "$s discover: the app is still running"
  mr_has "$s discover: Refresh above the list" 'text="Refresh"' "mr-$s-discover"
  mr_not "$s discover: the list size is folded away" 'text="List size"' "mr-$s-discover"
  # D909: Museum: the skin page with Walk in; the trophy sort and filters fold behind one chip.
  mr_open hall; dump_ui "mr-$s-hall" > /dev/null
  mr_alive "$s museum: the app is still running"
  mr_has "$s museum: Walk in at the top" 'text="Walk in"' "mr-$s-hall"
  mr_has "$s museum: sort and filters folded" 'Sort and filters' "mr-$s-hall"
  # D907: Connected apps: the overview of what works first; the services' steps open on tap.
  mr_open settings/apps; dump_ui "mr-$s-apps" > /dev/null
  mr_alive "$s apps: the app is still running"
  mr_has "$s apps: the overview" 'text="Overview"' "mr-$s-apps"
  mr_not "$s apps: AniList's steps are folded" 'Type your AniList user name here' "mr-$s-apps"
  # D911: the gold badge shows a coin.
  mr_open hero; mr_open herotools; dump_ui "mr-$s-tools" > /dev/null
  mr_has "$s gold badge" 'content-desc="[0-9,.]* gold"' "mr-$s-tools"
  mr_alive "$s: the app is still running at the end"
done
hook --es test_skin "set:CLASSIC" > /dev/null
r=$(hook --es test_p8home clean); echo "$r" | head -1
echo "MYTHIC-RESTYLE device checks failed: $mr_fail"
crashes=$((crashes + mr_fail))
fi
