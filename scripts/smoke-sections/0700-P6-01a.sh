# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "P6-01a"; then
step "P6-01a: story engine core on the real hero and library, in memory (Hobbies Test switch; nothing saved)"
# Save-free part of P6-01a: the engine pass (plan, mock writer through the validator, D243 scenes, unlocks) runs on a
# copy in memory. Checks: off by default, a pass while off does nothing, switched on the canon stays valid, nothing
# locked leaks, story.db is never created or changed, the engine settles (a pass over a settled canon plans and writes
# nothing), a +1 keeps it valid, and switching off forgets everything.
p601a_fail=0
p601a() { if [ "$2" = "$3" ]; then echo "P6-01a ok: $1"; else echo "P6-01a FAILED: $1 (got '$2', expected '$3')"; p601a_fail=$((p601a_fail + 1)); fi; }
r=$(hook --es test_p601a get); p601a "off by default" "$(val "$r" ON)" "false"
r=$(hook --es test_p601a run); p601a "a pass while off does nothing" "$(val "$r" ON):$(val "$r" PASSES)" "false:0"
db0=$(val "$r" STORY_DB)
r=$(hook --es test_p601a on:all); p601a "switched on (Hobbies Test)" "$(val "$r" ON)" "true"
r=$(hook --es test_p601a run)
p601a "first pass: valid, no error, no leak, story.db untouched" "$(val "$r" VALID):$(val "$r" ERROR):$(val "$r" LEAK):$(val "$r" SAME_DB):$(val "$r" STORY_DB)" "ok:none:false:true:$db0"
p601a "the mock writer's drafts all pass the validator" "$(val "$r" REFUSED)" "0"
settled=no
for _ in 1 2 3 4 5 6; do
  r=$(hook --es test_p601a run)
  if [ "$(val "$r" LAST_PLANNED):$(val "$r" LAST_STORED)" = "0:0" ]; then settled=yes; break; fi
done
p601a "the engine settles (a pass over its own result plans and writes nothing)" "$settled" "yes"
p601a "after settling: valid, no leak, story.db untouched" "$(val "$r" VALID):$(val "$r" LEAK):$(val "$r" SAME_DB)" "ok:false:true"
r=$(hook --es test_plus_one 1); p601a "core: +1 while the engine is on" "$(val "$r" PLUS)" "ok"
r=$(hook --es test_p601a run)
p601a "after a +1: valid, no error, story.db untouched" "$(val "$r" VALID):$(val "$r" ERROR):$(val "$r" SAME_DB)" "ok:none:true"
r=$(hook --es test_p601a off); p601a "switched off: everything forgotten" "$(val "$r" ON):$(val "$r" PASSES):$(val "$r" PLANNED)" "false:0:0"
p601a "story.db as before" "$(val "$r" STORY_DB)" "$db0"
check p601a
echo "P6-01a device checks failed: $p601a_fail"
crashes=$((crashes + p601a_fail))

fi
