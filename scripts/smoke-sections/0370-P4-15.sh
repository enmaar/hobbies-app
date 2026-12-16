# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "P4-15"; then
step "P4-15 private prayer habit (D161), Hobbies Test only"
# A public sample place only; the hook never prints settings, places, times or dates. Marks go through the real habit
# store on the real private box: paid once, undo stops counting, the saved hero never moves, nothing private lands in a
# backed-up or shared place, a new phone gets the marks back with the recovery code, and the E44 "older copy" path.
p415_fail=0
p415() { if [ "$2" = "$3" ]; then echo "P4-15 ok: $1"; else echo "P4-15 FAILED: $1 (got '$2', expected '$3')"; p415_fail=$((p415_fail + 1)); fi; }
r=$(hook --es test_p412b "reset,on"); p415 "the private box is on" "$(val "$r" BOX_ON)" "true"
r=$(hook --es test_p415 "setup,mark:0:dhuhr,mark:0:asr,mark:1:isha"); echo "$r" | grep -E "^(SETUP|MARK|PRIVATE_XP|LIVE|MARK_CLAIMS|PRAYER_ON)"
p415 "three marks: 3 x 8 private XP, one claim each" "$(val "$r" PRAYER_ON)/$(val "$r" PRIVATE_XP)/$(val "$r" LIVE_MARKS)/$(val "$r" MARK_CLAIMS)" "true/24/3/3"
p415 "marking prayer never changes the saved hero" "$(val "$r" HERO_HASH)" "$(val "$r" HERO_HASH_BEFORE)"
r=$(hook --es test_p415 "mark:0:dhuhr,mark:0:dhuhr"); p415 "a double tap pays once" "$(val "$r" PRIVATE_XP)/$(val "$r" MARK_CLAIMS)" "24/3"
r=$(hook --es test_p415 "unmark:0:asr"); p415 "unmark: the XP stops counting, the claim stays" "$(val "$r" PRIVATE_XP)/$(val "$r" LIVE_MARKS)/$(val "$r" MARK_CLAIMS)" "16/2/3"
r=$(hook --es test_p415 "mark:0:asr"); p415 "mark again: the same claim counts again" "$(val "$r" PRIVATE_XP)/$(val "$r" MARK_CLAIMS)" "24/3"
p415 "unmark and mark again never change the saved hero" "$(val "$r" HERO_HASH)" "$(val "$r" HERO_HASH_BEFORE)"
# A real game backup first (review B-F12), so the leak check also reads a fresh backup file that carries the box pointer.
r=$(hook --es test_p412b backup); p415 "a game backup with the box pointer is written" "$(val "$r" BACKUP)/$(val "$r" DAILY_HAS_POINTER)" "ok/true"
r=$(hook --es test_p415 leakcheck); echo "$r" | grep -E "^LEAK"
p415 "no prayer event id, record kind or setting in any backed-up or shared place" "$(val "$r" LEAKS)" "0"
r=$(hook --es test_p412b "backup,newphone,restore:right"); p415 "a new phone restores the box with the code" "$(val "$r" RESTORE_CODE)" "OK"
r=$(hook --es test_p415 get); p415 "the marks and private XP came back exactly" "$(val "$r" PRAYER_ON)/$(val "$r" PRIVATE_XP)/$(val "$r" LIVE_MARKS)/$(val "$r" MARK_CLAIMS)" "true/24/3/3"
adb shell am force-stop $PKG; sleep 2
timeout 60 adb shell am start -W -n $ACT > /dev/null; sleep 8
r=$(hook --es test_p415 get); [ -z "$r" ] && { sleep 10; r=$(hook --es test_p415 get); }
p415 "private XP survives a restart" "$(val "$r" PRIVATE_XP)" "24"
# ChatGPT closeout F01: an action decided on screen (generation captured), delayed past a box restore, is refused.
r=$(hook --es test_p415 capture); p415 "an action captures the box generation" "$(val "$r" CAPTURED)" "true"
r=$(hook --es test_p412b "restore:right"); p415 "a box restore lands in between" "$(val "$r" RESTORE_CODE)" "OK"
r=$(hook --es test_p415 "markcaptured:0:fajr,deletecaptured"); p415 "the delayed mark and delete are refused, nothing changed" "$(val "$r" MARK_CAPTURED)/$(val "$r" DELETE_CAPTURED)/$(val "$r" PRIVATE_XP)/$(val "$r" LIVE_MARKS)" "BOX-E46/BOX-E46/24/3"
# The real Settings > Habits page renders (route), no crash.
timeout 60 adb shell am start -W -n $ACT --es open_route settings/habits > /dev/null; sleep 6
check p415-settings
# P4-12b closeout (E44 smoke step + key rule L4): after a new code, a new phone with only the OLD code is told the newest
# copy needs the other code (nothing changes); "Restore the older copy" works; then the NEW code restores the newest copy
# and becomes the code in use. No game backup after the rotation: a second same-day backup replaces the day's backup
# file, so the old-key copy is no longer named by any kept backup and is pruned (by design, P4-12b prune rule).
r=$(hook --es test_p412b "rotate,newphone,restore:old"); echo "$r" | grep -E "^(ROTATE|RESTORE)"
p415 "old code on a new phone: E44, nothing restored" "$(val "$r" ROTATE_RESULT)/$(val "$r" RESTORE_CODE)/$(val "$r" BOX_ON)" "OK/BOX-E44/false"
r=$(hook --es test_p412b "restoreolder:old"); p415 "Restore the older copy (the owner's choice)" "$(val "$r" RESTORE_CODE)/$(val "$r" BOX_ON)" "OK/true"
r=$(hook --es test_p412b "restore:right,checkcode:right"); p415 "the newest copy with the new code on a box that is on (L4): its code is now the one in use" "$(val "$r" RESTORE_CODE)/$(val "$r" CHECK_CODE)/$(val "$r" BOX_ON)" "OK/OK/true"
r=$(hook --es test_p412b "backup,newphone,restore:right"); p415 "after the next backup, another new phone opens it with the new code (no E44)" "$(val "$r" BACKUP)/$(val "$r" RESTORE_CODE)" "ok/OK"
r=$(hook --es test_p415 "delete"); p415 "Delete prayer data: marks gone, claims kept" "$(val "$r" DELETE)/$(val "$r" PRIVATE_XP)/$(val "$r" LIVE_MARKS)/$(val "$r" MARK_CLAIMS)/$(val "$r" PRAYER_ON)" "OK/0/0/3/false"
hook --es test_p412b reset > /dev/null
check p415
echo "P4-15 device checks failed: $p415_fail"
crashes=$((crashes + p415_fail))
fi
