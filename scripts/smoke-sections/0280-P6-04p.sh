# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "P6-04p"; then
step "P6-04 proof: characters talk, questions and memories (Settings > About > Characters proof), Hobbies Test only"
# Local lines only, over the Story engine proof's made-up story in memory (nothing saved, synced, paid or sent; no live
# call). Checks: the page opens, hero and companion greet, silent while driving, quiet lines after a car/bedtime event, a
# question about a locked thing or the future deflects without the name, bubbles answer from what was read, memories:
# event remembered once, bookmark, delete, restoring an older copy keeps it deleted, a new phone brings it back.
p604p_fail=0
p604p() { if [ "$2" = "$3" ]; then echo "P6-04p ok: $1"; else echo "P6-04p FAILED: $1 (got '$2', expected '$3')"; p604p_fail=$((p604p_fail + 1)); fi; }
hook --es test_p601p reset > /dev/null; hook --es test_p601p plan > /dev/null; hook --es test_p601p write > /dev/null
hook --es test_p601p stage > /dev/null; hook --es test_p601p finish > /dev/null
timeout 60 adb shell am start -W -n $ACT --es open_route settings/characters > /dev/null; sleep 5
hook --es test_p604p reset > /dev/null
r=$(hook --es test_p604p set:temp=3,role=1,form=2,moment=0); p604p "the Hobbies Test may show the proof" "$(val "$r" ALLOWED)" "true"
r=$(hook --es test_p604p react:open.day); p604p "open: hero and companion greet" "$(val "$r" LINES)" "2"
p604p "companion form 2 speaks a form-2 line" "$(val "$r" KEYS | cut -d'|' -f2 | cut -d. -f1-3)" "cmp.f2.open"
hook --es test_p604p set:moment=2 > /dev/null; r=$(hook --es test_p604p react:finish)
p604p "driving now: silent, but the finish is still remembered" "$(val "$r" LINES):$(val "$r" MEMORIES)" "0:1"
hook --es test_p604p set:moment=1 > /dev/null; r=$(hook --es test_p604p react:progress)
p604p "after a car/bedtime event: quiet lines only" "$(val "$r" KEYS | grep -o 'quiet' | wc -l | tr -d ' ')" "2"
hook --es test_p604p set:moment=0 > /dev/null
r=$(hook --es test_p604p inject); p604p "a question about a locked thing deflects" "$(val "$r" KEYS):$(val "$r" LEAK)" "talk.future:false"
r=$(hook --es test_p604p ask:ask.recap); p604p "what happened last: answered from what was read" "$(val "$r" KEYS):$(val "$r" LEAK)" "ask.recap:false"
r=$(hook --es test_p604p react:finish); p604p "the same finish is remembered once" "$(val "$r" MEMORIES)" "1"
r=$(hook --es test_p604p bookmark); p604p "a bookmarked line becomes a memory" "$(val "$r" MEMORIES)" "2"
hook --es test_p604p copy > /dev/null
r=$(hook --es test_p604p delete); p604p "delete: gone at once, tombstones for its id and its event ref" "$(val "$r" MEMORIES):$(val "$r" TOMBSTONES)" "1:2"
r=$(hook --es test_p604p restore); p604p "restoring the older copy on this phone keeps it deleted" "$(val "$r" MEMORIES)" "1"
r=$(hook --es test_p604p restorenew); p604p "on a new phone the copy brings it back (stated on the G21 card)" "$(val "$r" MEMORIES)" "2"
p604p "a remembered moment is recalled" "$(val "$r" RECALL)" "true"
adb shell input keyevent 4; sleep 2
check p604p
echo "P6-04p device checks failed: $p604p_fail"
crashes=$((crashes + p604p_fail))

fi
