# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "F1-SKIN"; then
step "F1-SKIN Phase 8 F1 (D816): three skins + the current look; switching keeps the timer and Undo, writes nothing else; same actions in every skin"
# Hobbies Test only. Made-up titles only (test_p8home). Everything this section changes is put back at its end.
sk_fail=0
sk() { if [ "$2" = "$3" ]; then echo "OK: $1"; else echo "FAILED: $1 (got '$2', expected '$3')"; sk_fail=$((sk_fail + 1)); fi; }
sk_bounds() { grep -o "$2[^>]*bounds=\"[^\"]*\"" "smoke/$1" | head -1 | grep -o 'bounds="[^"]*"' | grep -o '[0-9]\+' | tr '\n' ' '; }
sk_tap() { local b; b=$(sk_bounds "$1" "$2"); [ -z "$b" ] && return 1; set -- $b; adb shell input tap $(( ($1 + $3) / 2 )) $(( ($2 + $4) / 2 )); }
# The actions on a screen: the words of every tappable element, digits taken out (timers and counts move on).
sk_actions() { grep -o '<node [^>]*clickable="true"[^>]*>' "smoke/$1-ui.xml" | sed -E 's/.* text="([^"]*)".* content-desc="([^"]*)".*/\1|\2/' | tr -d '0-9' | sort -u; }
sk_home() { adb shell am force-stop $PKG; timeout 60 adb shell am start -W -n $ACT > /dev/null; sleep 7; }

# 1. The real app's look is the default: Hobbies Test starts in the current look, and the skin has its own phone-only file.
r=$(hook --es test_skin snap); echo "$r"
sk "starts in the current look" "$(val "$r" SKIN)" "CLASSIC"

# 2. Switch safety: a running timer and a pending Undo survive switching through all three skins and back.
T="P8 Sanctuary manga"
r=$(hook --es test_p8home wyrm); echo "$r" | head -2
r=$(hook --es test_skin timer); echo "$r"
sk "a session timer runs on the made-up manga" "$(val "$r" TIMER | cut -d@ -f1)" "8800000000"
sk_home
dump_ui sk-before > /dev/null
sk "Home shows the running session" "$(grep -c "content-desc=\"Session running: $T" smoke/sk-before-ui.xml)" "1"
sk_tap sk-before-ui.xml "content-desc=\"Add 1 chapter to $T\"" && echo "Tapped the +1" || echo "FAILED: no +1 for $T"
sleep 2
r0=$(hook --es test_skin snap); echo "$r0"
# The cycle runs in the background (Arena, Archipelago, Orbit, back), the screen is read in the middle of it.
( hook --es test_skin cycle > smoke/sk-cycle.txt ) &
sk_bg=$!
sleep 4
dump_ui sk-mid > /dev/null
adb exec-out screencap -p > smoke/sk-mid.png
wait $sk_bg
r=$(cat smoke/sk-cycle.txt); echo "$r"
sk "mid-switch: the +1's Undo is still offered" "$(grep -c 'text="Undo"' smoke/sk-mid-ui.xml)" "1"
sk "mid-switch: the session still runs" "$(grep -c "content-desc=\"Session running: $T" smoke/sk-mid-ui.xml)" "1"
sk "the cycle ends on the skin it started from" "$(val "$r" SKIN)" "CLASSIC"
sk "timer unchanged by switching" "$(val "$r" TIMER)" "$(val "$r0" TIMER)"
sk "no log added or removed by switching" "$(val "$r" LOGS)" "$(val "$r0" LOGS)"
sk "no operation added by switching" "$(val "$r" OPS)" "$(val "$r0" OPS)"
sk "no reward paid by switching" "$(val "$r" CLAIMED)" "$(val "$r0" CLAIMED)"
sk "no celebration replayed" "$(val "$r" FX)" "0"
sk "no other file written (only the skin's own)" "$(val "$r" WRITES)" "none"
sk "the skin has its own phone-only file" "$(val "$r" SKIN_FILE)" "yes"
dump_ui sk-after > /dev/null
if sk_tap sk-after-ui.xml 'text="Undo"'; then
  sleep 3
  r=$(hook --es test_skin snap); echo "$r"
  sk "Undo still works after switching (the +1 is gone again)" "$(val "$r" LOGS)" "$(( $(val "$r0" LOGS) - 1 ))"
else
  echo "FAILED: the Undo was gone before it could be tapped"; sk_fail=$((sk_fail + 1))
fi
r=$(hook --es test_skin untimer); echo "$r"
r=$(hook --es test_p8home clean); echo "$r" | head -1

# 3. Parity: every screen offers the same actions in every skin.
for s in CLASSIC ARENA ARCHIPELAGO ORBIT; do
  hook --es test_skin "set:$s" > /dev/null
  sk_home; dump_ui "sk-$s-home" > /dev/null; sk_actions "sk-$s-home" > "smoke/sk-$s-home.txt"
  adb exec-out screencap -p > "smoke/sk-$s-home.png"
  for route in hero library stats settings settings/appearance; do
    n=$(echo "$route" | tr '/' '-')
    timeout 60 adb shell am start -W -n $ACT --es open_route "$route" > /dev/null; sleep 5
    dump_ui "sk-$s-$n" > /dev/null; sk_actions "sk-$s-$n" > "smoke/sk-$s-$n.txt"
    adb exec-out screencap -p > "smoke/sk-$s-$n.png"
  done
done
# P1 (D820): Home and Hero have each skin's own composition now (different words, same features), so their feature
# lists are checked by P1-SKIN; every other screen still offers exactly the same actions.
for s in ARENA ARCHIPELAGO ORBIT; do
  for n in library stats settings settings-appearance; do
    d=$(diff "smoke/sk-CLASSIC-$n.txt" "smoke/sk-$s-$n.txt" | grep '^[<>]' | head -5)
    sk "$s $n: the same actions as the current look ($(wc -l < "smoke/sk-CLASSIC-$n.txt") actions)" "${d:-same}" "same"
  done
done
hook --es test_skin set:CLASSIC > /dev/null
for s in ARENA ARCHIPELAGO ORBIT; do show_png "sk-$s-home"; done
check f1-skin
echo "F1-SKIN device checks failed: $sk_fail"
crashes=$((crashes + sk_fail))
fi
