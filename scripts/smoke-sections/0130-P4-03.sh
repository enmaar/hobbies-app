# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "P4-03"; then
step "P4-03 Kobo switch-off and one eligibility rule"
# 8k. P4-03 (D100-D104): Kobo reading on -> off -> on through the real repository and settings (Hobbies Test hook): off by
#     default, archived (never deleted), never a pick / Up next / Home card / suggestion, refusals, the switch wins, an
#     exact restore, and no log, gold or claimed reward changes. Then the core backup / restore round trip with it off.
p403_fail=0
r=$(hook --es test_p403 run); echo "$r"
p403 "no error in the P4-03 scenario" "$(val "$r" ERROR)" ""
p403 "Kobo is off by default" "$(val "$r" DEFAULT_OFF)" "true"
p403 "switched on: the book is the current pick" "$(val "$r" ON_PICK)" "ACTIVE"
p403 "the switch is synced as its own field" "$(val "$r" OFF_SYNCED)" "false"
p403 "off: the pick and Up next are archived" "$(val "$r" ARCHIVED)" "true"
p403 "off: the pick is remembered as the archived pick" "$(val "$r" PICK_SHELF)" "ARCHIVED_PICK"
p403 "off: no Kobo title deleted" "$(val "$r" KEPT_ALL)" "true"
p403 "off: no Kobo current pick" "$(val "$r" NO_PICK)" "true"
p403 "off: no Kobo Up next" "$(val "$r" NO_QUEUE)" "true"
p403 "off: no Kobo card on Home" "$(val "$r" HOME_NO_KOBO)" "true"
p403 "off: five moments on Home" "$(val "$r" HOME_FIVE)" "5"
p403 "off: What now (smart and plain) never suggests Kobo" "$(val "$r" SUGGEST_NO_KOBO)" "true"
p403 "off: the Continue bar never offers Kobo" "$(val "$r" CONTINUE_NO_KOBO)" "true"
p403 "off: pick / Up next refused" "$(val "$r" MOVE_REFUSED)" "true"
p403 "off: +1 on an archived book refused" "$(val "$r" PLUS_REFUSED)" "true"
p403 "off: a new Kobo title waits in Someday" "$(val "$r" ADD_SOMEDAY)" "SOMEDAY"
p403 "the switch wins: a synced Up next is archived again" "$(val "$r" SWITCH_WINS)" "true"
p403 "off: no log, gold or claimed reward changed" "$(val "$r" OFF_NO_REWARD_CHANGE)" "true"
p403 "on: everything back exactly (status, order, progress)" "$(val "$r" RESTORED_EXACT)" "true"
p403 "on: the re-archived title is back in Up next" "$(val "$r" D_UP_NEXT)" "UP_NEXT"
p403 "one current pick per moment" "$(val "$r" ONE_PICK_PER_MOMENT)" "true"
p403 "on: no log, gold or claimed reward changed" "$(val "$r" ON_NO_REWARD_CHANGE)" "true"
r=$(hook --es test_backup_now 1); echo "$r"
p403 "core: backup with Kobo off" "$(val "$r" BACKUP)" "ok"
newest=$(adb shell "run-as $PKG sh -c 'ls files/backups/'" | tr -d '\r' | grep '^hobbies-.*\.json$' | sort | tail -1)
p403 "the backup is the current format ($BACKUP_FORMAT_NOW, BackupFormat.CURRENT)" "$(adb shell "run-as $PKG head -c 200 files/backups/$newest" | tr -d ' \r' | grep -o '"version":[0-9]*' | head -1 | cut -d: -f2)" "$BACKUP_FORMAT_NOW"
adb shell "run-as $PKG sh -c 'cp files/backups/$newest files/p403.json'"
before=$(hook --es test_p403 state); echo "$before"
r=$(hook --es test_restore_file p403.json); echo "$r"
p403 "core: restore" "$(val "$r" RESTORE)" "Restored"
after=$(hook --es test_p403 state); echo "$after"
for k in KOBO_ON ARCHIVED_NOW KOBO_LIVE; do
  p403 "after restore: $k unchanged" "$(val "$after" $k)" "$(val "$before" $k)"
done
p403 "after restore: still nothing Kobo live" "$(val "$after" KOBO_LIVE)" "0"
r=$(hook --es test_plus_one 1); echo "$r"
p403 "core: +1 after the P4-03 checks" "$(val "$r" PLUS)" "ok"
# Closeout F08: the P4-02 strict source -> backup -> exact restore -> settled checks with Kobo OFF (non-empty archive) and
# Kobo ON (the same titles back), each file restored onto a phone in the OTHER state, so the expected switch behaviour can
# only come from the captured restored settings. Ends with Kobo off again (the default) for the later steps.
r=$(hook --es test_backup_checked 1); echo "$r"
checked_backup p403 "$r"; fpsOff=$(val "$r" SOURCE_FINGERPRINT); fpOff=$(val "$r" BACKUP_FILE_FINGERPRINT)
newest=$(adb shell "run-as $PKG sh -c 'ls files/backups/'" | tr -d '\r' | grep '^hobbies-.*\.json$' | sort | tail -1)
adb shell "run-as $PKG sh -c 'cp files/backups/$newest files/p403-off.json'"
r=$(hook --es test_p403 on); echo "$r"
p403 "F08: switched on for the second file" "$(val "$r" KOBO_ON)" "true"
p403 "F08: on: nothing left archived" "$(val "$r" ARCHIVED_NOW)" "0"
r=$(hook --es test_backup_checked 1); echo "$r"
checked_backup p403 "$r"; fpsOn=$(val "$r" SOURCE_FINGERPRINT); fpOn=$(val "$r" BACKUP_FILE_FINGERPRINT)
newest=$(adb shell "run-as $PKG sh -c 'ls files/backups/'" | tr -d '\r' | grep '^hobbies-.*\.json$' | sort | tail -1)
adb shell "run-as $PKG sh -c 'cp files/backups/$newest files/p403-on.json'"
[ "$fpOn" != "$fpOff" ] && echo "OK: F08 the on and off saves differ" || { echo "FAILED: F08 the on and off saves should differ"; p403_fail=$((p403_fail + 1)); }
# The Kobo-off file onto the phone with Kobo on.
r=$(hook --es test_restore_file p403-off.json); echo "$r"
p403 "F08: restore the Kobo-off file (phone was on)" "$(val "$r" RESTORE)" "Restored"
p403 "F08: the restored settings say Kobo off" "$(val "$r" EXACT_KOBO)" "false"
p403 "F08: the archive came back non-empty" "$( [ "$(val "$r" EXACT_ARCHIVED)" -gt 0 ] 2>/dev/null && echo yes)" "yes"
exact_restore p403 "$r" "$fpOff" "$fpsOff"
s=$last_settled
p403 "F08: the settled check used the captured switch (off)" "$(val "$s" SETTLED_OFF)" "KOBO"
p403 "F08: a settled Kobo-off file needs no switching" "$(val "$s" SETTLED_SWITCH)" "0"
# The Kobo-on file onto the phone with Kobo off.
r=$(hook --es test_restore_file p403-on.json); echo "$r"
p403 "F08: restore the Kobo-on file (phone was off)" "$(val "$r" RESTORE)" "Restored"
p403 "F08: the restored settings say Kobo on" "$(val "$r" EXACT_KOBO)" "true"
p403 "F08: nothing archived in the Kobo-on file" "$(val "$r" EXACT_ARCHIVED)" "0"
exact_restore p403 "$r" "$fpOn" "$fpsOn"
s=$last_settled
p403 "F08: the settled check used the captured switch (on)" "$(val "$s" SETTLED_OFF)" ""
p403 "F08: a settled Kobo-on file needs no switching" "$(val "$s" SETTLED_SWITCH)" "0"
r=$(hook --es test_p403 state); echo "$r"
p403 "F08: after the Kobo-on restore, Kobo is on" "$(val "$r" KOBO_ON)" "true"
# Back to the default (off) for the later steps.
r=$(hook --es test_restore_file p403-off.json); echo "$r"
p403 "F08: back to the Kobo-off save" "$(val "$r" EXACT_FINGERPRINT)" "$fpOff"
r=$(hook --es test_p403 state); echo "$r"
p403 "F08: Kobo off again" "$(val "$r" KOBO_ON)" "false"
timeout 60 adb shell am start -W -n $ACT --es open_route settings/home > /dev/null; sleep 4
# The switch's state is checked through the hook above (KOBO_ON, ARCHIVED_NOW, KOBO_LIVE). The screen itself is only
# opened for the crash check: earlier steps can leave a completion recap on top of it (seen in the P4-03 run), so a text
# check on this screen would be flaky (D32: replaced by the reliable hook check). The owner checks it on the phone.
adb shell input keyevent KEYCODE_BACK; sleep 1
timeout 60 adb shell am start -W -n $ACT --es open_route settings/home > /dev/null; sleep 4
dump_ui p403-settings > /dev/null
timeout 60 adb shell am start -W -n $ACT --es open_route library > /dev/null; sleep 3
check p403
echo "P4-03 device checks failed: $p403_fail"
crashes=$((crashes + p403_fail))

fi
