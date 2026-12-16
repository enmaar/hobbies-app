# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "B25"; then
step "B25 release tracking and gentle notifications"
# 8j. B25 (D86-D90): through the real release checker and the phone-only releases.json (Hobbies Test hook, fake
#     provider answers, no real network): the first answer is a silent baseline; simulated releases (anime episodes,
#     a series episode, a wishlist game's release day, reported manga chapters) are queued once with stable ids; the same
#     answer again, a moved air date, offline and a refused key queue nothing; the digest waits for its time, never comes
#     in quiet hours or while driving, leaves out snoozed and switched-off titles, and comes once a day; the caught-up
#     title is not moved or progressed. Then releases.json must NOT be in a backup and must survive a restore, and a +1.
b25_fail=0
r=$(hook --es test_b25 run); echo "$r"
b25 "no error in the B25 scenario" "$(val "$r" ERROR)" ""
b25 "the five test titles are followed" "$(val "$r" FOLLOWED)" "5"
b25 "first answer: silent baseline (nothing queued)" "$(val "$r" BASELINE_QUEUED)" "0"
b25 "first answer recorded for every linked title" "$(val "$r" BASELINE_INFO)" "true"
b25 "a vague Steam date is labelled estimated" "$(val "$r" STEAM_ESTIMATED)" "true"
b25 "simulated releases: 4 queued" "$(val "$r" RELEASES_QUEUED)" "4"
b25 "stable release ids" "$(val "$r" QUEUED_IDS)" "anilist:9001:ep:7,mu:9004:ch:102,steam:9003:out,tvmaze:9002:s1e4"
b25 "duplicate answer: nothing new" "$(val "$r" DUPLICATE_QUEUED)" "0"
b25 "moved air date: nothing queued" "$(val "$r" MOVED_QUEUED)" "0"
b25 "moved air date: noted in the app" "$(val "$r" MOVED_NOTE)" "true"
b25 "offline: nothing queued" "$(val "$r" OFFLINE_QUEUED)" "0"
b25 "offline: shown as offline" "$(val "$r" OFFLINE_PROBLEM)" "OFFLINE"
b25 "offline: the last answer is kept" "$(val "$r" OFFLINE_KEEPS_INFO)" "true"
b25 "missing / refused key: shown as a key problem" "$(val "$r" KEY_PROBLEM)" "KEY"
b25 "key problem explained on the title" "$(val "$r" KEY_LINE)" "true"
b25 "digest at 18:30 lists the 4 releases" "$(val "$r" DIGEST_LINES)" "4"
b25 "no digest before its time" "$(val "$r" DIGEST_BEFORE_TIME)" "true"
b25 "no digest in quiet hours" "$(val "$r" DIGEST_QUIET)" "true"
b25 "no digest while driving" "$(val "$r" DIGEST_DRIVING)" "true"
b25 "snoozed title left out" "$(val "$r" SNOOZE_LINES)" "3"
b25 "switched-off title left out" "$(val "$r" OPTOUT_LINES)" "2"
b25 "switched back on: its old queue is cleared (P4-05 D120)" "$(val "$r" REFOLLOW_QUEUE_CLEARED)" "true"
b25 "digest ids remembered once (anime + game; the show re-based on switch-on, P4-05 D120)" "$(val "$r" NOTIFIED)" "2"
b25 "one digest a day" "$(val "$r" SECOND_DIGEST_TODAY)" "true"
b25 "after the digest the same answer queues nothing" "$(val "$r" AFTER_NOTIFY_QUEUED)" "0"
b25 "caught-up title not moved or progressed" "$(val "$r" CAUGHT_UP_UNCHANGED)" "true"
b25 "caught-up badge shows what is out" "$(val "$r" CAUGHT_UP_BADGE)" "2 new episodes out"
b25 "no log was written for a release" "$(val "$r" NO_LOGS)" "true"
b25 "one current pick per moment" "$(val "$r" ONE_PICK_PER_MOMENT)" "true"
echo "INFO: digest notification: $(val "$r" NOTIF)"
b25 "the digest notification did not fail" "$(val "$r" NOTIF | grep -q missing && echo missing || echo ok)" "ok"
b25 "releases.json is on the phone" "$(adb shell "run-as $PKG cat files/releases.json" | grep -q 'anilist:9001:ep:7' && echo yes || echo no)" "yes"
r=$(hook --es test_backup_now 1); echo "$r"
b25 "core: backup" "$(val "$r" BACKUP)" "ok"
newest=$(adb shell "run-as $PKG sh -c 'ls files/backups/'" | tr -d '\r' | grep '^hobbies-.*\.json$' | sort | tail -1)
b25 "the backup is the current format ($BACKUP_FORMAT_NOW, BackupFormat.CURRENT)" "$(adb shell "run-as $PKG head -c 200 files/backups/$newest" | tr -d ' \r' | grep -o '"version":[0-9]*' | head -1 | cut -d: -f2)" "$BACKUP_FORMAT_NOW"
b25 "release state is NOT in the backup" "$(adb shell "run-as $PKG cat files/backups/$newest" | grep -q 'anilist:9001' && echo yes || echo no)" "no"
adb shell "run-as $PKG sh -c 'cp files/backups/$newest files/b25.json'"
before=$(hook --es test_b25 state); echo "$before"
r=$(hook --es test_restore_file b25.json); echo "$r"
b25 "core: restore" "$(val "$r" RESTORE)" "Restored"
after=$(hook --es test_b25 state); echo "$after"
for k in ENABLED NOTIFIED PENDING; do
  b25 "after restore: release state $k unchanged" "$(val "$after" $k)" "$(val "$before" $k)"
done
r=$(hook --es test_plus_one 1); echo "$r"
b25 "core: +1 after the B25 checks" "$(val "$r" PLUS)" "ok"
for route in releases settings/notifications; do timeout 60 adb shell am start -W -n $ACT --es open_route $route > /dev/null; sleep 3; done
check b25
echo "B25 device checks failed: $b25_fail"
crashes=$((crashes + b25_fail))

fi
