# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "P5-01"; then
step "P5-01 story rails (D170), Hobbies Test only"
# Off by default (no story.db). Switched on by the test hook only: the synthetic world, a real finish through the
# repository and the reward round, then the reconcile: exactly one owed-or-unlocked chapter for one finish, repeated
# reconciles change nothing, the canon survives a restart, goes into the backup (format 16) and comes back exactly through
# the real restore engine; nothing locked passes the spoiler wall or reaches the crash/error texts.
p501_fail=0
p501() { if [ "$2" = "$3" ]; then echo "P5-01 ok: $1"; else echo "P5-01 FAILED: $1 (got '$2', expected '$3')"; p501_fail=$((p501_fail + 1)); fi; }
r=$(hook --es test_p501 get); echo "$r" | grep -E "^(DB|ACTIVE|FP)="
p501 "the story is off by default (no story.db, nothing in the canon)" "$(val "$r" DB)/$(val "$r" ACTIVE)/$(val "$r" FP)" "false/false/empty"
if [ "$(hook --es test_p502a get | grep '^SHOWN=' | cut -d= -f2)" = "nohero" ]; then hook --es test_create_hero MONK | head -2; fi
r=$(hook --es test_p501 "on,seed"); echo "$r" | grep -E "^(SEEDED|DB|ACTIVE|ENTS|VISIBLE|LEAK)="
p501 "switched on and seeded: nothing shown before anything is earned" "$(val "$r" SEEDED)/$(val "$r" DB)/$(val "$r" ACTIVE)/$(val "$r" ENTS)/$(val "$r" VISIBLE)/$(val "$r" LEAK)" "true/true/true/0/0/0"
r=$(hook --es test_p501 finish); echo "$r" | grep -E "^(FINISHED|ENTS|OWED|UNLOCKED|VISIBLE|FP|LEAK)="
p501 "one real finish = exactly one chapter, owed or unlocked" "$(val "$r" FINISHED)/$(val "$r" ENTS)/$(val "$r" OWED)+$(val "$r" UNLOCKED)" "ok/1/$([ "$(val "$r" UNLOCKED)" = 1 ] && echo 0+1 || echo 1+0)"
p501 "nothing locked passes the wall" "$(val "$r" LEAK)" "0"
fp1=$(val "$r" FP)
r=$(hook --es test_p501 "reconcile,reconcile")
p501 "repeated reconciles change nothing" "$(val "$r" FP)/$(val "$r" ENTS)" "$fp1/1"
adb shell am force-stop $PKG; sleep 2; timeout 60 adb shell am start -W -n $ACT > /dev/null; sleep 6
r=$(hook --es test_p501 get)
p501 "the canon survives a restart" "$(val "$r" FP)" "$fp1"
r=$(hook --es test_p501 backup); echo "$r" | grep -E "^(BACKUP|FILE_VERSION|FILE_STORY)="
p501 "the backup is the current format (16+) and carries the story exactly" "$(val "$r" BACKUP)/$(val "$r" FILE_VERSION)/$(val "$r" FILE_STORY)" "ok/$BACKUP_FORMAT_NOW/$fp1"
r=$(hook --es test_p501 touch)
p501 "the canon changed after the backup (so the restore check means something)" "$([ -n "$(val "$r" FP)" ] && [ "$(val "$r" FP)" != "$fp1" ] && echo yes || echo no)" "yes"
r=$(hook --es test_p501 restore); echo "$r" | grep -E "^(RESTORE|FP|ENTS|LEAK)="
p501 "the real restore engine brings it back exactly" "$(val "$r" RESTORE)/$(val "$r" FP)/$(val "$r" ENTS)/$(val "$r" LEAK)" "Restored/$fp1/1/0"
check p501
echo "P5-01 device checks failed: $p501_fail"
crashes=$((crashes + p501_fail))
fi
