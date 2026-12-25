# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "P6-01a2"; then
step "P6-01a turn 2: the story engine stored in story.db (story version 2, backup format $BACKUP_FORMAT_NOW), Hobbies Test switch"
# D447/D448: a story.db written as P5-01 did (version 1) is rewritten as version 2 only after a checked safety copy (a
# failing copy leaves it untouched and the story waits); the engine switch-on stamps scenesFrom after a copy; stored
# passes keep text, provenance and tickets together, stay valid, leak nothing, settle, and survive a +1, a restart and a
# backup + exact restore through the real restore engine. Numbers only (no titles, no story text).
p6012_fail=0
p6012() { if [ "$2" = "$3" ]; then echo "P6-01a2 ok: $1"; else echo "P6-01a2 FAILED: $1 (got '$2', expected '$3')"; p6012_fail=$((p6012_fail + 1)); fi; }
r=$(hook --es test_p601a store:get); p6012 "the stored engine is off by default" "$(val "$r" S_ON)" "false"
copies0=$(val "$r" COPIES)
r=$(hook --es test_p601a store:v1); seeded=$(val "$r" SEEDED)
if [ "$seeded" = "true" ]; then
  p6012 "a P5-01 story.db (version 1) is on the phone" "$(val "$r" S_VERSION)" "1"
  hook --es test_p601a store:failcopy > /dev/null
  r=$(hook --es test_p601a store:run)
  p6012 "safety copy failed: nothing rewritten, the story waits" "$(val "$r" S_ERROR):$(val "$r" S_VERSION):$(val "$r" COPIES)" "upgrade:no-copy:1:$copies0"
  r=$(hook --es test_p601a store:run)
  p6012 "with a good copy the database is rewritten as the current story version, still valid" "$(val "$r" S_ERROR):$(val "$r" S_VERSION):$(val "$r" S_VALID):$((copies0 + 1))" "none:$STORY_VERSION_NOW:ok:$(val "$r" COPIES)"
else
  # Review A F3: a skipped upgrade check is a failure (the only device evidence of the version-1 rewrite).
  p6012 "a fresh phone without a story.db for the version-1 upgrade checks" "$seeded" "true"
fi
copies1=$(val "$(hook --es test_p601a store:get)" COPIES)
hook --es test_p601a store:failcopy > /dev/null
r=$(hook --es test_p601a store:on:all)
p6012 "switch-on with a failing safety copy: nothing switched on" "$(val "$r" S_ON):$(val "$r" S_ERROR):$(val "$r" COPIES)" "false:upgrade:no-copy:$copies1"
r=$(hook --es test_p601a store:on:all)
p6012 "switched on after a safety copy" "$(val "$r" S_ON):$(val "$r" S_ERROR):$(val "$r" COPIES)" "true:none:$((copies1 + 1))"
r=$(hook --es test_p601a store:on); p6012 "switching on again changes nothing (no new copy)" "$(val "$r" S_ON):$(val "$r" COPIES)" "true:$((copies1 + 1))"
settled=no; prev=""
# D1050: the pages along the way add beats to write (at most 8 a pass), so up to 24 passes.
for _ in $(seq 1 24); do
  r=$(hook --es test_p601a store:run)
  cur="$(val "$r" S_PLANNED):$(val "$r" S_PREPARED):$(val "$r" S_READ):$(val "$r" S_TICKETS)"
  if [ "$cur" = "$prev" ]; then settled=yes; break; fi; prev=$cur
done
p6012 "stored passes settle" "$settled" "yes"
p6012 "stored canon: current story version, valid, no leak, no open request, no error" "$(val "$r" S_VERSION):$(val "$r" S_VALID):$(val "$r" S_LEAK):$(val "$r" S_OPEN):$(val "$r" S_ERROR)" "$STORY_VERSION_NOW:ok:false:0:none"
p6012 "written beats carry their provenance" "$([ "$(val "$r" S_SRC)" -gt 0 ] && echo yes || echo no)" "yes"
r=$(hook --es test_plus_one 1); p6012 "core: +1 with the stored engine on" "$(val "$r" PLUS)" "ok"
sleep 3
r=$(hook --es test_p601a store:run); p6012 "after a +1: valid, no error" "$(val "$r" S_VALID):$(val "$r" S_ERROR)" "ok:none"
fp1=$(val "$(hook --es test_p501 get)" FP)
adb shell am force-stop $PKG; sleep 2; timeout 60 adb shell am start -W -n $ACT > /dev/null; sleep 6
r=$(hook --es test_p601a store:get); p6012 "a restart keeps the engine on and the canon valid" "$(val "$r" S_ON):$(val "$r" S_VALID)" "true:ok"
fp2=$(val "$(hook --es test_p501 get)" FP)
p6012 "the stored canon is the same after the restart" "$fp2" "$fp1"
fp1=$fp2
r=$(hook --es test_p501 backup)
p6012 "the backup is format $BACKUP_FORMAT_NOW and carries the stored canon exactly" "$(val "$r" BACKUP)/$(val "$r" FILE_VERSION)/$(val "$r" FILE_STORY)" "ok/$BACKUP_FORMAT_NOW/$fp1"
r=$(hook --es test_p501 touch)
r=$(hook --es test_p501 restore)
p6012 "the real restore engine brings it back exactly" "$(val "$r" RESTORE)/$(val "$r" FP)/$(val "$r" LEAK)" "Restored/$fp1/0"
r=$(hook --es test_p601a store:get); p6012 "after the restore: engine on, current story version, valid" "$(val "$r" S_ON):$(val "$r" S_VERSION):$(val "$r" S_VALID)" "true:$STORY_VERSION_NOW:ok"
check p6012
echo "P6-01a2 device checks failed: $p6012_fail"
crashes=$((crashes + p6012_fail))
fi
