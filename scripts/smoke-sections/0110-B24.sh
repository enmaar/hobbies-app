# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "B24"; then
step "B24 statistics, recaps and measured wellbeing"
# 8i. B24 (D81-D84): through the real repository and the phone-only goal store (Hobbies Test hook): the week's total
#     equals its logs (timed part = timer sessions), a +1 shows up in the breakdown, the Sunday recap text has no
#     "saved" / "instead of" claims, scrolling is "not measured" without usage access (the emulator never grants it), the
#     next recap is Sunday 19:00, and the optional goal is kept / cleared; then the goal file must NOT be in a backup and
#     must survive a restore untouched (phone-only), and a +1.
b24_fail=0
r=$(hook --es test_b24 run); echo "$r"
b24 "no error in the B24 scenario" "$(val "$r" ERROR)" ""
b24 "the week's total and timed part equal its logs" "$(val "$r" TOTAL_MATCHES_LOGS)" "true"
b24 "a +1 adds to the week" "$(val "$r" TOTAL_GREW)" "true"
b24 "the +1 shows in the per-moment breakdown" "$(val "$r" QUICK_IN_BREAKDOWN)" "true"
b24 "the recap text makes no 'saved' claims" "$(val "$r" RECAP_HONEST)" "true"
b24 "the recap names a best moment" "$(val "$r" BEST_MOMENT)" "true"
b24 "no usage access: scrolling not measured (never estimated)" "$(val "$r" SCROLL_NOT_MEASURED)" "true"
b24 "the next recap is Sunday 19:00" "$(val "$r" NEXT_RECAP)" "SUNDAY@19:00"
b24 "the goal is kept" "$(val "$r" GOAL_KEPT)" "true"
b24 "the goal can be cleared" "$(val "$r" GOAL_CLEARED)" "true"
b24 "one current pick per moment" "$(val "$r" ONE_PICK_PER_MOMENT)" "true"
gw=$(val "$r" GOAL_WEEK)
b24 "the goal file is on the phone" "$(adb shell "run-as $PKG cat files/week_goal.json" | grep -q "$gw" && echo yes || echo no)" "yes"
r=$(hook --es test_backup_now 1); echo "$r"
b24 "core: backup" "$(val "$r" BACKUP)" "ok"
newest=$(adb shell "run-as $PKG sh -c 'ls files/backups/'" | tr -d '\r' | grep '^hobbies-.*\.json$' | sort | tail -1)
b24 "the backup is the current format ($BACKUP_FORMAT_NOW, BackupFormat.CURRENT)" "$(adb shell "run-as $PKG head -c 200 files/backups/$newest" | tr -d ' \r' | grep -o '"version":[0-9]*' | head -1 | cut -d: -f2)" "$BACKUP_FORMAT_NOW"
b24 "the weekly goal is NOT in the backup" "$(adb shell "run-as $PKG cat files/backups/$newest" | grep -q '"setAt"' && echo yes || echo no)" "no"
adb shell "run-as $PKG sh -c 'cp files/backups/$newest files/b24.json'"
before=$(hook --es test_b24 state); echo "$before"
r=$(hook --es test_restore_file b24.json); echo "$r"
b24 "core: restore" "$(val "$r" RESTORE)" "Restored"
after=$(hook --es test_b24 state); echo "$after"
b24 "after restore: the weekly goal is unchanged" "$(val "$after" GOALS)" "$(val "$before" GOALS)"
b24 "the kept goal is there" "$(val "$after" GOALS | grep -q "$gw:DAYS:3" && echo yes || echo no)" "yes"
r=$(hook --es test_plus_one 1); echo "$r"
b24 "core: +1 after the B24 checks" "$(val "$r" PLUS)" "ok"
timeout 60 adb shell am start -W -n $ACT > /dev/null; sleep 3
check b24
echo "B24 device checks failed: $b24_fail"
crashes=$((crashes + b24_fail))

fi
