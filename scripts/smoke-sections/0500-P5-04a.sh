# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "P5-04a"; then
step "P5-04a hero creator (D191-D195), Hobbies Test only"
# The universal hero: one hero id per save (a refused safety copy makes none; a double tap makes no second draft); mock
# pictures through the real queue and library (asking again never makes a second job); approve shows the hero's own
# figure; nothing else changes (class, looks, favourite, gold, claims, ledger). The identity text goes online, picture bytes
# never; the online replacement (P7-04a: the only path; the old merge is retired) keeps the phone's identity (another hero id is kept aside, never taken).
# Backup format 20 (a format-19 app refuses it) brings it back exactly; a restore of a save from before the hero offers
# "Bring back your hero": the same id comes back from the anchor and nothing is asked again. Made-up words only.
p504a_fail=0
p504a() { if [ "$2" = "$3" ]; then echo "P5-04a ok: $1"; else echo "P5-04a FAILED: $1 (got '$2', expected '$3')"; p504a_fail=$((p504a_fail + 1)); fi; }
if [ "$(hook --es test_p502a get | grep '^SHOWN=' | cut -d= -f2)" = "nohero" ]; then hook --es test_create_hero MONK | head -2; fi
r=$(hook --es test_p504a "reset,oldbackup"); echo "$r" | grep -E "^(BACKUP|HID|CLASS|LOOKS|FAV|GOLD|CLAIMS|AUDIT)="
k0=$(val "$r" SAFETY_N); g0=$(val "$r" GOLD); c0=$(val "$r" CLAIMS); cl0=$(val "$r" CLASS); lk0=$(val "$r" LOOKS); fv0=$(val "$r" FAV)
r=$(hook --es test_p504a "fault:copy,start"); echo "$r" | grep -E "^(START|HID|SAFETY_N)="
p504a "a refused safety copy makes no hero id" "$(val "$r" START)/$(val "$r" HID)/$(val "$r" SAFETY_N)" "NO_BACKUP/none/$k0"
r=$(hook --es test_p504a "start,start"); echo "$r" | grep -E "^(START|HID|VERSIONS|STATES|SAFETY_N)="
hid=$(val "$r" HID)
p504a "with its own checked copy one id and one draft are made (a double tap adds nothing)" "$([ "$(val "$r" SAFETY_N)" != "$k0" ] && echo new || echo old)/${hid%%:*}/$(val "$r" VERSIONS)/$(val "$r" STATES)" "new/ok/1/draft"
r=$(hook --es test_p504a "edit,make"); echo "$r" | grep -E "^(EDIT|MAKE|ROUND|CANDS|JOBS|KEYS)="
p504a "words saved; four mock candidates arrive through the queue and library" "$(val "$r" EDIT)/$(val "$r" MAKE)/$(val "$r" ROUND)/$(val "$r" CANDS)/$(val "$r" JOBS)/$(val "$r" KEYS)" "SAVED/SAVED/1/4/4/4"
r=$(hook --es test_p504a "pump,pump"); echo "$r" | grep -E "^(CANDS|JOBS|KEYS)="
p504a "running again asks nothing again and attaches nothing twice" "$(val "$r" CANDS)/$(val "$r" JOBS)/$(val "$r" KEYS)" "4/4/4"
r=$(hook --es test_p504a "choose"); echo "$r" | grep -E "^(CHOOSE|STATES|SHEET|JOBS)="
p504a "choosing a candidate makes the six-picture sheet" "$(val "$r" CHOOSE)/$(val "$r" STATES)/$(val "$r" SHEET)/$(val "$r" JOBS)" "SAVED/chosen/6/10"
r=$(hook --es test_p504a "choose"); echo "$r" | grep -E "^(CHOOSE|SHEET|JOBS)="
p504a "choosing the same candidate again changes and asks nothing" "$(val "$r" CHOOSE)/$(val "$r" SHEET)/$(val "$r" JOBS)" "UNCHANGED/6/10"
r=$(hook --es test_p504a "approve"); echo "$r" | grep -E "^(APPROVE|STATES|SHOWN|ANCHOR|FIGURE|CLOUD_TEXT|CLOUD_BYTES)="
p504a "approved and shown with its own figure; anchor kept outside the save" "$(val "$r" APPROVE)/$(val "$r" STATES)/$(val "$r" SHOWN)/$(val "$r" ANCHOR)/$(val "$r" FIGURE)" "SAVED/approved/1/same/true"
p504a "the identity text is online (D194), picture bytes never" "$(val "$r" CLOUD_TEXT)/$(val "$r" CLOUD_BYTES)" "true/false"
p504a "nothing else changed: class, looks, favourite, gold, claims, ledger" "$(val "$r" CLASS)/$(val "$r" LOOKS)/$(val "$r" FAV)/$(val "$r" GOLD)/$(val "$r" CLAIMS)/$(val "$r" AUDIT)" "$cl0/$lk0/$fv0/$g0/$c0/true"
r=$(hook --es test_p504a "fault:anchor,show:class"); echo "$r" | grep -E "^(SHOW|SHOWN|ANCHOR)="
p504a "an anchor that can't be written refuses the change (nothing saved)" "$(val "$r" SHOW)/$(val "$r" SHOWN)/$(val "$r" ANCHOR)" "FAILED/1/same"
r=$(hook --es test_p504a "show:class"); echo "$r" | grep -E "^(SHOW|SHOWN|CLASS|LOOKS|FIGURE)="
p504a "back to the class look is display only" "$(val "$r" SHOW)/$(val "$r" SHOWN)/$(val "$r" CLASS)/$(val "$r" LOOKS)/$(val "$r" FIGURE)" "SAVED/class/$cl0/$lk0/false"
r=$(hook --es test_p504a "show:1,backup"); echo "$r" | grep -E "^(SHOWN|BACKUP|FILE_VERSION|FILE_SAME|OLDER_APP_REFUSES)="
p504a "backup format 20 holds the identity; a format-19 app refuses it" "$(val "$r" SHOWN)/$(val "$r" BACKUP)/$(val "$r" FILE_VERSION)/$(val "$r" FILE_SAME)/$(val "$r" OLDER_APP_REFUSES)" "1/ok/$BACKUP_FORMAT_NOW/true/true"
r=$(hook --es test_p504a "merge"); echo "$r" | grep -E "^(MERGE_KEEPS|HID)="
p504a "an online copy without the identity never wipes it (online replacement, P7-04a)" "$(val "$r" MERGE_KEEPS)/$(val "$r" HID)" "true/$hid"
r=$(hook --es test_p504a "recover"); echo "$r" | grep -E "^(RECOVER|RECOVER_KEEPS|OTHER|HID)="
p504a "the online replacement keeps the phone's identity" "$(val "$r" RECOVER)/$(val "$r" RECOVER_KEEPS)/$(val "$r" OTHER)/$(val "$r" HID)" "true/true/false/$hid"
r=$(hook --es test_p504a "recover:other"); echo "$r" | grep -E "^(RECOVER|RECOVER_KEEPS|OTHER|HID)="
p504a "another online hero id is kept aside, never taken" "$(val "$r" RECOVER)/$(val "$r" RECOVER_KEEPS)/$(val "$r" OTHER)/$(val "$r" HID)" "true/true/true/$hid"
r=$(hook --es test_p504a "touch"); echo "$r" | grep -E "^(HID)="
p504a "the identity was emptied locally (so the restore must bring it back)" "$(val "$r" HID)" "none"
r=$(hook --es test_p504a "restore"); echo "$r" | grep -E "^(RESTORE|RESTORED_SAME|HID|SHOWN|AUDIT)="
p504a "restore brings the identity back exactly (and the whole hero)" "$(val "$r" RESTORE)/$(val "$r" RESTORED_SAME)/$(val "$r" HID)/$(val "$r" SHOWN)/$(val "$r" AUDIT)" "Restored/true/$hid/1/true"
adb shell am force-stop $PKG; sleep 2; timeout 60 adb shell am start -W -n $ACT > /dev/null; sleep 6
r=$(hook --es test_p504a "pump"); echo "$r" | grep -E "^(HID|SHOWN|FIGURE|JOBS)="
p504a "the hero survives a restart" "$(val "$r" HID)/$(val "$r" SHOWN)/$(val "$r" FIGURE)/$(val "$r" JOBS)" "$hid/1/true/10"
r=$(hook --es test_p504a "restoreold"); echo "$r" | grep -E "^(RESTORE|HID|ANCHOR)="
p504a "a save from before the hero has no identity; the anchor outside the save stays" "$(val "$r" RESTORE)/$(val "$r" HID)/$(val "$r" ANCHOR)" "Restored/none/other"
r=$(hook --es test_p504a "bring"); echo "$r" | grep -E "^(BRING|HID|SHOWN|STATES|JOBS|FIGURE|GOLD|CLAIMS|AUDIT|ANCHOR_HEROES|RECOVERABLE)="
p504a "Bring back your hero: the same id and approved version, nothing asked again" "$(val "$r" BRING)/$(val "$r" HID)/$(val "$r" SHOWN)/$(val "$r" STATES)/$(val "$r" JOBS)/$(val "$r" FIGURE)" "SAVED/$hid/1/approved/10/true"
p504a "bringing back pays and takes nothing" "$(val "$r" GOLD)/$(val "$r" CLAIMS)/$(val "$r" AUDIT)" "$g0/$c0/true"
p504a "the anchor keeps one hero and nothing is missing from the save" "$(val "$r" ANCHOR_HEROES)/$(val "$r" RECOVERABLE)" "1/0"
# Later sections (screenshots) see the class look again (the identity stays kept).
hook --es test_p504a "show:class" > /dev/null
echo "P5-04a device checks failed: $p504a_fail"
crashes=$((crashes + p504a_fail))
fi
