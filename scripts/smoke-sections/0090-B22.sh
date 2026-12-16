# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "B22"; then
step "B22 tags, mood and adaptive What now"
# 8g. B22 (D74-D77): the database update from the previous build (v6 -> v7) is the core update step above. Through the
#     real repository and settings (Hobbies Test hook): tags saved on a title (own tag, a removed tag), the mood and time
#     ranking, the night window, the car, the Library tag filter and the opt-out; then a backup (the current format, BackupFormat.CURRENT, with the tags)
#     and restore round trip, and a +1.
b22_fail=0
r=$(hook --es test_b22 run); echo "$r"
b22 "no error in the B22 scenario" "$(val "$r" ERROR)" ""
b22 "tags saved (starter + own, a removed tag is gone)" "$(val "$r" TAGS)" "cozy,my own tag"
b22 "the cozy title tops What now for Cozy" "$(val "$r" COZY_TOP)" "true"
b22 "and says why" "$(val "$r" COZY_REASON)" "true"
b22 "5 minutes: the manga" "$(val "$r" TIME5_TOP)" "QUICK"
b22 "the car is never suggested" "$(val "$r" NO_CAR)" "true"
b22 "at night only Bedtime and Kobo" "$(val "$r" NIGHT_CALM)" "true"
b22 "the Library filters by tag" "$(val "$r" LIB_FILTER)" "true"
b22 "switched off: exactly the old suggestion" "$(val "$r" OFF_IS_OLD)" "true"
b22 "the switch is synced as its own field" "$(val "$r" OFF_SYNCED)" "false"
b22 "switched back on" "$(val "$r" SMART_BACK_ON)" "true"
b22 "one current pick per moment" "$(val "$r" ONE_PICK_PER_MOMENT)" "true"
# Core (D32): backup (the current format, BackupFormat.CURRENT, with the tags) and restore round trip, then a +1.
r=$(hook --es test_backup_now 1); echo "$r"
b22 "core: backup" "$(val "$r" BACKUP)" "ok"
newest=$(adb shell "run-as $PKG sh -c 'ls files/backups/'" | tr -d '\r' | grep '^hobbies-.*\.json$' | sort | tail -1)
b22 "the backup is the current format ($BACKUP_FORMAT_NOW, BackupFormat.CURRENT)" "$(adb shell "run-as $PKG head -c 200 files/backups/$newest" | tr -d ' \r' | grep -o '"version":[0-9]*' | head -1 | cut -d: -f2)" "$BACKUP_FORMAT_NOW"
b22 "the backup holds the tags" "$(adb shell "run-as $PKG cat files/backups/$newest" | grep -q 'cozy,my own tag' && echo yes || echo no)" "yes"
adb shell "run-as $PKG sh -c 'cp files/backups/$newest files/b22.json'"
before=$(hook --es test_b22 state); echo "$before"
r=$(hook --es test_restore_file b22.json); echo "$r"
b22 "core: restore" "$(val "$r" RESTORE)" "Restored"
after=$(hook --es test_b22 state); echo "$after"
for k in TAGS PLACE SMART; do
  b22 "after restore: $k unchanged" "$(val "$after" $k)" "$(val "$before" $k)"
done
b22 "after restore: the tags are back" "$(val "$after" TAGS)" "cozy,my own tag"
r=$(hook --es test_plus_one 1); echo "$r"
b22 "core: +1 after the B22 checks" "$(val "$r" PLUS)" "ok"
timeout 60 adb shell am start -W -n $ACT > /dev/null; sleep 3
check b22
echo "B22 device checks failed: $b22_fail"
crashes=$((crashes + b22_fail))

fi
