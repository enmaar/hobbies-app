# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "B20"; then
step "B20 length, pace and stable boss HP"
# 8e. B20 (D63-D65): a game boss through the real repository and reward round (Hobbies Test hook): a longer, a shorter and
#     a cleared length never give HP back, never change the max HP and never pay a drop twice; a title without a length
#     stays usable. Then the length card on the title page, and a backup (format 9) and restore round trip.
#     The Room 5 -> 6 migration itself is covered by the update over the previous build at the start of this run.
b20_fail=0
gold_b20=$(heroval gold)
r=$(hook --es test_b20 run); echo "$r"
b20 "no error in the length scenario" "$(val "$r" ERROR)" ""
b20 "the game is a boss" "$(val "$r" BOSS)" "yes"
b20 "its boss run is saved in the hero" "$(val "$r" RUN_SAVED)" "true"
b20 "your own length is saved" "$(val "$r" LENGTH_SAVED)" "600/true"
b20 "a longer length gives no HP back" "$(val "$r" LONGER_HP_KEPT)" "true"
b20 "the max HP never changes" "$(val "$r" MAX_HP_FIXED)" "true"
b20 "a shorter length does not jump the HP forward" "$(val "$r" SHORTER_NO_JUMP)" "true"
b20 "a second, even shorter length does not jump the HP either (C02)" "$(val "$r" SHORTER_AGAIN_NO_JUMP)" "true"
b20 "real progress still hits the boss" "$(val "$r" PROGRESS_HITS)" "true"
b20 "the next hour is an ordinary hit, no burst of loot (C02)" "$(val "$r" NO_BURST)" "true"
b20 "clearing the length gives no HP back" "$(val "$r" CLEARED_NO_HEAL)" "true"
b20 "a cleared length is stored as unknown" "$(val "$r" CLEARED_SAVED)" "true"
b20 "earned drops are kept" "$(val "$r" DROPS_KEPT)" "true"
b20 "no reward id is paid twice" "$(val "$r" DROPS_ONCE)" "true"
b20 "a title without a length: unknown, not zero" "$(val "$r" UNKNOWN)" "none"
b20 "zero sessions: no finish date" "$(val "$r" NO_SESSIONS_DATE)" "none"
b20 "zero sessions: not enough history" "$(val "$r" NO_SESSIONS_PACE)" "NOT_ENOUGH_HISTORY"
b20 "one current pick per moment" "$(val "$r" ONE_PICK_PER_MOMENT)" "true"
b20_item=$(val "$r" ITEM)
# The title page shows the length card with your own length.
timeout 60 adb shell am start -W -n $ACT --el open_item "${b20_item:--1}" > /dev/null; sleep 5
if scroll_to "LENGTH & PACE" > /dev/null; then
  dump_ui b20-detail > /dev/null
  b20 "the title page shows Length & pace" "$(has b20-detail 'LENGTH &amp; PACE')" "1"
  b20 "with your own length" "$(has b20-detail 'text="About 10 h"')" "1"
  b20 "and where it comes from" "$(has b20-detail 'your own estimate')" "1"
  b20 "Find length is offered" "$(has b20-detail 'text="Find length"')" "1"
  b20 "Clear mine is offered" "$(has b20-detail 'text="Clear mine"')" "1"
  adb exec-out screencap -p > smoke/b20-detail.png
else
  b20 "the title page shows Length & pace" "not found" "1"
fi
adb shell input keyevent BACK; sleep 2
# Core (D32): backup (the current format, BackupFormat.CURRENT, with the length) and restore round trip, then a +1.
r=$(hook --es test_backup_checked 1); echo "$r"
checked_backup b20 "$r"
fpfile=$(val "$r" BACKUP_FILE_FINGERPRINT); fpsrc=$(val "$r" SOURCE_FINGERPRINT)
newest=$(adb shell "run-as $PKG sh -c 'ls files/backups/'" | tr -d '\r' | grep '^hobbies-.*\.json$' | sort | tail -1)
b20 "the backup is the current format ($BACKUP_FORMAT_NOW, BackupFormat.CURRENT)" "$(adb shell "run-as $PKG head -c 200 files/backups/$newest" | tr -d ' \r' | grep -o '"version":[0-9]*' | head -1 | cut -d: -f2)" "$BACKUP_FORMAT_NOW"
b20 "the backup holds the length" "$(adb shell "run-as $PKG cat files/backups/$newest" | grep -q 'manual' && echo yes || echo no)" "yes"
adb shell "run-as $PKG sh -c 'cp files/backups/$newest files/b20.json'"
before=$(hook --es test_b20 state); echo "$before"
fpb=$(fp)
r=$(hook --es test_restore_file b20.json); echo "$r"
b20 "core: restore" "$(val "$r" RESTORE)" "Restored"
b20 "core: restore brings back exactly the same save (read inside the restore guard)" "$(val "$r" EXACT_FINGERPRINT)" "$fpfile"
exact_restore b20 "$r" "$fpfile" "$fpsrc"
sleep 3
after=$(hook --es test_b20 state); echo "$after"
b20 "after restore: the length is back" "$(val "$after" LENGTH_SAVED)" "600/true"
b20 "after restore: the boss run is back" "$(val "$after" RUN_SAVED)" "true"
b20 "after restore: the boss HP is the same" "$(val "$after" HP)" "$(val "$before" HP)"
gold_now=$(heroval gold)
b20 "gold did not go down" "$([ "${gold_now:-0}" -ge "${gold_b20:-0}" ] && echo yes || echo "no ($gold_b20 -> $gold_now)")" "yes"
# Final closeout C01: the previous build's own sealed backup (format 9 with a length and a boss run), restored exactly as
# it was written (never resealed): its seal must still match. Then this run's own backup again, so later steps continue.
if [ -s smoke/prev-backup.json ]; then
  # Builds 190-203 (B20) write format 9; from build 204 (B21) format 10; from build 213 (B22) format 11; from build 238
  # (P4-03 closeout F07) format 12.
  prev_fmt=9; [ "${prev_tag#hobbies-test-}" -ge 204 ] 2>/dev/null && prev_fmt=10
  [ "${prev_tag#hobbies-test-}" -ge 213 ] 2>/dev/null && prev_fmt=11
  [ "${prev_tag#hobbies-test-}" -ge 238 ] 2>/dev/null && prev_fmt=12
  b20 "the previous build's backup is format $prev_fmt" "$(head -c 300 smoke/prev-backup.json | tr -d ' \r\n' | grep -o '"version":[0-9]*' | head -1 | cut -d: -f2)" "$prev_fmt"
  b20 "the previous build's backup holds a length and a boss run" "$(grep -q '"manual"' smoke/prev-backup.json && grep -q '"bosses"' smoke/prev-backup.json && echo yes || echo no)" "yes"
  sum_before=$(sha256sum smoke/prev-backup.json | cut -c1-64)
  push_file smoke/prev-backup.json prev.json
  r=$(hook --es test_restore_file prev.json); echo "$r"
  b20 "C01: the previous build's sealed backup restores (seal still matches)" "$(val "$r" RESTORE)" "Restored"
  # P4-02 (AM-06 check 3): the previous Hobbies Test's own backup restores exactly in this build, then settles strictly.
  exact_restore b20 "$r" ""
  # P4-07 (D141): the older build's backup (format 12, no ledger) starts the ledger with a restore checkpoint whose
  # balances, claims and level are exactly the file's (compared by the strict settled check above).
  b20 "P4-07: the format-$prev_fmt backup starts the ledger with a restore checkpoint" "$(val "$last_settled" SETTLED_LEDGER)" "new:restore"
  p402_prev_backup=$(val "$r" EXACT_MATCHES_FILE)
  sleep 3
  st=$(hook --es test_b20 state); echo "$st"
  b20 "C01: its length is back" "$(val "$st" LENGTH_SAVED)" "600/true"
  b20 "C01: its boss run is back" "$(val "$st" RUN_SAVED)" "true"
  b20 "C01: the file itself was not changed" "$(sha256sum smoke/prev-backup.json | cut -c1-64)" "$sum_before"
  r=$(hook --es test_restore_file b20.json); echo "$r"
  b20 "back to this run's own save" "$(val "$r" RESTORE)" "Restored"
  sleep 3
else
  echo "NOT RUN: restore of the previous build's backup (the update test did not start from build 190 or later)"
fi
r=$(hook --es test_plus_one 1); echo "$r"
b20 "core: +1 after the B20 checks" "$(val "$r" PLUS)" "ok"
timeout 60 adb shell am start -W -n $ACT --es open_route home > /dev/null; sleep 3
check b20
echo "B20 device checks failed: $b20_fail"
crashes=$((crashes + b20_fail))

fi
