# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "P1-SKIN"; then
step "P1-SKIN Phase 8 P1 (D820): the three skins' own Home, boss view and Hero; moment pick, +1/Undo, timer, fallback, review pictures"
# Hobbies Test only. Made-up titles only (test_p8home: an Ink Wyrm manga, a Paper Oni manga without art). Everything
# this section changes is put back at its end, except the hero it makes (a Knight). Each skin's pictures are printed into the job log (=====PNG blocks).
p1_fail=0
p1() { if [ "$2" = "$3" ]; then echo "OK: $1"; else echo "FAILED: $1 (got '$2', expected '$3')"; p1_fail=$((p1_fail + 1)); fi; }
p1_has() { if grep -q -- "$2" "smoke/$3-ui.xml"; then echo "OK: $1"; else echo "FAILED: $1 (not on screen: $2)"; p1_fail=$((p1_fail + 1)); fi; }
p1_bounds() { grep -o "$2[^>]*bounds=\"[^\"]*\"" "smoke/$1-ui.xml" | head -1 | grep -o 'bounds="[^"]*"' | grep -o '[0-9]\+' | tr '\n' ' '; }
p1_tap() { local b; b=$(p1_bounds "$1" "$2"); [ -z "$b" ] && return 1; set -- $b; adb shell input tap $(( ($1 + $3) / 2 )) $(( ($2 + $4) / 2 )); }
p1_tap_top() { local b; b=$(p1_bounds "$1" "$2"); [ -z "$b" ] && return 1; set -- $b; adb shell input tap $(( ($1 + $3) / 2 )) $(( $2 + 16 )); }
p1_hold() { local b; b=$(p1_bounds "$1" "$2"); [ -z "$b" ] && return 1; set -- $b; adb shell input swipe $(( ($1 + $3) / 2 )) $(( ($2 + $4) / 2 )) $(( ($1 + $3) / 2 )) $(( ($2 + $4) / 2 )) 900; }
p1_shot() { adb exec-out screencap -p > "smoke/$1.png"; }
p1_home() { adb shell am force-stop $PKG; timeout 60 adb shell am start -W -n $ACT > /dev/null; sleep 7; }
T="P8 Sanctuary manga"
# p1_find <name> <pattern>: dumps the screen; if the pattern isn't there, scrolls down (up to 3 times) and dumps again.
p1_find() {
  local i; dump_ui "$1" > /dev/null
  for i in 1 2 3; do
    grep -q -- "$2" "smoke/$1-ui.xml" && return 0
    adb shell input swipe 160 380 160 140 400; sleep 1; dump_ui "$1" > /dev/null
  done
  grep -q -- "$2" "smoke/$1-ui.xml"
}
# p1_quick <name>: Home with the Quick place picked (the focus never depends on the time of day: Smart order may put
# another moment first at night). Asserts the skin really is on screen.
p1_quick() {
  p1_home; dump_ui "$1-0" > /dev/null
  p1 "$s: the skin is on (after a restart)" "$(val "$(hook --es test_skin snap)" SKIN)" "$s"
  p1_tap "$1-0" 'content-desc="Quick moments, ' && sleep 2
  dump_ui "$1" > /dev/null
}
# p1_sel <file> <place>: how many nodes for this place are marked selected (TalkBack hears "selected").
p1_sel() { grep -o "<node [^>]*content-desc=\"$2, [^\"]*\"[^>]*>" "smoke/$1-ui.xml" | grep -c 'selected="true"'; }

# A hero must exist for fights to start (as in W1-SANCT); without one every boss check would be vacuous.
# A Knight, so the Hero frame shows the skin backdrop with the still Knight (D824).
r=$(hook --es test_create_hero KNIGHT); echo "$r" | head -1
p1 "the hero is a Knight" "$(val "$r" CREATE)" "KNIGHT"
r=$(hook --es test_p8home wyrm); echo "$r" | head -3
p1 "the made-up manga fights an Ink Wyrm" "$(val "$r" KIND)" "Ink Wyrm"
for s in ARENA ARCHIPELAGO ORBIT; do
  hook --es test_skin "set:$s" > /dev/null
  p1_quick "p1-$s-home"; p1_shot "p1-$s-home"
  grep -o "<node [^>]*content-desc=\"Quick moments, [^\"]*\"[^>]*>" "smoke/p1-$s-home-ui.xml" | head -1 | sed 's/^/NODE: /'
  # Every Home feature is on the Home screen, in every skin (D810: nothing dropped).
  p1 "$s: the Quick place names its title and is picked" "$(p1_sel "p1-$s-home" "Quick moments")" "1"
  p1 "$s: exactly one moment place is picked" "$(grep -o '<node [^>]*content-desc="\(In the car\|Quick moments\|Kobo reading\|Steam Deck\|Big screen\|Bedtime\), [^"]*"[^>]*>' "smoke/p1-$s-home-ui.xml" | grep -c 'selected="true"')" "1"
  # Every place is on screen inside the stage (none clipped away): six moments in Hobbies Test, five shown by default.
  places=$(grep -o '<node [^>]*content-desc="\(In the car\|Quick moments\|Kobo\|Steam Deck\|Big screen\|Bedtime\)[^"]*, [^"]*"[^>]*bounds="[^"]*"' "smoke/p1-$s-home-ui.xml" | grep -o 'bounds="[^"]*"' | grep -o '[0-9]\+' | paste - - - - | awk '$4 - $2 >= 30' | wc -l | tr -d ' ')
  p1 "$s: every shown moment place is fully on screen (at least 5)" "$([ "$places" -ge 5 ] && echo yes || echo "no ($places)")" "yes"
  p1_has "$s: the boss with its real name and HP" 'content-desc="Boss Ink Wyrm' "p1-$s-home"
  if p1_find "p1-$s-ft" "text=\"$T\""; then echo "OK: $s: the focus title"; else echo "FAILED: $s: the focus title"; p1_fail=$((p1_fail + 1)); fi
  p1_has "$s: the dock's +1 for the focus title" "content-desc=\"Add 1 chapter to $T\"" "p1-$s-home"
  p1_has "$s: the dock's timer for the focus title" "Start a session timer for $T" "p1-$s-home"
  for tab in Home Hero Library Stats Settings; do p1_has "$s: the $tab tab" "text=\"$tab\"" "p1-$s-home"; done
  # Plus (D828): the quiet row's Today cell says "Today, N of M moments" (was "moments done today").
  if p1_find "p1-$s-low" 'moments done today\|Today, [0-9]* of [0-9]* moments'; then echo "OK: $s: Today's fraction"; else echo "FAILED: $s: Today's fraction"; p1_fail=$((p1_fail + 1)); fi
  p1_has "$s: What now? (words, or its icon on narrow screens)" 'What now?"' "p1-$s-low"
  if p1_find "p1-$s-low" 'text="Up next"\|text="Add next"'; then echo "OK: $s: Up next or Add next"; else echo "FAILED: $s: Up next or Add next"; p1_fail=$((p1_fail + 1)); fi
  # A tap on another moment only moves the focus: the dock follows it, nothing is written (logs, operations, rewards).
  r0=$(hook --es test_skin snap)
  p1_quick "p1-$s-h2"
  if p1_tap "p1-$s-h2" 'content-desc="Bedtime, '; then
    sleep 2; dump_ui "p1-$s-bed" > /dev/null; p1_shot "p1-$s-bed"
    p1 "$s: Bedtime is now the picked place" "$(p1_sel "p1-$s-bed" Bedtime)" "1"
    p1 "$s: the Quick place is no longer picked" "$(p1_sel "p1-$s-bed" "Quick moments")" "0"
    p1 "$s: the dock left the manga" "$(grep -c "content-desc=\"Add 1 chapter to $T\"" "smoke/p1-$s-bed-ui.xml")" "0"
    r=$(hook --es test_skin snap)
    p1 "$s: picking a moment writes no log" "$(val "$r" LOGS)" "$(val "$r0" LOGS)"
    p1 "$s: picking a moment writes no operation" "$(val "$r" OPS)" "$(val "$r0" OPS)"
    p1 "$s: picking a moment pays nothing" "$(val "$r" CLAIMED)" "$(val "$r0" CLAIMED)"
  else echo "FAILED: $s: no Bedtime place to tap"; p1_fail=$((p1_fail + 1)); fi
  # +1 on the focus title, then its Undo (the shared feedback lane).
  p1_quick "p1-$s-h3"
  if p1_tap "p1-$s-h3" "content-desc=\"Add 1 chapter to $T\""; then
    sleep 1; dump_ui "p1-$s-undo" > /dev/null; p1_shot "p1-$s-undo"
    r1=$(hook --es test_skin snap)
    p1 "$s: +1 wrote one log" "$(val "$r1" LOGS)" "$(( $(val "$r0" LOGS) + 1 ))"
    p1 "$s: the +1 landed on the focus title" "$(val "$r1" LAST_LOG_TITLE)" "$T"
    if p1_tap "p1-$s-undo" 'text="Undo"'; then
      sleep 3; r=$(hook --es test_skin snap)
      p1 "$s: Undo takes the +1 back" "$(val "$r" LOGS)" "$(val "$r0" LOGS)"
      p1 "$s: Undo pays nothing extra" "$([ "$(val "$r" CLAIMED)" -le "$(val "$r1" CLAIMED)" ] && echo yes || echo no)" "yes"
    else echo "FAILED: $s: no Undo after +1"; p1_fail=$((p1_fail + 1)); fi
  else echo "FAILED: $s: no +1 to tap"; p1_fail=$((p1_fail + 1)); fi
  # The amount sheet (hold the +1): its exact-number field for the manga.
  p1_quick "p1-$s-h4"
  if p1_hold "p1-$s-h4" "content-desc=\"Add 1 chapter to $T\""; then
    sleep 2; dump_ui "p1-$s-amount" > /dev/null; p1_shot "p1-$s-amount"
    p1_has "$s: the amount sheet opens for the focus title" "I'm on chapter" "p1-$s-amount"
    adb shell input keyevent 4; sleep 1
  else echo "FAILED: $s: no +1 to hold"; p1_fail=$((p1_fail + 1)); fi
  # The boss view: the skin's own encounter; its Fight history button jumps to the history.
  p1_quick "p1-$s-h5"
  if p1_find "p1-$s-h5" 'content-desc="Boss Ink Wyrm' && p1_tap_top "p1-$s-h5" 'content-desc="Boss Ink Wyrm'; then
    sleep 3; dump_ui "p1-$s-boss" > /dev/null; p1_shot "p1-$s-boss"
    p1_has "$s: the boss view's HP numbers" ' HP' "p1-$s-boss"
    if p1_find "p1-$s-boss" 'text="Fight history  ›"' && p1_tap "p1-$s-boss" 'text="Fight history  ›"'; then
      sleep 2; dump_ui "p1-$s-hist" > /dev/null
      p1_has "$s: Fight history jumps to the fights" 'text="Fights"' "p1-$s-hist"
    else echo "FAILED: $s: no Fight history button"; p1_fail=$((p1_fail + 1)); fi
    adb shell input keyevent 4; sleep 1
  else echo "FAILED: $s: no boss to open"; p1_fail=$((p1_fail + 1)); fi
  # The small bar (one line, no resting dock): the focus title keeps its own +1 and timer (the current look's rule).
  hook --es test_bar set:small=true > /dev/null
  p1_quick "p1-$s-small"
  if p1_find "p1-$s-small" "content-desc=\"Add 1 chapter to $T\""; then echo "OK: $s: small bar: the focus title keeps its +1"; else echo "FAILED: $s: small bar: no +1 for the focus title"; p1_fail=$((p1_fail + 1)); fi
  hook --es test_bar set:small=false > /dev/null
  # A running timer: Save stays in reach.
  hook --es test_skin timer > /dev/null
  p1_quick "p1-$s-timer"; p1_shot "p1-$s-timer"
  p1_has "$s: a running session shows its Save" "Session running: $T" "p1-$s-timer"
  hook --es test_skin untimer > /dev/null
  # Hero and Library in the skin: Hero keeps its parts below the frame (XP and the scene choices are not part of the frame).
  # D850 (Mythic): Hero is the Hero C page; the hero overview with the still Knight and Scene options is "All tools"
  # (route herotools), one tap from it.
  for route in hero herotools library; do
    timeout 60 adb shell am start -W -n $ACT --es open_route "$route" > /dev/null; sleep 6
    dump_ui "p1-$s-$route" > /dev/null; p1_shot "p1-$s-$route"
  done
  p1_has "$s: Hero keeps its level below the frame" 'text="Level [0-9]' "p1-$s-hero"
  p1_has "$s: All tools shows the still Knight on the skin backdrop" 'content-desc="Your hero"' "p1-$s-herotools"
  # D825: the scene's test choices fold into "Scene options" (one tap), so the hero's status leads the overview.
  timeout 60 adb shell am start -W -n $ACT --es open_route herotools > /dev/null; sleep 5
  if p1_find "p1-$s-heroso" 'Scene options' && p1_tap "p1-$s-heroso" 'Scene options'; then
    sleep 1; dump_ui "p1-$s-scene" > /dev/null
    p1_has "$s: Hero keeps its scene choices (inside Scene options)" 'text="Still picture"' "p1-$s-scene"
  else echo "FAILED: $s: no Scene options on Hero"; p1_fail=$((p1_fail + 1)); fi
  timeout 60 adb shell am start -W -n $ACT --es open_route library > /dev/null; sleep 5
  p1_has "$s: Library keeps its filters" 'Filters and sort' "p1-$s-library"
  p1_has "$s: Library's Add sits in the header (never over a title)" 'Add a title\|content-desc="Add"\|text="Add"' "p1-$s-library"
  # D850: Paste a list sits in the Library's menu (one tap).
  if p1_tap "p1-$s-library" 'content-desc="More library options"'; then sleep 2; dump_ui "p1-$s-libmenu" > /dev/null
    p1_has "$s: Library keeps Paste a list (its menu)" 'Paste a list' "p1-$s-libmenu"; adb shell input keyevent 4; sleep 1
  else p1_has "$s: Library keeps Paste a list" 'Paste a list' "p1-$s-library"; fi
done
# The benchmark phone's layout (Samsung S26 Ultra at default text: 411 x 891 dp, D818), as 720 x 1560 px at 280 dpi (the
# emulator can't show more than 1920 px in height, so the dp size is matched, not the pixels). Per skin: the first view
# must end with Up next and the boss above the dock; then the review pictures of every P1 state, a short recording
# (entry, picking, +1, Undo, the encounter) and the Home at 200 % text. Sizes and text are put back right after.
p1_top() { p1_bounds "$1" "$2" | awk '{print $2}'; }
p1_bot() { p1_bounds "$1" "$2" | awk '{print $4}'; }
p1_above() { # name what pattern: the pattern's bottom edge is above the dock's +1 (the first view shows it whole)
  local b d; b=$(p1_bot "$1" "$3"); d=$(p1_top "$1" 'content-desc="Add 1 chapter to ')
  if [ -n "$b" ] && [ -n "$d" ] && [ "$b" -le "$d" ]; then echo "OK: $s S26: $2 is fully above the dock"; else echo "FAILED: $s S26: $2 is not fully above the dock ($b vs $d)"; p1_fail=$((p1_fail + 1)); fi
}
for s in ARENA ARCHIPELAGO ORBIT; do
  hook --es test_skin "set:$s" > /dev/null
  adb shell wm size 720x1560; adb shell wm density 280; sleep 3
  adb shell screenrecord --size 360x780 --time-limit 45 --bit-rate 900000 "/sdcard/p1rec-$s.mp4" > /dev/null 2>&1 & rec_pid=$!
  p1_quick "p1-$s-s26"; p1_shot "p1-$s-s26"
  p1_above "p1-$s-s26" "Up next" 'text="Up next"'
  p1_above "p1-$s-s26" "the boss's name and HP" 'content-desc="Boss Ink Wyrm'
  p1_above "p1-$s-s26" "the focus title" "text=\"$T\""
  if p1_tap "p1-$s-s26" 'content-desc="Bedtime, '; then sleep 2; dump_ui "p1-$s-s26b" > /dev/null; p1_shot "p1-$s-s26bed"; p1_tap "p1-$s-s26b" 'content-desc="Quick moments, '; sleep 2; fi
  dump_ui "p1-$s-s26c" > /dev/null
  if p1_tap "p1-$s-s26c" "content-desc=\"Add 1 chapter to $T\""; then
    sleep 1; dump_ui "p1-$s-s26u" > /dev/null; p1_shot "p1-$s-s26undo"
    p1_tap "p1-$s-s26u" 'text="Undo"' && sleep 2
  fi
  dump_ui "p1-$s-s26d" > /dev/null
  if p1_tap_top "p1-$s-s26d" 'content-desc="Boss Ink Wyrm'; then sleep 3; p1_shot "p1-$s-s26boss"; adb shell input keyevent 4; sleep 2; fi
  wait $rec_pid 2> /dev/null
  for route in hero library; do timeout 60 adb shell am start -W -n $ACT --es open_route "$route" > /dev/null; sleep 6; p1_shot "p1-$s-s26$route"; done
  p1_quick "p1-$s-s26e"
  if p1_hold "p1-$s-s26e" "content-desc=\"Add 1 chapter to $T\""; then sleep 2; p1_shot "p1-$s-s26amount"; adb shell input keyevent 4; sleep 1; fi
  hook --es test_skin timer > /dev/null; p1_quick "p1-$s-s26f"; p1_shot "p1-$s-s26timer"; hook --es test_skin untimer > /dev/null
  adb shell settings put system font_scale 2.0; sleep 2
  p1_quick "p1-$s-big"; p1_shot "p1-$s-s26big"
  for tab in Home Hero Library Stats Settings; do p1_has "$s 200 %: the $tab tab" "text=\"$tab\"\|content-desc=\"$tab\"" "p1-$s-big"; done
  adb shell settings put system font_scale 1.0; sleep 2
  adb shell wm size reset; adb shell wm density reset; sleep 3
  if adb pull "/sdcard/p1rec-$s.mp4" "smoke/p1rec-$s.mp4" > /dev/null 2>&1; then echo "=====MP4 p1rec-$s"; base64 -w 4000 "smoke/p1rec-$s.mp4"; echo "=====END p1rec-$s"; fi
done
# The missing-picture case: a fight with no art shows the title's cover in the skin's frame, never a box or spinner.
r=$(hook --es test_p8home oni); echo "$r" | head -2
for s in ARENA ORBIT; do
  hook --es test_skin "set:$s" > /dev/null
  p1_quick "p1-$s-nopic"; p1_shot "p1-$s-nopic"
done
p1_has "ARENA: a fight without art says so on the stage" 'text="No boss picture yet"' "p1-ARENA-nopic"
hook --es test_skin set:CLASSIC > /dev/null
r=$(hook --es test_p8home clean); echo "$r" | head -2
for s in ARENA ARCHIPELAGO ORBIT; do
  for n in home bed undo amount boss timer hero library s26 s26bed s26undo s26boss s26hero s26library s26amount s26timer s26big; do [ -f "smoke/p1-$s-$n.png" ] && show_png "p1-$s-$n"; done
done
for s in ARENA ORBIT; do [ -f "smoke/p1-$s-nopic.png" ] && show_png "p1-$s-nopic"; done
check p1-skin
echo "P1-SKIN device checks failed: $p1_fail"
crashes=$((crashes + p1_fail))
fi
