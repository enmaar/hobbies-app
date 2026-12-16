# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "P5-03a"; then
step "P5-03a first win, combo and streak tier (D184-D186), Hobbies Test only"
# Activation (D291): the app stamps first wins and combos from 04:00 of the NEXT game day after its safety copy, so a +1
# today pays neither. The hook "on" pulls the stamp to now (test only; an emulator run can't wait for 04:00). Then the day's first win is paid once (a second +1 adds none), a
# +1 in another moment pays the quiet combo, the ledger stays clean, and the backup (format 18, a format-17 app refuses
# it) brings the stamp, the day record and the claims back exactly through the real restore engine without paying again.
p503a_fail=0
p503a() { if [ "$2" = "$3" ]; then echo "P5-03a ok: $1"; else echo "P5-03a FAILED: $1 (got '$2', expected '$3')"; p503a_fail=$((p503a_fail + 1)); fi; }
if [ "$(hook --es test_p502a get | grep '^SHOWN=' | cut -d= -f2)" = "nohero" ]; then hook --es test_create_hero MONK | head -2; fi
r=$(hook --es test_p503a "off,plus"); echo "$r" | grep -E "^(PLUS|WINS_FROM_SET|ACTIVE_NOW|WINS_FROM_NEXT_DAY|FIRST_TODAY|TIER|TIER_VERSION|AUDIT)="
p503a "not active yet: a +1 pays no first win; the app's activation stamps 04:00 of the NEXT game day" "$(val "$r" PLUS)/$(val "$r" ACTIVE_NOW)/$(val "$r" WINS_FROM_NEXT_DAY)/$(val "$r" FIRST_TODAY)" "ok/false/true/false"
p503a "the streak tier is produced (version 1)" "$(val "$r" TIER_VERSION)" "1"
# "freshday" (test only) gives today's surprise record room again and clears owed pity, so earlier sections' +1s can't
# have filled the 3-a-day cap before the first win is checked (a full day correctly pays none).
r=$(hook --es test_p503a "freshday,on,plus"); echo "$r" | grep -E "^(PLUS|ROOM|FIRST_TODAY|FIRSTS_TODAY|GOLD|AUDIT)="
p503a "on: the first +1 of the day pays the first win once" "$(val "$r" PLUS)/$(val "$r" FIRST_TODAY)/$(val "$r" FIRSTS_TODAY)/$(val "$r" AUDIT)" "ok/true/1/true"
r=$(hook --es test_p503a "plus"); echo "$r" | grep -E "^(PLUS|FIRSTS_TODAY|AUDIT)="
p503a "a second +1 the same day pays no second first win" "$(val "$r" FIRSTS_TODAY)/$(val "$r" AUDIT)" "1/true"
r=$(hook --es test_p503a "plus2"); echo "$r" | grep -E "^(PLUS2|COMBO2_TODAY|MOMENTS|AUDIT)="
if [ "$(val "$r" MOMENTS)" -ge 2 ] 2>/dev/null; then
  p503a "a +1 in another moment pays the quiet combo" "$(val "$r" PLUS2)/$(val "$r" COMBO2_TODAY)/$(val "$r" AUDIT)" "ok/true/true"
else
  echo "P5-03a note: only $(val "$r" MOMENTS) moment(s) with a current pick on this device: combo covered by the unit tests only"
  p503a "no second moment: no combo, ledger clean" "$(val "$r" COMBO2_TODAY)/$(val "$r" AUDIT)" "false/true"
fi
c0=$(val "$r" CLAIMS)
adb shell am force-stop $PKG; sleep 2; timeout 60 adb shell am start -W -n $ACT > /dev/null; sleep 6
r=$(hook --es test_p503a "round"); echo "$r" | grep -E "^(ROUND|FIRSTS_TODAY|CLAIMS|AUDIT)="
p503a "after a restart nothing is paid again" "$(val "$r" FIRSTS_TODAY)/$(val "$r" CLAIMS)/$(val "$r" AUDIT)" "1/$c0/true"
r=$(hook --es test_p503a "backup"); echo "$r" | grep -E "^(BACKUP|FILE_VERSION|FILE_SAME|OLDER_APP_REFUSES)="
p503a "backup (format 18 or later, the current one) holds the stamp, the day record and the claims; a format-17 app refuses it" "$(val "$r" BACKUP)/$(val "$r" FILE_VERSION)/$(val "$r" FILE_SAME)/$(val "$r" OLDER_APP_REFUSES)" "ok/$BACKUP_FORMAT_NOW/true/true"
r=$(hook --es test_p503a "touch,restore,round"); echo "$r" | grep -E "^(RESTORE|RESTORED_SAME|WINS_FROM_SET|FIRSTS_TODAY|CLAIMS|AUDIT)="
p503a "restore brings the stamp, day record and win claims back exactly and pays nothing again" "$(val "$r" RESTORE)/$(val "$r" RESTORED_SAME)/$(val "$r" WINS_FROM_SET)/$(val "$r" FIRSTS_TODAY)/$(val "$r" AUDIT)" "Restored/true/true/1/true"
hook --es test_p503a "off" > /dev/null
echo "P5-03a device checks failed: $p503a_fail"
crashes=$((crashes + p503a_fail))
fi
