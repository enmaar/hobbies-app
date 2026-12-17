# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "P6-04a2"; then
step "P6-04a save part: the characters' memories in story.db (story version 3, backup format $BACKUP_FORMAT_NOW), Hobbies Test"
# D244/D247/D403: a story.db written as P6-01a turn 2 did (version 2) is rewritten as version 3 only after a checked
# safety copy (a failing copy leaves it untouched); the memory clock starts once; a finish is remembered, a conversation
# summary is kept once per topic and day, a bookmark word for word; edit and forget work; the backup is format 28 and
# carries the memories; a memory forgotten after that backup stays forgotten when the backup is restored on this phone
# (tombstones outside story.db); a restart keeps everything valid. Numbers only (no memory text, no titles).
p604m_fail=0
p604m() { if [ "$2" = "$3" ]; then echo "P6-04a2 ok: $1"; else echo "P6-04a2 FAILED: $1 (got '$2', expected '$3')"; p604m_fail=$((p604m_fail + 1)); fi; }
hook --es test_p604a on > /dev/null
r=$(hook --es test_p604m v2); echo "$r"
p604m "story.db as P6-01a turn 2 wrote it (version 2, no memories)" "$(val "$r" SEEDED):$(val "$r" M_VERSION):$(val "$r" M_CLOCK)" "true:2:false"
copies0=$(val "$r" COPIES)
# Review F1b: a Hero visit with the talk on never upgrades story.db, never makes a copy and never starts the memory clock.
timeout 60 adb shell am start -W -n $ACT --es open_route hero > /dev/null; sleep 6
r=$(hook --es test_p604m get)
p604m "a Hero visit changes nothing (still version 2, no clock, no copy)" "$(val "$r" M_VERSION):$(val "$r" M_CLOCK):$(val "$r" COPIES)" "2:false:$copies0"
hook --es test_p604m failcopy > /dev/null
r=$(hook --es test_p604m events)
p604m "safety copy failed: nothing rewritten, no memory kept" "$(val "$r" M_ERROR):$(val "$r" M_VERSION):$(val "$r" M_CLOCK):$(val "$r" COPIES)" "upgrade:no-copy:2:false:$copies0"
r=$(hook --es test_p604m events)
p604m "with a good copy: version 3, clock on, valid" "$(val "$r" M_ERROR):$(val "$r" M_VERSION):$(val "$r" M_CLOCK):$(val "$r" M_VALID):$(val "$r" COPIES)" "none:$STORY_VERSION_NOW:true:ok:$((copies0 + 1))"
hook --es test_p501 finish > /dev/null
r=$(hook --es test_p604m events)
p604m "a finish after the clock is remembered" "$([ "$(val "$r" M_ACTIVE)" -ge 1 ] 2>/dev/null && echo yes || echo no)" "yes"
a1=$(val "$r" M_ACTIVE)
r=$(hook --es test_p604m events); p604m "the same events are remembered once" "$(val "$r" M_ACTIVE)" "$a1"
r=$(hook --es test_p604m talk); p604m "a conversation summary (D247 C)" "$(val "$r" M_TALK)" "1"
r=$(hook --es test_p604m talk); p604m "once per topic and day" "$(val "$r" M_TALK)" "1"
r=$(hook --es test_p604m keep); p604m "a bookmarked line" "$(val "$r" M_KEPT):$(val "$r" M_VALID)" "1:ok"
r=$(hook --es test_p604m edit); p604m "edit" "$(val "$r" M_EDITED):$(val "$r" M_VALID)" "1:ok"
# ChatGPT F03: keeping the same shown line again (after an edit) keeps no second copy.
r=$(hook --es test_p604m keep); p604m "the same shown line kept again: still one bookmark" "$(val "$r" M_KEPT):$(val "$r" M_EDITED)" "1:1"
a2=$(val "$r" M_ACTIVE)
# ChatGPT F02: talk, bookmark, edit and forget read before a restore change nothing.
r=$(hook --es test_p604m stale); p604m "memory actions from an older restore generation change nothing" "$(val "$r" M_STALE):$(val "$r" M_ACTIVE):$(val "$r" M_EDITED)" "false:false:false:false:$a2:1"
active=$(val "$r" M_ACTIVE)
r=$(hook --es test_p501 backup)
p604m "the backup is format $BACKUP_FORMAT_NOW" "$(val "$r" BACKUP)/$(val "$r" FILE_VERSION)" "ok/$BACKUP_FORMAT_NOW"
r=$(hook --es test_p604m del)
p604m "forget: gone at once, tombstones kept" "$(val "$r" M_GONE):$(val "$r" M_ACTIVE):$(val "$r" M_DELETED):$([ "$(val "$r" M_TOMBS)" -ge 2 ] 2>/dev/null && echo yes)" "true:$((active - 1)):1:yes"
r=$(hook --es test_p501 restore); p604m "the real restore engine restores the older backup" "$(val "$r" RESTORE)" "Restored"
r=$(hook --es test_p604m get)
p604m "after restoring the older backup the forgotten memory stays forgotten" "$(val "$r" M_GONE):$(val "$r" M_ACTIVE):$(val "$r" M_VERSION):$(val "$r" M_VALID)" "true:$((active - 1)):$STORY_VERSION_NOW:ok"
r=$(hook --es test_plus_one 1); p604m "core: +1 with memories on" "$(val "$r" PLUS)" "ok"
adb shell am force-stop $PKG; sleep 2; timeout 60 adb shell am start -W -n $ACT > /dev/null; sleep 6
r=$(hook --es test_p604m get); p604m "a restart keeps the memories valid" "$(val "$r" M_VERSION):$(val "$r" M_VALID):$(val "$r" M_ACTIVE)" "$STORY_VERSION_NOW:ok:$((active - 1))"
timeout 60 adb shell am start -W -n $ACT --es open_route hero > /dev/null; sleep 6
check p604m-hero
hook --es test_p604a off > /dev/null
echo "P6-04a2 device checks failed: $p604m_fail"
crashes=$((crashes + p604m_fail))
fi
