# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "P5-02b"; then
step "P5-02b saved quests, raid and goals (D182, D183), Hobbies Test only"
# The switch-over to saved quests and raids makes one checked safety copy first and fails closed without it; it starts
# the NEXT game day (the hook "pull" moves it to today, test only, because an emulator run can't wait for 04:00). A saved
# day has at most one quest per hobby going; swap and skip change no gold; goals are added through the real store; the
# saved quests, raids and goals go into the backup (format 17, a format-16 app refuses it) and come back exactly through
# the real restore engine; the ledger audit stays clean.
p502b_fail=0
p502b() { if [ "$2" = "$3" ]; then echo "P5-02b ok: $1"; else echo "P5-02b FAILED: $1 (got '$2', expected '$3')"; p502b_fail=$((p502b_fail + 1)); fi; }
if [ "$(hook --es test_p502a get | grep '^SHOWN=' | cut -d= -f2)" = "nohero" ]; then hook --es test_create_hero MONK | head -2; fi
r=$(hook --es test_p502b "unswitch,fault:copy,round"); echo "$r" | grep -E "^(ROUND|SWITCHED|SAFETY)="
p502b "no safety copy = no switch-over (fail closed)" "$(val "$r" SWITCHED)" "false"
r=$(hook --es test_p502b "round"); echo "$r" | grep -E "^(ROUND|SWITCHED|QFROM_OK|SAFETY|ASSIGNED_TODAY)="
p502b "with the safety copy: switched, from the next game day, today not on the new rules yet" "$(val "$r" SWITCHED)/$(val "$r" SAFETY)/$(val "$r" QFROM_OK)/$(val "$r" ASSIGNED_TODAY)" "true/true/true/none"
r=$(hook --es test_p502b "pull"); echo "$r" | grep -E "^(ASSIGNED_TODAY|CLOSED|HOBBIES|QUESTS|GOLD|AUDIT)="
a=$(val "$r" ASSIGNED_TODAY); n=$(val "$r" HOBBIES)
p502b "a saved, open day: one quest per hobby going, at most 3" "$(val "$r" CLOSED)/$a" "false/$([ "$n" -gt 3 ] && echo 3 || echo "$n")"
g0=$(val "$r" GOLD)
r=$(hook --es test_p502b "swap,skip"); echo "$r" | grep -E "^(CAN_SWAP|CAN_SKIP|SWAP|SKIP|SKIPPED|SWAPPED|GOLD|AUDIT)="
p502b "swap/skip change no gold; the ledger stays clean" "$(val "$r" GOLD)/$(val "$r" AUDIT)" "$g0/true"
p502b "a swap is saved whenever one is offered" "$(val "$r" CAN_SWAP)/$(val "$r" SWAP)/$(val "$r" SWAPPED)" "$([ "$(val "$r" CAN_SWAP)" = true ] && echo true/true/1 || echo false/none/0)"
p502b "a skip hides an open quest whenever one is open" "$(val "$r" CAN_SKIP)/$(val "$r" SKIP)/$(val "$r" SKIPPED)" "$([ "$(val "$r" CAN_SKIP)" = true ] && echo true/true/1 || echo false/none/0)"
p502b "the device run had a quest to skip (proves the skip path)" "$(val "$r" CAN_SKIP)" "true"
a=$(val "$r" ASSIGNED_TODAY)   # after the swap: the replaced slot stays in the record, plus its replacement
r=$(hook --es test_p502b "goal"); echo "$r" | grep -E "^(GOAL|GOALS)="
p502b "two goals added through the store" "$(val "$r" GOAL)/$(val "$r" GOALS)" "true/2"
adb shell am force-stop $PKG; sleep 2; timeout 60 adb shell am start -W -n $ACT > /dev/null; sleep 6
r2=$(hook --es test_p502b get)
p502b "the saved day and goals survive a restart" "$(val "$r2" ASSIGNED_TODAY)/$(val "$r2" GOALS)/$(val "$r2" SKIPPED)" "$a/2/$(val "$r" SKIPPED)"
r=$(hook --es test_p502b "backup"); echo "$r" | grep -E "^(BACKUP|FILE_VERSION|FILE_SAME|OLDER_APP_REFUSES)="
# (P5-03a raised the current format to 18; a format-16 app still refuses it.)
p502b "backup format 17+ holds the saved quests, raids and goals; a format-16 app refuses it" "$(val "$r" BACKUP)/$(val "$r" FILE_VERSION)/$(val "$r" FILE_SAME)/$(val "$r" OLDER_APP_REFUSES)" "ok/$BACKUP_FORMAT_NOW/true/true"
r=$(hook --es test_p502b "touch,restore"); echo "$r" | grep -E "^(RESTORE|RESTORED_SAME|GOALS|AUDIT)="
p502b "restore brings them back exactly" "$(val "$r" RESTORE)/$(val "$r" RESTORED_SAME)/$(val "$r" GOALS)/$(val "$r" AUDIT)" "Restored/true/2/true"
# Closeout F04: an older (unswitched) backup restored in the same app run needs its OWN checked safety copy to switch.
r=$(hook --es test_p502b "unswitch-hero,backup,restore,fault:copy,round"); echo "$r" | grep -E "^(RESTORE|ROUND|SWITCHED)="
p502b "a restored unswitched hero never switches without its own copy" "$(val "$r" RESTORE)/$(val "$r" SWITCHED)" "Restored/false"
r=$(hook --es test_p502b "round"); echo "$r" | grep -E "^(ROUND|SWITCHED|AUDIT)="
p502b "with its own copy it switches; the ledger stays clean" "$(val "$r" SWITCHED)/$(val "$r" AUDIT)" "true/true"
check p502b
echo "P5-02b device checks failed: $p502b_fail"
crashes=$((crashes + p502b_fail))
fi
