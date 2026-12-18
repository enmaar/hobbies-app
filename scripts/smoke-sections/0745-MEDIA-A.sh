# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "MEDIA-A"; then
step "MEDIA-A media cards saved (D630-D634, format 30): start, steps, random drops, Undo, shop, backup and restore, Hobbies Test only"
# Made-up titles and cards only (MediaAHooks); names never printed. Off in the real app, on in Hobbies Test (only this hook
# installs lists); `reset` removes the block again at the end. Review B-L5: a hero with a rolled-out card book first.
ma_fail=0
ma() { if [ "$2" = "$3" ]; then echo "MEDIA-A ok: $1"; else echo "MEDIA-A FAILED: $1 (got '$2', expected '$3')"; ma_fail=$((ma_fail + 1)); fi; }
# ChatGPT F08: AUDIT = balances AND nothing paid twice or unclaimed AND no new ledger issue or drift since the first reset.
ma_ok() { ma "$1: valid, counts explained, ledger clean, never online" "$(val "$2" PROBLEM)/$(val "$2" INVARIANT)/$(val "$2" AUDIT)/$(val "$2" CLOUD_CLEAN)" "none/true/true/true"; }
r=$(hook --es test_create_hero MONK); echo "$r" | head -1
r=$(hook --es test_p511 "round")
r=$(hook --es test_mediaa "reset"); ma "on in Hobbies Test, nothing saved yet" "$(val "$r" ON)/$(val "$r" SETS)" "true/0"
r=$(hook --es test_mediaa "add"); ma "two made-up lists installed (their ids remembered)" "$(val "$r" SETS)/$(val "$r" MADE)" "2/2"
r=$(hook --es test_mediaa "decoy"); ma "an unrelated title with the same prefix" "$(val "$r" DECOY)" "1"
r=$(hook --es test_mediaa "start"); ma "start: 2 earned each, one random drop each" "$(val "$r" EARNED)/$(val "$r" DROPS)" "4/2"; ma_ok "start" "$r"
ma "the card book shelves come from the save" "$(val "$r" SHELF)" "2"
r=$(hook --es test_mediaa "step"); ma "20 % and 40 %: 4 more earned, one more drop" "$(val "$r" EARNED)/$(val "$r" DROPS)" "8/3"; ma_ok "step" "$r"
r=$(hook --es test_mediaa "undo"); ma "Undo inside the window takes the two steps back" "$(val "$r" EARNED)/$(val "$r" DROPS)/$(val "$r" REVOKED)" "4/2/5"; ma_ok "undo" "$r"
r=$(hook --es test_mediaa "redo"); ma "the redo gives them back" "$(val "$r" EARNED)/$(val "$r" DROPS)/$(val "$r" REVOKED)" "8/3/0"; ma_ok "redo" "$r"
r=$(hook --es test_mediaa "again"); ma "paid once (more rounds change nothing)" "$(val "$r" SAME)" "true"
r=$(hook --es test_mediaa "buy"); ma "shop: one card for its price" "$(val "$r" BUY)/$(val "$r" GOLD_SPENT)/$(val "$r" BUYS)/$(val "$r" OWNED)" "ok/true/1/12"; ma_ok "buy" "$r"
r=$(hook --es test_mediaa "backup"); ma "format 31 backup holds the block exactly, a format-29 app refuses it" "$(val "$r" FILE_VERSION)/$(val "$r" FILE_SAME)/$(val "$r" OLDER_APP_REFUSES)" "$BACKUP_FORMAT_NOW/true/true"
r=$(hook --es test_mediaa "touch"); ma "block taken back and cleared locally" "$(val "$r" SETS)/$(val "$r" OWNED)" "0/0"; ma_ok "touch" "$r"
r=$(hook --es test_mediaa "restore"); ma "restore brings the block back exactly" "$(val "$r" RESTORE)/$(val "$r" RESTORED_SAME)/$(val "$r" SETS)" "Restored/true/2"; ma_ok "restore" "$r"
# The Hero screen (card book and shop) opens with the saved shelves: the app must still be running.
timeout 60 adb shell am start -W -n $ACT > /dev/null; sleep 5
ma "app still running with the saved shelves" "$([ -n "$(timeout 15 adb shell pidof $PKG | tr -d '\r')" ] && echo yes || echo no)" "yes"
r=$(hook --es test_mediaa "reset"); ma "removed again by id, hero valid, the other title untouched" "$(val "$r" SETS)/$(val "$r" PROBLEM)/$(val "$r" MADE)/$(val "$r" DECOY)" "0/none/0/1"; ma_ok "reset" "$r"
r=$(hook --es test_mediaa "undecoy"); ma "the other title removed by the test" "$(val "$r" DECOY)" "0"
check media-a
echo "MEDIA-A device checks failed: $ma_fail"
crashes=$((crashes + ma_fail))
fi
