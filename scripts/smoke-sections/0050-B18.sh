# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "B18"; then
step "B18 library: Someday, paused vs abandoned, favourites, queue order, search"
# 8c. B18 through the real repository (Hobbies Test hook, the same calls as the Library and title screens). The Room
#     4 -> 5 migration already ran in the update step above (the app opened on the updated save).
b18_fail=0
gold_b18=$(heroval gold)
r=$(hook --es test_b18 run); echo "$r"
b18 "no error in the library scenario" "$(val "$r" ERROR)" ""
b18 "old On hold titles read as Paused (no data migrated)" "$(val "$r" OLD_ON_HOLD_PAUSED)" "true"
b18 "Add to Someday: on the Someday list, never the current pick" "$(val "$r" SOMEDAY_ADD)" "SOMEDAY/ON_HOLD"
b18 "one tap: Someday to the end of Up next, shelf cleared" "$(val "$r" TO_UP_NEXT)" "UP_NEXT/last/true"
b18 "the rest of the queue keeps its order" "$(val "$r" QUEUE_KEPT)" "true"
b18 "and back to Someday" "$(val "$r" BACK_TO_SOMEDAY)" "SOMEDAY"
b18 "closeout F04: no +1 on a Someday title" "$(val "$r" SOMEDAY_PLUS)" "refused"
b18 "closeout F04: no new timer on a Someday title" "$(val "$r" SOMEDAY_TIMER)" "refused"
b18 "closeout F01: a Someday title moved to another moment stays Someday" "$(val "$r" SOMEDAY_MOMENT)" "QUICK/SOMEDAY"
b18 "favourite on, off (stored false), on" "$(val "$r" FAVORITE)" "true/false/true"
b18 "abandoning keeps progress" "$(val "$r" ABANDONED)" "ABANDONED/7.5/30"
b18 "abandoning writes no log" "$(val "$r" ABANDON_NO_LOG)" "true"
b18 "abandoning the current pick leaves no pick" "$(val "$r" BIG_ACTIVE_AFTER_ABANDON)" "0"
b18 "Put on hold is Paused, not Abandoned" "$(val "$r" PAUSED)" "PAUSED"
b18 "closeout F04: no +1 on an Abandoned title" "$(val "$r" ABANDONED_PLUS)" "refused"
b18 "closeout F01: an Abandoned title moved to another moment stays Abandoned, progress kept" "$(val "$r" ABANDONED_MOMENT)" "DECK/ABANDONED/7.5"
b18 "closeout F01: a Paused title moved to another moment stays Paused" "$(val "$r" PAUSED_MOMENT)" "DECK/PAUSED"
b18 "closeout F04: a Paused title still takes a +1" "$(val "$r" PAUSED_PLUS)" "added"
b18 "give it another go: current pick again, one pick" "$(val "$r" ANOTHER_GO)" "NOW/1"
b18 "a dragged queue order is saved" "$(val "$r" REORDERED)" "true"
b18 "one current pick per moment" "$(val "$r" ONE_PICK_PER_MOMENT)" "true"
b18 "search finds the test titles in all moments (Car, Big screen, Kobo)" "$(val "$r" SEARCH)" "6/3"
# Core check (D32): backup and restore round trip with the new fields.
r=$(hook --es test_backup_now 1); echo "$r"
b18 "core: backup" "$(val "$r" BACKUP)" "ok"
newest=$(adb shell "run-as $PKG sh -c 'ls files/backups/'" | tr -d '\r' | grep '^hobbies-.*\.json$' | sort | tail -1)
b18 "the backup is the current format ($BACKUP_FORMAT_NOW, BackupFormat.CURRENT)" "$(adb shell "run-as $PKG head -c 200 files/backups/$newest" | tr -d ' \r' | grep -o '"version":[0-9]*' | head -1 | cut -d: -f2)" "$BACKUP_FORMAT_NOW"
b18 "the backup holds the Someday shelf" "$(adb shell "run-as $PKG cat files/backups/$newest" | grep -q '"shelf": "SOMEDAY"' && echo yes || echo no)" "yes"
adb shell "run-as $PKG sh -c 'cp files/backups/$newest files/b18.json'"
r=$(hook --es test_restore_file b18.json); echo "$r"
b18 "core: restore" "$(val "$r" RESTORE)" "Restored"
sleep 3
r=$(hook --es test_b18 state); echo "$r"
b18 "after restore: the Someday title is still on Someday" "$(val "$r" SOMEDAY)" "1"
b18 "after restore: still a favourite" "$(val "$r" SOMEDAY_FAV)" "true"
b18 "after restore: the paused title is still Paused" "$(val "$r" PAUSED)" "1"
b18 "after restore: one current pick per moment" "$(val "$r" ONE_PICK_PER_MOMENT)" "true"
gold_now=$(heroval gold)
b18 "gold did not go down" "$([ "${gold_now:-0}" -ge "${gold_b18:-0}" ] && echo yes || echo "no ($gold_b18 -> $gold_now)")" "yes"
r=$(hook --es test_plus_one 1); echo "$r"
b18 "core: +1 after the B18 checks" "$(val "$r" PLUS)" "ok"
# The Library screen opens with the new controls (search, Someday chip).
timeout 60 adb shell am start -W -n $ACT --es open_route library > /dev/null
sleep 6
dump_ui b18-library
# A Boss defeated recap from an earlier section's finish can still be on top of the screen: close it (Back) and look again.
if grep -q 'Boss defeated' smoke/b18-library-ui.xml; then
  echo "(a recap covered the Library: closing it)"
  adb shell input keyevent KEYCODE_BACK; sleep 3
  timeout 60 adb shell am start -W -n $ACT --es open_route library > /dev/null
  sleep 5
  dump_ui b18-library
fi
b18 "the Library shows global search" "$(grep -q 'Search all moments' smoke/b18-library-ui.xml && echo yes || echo no)" "yes"
b18 "the Library shows the Someday list" "$(grep -q 'Someday' smoke/b18-library-ui.xml && echo yes || echo no)" "yes"
timeout 60 adb shell am start -W -n $ACT --es open_route home > /dev/null
sleep 4
check b18
echo "B18 device checks failed: $b18_fail"
crashes=$((crashes + b18_fail))

fi
