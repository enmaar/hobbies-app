# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "P4-07"; then
step "P4-07 reward ledger"
# P4-07 (D139-D143): every reward and spend is an entry, the books balance after a +1, shop spends, a backup (current format)
# and its exact restore; the ledger never goes to the cloud; Settings > Backup shows the one-line summary.
p407_fail=0
r=$(hook --es test_p407 run); [ -z "$r" ] && { sleep 10; r=$(hook --es test_p407 state); }; echo "$r"
p407 "ledger on at start" "$(val "$r" START_VERSION)" "1"
p407 "books balance at start" "$(val "$r" START_BOOKS)" "true"
p407 "a +1 was logged" "$(val "$r" PLUS_DONE)" "true"
p407 "the +1s paid at least one reward" "$( [ "$(val "$r" PLUS_NEW_CLAIMS)" -ge 1 ] 2>/dev/null && echo yes || echo no)" "yes"
p407 "every reward of the +1s has an entry" "$(val "$r" PLUS_NEW_CLAIMS_HAVE_ENTRIES)" "true"
p407 "books balance after the +1s" "$(val "$r" PLUS_BOOKS)" "true"
p407 "test gold is a booked entry" "$(val "$r" TEST_GOLD_BOOKS)" "true"
p407 "a freeze was bought" "$(val "$r" FREEZE)" "true"
p407 "the bought freeze is a spend entry" "$(val "$r" FREEZE_ENTRY)" "true"
p407 "a pack was opened" "$(val "$r" PACK)" "true"
p407 "the opened pack is a spend entry" "$(val "$r" PACK_ENTRY)" "true"
p407 "books balance after the shop" "$(val "$r" SHOP_BOOKS)" "true"
p407 "backup made" "$(val "$r" BACKUP)" "true"
p407 "backup is the current format ($BACKUP_FORMAT_NOW, BackupFormat.CURRENT)" "$(val "$r" BACKUP_FORMAT)" "$BACKUP_FORMAT_NOW"
p407 "backup carries the same ledger" "$(val "$r" BACKUP_LEDGER_EQUAL)" "true"
p407 "restore done" "$(val "$r" RESTORE)" "Restored"
p407 "restore brings the ledger back exactly" "$(val "$r" RESTORE_LEDGER_EQUAL)" "true"
p407 "the checkpoint survives the restore" "$(val "$r" AFTER_RESTORE_CP_KEPT)" "true"
p407 "books balance after the restore" "$(val "$r" AFTER_RESTORE_BOOKS)" "true"
p407 "D142 (DEF-20): no old celebration left after the restore" "$(val "$r" AFTER_RESTORE_OLD_CELEBRATIONS)" "0"
p407 "D142 (DEF-20): an old celebration in a restored hero is not handed out" "$(val "$r" D142_OLD_SHOWN)" "false"
p407 "D142 (DEF-20): it is dropped from the queue" "$(val "$r" D142_OLD_LEFT)" "false"
p407 "D142: the restore mark is used up" "$(val "$r" D142_MARK_LEFT)" "false"
# P4-07 closeout (finding 7): every hand-over observed (the screen's too); a celebration earned after it plays once.
p407 "D142 (DEF-20): the old celebration is never handed out (any caller)" "$(val "$r" D142_OLD_DELIVERIES)" "0"
p407 "D142: a celebration earned after the restore is handed out exactly once" "$(val "$r" D142_NEW_DELIVERIES)" "1"
p407 "D142: books balance after it" "$(val "$r" D142_BOOKS)" "true"
p407 "no unexplained change" "$(val "$r" DRIFT)" "0"
p407 "the ledger never goes to the cloud" "$(val "$r" CLOUD_HAS_NO_LEDGER)" "true"
timeout 60 adb shell am start -W -n $ACT --es open_route settings/backup > /dev/null; sleep 4
dump_ui p407-settings > /dev/null
if ! grep -q 'Reward records' smoke/p407-settings-ui.xml; then swipe_down_once 400; sleep 2; dump_ui p407-settings > /dev/null; fi
p407 "Settings > Backup shows the reward records line" "$(grep -c 'Reward records' smoke/p407-settings-ui.xml | awk '{print ($1>0)?"yes":"no"}')" "yes"
check p407
echo "P4-07 device checks failed: $p407_fail"
crashes=$((crashes + p407_fail))

fi
