# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "P6-01p"; then
step "P6-01 proof: story engine (Settings > About > Story engine proof), Hobbies Test only"
# A made-up realm in memory (nothing saved, synced, paid or sent). Checks: the page opens, the planner plans every arc,
# bad mock drafts are refused and nothing refused is kept, a finished title unlocks its chapter, a main beat waits for
# its side fact, big-achievement scenes unlock (level, 7-day streak), the canon stays valid and nothing locked leaks.
p601p_fail=0
p601p() { if [ "$2" = "$3" ]; then echo "P6-01p ok: $1"; else echo "P6-01p FAILED: $1 (got '$2', expected '$3')"; p601p_fail=$((p601p_fail + 1)); fi; }
timeout 60 adb shell am start -W -n $ACT --es open_route settings/storyengine > /dev/null; sleep 5
r=$(hook --es test_p601p reset); p601p "the Hobbies Test may show the proof" "$(val "$r" ALLOWED)" "true"
r=$(hook --es test_p601p plan); p601p "plan: 3 beats per arc (3 side tales + main)" "$(val "$r" PLANNED)" "12"
r=$(hook --es test_p601p write)
p601p "write: every planned beat is written" "$(val "$r" PLANNED):$(val "$r" PREPARED)" "0:12"
p601p "write: the bad drafts were refused (reward field, locked name, past frontier, unknown speaker, malformed)" "$(val "$r" REFUSED)" "5"
p601p "nothing is readable before a trigger" "$(val "$r" READ):$(val "$r" LEAK)" "0:false"
r=$(hook --es test_p601p stage); p601p "a boss stage before any side tale is read: owed, not fake" "$(val "$r" READ):$(val "$r" OWED)" "0:1"
r=$(hook --es test_p601p finish)
p601p "finishing side tale 1 unlocks its chapter and then the main beat that cites it" "$(val "$r" READ):$(val "$r" OWED)" "2:0"
p601p "the first readable text is the main beat from the sample (the ford)" "$(val "$r" FIRST)" "The ford was wider than it had any right"
r=$(hook --es test_p601p level); p601p "level up: one scene" "$(val "$r" SCENES)" "1"
r=$(hook --es test_p601p week); p601p "a 7-day streak: a second scene" "$(val "$r" SCENES)" "2"
p601p "the canon is valid and nothing locked leaked" "$(val "$r" VALID):$(val "$r" LEAK)" "ok:false"
r=$(hook --es test_p601p plan); p601p "plan again: the read side tale gets its next beat" "$(val "$r" VALID):$(val "$r" PLANNED)" "ok:1"
adb shell input keyevent 4; sleep 2
check p601p
echo "P6-01p device checks failed: $p601p_fail"
crashes=$((crashes + p601p_fail))

fi
