# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "B04a"; then
step "B04a progress rules"
# 8. B04a: the progress contract on the device, through the same calls as the buttons (Hobbies Test hook): an e-book +5%
#    logs 5 units and 20 minutes, a double tap counts once, Undo works once, the same timer session arriving twice is
#    logged once, Finish twice finishes once and (B17) promotes the next title without opening it, and nothing
#    the hero already earned is lost. Then a backup and restore round trip brings back exactly the same save.
b04a_fail=0
adb shell "run-as $PKG cat files/rpg_state.json" | tr -d '\r' > smoke/b04a-hero-1.json
claims_before=$(grep -o '"claimed":\[[^]]*\]' smoke/b04a-hero-1.json | grep -o '"[^"]*"' | grep -v '^"claimed"$' | sort)
echo "Claimed reward ids before: $(echo "$claims_before" | grep -c .)"
gold_b04a=$(heroval gold)
r=$(hook --es test_progress 1); echo "$r"
b04a "no error in the progress scenario" "$(val "$r" ERROR)" ""
b04a "e-book +5% logs 5 units and 20 minutes" "$(val "$r" EBOOK_LOG)" "PLUS/5/20"
b04a "e-book is at 5%" "$(val "$r" EBOOK_PERCENT)" "5"
b04a "a double tap counts once" "$(val "$r" DOUBLE_TAP_LOGS)" "2"
b04a "after the double tap the book is at 10%" "$(val "$r" AFTER_DOUBLE_PERCENT)" "10"
b04a "Undo puts back the last +5% and its log" "$(val "$r" UNDO)" "5/1"
b04a "a second Undo does nothing" "$(val "$r" UNDO_AGAIN)" "nothing"
b04a "closeout: a +1 right after Undo counts" "$(val "$r" PLUS_AFTER_UNDO)" "10/2"
b04a "closeout: the timer stopped twice saves 15 minutes once and is then cleared" "$(val "$r" TIMER_STOPS)" "15/0/-1"
b04a "the same timer session twice is logged once" "$(val "$r" TIMER_LOGS)" "1/15"
b04a "Finish: finished with one FINISH log" "$(val "$r" FINISH)" "FINISHED/1"
b04a "Finish names the next title" "$(val "$r" SUGGESTED)" "next"
b04a "Finish twice does nothing more" "$(val "$r" FINISH_AGAIN)" "nothing"
# B17 (D34 revised): the next title becomes the current pick in the same save (nothing is opened or played).
b04a "B17: the next title is the new current pick" "$(val "$r" NEXT_STATUS)" "ACTIVE"
b04a "B17: exactly one current pick in Kobo reading after Finish" "$(val "$r" KOBO_ACTIVE)" "1"
sleep 4
adb shell "run-as $PKG cat files/rpg_state.json" | tr -d '\r' > smoke/b04a-hero-2.json
claims_after=$(grep -o '"claimed":\[[^]]*\]' smoke/b04a-hero-2.json | grep -o '"[^"]*"' | grep -v '^"claimed"$' | sort)
echo "Claimed reward ids after: $(echo "$claims_after" | grep -c .)"
b04a "every reward id earned before is still claimed" "$(comm -23 <(echo "$claims_before") <(echo "$claims_after") | grep -c .)" "0"
gold_now=$(heroval gold)
b04a "gold did not go down" "$([ "${gold_now:-0}" -ge "${gold_b04a:-0}" ] && echo yes || echo "no ($gold_b04a -> $gold_now)")" "yes"
b04a "still the same migration record" "$(grep -o '"migration":{[^}]*}' smoke/b04a-hero-2.json)" "$(grep -o '"migration":{[^}]*}' smoke/b04a-hero-1.json)"
b04a "still the same day rule" "$(grep -o '"dayRule":[0-9]*,"dayRuleAt":[0-9]*' smoke/b04a-hero-2.json)" "$(grep -o '"dayRule":[0-9]*,"dayRuleAt":[0-9]*' smoke/b04a-hero-1.json)"
# Core check (D32): backup and restore round trip on the final save.
r=$(hook --es test_backup_checked 1); echo "$r"
checked_backup b04a "$r"
fpfile=$(val "$r" BACKUP_FILE_FINGERPRINT); fpsrc=$(val "$r" SOURCE_FINGERPRINT)
newest=$(adb shell "run-as $PKG sh -c 'ls files/backups/'" | tr -d '\r' | grep '^hobbies-.*\.json$' | sort | tail -1)
# (The hero-less case, where the moment travels in the backup's extras, is covered by ProgressBackupTest.)
b04a "the backup keeps the day-rule moment" "$(adb shell "run-as $PKG cat files/backups/$newest" | grep -q 'dayRuleAt' && echo yes || echo no)" "yes"
adb shell "run-as $PKG sh -c 'cp files/backups/$newest files/b04a.json'"
adb shell "run-as $PKG cat files/rpg_state.json" | tr -d '\r' > smoke/b04a-hero-before-restore.json
r=$(hook --es test_restore_file b04a.json); echo "$r"
b04a "core: restore" "$(val "$r" RESTORE)" "Restored"
# P4-02 (DEF-44): strict. The restored save is read inside the restore guard and must equal the backup file exactly,
# the hero's not-yet-shown moments queue included (the old "queue aside" comparison is gone). The screen's clean-up of
# that queue is then checked separately against the expected settled save.
adb shell "run-as $PKG cat files/rpg_state.json" | tr -d '\r' > smoke/b04a-hero-after-restore.json
b04a "core: restore brings back exactly the same save (queue included)" "$(val "$r" EXACT_FINGERPRINT)" "$fpfile"
exact_restore b04a "$r" "$fpfile" "$fpsrc"
r=$(hook --es test_plus_one 1); echo "$r"
b04a "core: +1 after the restore" "$(val "$r" PLUS)" "ok"
timeout 60 adb shell am start -W -n $ACT --es open_route home > /dev/null
sleep 6
adb exec-out screencap -p > smoke/b04a-home.png
check b04a
echo "B04a device checks failed: $b04a_fail"
crashes=$((crashes + b04a_fail))

fi
