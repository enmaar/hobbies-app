# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "P4-17"; then
step "P4-17a Phase 4 vertical slice (D164, C06): +1 -> entitlement -> picture -> offline -> backup/restore -> reveal"
# One synthetic title goes the whole way on the FREE in-app mock (Hobbies Test only, nothing paid or sent outside the
# phone): a real +1 earns a stable loot reward booked once in the ledger; that earned reward plans one picture; a full
# month makes it wait; a held try (no answer) reserves its worst case; a late answer that arrives while ANOTHER save is
# on the phone is never stored there; back in its own save the picture is stored once, verified and owned; it opens with
# the network off; it survives an exact backup and restore onto "a new phone"; the reveal is interrupted, then shown
# once and pays nothing; a restore from before the +1 never rewinds what was spent.
p417_fail=0
p417() { if [ "$2" = "$3" ]; then echo "P4-17 ok: $1"; else echo "P4-17 FAILED: $1 (got '$2', expected '$3')"; p417_fail=$((p417_fail + 1)); fi; }
p417_newest() { adb shell "run-as $PKG sh -c 'ls files/backups/'" | tr -d '\r' | grep '^hobbies-.*\.json$' | sort | tail -1; }
r=$(hook --es test_p413 get)
if [ "$(val "$r" HISTORY_SET)" != "true" ]; then hook --es test_create_hero MONK | head -3; fi
hook --es test_backup_now 1 | head -2
b=$(p417_newest); adb shell "run-as $PKG sh -c 'cp files/backups/$b files/p417-before.json'"
# 1. +1 -> a stable entitlement, booked once.
r=$(hook --es test_p417 earn); echo "$r" | grep -E "^(SLICE_ITEM|PLUSES|ENT|ENT_)"
p417 "a real +1 earned a stable loot reward (claimed)" "$(val "$r" ENT_CLAIMED)/$(val "$r" ENT | cut -d: -f1)" "true/drop"
p417 "the reward is booked once in the ledger, as loot" "$(val "$r" ENT_ENTRIES)/$(val "$r" ENT_CLS)" "1/encounter-loot"
c0=$(val "$r" COMMITTED); s0=$(val "$r" SENDS)
# 2. job from the earned entitlement; a full month makes it wait (budget recovery next).
r=$(hook --es test_p417 "budget_full,plan,run"); echo "$r" | grep -E "^(PLAN|JOB_|TRY|RUN_|BUDGET_ROOM|OTHER_ASKABLE|SCRIPT_LEFT)"
p417 "the slice's sends are its own (no other waiting job, no leftover mock step) and the month has room to come back" "$(val "$r" OTHER_ASKABLE)/$(val "$r" SCRIPT_LEFT)/$(val "$r" BUDGET_ROOM)" "0/0/true"
p417 "the picture is planned from the earned reward" "$(val "$r" PLAN)" "ADDED"
p417 "a full month: the picture waits, nothing sent" "$(val "$r" JOB_STATE)/$(val "$r" SLICE_TRIES)/$(val "$r" SENDS)" "DEFERRED_BUDGET/0/$s0"
r=$(hook --es test_p417 plan)
p417 "planning again adds nothing" "$(val "$r" PLAN)/$(val "$r" JOB_COUNT)" "EXISTING/1"
# 3. budget back; the try gets no answer: held at its worst case (the reservation).
r=$(hook --es test_p417 "budget_back,script:timeout,run"); echo "$r" | grep -E "^(JOB_|TRY|COMMITTED|SENDS)"
p417 "budget back: sent once, no answer, held at its worst case" "$(val "$r" JOB_STATE)/$(val "$r" TRY)/$(val "$r" SLICE_TRIES)" "NEEDS_REVIEW/held/0/5/1"
p417 "the reservation is booked (5 cents held)" "$(( $(val "$r" COMMITTED) - c0 ))" "5"
# 4. a backup of the save with the earned reward and the held try; the same file as ANOTHER save (another history).
hook --es test_backup_now 1 | head -2
b=$(p417_newest); adb shell "run-as $PKG sh -c 'cp files/backups/$b files/p417-mid.json'"
r=$(hook --es test_p417 "other_save:p417-mid.json")
p417 "another save prepared (only the hero's start time differs)" "$(val "$r" OTHER)" "written"
r=$(hook --es test_restore_file p417-other.json); echo "$r" | head -3
p417 "another save restored" "$(val "$r" RESTORE)" "Restored"
# 5. stale callback: the late answer (with its picture) arrives now; it is never stored into this other save.
r=$(hook --es test_p417 "late,run"); echo "$r" | grep -E "^(LATE|JOB_|TRY|ROWS|COMMITTED|SENDS)"
p417 "the late answer arrived at the journal" "$(val "$r" LATE)" "true"
p417 "another save: the job is set aside, nothing stored here, nothing sent" "$(val "$r" JOB_STATE)/$(val "$r" ROWS)/$(val "$r" SLICE_TRIES)/$(val "$r" SENDS)" "STALE_DEPENDENCY/0/1/$((s0 + 1))"
p417 "the late answer settled the held try: spending not rewound, nothing added" "$(val "$r" TRY)/$(( $(val "$r" COMMITTED) - c0 ))" "settled/5/0/5"
# 6. the own save comes back: planned again (same key) -> the journal's answer -> validated, stored, verified, owned.
r=$(hook --es test_restore_file p417-mid.json); p417 "the own save restored" "$(val "$r" RESTORE)" "Restored"
r=$(hook --es test_p417 "plan,run"); echo "$r" | grep -E "^(PLAN|JOB_|ROW|FILE_OK|SLICE_TRIES|COMMITTED|SENDS)"
p417 "planned again in its own save: revived with the same key" "$(val "$r" PLAN)/$(val "$r" JOB_COUNT)/$(val "$r" JOB_ATTEMPT)" "REVIVED/1/1"
p417 "the picture is stored: ready, verified file, owned by the reward and the job" "$(val "$r" JOB_STATE)/$(val "$r" ROW_STATE)/$(val "$r" FILE_OK)/$(val "$r" ROW_OWNED)" "READY/READY/true/true"
p417 "paid once: one try, no second send, 5 cents in all" "$(val "$r" SLICE_TRIES)/$(val "$r" SENDS)/$(( $(val "$r" COMMITTED) - c0 ))" "1/$((s0 + 1))/5"
p417 "the reward is still booked once" "$(val "$r" ENT_CLAIMED)/$(val "$r" ENT_ENTRIES)" "true/1"
# 7. offline display, then an exact backup and restore onto "a new phone" with the network off.
adb shell svc wifi disable; adb shell svc data disable; sleep 4
r=$(hook --es test_p417 get)
p417 "network off: the picture opens from the phone's own file" "$(val "$r" OPENS)" "64x64"
p417 "it waits to be revealed (not revealed yet)" "$(val "$r" PENDING_REVEAL)/$(val "$r" ROW_REVEALED)" "1/false"
r=$(hook --es test_p412 folder_backup); p417 "backup with pictures made" "$(val "$r" FOLDER_BACKUP)" "ok"
r=$(hook --es test_p412 "newphone,restore_folder"); echo "$r" | grep -E "^(RESTORE|MANIFEST_IS_FILE|SAVE_IS_FILE)"
p417 "new phone, network off: exact restore (pictures and save are the file's)" "$(val "$r" RESTORE)/$(val "$r" MANIFEST_IS_FILE)/$(val "$r" SAVE_IS_FILE)" "Restored/true/true"
r=$(hook --es test_p417 "run,get")
p417 "after the restore: verified, opens offline, still waiting for its reveal, nothing sent" "$(val "$r" ROW_STATE)/$(val "$r" FILE_OK)/$(val "$r" OPENS)/$(val "$r" PENDING_REVEAL)/$(val "$r" SENDS)" "READY/true/64x64/1/$((s0 + 1))"
p417 "after the restore: still owned, the reward still booked once" "$(val "$r" ROW_OWNED)/$(val "$r" ENT_ENTRIES)" "true/1"
adb shell svc wifi enable; adb shell svc data enable; sleep 2
# 8. the reveal: interrupted first (the app dies before the marker is written), then once; it pays nothing.
rp0=$(val "$r" REWARD_PRINT)
adb shell "run-as $PKG rm -f files/test_hook_result.txt files/p417-shown.txt"
timeout 20 adb shell am start -n $ACT > /dev/null; sleep 3
timeout 30 adb shell am broadcast -n $PKG/com.hobbies.tracker.backup.TestHookReceiver --es test_p417 kill_reveal > /dev/null
gone=no; for i in $(seq 1 30); do sleep 2; if [ -z "$(adb shell pidof $PKG | tr -d '\r')" ]; then gone=yes; break; fi; done
p417 "the app was killed during the reveal" "$gone" "yes"
r=$(hook --es test_p417 get)
p417 "interrupted reveal: shown, not marked, still waiting after the restart" "$(val "$r" SHOWN_BEFORE)/$(val "$r" ROW_REVEALED)/$(val "$r" PENDING_REVEAL)" "true/false/1"
# Review A 2 / B 4: the check above holds by construction (the marker is the only record); the real one is next: the
# marker is written and the app dies at once; after a cold start it must still be there.
adb shell "run-as $PKG rm -f files/test_hook_result.txt"
timeout 20 adb shell am start -n $ACT > /dev/null; sleep 3
timeout 30 adb shell am broadcast -n $PKG/com.hobbies.tracker.backup.TestHookReceiver --es test_p417 reveal_kill > /dev/null
gone=no; for i in $(seq 1 30); do sleep 2; if [ -z "$(adb shell pidof $PKG | tr -d '\r')" ]; then gone=yes; break; fi; done
p417 "the app was killed right after the reveal was marked" "$gone" "yes"
r=$(hook --es test_p417 get)
p417 "the reveal: marked once, kept after a cold start, nothing left waiting" "$(val "$r" ROW_REVEALED)/$(val "$r" PENDING_REVEAL)" "true/0"
p417 "revealing paid nothing (claims, ledger, balances unchanged)" "$(val "$r" REWARD_PRINT)" "$rp0"
r=$(hook --es test_p417 reveal)
p417 "revealing again does nothing" "$(val "$r" REVEALED)/$(val "$r" REWARD_PRINT)" "0/$rp0"
# 9. the reveal survives an exact backup and restore.
hook --es test_p412 folder_backup > /dev/null
r=$(hook --es test_p412 "newphone,restore_folder"); p417 "restore after the reveal" "$(val "$r" RESTORE)" "Restored"
r=$(hook --es test_p417 get)
p417 "after the restore: still revealed, not shown again, nothing paid" "$(val "$r" ROW_REVEALED)/$(val "$r" PENDING_REVEAL)/$(val "$r" REWARD_PRINT)" "true/0/$rp0"
# 10. a game restore from before the +1: the reward goes, the money stays spent, nothing is sent again or revealed.
r=$(hook --es test_restore_file p417-before.json); p417 "restore from before the +1" "$(val "$r" RESTORE)" "Restored"
r=$(hook --es test_p417 "run,get"); echo "$r" | grep -E "^(ENT_|JOB_|ROW|PENDING|COMMITTED|SENDS|RUN_REATTACHED)"
p417 "before the +1: the reward is not earned; the paid picture is stored again from its job, owned, not revealed for this save" "$(val "$r" ENT_CLAIMED)/$([ "$(val "$r" RUN_REATTACHED)" -ge 1 ] 2>/dev/null && echo 1+ || val "$r" RUN_REATTACHED)/$(val "$r" ROW_STATE)/$(val "$r" ROW_OWNED)/$(val "$r" PENDING_REVEAL)" "false/1+/READY/true/0"
p417 "a game restore never rewinds spending; nothing sent again" "$(( $(val "$r" COMMITTED) - c0 ))/$(val "$r" SENDS)" "5/$((s0 + 1))"
r=$(hook --es test_p417 plan)
p417 "no picture is planned for a reward this save has not earned" "$(val "$r" PLAN)" "REFUSED_NOT_EARNED"
r=$(hook --es test_plus_one 1); p417 "core: +1 after the slice" "$(val "$r" PLUS)" "ok"
check p417
echo "P4-17 checks failed: $p417_fail"
crashes=$((crashes + p417_fail))
fi
