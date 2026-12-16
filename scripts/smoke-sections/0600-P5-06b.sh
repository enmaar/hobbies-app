# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "P5-06b"; then
step "P5-06b boss fights switched on (D209): checked safety copy first (fail closed), a catch-up win pays once, survives backup/restore, Hobbies Test only"
# The reward round stamps encountersFrom only after a checked safety copy; a refused copy leaves fights off. A made-up
# running series caught up wins its fight: one enc:<id>:s1:win claim with its VICTORY ledger line, never twice, kept by a
# backup + restore. Made-up words only.
p506b_fail=0
p506b() { if [ "$2" = "$3" ]; then echo "P5-06b ok: $1"; else echo "P5-06b FAILED: $1 (got '$2', expected '$3')"; p506b_fail=$((p506b_fail + 1)); fi; }
r=$(hook --es test_create_hero MONK); echo "$r" | head -1
r=$(hook --es test_p506a "reset,failcopy"); c0=$(val "$r" COPY_AT)
r=$(hook --es test_p506a "round,round"); echo "$r" | grep -E "^(ON|COPY_AT|DIAG|AUDIT)="
p506b "a refused safety copy keeps fights off (fail closed, no copy written)" "$(val "$r" ON)/$(val "$r" COPY_AT)/$(val "$r" AUDIT)" "false/$c0/true"
r=$(hook --es test_p506a "okcopy,round"); echo "$r" | grep -E "^(ON|COPY_AT|DIAG)="
c1=$(val "$r" COPY_AT)
p506b "the next round makes a new checked copy and switches fights on" "$(val "$r" ON)/$([ "${c1:-0}" -gt "${c0:-0}" ] && echo new || echo "none:$c0>$c1")" "true/new"
r=$(hook --es test_p506a "add,round,ep:3,catchup,round"); echo "$r" | grep -E "^(FIGHTS|WIN_PAID|WIN_LEDGER|AUDIT)="
p506b "catching up wins the fight and pays it once (VICTORY line, ledger clean)" "$(val "$r" FIGHTS)/$(val "$r" WIN_PAID)/$(val "$r" WIN_LEDGER)/$(val "$r" AUDIT)" "s1:WON:CATCH_UP/1/1/true"
r=$(hook --es test_p506a "again")
p506b "more rounds pay nothing again" "$(val "$r" SAME)/$(val "$r" WIN_PAID)/$(val "$r" WIN_LEDGER)" "true/1/1"
r=$(hook --es test_p506a "backup,touch,restore"); echo "$r" | grep -E "^(BACKUP|RESTORE|RESTORED_SAME|WIN_PAID)="
p506b "backup + restore keep the win and its claim exactly" "$(val "$r" BACKUP)/$(val "$r" RESTORE)/$(val "$r" RESTORED_SAME)/$(val "$r" WIN_PAID)" "ok/Restored/true/1"
r=$(hook --es test_p506a "round"); p506b "after the restore the win is not paid again" "$(val "$r" WIN_PAID)/$(val "$r" WIN_LEDGER)/$(val "$r" AUDIT)" "1/1/true"
r=$(hook --es test_p506a "reset,round"); p506b "cleaned up for later sections" "$(val "$r" FIGHTS)/$(val "$r" AUDIT)" "none/true"
echo "P5-06b device checks failed: $p506b_fail"
crashes=$((crashes + p506b_fail))
fi
