# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "P4-14b"; then
step "P4-14b favourite hobby and Cozy (D157, D158), Hobbies Test only"
# Through the real store: the update brings no marks; a favourite pick and the Cozy switch each go through one reward
# round (safety copy first, once); both survive a restart; a backup is the current format (15 or later) with the marks and an older app refuses it.
p414b_fail=0
p414b() { if [ "$2" = "$3" ]; then echo "P4-14b ok: $1"; else echo "P4-14b FAILED: $1 (got '$2', expected '$3')"; p414b_fail=$((p414b_fail + 1)); fi; }
# (The update checks run in the update block above, before the older build's hero copy is removed.)
r=$(hook --es test_p414b get)
if [ "$(val "$r" CAN_MARK)" != "true" ]; then hook --es test_create_hero MONK | head -3; sleep 3; r=$(hook --es test_p414b get); fi
p414b "a set-up hero can take marks" "$(val "$r" CAN_MARK)" "true"
p414b "no marks yet" "$(val "$r" FAVS)/$(val "$r" MODES)/$(val "$r" SAFETY_COPIES)" "0/0/0"
# Fail closed: when the safety copy can't be written, nothing changes. A read-only hero refuses the pick too.
r=$(hook --es test_p414b "fault:copy,fav:DECK"); echo "$r" | grep -E "^(FAULT|FAV|FAVS|SAFETY)"
p414b "safety copy fails: the pick is refused, nothing written" "$(val "$r" FAV_RESULT)/$(val "$r" FAVS)/$(val "$r" SAFETY_COPIES)" "NO_BACKUP/0/0"
r=$(hook --es test_p414b "readonly:on,fav:DECK,cozy:on,readonly:off"); echo "$r" | grep -E "^(READONLY|FAV|COZY|FAVS|MODES)"
p414b "a read-only hero refuses a pick and the Cozy switch" "$(val "$r" FAV_RESULT)/$(val "$r" COZY_RESULT)/$(val "$r" FAVS)/$(val "$r" MODES)" "BLOCKED/BLOCKED/0/0"
r=$(hook --es test_p414b fav:DECK); echo "$r"
p414b "favourite picked through the real store" "$(val "$r" FAV_RESULT)/$(val "$r" FAV)" "DONE/DECK"
p414b "the safety copy was written first (once)" "$(val "$r" SAFETY_COPIES)" "1"
p414b "favourite earns x1.2, the old class moment x1.0" "$(val "$r" RATE_DECK)/$(val "$r" RATE_QUICK)" "1.2/1.0"
p414b "the pick records the class it came from" "$( [ -n "$(val "$r" FAV_CLASS)" ] && [ "$(val "$r" FAV_CLASS)" != "null" ] && echo yes || echo no)" "yes"
p414b "books balance after the pick" "$(val "$r" BOOKS)" "true"
r=$(hook --es test_p414b copycheck); echo "$r" | grep -E "^COPY_"
p414b "the safety copy holds the hero from before the first mark" "$(val "$r" COPY_FOUND)/$(val "$r" COPY_HAS_HERO)/$(val "$r" COPY_HAS_NO_MARKS)" "true/true/true"
r=$(hook --es test_p414b cozy:on); echo "$r" | grep -E "^(COZY|MODES|SAFETY|BOOKS|MISSED)"
p414b "Cozy switched on" "$(val "$r" COZY_RESULT)/$(val "$r" COZY)/$(val "$r" MODES)" "DONE/true/1"
p414b "no second safety copy" "$(val "$r" SAFETY_COPIES)" "1"
adb shell am force-stop $PKG; sleep 2
timeout 60 adb shell am start -W -n $ACT > /dev/null; sleep 8
r=$(hook --es test_p414b get); [ -z "$r" ] && { sleep 10; r=$(hook --es test_p414b get); }
p414b "favourite and Cozy survive a restart" "$(val "$r" FAV)/$(val "$r" COZY)" "DECK/true"
r=$(hook --es test_p414b look:next); echo "$r" | grep -E "^(LOOK|LOOKS)"
p414b "a class change is a look mark" "$(val "$r" LOOK_RESULT)/$(val "$r" LOOKS)" "DONE/1"
rb=$(hook --es test_backup_now 1); echo "$rb" | head -3
p414bnewest=$(adb shell "run-as $PKG sh -c 'ls files/backups/'" | tr -d '\r' | grep '^hobbies-.*\.json$' | sort | tail -1)
r=$(hook --es test_p414b "backupfile:$p414bnewest"); echo "$r" | grep -E "^(BACKUP_|OLDER_)"
p414b "the backup is the current format ($BACKUP_FORMAT_NOW, 15 or later)" "$(val "$r" BACKUP_FORMAT)" "$BACKUP_FORMAT_NOW"
p414b "the backup carries the marks exactly" "$(val "$r" BACKUP_HAS_MARKS)/$(val "$r" BACKUP_MARKS_EQUAL)" "true/true"
p414b "an older app (format 14) refuses it" "$(val "$r" OLDER_APP_REFUSES)" "true"
r=$(hook --es test_p414b cozy:off)
p414b "Cozy switched off again" "$(val "$r" COZY_RESULT)/$(val "$r" COZY)/$(val "$r" MODES)" "DONE/false/2"
# ChatGPT closeout F05: the current-format backup (all three mark lists) restored through the real restore, compared exactly.
r=$(hook --es test_p414b "restorefile:$p414bnewest"); echo "$r" | grep -E "^(RESTORE|RESTORED|FAVS|LOOKS|MODES|COZY|BOOKS)"
p414b "the restored file is the current format with favourite, look and Cozy marks" "$(val "$r" RESTORE_FILE_FORMAT)/$(val "$r" RESTORE_FILE_MARKS)" "$BACKUP_FORMAT_NOW/1/1/1"
p414b "current-format restore through the real restore" "$(val "$r" RESTORE_RESULT)" "Restored"
p414b "the restored hero has exactly the file's marks and class" "$(val "$r" RESTORED_MARKS_EXACT)/$(val "$r" RESTORED_CLASS_EXACT)" "true/true"
p414b "the restored hero is exactly the file's hero" "$(val "$r" RESTORED_HERO_EXACT)" "true"
p414b "after the restore: Cozy on again, one favourite, one look" "$(val "$r" COZY)/$(val "$r" FAVS)/$(val "$r" LOOKS)/$(val "$r" MODES)" "true/1/1/1"
p414b "books balance at the end" "$(val "$r" BOOKS)" "true"
timeout 60 adb shell am start -W -n $ACT --es open_route settings/goals > /dev/null; sleep 4
dump_ui p414b-goals > /dev/null
p414b "Settings > Goals shows the Cozy switch" "$(grep -c 'Cozy mode' smoke/p414b-goals-ui.xml | awk '{print ($1>0)?"yes":"no"}')" "yes"
check p414b
echo "P4-14b device checks failed: $p414b_fail"
crashes=$((crashes + p414b_fail))

fi
