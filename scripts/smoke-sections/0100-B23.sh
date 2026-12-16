# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "B23"; then
step "B23 scroll catcher outcome learning"
# 8h. B23 (D78-D80): through the real phone-only store and the card's own plan (Hobbies Test hook): the plan by day or
#     night (never the car), a pop-up recorded once, the first answer kept, a +1 right after it counted as "followed by
#     the suggestion", overlapping pop-ups, waiting pop-ups left out of the rate, the insufficient-data line, driving and
#     learning off record nothing, delete; then the history must NOT be in a backup and must survive a restore untouched
#     (phone-only), and a +1.
b23_fail=0
r=$(hook --es test_b23 run); echo "$r"
b23 "no error in the B23 scenario" "$(val "$r" ERROR)" ""
b23 "the card's plan fits the time of day, never the car" "$(val "$r" PLAN_OK)" "true"
b23 "a pop-up is recorded once" "$(val "$r" RECORDED)" "1"
b23 "the first answer is kept" "$(val "$r" ANSWER)" "HOBBY"
b23 "a +1 right after the pop-up: followed by the suggestion" "$(val "$r" OUTCOME)" "WAITING>SUGGESTED"
b23 "overlapping pop-ups: the later +1 counts for the later pop-up" "$(val "$r" OVERLAP)" "SUGGESTED/OTHER_HOBBY"
b23 "a pop-up with nothing after it yet is waiting" "$(val "$r" WAITING)" "1"
b23 "waiting pop-ups stay out of the rate" "$(val "$r" RATE_TOTAL)" "2"
b23 "too few pop-ups: says so instead of a rate" "$(val "$r" NOT_ENOUGH)" "true"
b23 "while driving nothing is recorded" "$(val "$r" DRIVING_NOT_RECORDED)" "true"
b23 "learning off: nothing new recorded" "$(val "$r" OFF_NOT_RECORDED)" "true"
b23 "learning off keeps the history until deleted" "$(val "$r" OFF_KEEPS)" "3"
b23 "delete: history gone, switch kept" "$(val "$r" DELETED)" "0/true"
b23 "one current pick per moment" "$(val "$r" ONE_PICK_PER_MOMENT)" "true"
cid=$(val "$r" CATCH_ID)
b23 "the history file is on the phone" "$(adb shell "run-as $PKG cat files/scroll_catches.json" | grep -q "$cid" && echo yes || echo no)" "yes"
# Core (D32): backup and restore round trip, then a +1. The history must stay out of the backup and untouched by the restore.
r=$(hook --es test_backup_now 1); echo "$r"
b23 "core: backup" "$(val "$r" BACKUP)" "ok"
newest=$(adb shell "run-as $PKG sh -c 'ls files/backups/'" | tr -d '\r' | grep '^hobbies-.*\.json$' | sort | tail -1)
b23 "the backup is the current format ($BACKUP_FORMAT_NOW, BackupFormat.CURRENT)" "$(adb shell "run-as $PKG head -c 200 files/backups/$newest" | tr -d ' \r' | grep -o '"version":[0-9]*' | head -1 | cut -d: -f2)" "$BACKUP_FORMAT_NOW"
b23 "the pop-up history is NOT in the backup" "$(adb shell "run-as $PKG cat files/backups/$newest" | grep -q "$cid" && echo yes || echo no)" "no"
adb shell "run-as $PKG sh -c 'cp files/backups/$newest files/b23.json'"
before=$(hook --es test_b23 state); echo "$before"
r=$(hook --es test_restore_file b23.json); echo "$r"
b23 "core: restore" "$(val "$r" RESTORE)" "Restored"
after=$(hook --es test_b23 state); echo "$after"
for k in COUNT LEARN IDS; do
  b23 "after restore: pop-up history $k unchanged" "$(val "$after" $k)" "$(val "$before" $k)"
done
r=$(hook --es test_plus_one 1); echo "$r"
b23 "core: +1 after the B23 checks" "$(val "$r" PLUS)" "ok"
timeout 60 adb shell am start -W -n $ACT > /dev/null; sleep 3
check b23
echo "B23 device checks failed: $b23_fail"
crashes=$((crashes + b23_fail))

fi
