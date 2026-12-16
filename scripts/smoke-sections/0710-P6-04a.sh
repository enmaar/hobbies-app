# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "P6-04a"; then
step "P6-04a: characters talk on the real Hero screen (switch in Settings, Hobbies Test only for now), local lines only"
# The real hero, titles, logs and visible story through the same pure functions the screen uses (TalkLive). Checks: the
# switch, a +1 gets a progress reaction right away, every shown line passes the check and leaks no locked phrase,
# "What happens next?" deflects, silent while driving or in quiet hours, the Hero screen opens with the talk on.
p604a_fail=0
p604a() { if [ "$2" = "$3" ]; then echo "P6-04a ok: $1"; else echo "P6-04a FAILED: $1 (got '$2', expected '$3')"; p604a_fail=$((p604a_fail + 1)); fi; }
r=$(hook --es test_p604a on); p604a "Hobbies Test offers the switch and it turns on" "$(val "$r" OFFERED):$(val "$r" ON)" "true:true"
hook --es test_plus_one 1 > /dev/null
r=$(hook --es test_p604a get:awake); echo "$r"
# The smoke save's +1 lands on its car title: a calm moment (D188), so quiet lines only and no bubbles.
p604a "right after a +1: a progress reaction" "$(val "$r" SCENE | cut -d: -f1)" "progress"
p604a "the hero says at least one line" "$([ "$(val "$r" LINES)" -ge 1 ] 2>/dev/null && echo yes)" "yes"
p604a "every shown line passes the check, no locked phrase" "$(val "$r" CHECKED):$(val "$r" LEAK)" "true:false"
if [ "$(val "$r" SCENE | cut -d: -f2)" = "CALM" ]; then
  p604a "after a car or bedtime +1: quiet lines only, no bubbles" "$(val "$r" QUIET):$(val "$r" ANSWER)" "true:"
fi
r=$(hook --es test_p604a get:normal)
p604a "a normal moment: bubbles, and what happens next deflects" "$(val "$r" ANSWER):$(val "$r" CHECKED):$(val "$r" LEAK)" "ask.next:true:false"
r=$(hook --es test_p604a get:silent); p604a "driving or quiet hours: silent" "$(val "$r" SCENE | cut -d: -f2):$(val "$r" LINES)" "SILENT:0"
timeout 60 adb shell am start -W -n $ACT --es open_route hero > /dev/null; sleep 6
check p604a-hero
r=$(hook --es test_p604a off); p604a "switch off again" "$(val "$r" ON)" "false"
echo "P6-04a device checks failed: $p604a_fail"
crashes=$((crashes + p604a_fail))

fi
