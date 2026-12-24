# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "POPUP"; then
step "POPUP scroll pop-up deal, swipe and done-by time (D1000-D1003)"
# Hobbies Test only, made-up titles (test_p8home). The deal through the real settings store, logs and +1; then the real
# card by day: the deal button, the swipe hint when there are several titles, the "Your deal" card; then a +1.
# By night (the emulator clock past the default bedtime) the card is the calm night card on purpose: no deal, no swipe.
pp_fail=0
pp() { if [ "$2" = "$3" ]; then echo "OK: $1"; else echo "FAILED: $1 (got '$2', expected '$3')"; pp_fail=$((pp_fail + 1)); fi; }
pp_has() { if grep -q -- "$2" "smoke/$3-ui.xml"; then echo "OK: $1"; else echo "FAILED: $1 (not on screen: $2)"; pp_fail=$((pp_fail + 1)); fi; }
pp_alive() { [ -n "$(timeout 15 adb shell pidof $PKG | tr -d '\r')" ] && echo yes || echo no; }
r=$(hook --es test_p8home wyrm); echo "$r" | head -2
r=$(hook --es test_popup run); echo "$r"
pp "no error in the deal checks" "$(val "$r" ERROR)" ""
pp "a deal not done yet asks" "$(val "$r" ASK)" "ASK"
pp "asking keeps the deal open" "$(val "$r" ASK_KEEPS_DEAL)" "true"
pp "while driving the deal waits" "$(val "$r" DRIVING)" "NONE"
pp "driving keeps the deal" "$(val "$r" DRIVING_KEEPS_DEAL)" "true"
pp "after a +1 the deal is kept" "$(val "$r" AFTER_PLUS)" "GRANT"
pp "a kept deal gives 5 free minutes" "$(val "$r" FREE_MIN)" "5"
pp "a kept deal ends" "$(val "$r" GRANT_ENDS_DEAL)" "true"
pp "never at night: the deal is dropped" "$(val "$r" NIGHT)" "DROP"
pp "at night no free minutes, deal ended" "$(val "$r" NIGHT_ENDS_DEAL)" "true"
pp "Done: +1 and free minutes" "$(val "$r" DONE)" "true"
pp "Done gives 5 free minutes" "$(val "$r" DONE_FREE_MIN)" "5"
pp "Done ends the deal" "$(val "$r" DONE_ENDS_DEAL)" "true"
pp "Done saves exactly one +1" "$(val "$r" DONE_LOGS)" "1"
pp "Done after a +1 elsewhere: free minutes" "$(val "$r" DONE_AFTER_LOG)" "true"
pp "a second Done does nothing" "$(val "$r" DONE_AGAIN)" "false"
pp "Done never adds a second +1" "$(val "$r" NO_SECOND_PLUS)" "true"
r=$(hook --es test_popup card); echo "$r"; sleep 5; dump_ui "pp-card" > /dev/null
pp "the card opened without a crash" "$(pp_alive)" "yes"
if [ "$(val "$r" NIGHT)" = "false" ]; then
  W=$(adb shell wm size | grep -o '[0-9]*x[0-9]*' | tail -1 | cut -dx -f1); H=$(adb shell wm size | grep -o '[0-9]*x[0-9]*' | tail -1 | cut -dx -f2)
  pp_has "the deal button" 'min free' "pp-card"
  pp_has "the done-by time" 'Done by ' "pp-card"
  if [ "$(val "$r" TITLES)" -gt 1 ] 2>/dev/null; then
    pp_has "the swipe hint" 'Swipe for another' "pp-card"
    W=$(adb shell wm size | grep -o '[0-9]*x[0-9]*' | tail -1 | cut -dx -f1); H=$(adb shell wm size | grep -o '[0-9]*x[0-9]*' | tail -1 | cut -dx -f2)
    adb shell input swipe $((W * 80 / 100)) $((H * 45 / 100)) $((W * 15 / 100)) $((H * 45 / 100)) 300; sleep 2; dump_ui "pp-swiped" > /dev/null
    pp_has "a swipe shows the next title" 'Swipe for another · 2 of' "pp-swiped"
  else echo "SKIP: only one title to swipe through"; fi
  # The small choices sit under the big buttons: scroll the card down once (it scrolls, D928), then look.
  adb shell input swipe $((W / 2)) $((H * 80 / 100)) $((W / 2)) $((H * 20 / 100)) 600; sleep 2; dump_ui "pp-card2" > /dev/null
  pp_has "the 5-minute snooze stays" 'Keep scrolling for 5 min\|5 more minutes' "pp-card2"
  adb shell input keyevent 4; sleep 1
  r=$(hook --es test_popup card_deal); echo "$r"; sleep 5; dump_ui "pp-deal" > /dev/null
  pp_has "an open deal shows Your deal" 'Your deal' "pp-deal"
  adb shell input swipe $((W / 2)) $((H * 80 / 100)) $((W / 2)) $((H * 20 / 100)) 600; sleep 2; dump_ui "pp-deal2" > /dev/null
  pp_has "the deal can be dropped" 'text="Drop the deal"' "pp-deal2"
  adb shell input keyevent 4; sleep 1
else
  echo "SKIP: the emulator clock is past bedtime (the night card never offers a deal or a swipe)"
  adb shell input keyevent 4; sleep 1
fi
r=$(hook --es test_popup reset); echo "$r"
r=$(hook --es test_plus_one 1); echo "$r"
pp "core: +1 after the pop-up checks" "$(val "$r" PLUS)" "ok"
r=$(hook --es test_p8home clean); echo "$r" | head -1
pp "the app is still running at the end" "$(pp_alive)" "yes"
echo "POPUP device checks failed: $pp_fail"
crashes=$((crashes + pp_fail))
fi
