# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "B21"; then
step "B21 caught up, replay and history"
# 8f. B21 (D66-D70): through the real repository and reward round (Hobbies Test hook): an ongoing manga reaching the newest
#     chapter is "Caught up" (no finish, no kill), more chapters out show a badge without changing the pick; a manga is
#     finished, rated and reread (run 2): the first run's record (date, stars, note, loot) is kept, its kill is not paid
#     again, XP is not lower, typed progress pays no replay loot, logged progress pays the run's own kill once; a double or
#     same-day replay is refused; a correction withdraws a finish; a deleted title keeps its history. Then the title page,
#     and a backup (format 10) and restore round trip. The previous build's format 9 backup was restored in the B20 step.
b21_fail=0
gold_b21=$(heroval gold)
r=$(hook --es test_b21 run); echo "$r"
b21 "no error in the B21 scenario" "$(val "$r" ERROR)" ""
b21 "the newest chapter asks Caught up?" "$(val "$r" CAUGHT_PROMPT)" "true"
b21 "not Did you finish it?" "$(val "$r" NOT_LOOKS_DONE)" "true"
b21 "no finish is logged" "$(val "$r" NO_FINISH_LOG)" "true"
b21 "no kill reward" "$(val "$r" NO_KILL)" "true"
b21 "it is on the Caught up shelf" "$(val "$r" CAUGHT_PLACE)" "CAUGHT_UP"
b21 "nothing is promoted by itself" "$(val "$r" NO_AUTO_PROMOTE)" "UP_NEXT"
b21 "more chapters out: 2 new" "$(val "$r" NEW_OUT)" "2"
b21 "the current pick did not change" "$(val "$r" PICK_UNCHANGED)" "true"
b21 "it stays caught up until you resume" "$(val "$r" STILL_CAUGHT_UP)" "CAUGHT_UP"
b21 "closeout F04: no +1 while caught up" "$(val "$r" CU_NO_PLUS)" "true"
b21 "closeout F04: a linked app at the newest chapter asks Caught up?" "$(val "$r" LINKED_CAUGHT_ASK)" "true"
b21 "closeout F04: and not Did you finish it?" "$(val "$r" LINKED_NO_FINISH_ASK)" "true"
b21 "closeout F04: the linked report is saved, nothing moved by itself" "$(val "$r" LINKED_UNCHANGED)" "UP_NEXT/10"
b21 "the first run paid its kill" "$(val "$r" FIRST_KILL)" "true"
b21 "reread started" "$(val "$r" REPLAY)" "started"
b21 "the same request again opens nothing" "$(val "$r" SAME_OP)" "DONE"
b21 "now on run 2" "$(val "$r" RUN)" "2"
b21 "the first run's record is kept with its stars and note" "$(val "$r" FIRST_RECORD)" "1/true/5/B21 note"
b21 "the first run's loot is listed in its record" "$(val "$r" FIRST_LOOT_LISTED)" "true"
b21 "the title starts again from the beginning" "$(val "$r" RESET)" "ACTIVE/0/true/null"
b21 "XP is not lower after the reread" "$(val "$r" XP_NOT_LOWER)" "true"
b21 "a fresh boss at full HP for run 2" "$(val "$r" FRESH_BOSS)" "true"
b21 "typed progress pays no replay loot" "$(val "$r" TYPED_NO_LOOT)" "true"
b21 "logged progress pays the run's own kill" "$(val "$r" REPLAY_KILL)" "true"
b21 "the first kill is paid once" "$(val "$r" FIRST_KILL_ONCE)" "1"
b21 "two finished runs in the history" "$(val "$r" RECORDS)" "2"
b21 "a second reread the same day is refused" "$(val "$r" SAME_DAY)" "TODAY"
b21 "a correction is no new run and withdraws the finish" "$(val "$r" CORRECTION)" "1/true"
b21 "a deleted title keeps its history" "$(val "$r" DELETED_HISTORY)" "true"
b21 "one current pick per moment" "$(val "$r" ONE_PICK_PER_MOMENT)" "true"
# Core (D32): backup (the current format, BackupFormat.CURRENT, with the runs) and restore round trip, then a +1.
r=$(hook --es test_backup_checked 1); echo "$r"; b21_bk="$r"
checked_backup b21 "$r"
fpfile=$(val "$r" BACKUP_FILE_FINGERPRINT); fpsrc=$(val "$r" SOURCE_FINGERPRINT)
newest=$(adb shell "run-as $PKG sh -c 'ls files/backups/'" | tr -d '\r' | grep '^hobbies-.*\.json$' | sort | tail -1)
b21 "the backup is the current format ($BACKUP_FORMAT_NOW, BackupFormat.CURRENT)" "$(adb shell "run-as $PKG head -c 200 files/backups/$newest" | tr -d ' \r' | grep -o '"version":[0-9]*' | head -1 | cut -d: -f2)" "$BACKUP_FORMAT_NOW"
b21 "the backup holds the history" "$(adb shell "run-as $PKG cat files/backups/$newest" | grep -q 'B21 note' && echo yes || echo no)" "yes"
adb shell "run-as $PKG sh -c 'cp files/backups/$newest files/b21.json'"
before=$(hook --es test_b21 state); echo "$before"
fpb=$(fp)
r=$(hook --es test_restore_file b21.json); echo "$r"
b21 "core: restore" "$(val "$r" RESTORE)" "Restored"
b21 "core: restore brings back exactly the same save (read inside the restore guard)" "$(val "$r" EXACT_FINGERPRINT)" "$fpfile"
exact_restore b21 "$r" "$fpfile" "$fpsrc"
sleep 3
after=$(hook --es test_b21 state); echo "$after"
# B21 acceptance (diagnostics only, no check): which hero fields differ between the backup, the save read right after the
# restore (the restore itself verified it against the backup) and the save a few seconds later.
echo "B21 HERO FIELDS backup:  $(val "$b21_bk" HERO_FIELDS)"
echo "B21 HERO FIELDS restore: $(val "$r" HERO_FIELDS)"
echo "B21 HERO FIELDS later:   $(val "$after" HERO_FIELDS)"
echo "B21 HERO FIELDS CHANGED backup->restore: [$(hero_diff "$(val "$b21_bk" HERO_FIELDS)" "$(val "$r" HERO_FIELDS)")]"
echo "B21 HERO FIELDS CHANGED backup->later: [$(hero_diff "$(val "$b21_bk" HERO_FIELDS)" "$(val "$after" HERO_FIELDS)")]"
echo "B21 RECAPS WAITING before backup-restore: $(val "$before" RECAPS_WAITING), after: $(val "$after" RECAPS_WAITING)"
# The screen's own clean-up of the not-yet-shown big moments (the recap they were kept for is gone after the restore),
# done once by the hook: it may change only that display queue, never progress, rewards, gold, claims or history.
settled=$(hook --es test_b21 settle); echo "$settled"
settle_diff=$(hero_diff "$(val "$b21_bk" HERO_FIELDS)" "$(val "$settled" HERO_FIELDS)" | tr -d ' ')
echo "B21 HERO FIELDS CHANGED backup->after the screen's clean-up: [$settle_diff] (moments taken: $(val "$settled" SETTLE_SHOWN))"
# D437 (P5-15 full run): since P5-03b the first hero write after an exact restore also applies D142 to the vault (the
# unseen big lines that came with the file are kept as revealed lines, never played again). That vault change is checked
# exactly by the P4-02 settled check above (SETTLED_OK, SETTLED_VAULT_*), so "vault" is accepted here only when that
# check passed; anything else still fails.
# Review note: the vault must also be exactly the one that check proved (same field hash), so a later vault write fails.
b21_vfield() { echo "$1" | tr ',' '\n' | grep '^vault:'; }
b21_vault_ok=$([ "$(val "$last_settled" SETTLED_OK)" = true ] && [ "$(val "$last_settled" SETTLED_VAULT_SCREEN)" != refused ] && \
  [ -n "$(b21_vfield "$(val "$last_settled" SETTLED_HERO_FIELDS)")" ] && \
  [ "$(b21_vfield "$(val "$last_settled" SETTLED_HERO_FIELDS)")" = "$(b21_vfield "$(val "$settled" HERO_FIELDS)")" ] && echo yes)
b21 "after restore: the screen's clean-up changes only the not-yet-shown moments" "$(case "$settle_diff" in ""|pending) echo only-pending;; vault|pendingvault) [ "$b21_vault_ok" = yes ] && echo only-pending || echo "$settle_diff (vault not proven by the settled check)";; *) echo "$settle_diff";; esac)" "only-pending"
for k in CAUGHT_PLACE RUN RECORDS FIRST_NOTE DELETED_HISTORY REPLAY_KILL; do
  b21 "after restore: $k unchanged" "$(val "$after" $k)" "$(val "$before" $k)"
done
b21 "after restore: the run is still 2" "$(val "$after" RUN)" "2"
gold_now=$(heroval gold)
b21 "gold did not go down" "$([ "${gold_now:-0}" -ge "${gold_b21:-0}" ] && echo yes || echo "no ($gold_b21 -> $gold_now)")" "yes"
r=$(hook --es test_plus_one 1); echo "$r"
b21 "core: +1 after the B21 checks" "$(val "$r" PLUS)" "ok"
timeout 60 adb shell am start -W -n $ACT --es open_route home > /dev/null; sleep 3
check b21
echo "B21 device checks failed: $b21_fail"
crashes=$((crashes + b21_fail))

fi
