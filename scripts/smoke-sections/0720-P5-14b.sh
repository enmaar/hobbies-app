# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "P5-14b"; then
step "P5-14b card packs (D236-D238, D475-D479, G20 B37-T01..T03): hostile files refused, sample pack install, crash, update, drops, remove, reinstall, backup and restore, Hobbies Test only"
# Made-up sample pack and hostile fixtures built in code (CardPackSamples); no network, no real art. Every refusal must
# leave the registry, staging, journal and picture rows exactly as they were; built-in cards never change.
p514b_fail=0
p514b() { if [ "$2" = "$3" ]; then echo "P5-14b ok: $1"; else echo "P5-14b FAILED: $1 (got '$2', expected '$3')"; p514b_fail=$((p514b_fail + 1)); fi; }
r=$(hook --es test_p514b "hostile"); echo "$r" | grep -E "^(HOSTILE_ACCEPTED|HOSTILE_REFUSED|HOSTILE_SAME|PACKS|PROBLEM|JOURNAL|STAGING)="
p514b "all 28 hostile files refused, nothing written" "$(val "$r" HOSTILE_REFUSED)/$(val "$r" HOSTILE_SAME)/$(val "$r" STAGING)" "28/28/true/0"
r=$(hook --es test_p514b "install"); echo "$r" | grep -E "^(INSTALL|PICS_READY|SAFETY|GEN|PACKS|CURRENT|PROBLEM|JOURNAL|STAGING|BUILTIN_SAME)="
p514b "the sample pack installs with every picture kept, after a safety copy" "$(val "$r" INSTALL)/$(val "$r" PICS_READY)/$(val "$r" SAFETY)/$(val "$r" CURRENT)/$(val "$r" PROBLEM)/$(val "$r" JOURNAL)/$(val "$r" BUILTIN_SAME)" "ok/true/true/7/none/false/true"
r=$(hook --es test_p514b "crash"); echo "$r" | grep -E "^(CRASH_STOPPED|CRASH_KEPT|CRASH_ROWS|PROBLEM|JOURNAL|STAGING)="
p514b "an update stopped mid-way leaves the old version, recovery clears it" "$(val "$r" CRASH_STOPPED)/$(val "$r" CRASH_KEPT)/$(val "$r" CRASH_ROWS)/$(val "$r" PROBLEM)" "true/true/true/none"
r=$(hook --es test_p514b "update,lower"); echo "$r" | grep -E "^(UPDATE|VERSION|RETIRED_KEPT|LOWER_REFUSED|LOWER_SAME|CURRENT|PROBLEM|BUILTIN_SAME)="
p514b "update to v2 keeps the retired card; an older version is refused" "$(val "$r" UPDATE)/$(val "$r" VERSION)/$(val "$r" RETIRED_KEPT)/$(val "$r" LOWER_REFUSED)/$(val "$r" LOWER_SAME)/$(val "$r" CURRENT)/$(val "$r" BUILTIN_SAME)" "ok/2/true/true/true/7/true"
r=$(hook --es test_p514b "drops,dropsoff"); echo "$r" | grep -E "^(DROPS|POOL|MYTHIC_OUT|DROPSOFF|POOL_OFF|POOL_THEN|PROBLEM)="
p514b "drops only while switched on, mythic never, an earlier moment keeps its pool" "$(val "$r" DROPS)/$(val "$r" POOL)/$(val "$r" MYTHIC_OUT)/$(val "$r" DROPSOFF)/$(val "$r" POOL_OFF)/$(val "$r" POOL_THEN)/$(val "$r" PROBLEM)" "ok/6/true/ok/0/6/none"
r=$(hook --es test_p514b "backup,remove,reinstall"); echo "$r" | grep -E "^(BACKUP|FILE_PACKS|REMOVE|CURRENT_AFTER|KEPT_ALL|REINSTALL|CURRENT|PROBLEM)="
p514b "backup holds the packs; remove keeps every card known; reinstall" "$(val "$r" BACKUP)/$(val "$r" FILE_PACKS)/$(val "$r" REMOVE)/$(val "$r" CURRENT_AFTER)/$(val "$r" KEPT_ALL)/$(val "$r" REINSTALL)/$(val "$r" CURRENT)/$(val "$r" PROBLEM)" "ok/true/ok/0/true/ok/7/none"
r=$(hook --es test_p514b "restore"); echo "$r" | grep -E "^(RESTORE|PACKS_BACK|GEN|PACKS|PROBLEM|BUILTIN_SAME)="
p514b "an exact restore brings the backup's packs back" "$(val "$r" RESTORE)/$(val "$r" PACKS_BACK)/$(val "$r" PROBLEM)/$(val "$r" BUILTIN_SAME)" "Restored/true/none/true"
timeout 60 adb shell am start -W -n $ACT --es open_route settings/cardpacks > /dev/null; sleep 6
dump_ui p514b-packs > /dev/null
p514b "the Card packs page shows the import button" "$(grep -c 'Import a card pack' smoke/p514b-packs-ui.xml | tr -d ' ')" "1"
echo "P5-14b device checks failed: $p514b_fail"
crashes=$((crashes + p514b_fail))
fi
