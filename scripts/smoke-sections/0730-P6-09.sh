# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "P6-09"; then
step "P6-08+09 save part: collection rewards, completion marks, opt-out and backup format $BACKUP_FORMAT_NOW (Hobbies Test)"
# D262/D263/D265/D430/D443: the collection clock starts once, only after a checked safety copy (a failing copy stamps
# nothing); a test set's milestones crossed after the stamp are claimed once, its completion pays the D430 gold through the
# gold rule and earns a title and a lasting mark; more rounds change nothing; the opt-out switch is saved; the backup is
# today's format and carries the fields exactly, an older app refuses it, and a restore brings them back. Numbers only.
p609_fail=0
p609() { if [ "$2" = "$3" ]; then echo "P6-09 ok: $1"; else echo "P6-09 FAILED: $1 (got '$2', expected '$3')"; p609_fail=$((p609_fail + 1)); fi; }
# Review A-F3 / B-F5: read the catalog the app loaded at start BEFORE anything here reloads it.
r=$(hook --es test_p609 get); echo "$r" | grep -E "^(SHIPPED|FORMAT|HERO)="
p609 "the shipped catalog was loaded at app start (12 sets)" "$(val "$r" SHIPPED)" "12"
# Rewards need a hero (a targeted run may start without one).
if [ "$(val "$r" HERO)" != "true" ]; then hook --es test_create_hero MONK | head -2; fi
# Number of the test set's claims ("none" = 0).
nclaims() { local c; c=$(val "$1" TEST_CLAIMS); if [ "$c" = "none" ] || [ -z "$c" ]; then echo 0; else echo "$c" | tr '|' '\n' | grep -c .; fi; }
r=$(hook --es test_p609 reset,failcopy,round); echo "$r" | grep -E "^(ACTIVE|FROM_SET|COPY_AT|PROBLEM)="
p609 "safety copy failed: no collection clock (fail closed)" "$(val "$r" ACTIVE):$(val "$r" FROM_SET)" "false:false"
copy0=$(val "$r" COPY_AT)
r=$(hook --es test_p609 okcopy,round); echo "$r" | grep -E "^(ROUND|HERO|DIAG|ACTIVE|FROM_SET|COPY_AT|PROBLEM)="
p609 "with a good copy: the clock starts, the fields are valid" "$(val "$r" ACTIVE):$(val "$r" FROM_SET):$(val "$r" PROBLEM)" "true:true:none"
p609 "a new p609 safety copy was made" "$([ "$(val "$r" COPY_AT)" -gt "${copy0:-0}" ] 2>/dev/null && echo yes || echo no)" "yes"
r=$(hook --es test_p609 testset,finish,round); echo "$r" | grep -E "^(TESTSET|TEST_CLAIMS|TEST_DONE)="
p609 "first milestone of the test set claimed, not complete yet" "$(val "$r" TESTSET):$(val "$r" TEST_DONE):$(nclaims "$r")" "true:none:1"
# The opt-out pauses everything: the second finish while off is neither claimed nor marked.
r=$(hook --es test_p609 off,finish,round)
p609 "the opt-out is saved and pauses claims and marks" "$(val "$r" OFF):$(val "$r" ACTIVE):$(val "$r" TEST_DONE):$(nclaims "$r")" "true:false:none:1"
# Back on: the completion crossed meanwhile pays once.
r=$(hook --es test_p609 on,round); echo "$r" | grep -E "^(OFF|TEST_CLAIMS|TEST_DONE|TEST_GOLD|TEST_GOLD_WANT|TEST_TITLE|MARKS|AUDIT|PROBLEM)="
p609 "back on" "$(val "$r" OFF):$(val "$r" ACTIVE)" "false:true"
p609 "completion claimed once, marked paid, with its title" "$(val "$r" TEST_CLAIMS | tr '|' '\n' | grep -c '^done$'):$(val "$r" TEST_DONE):$(val "$r" TEST_TITLE)" "1:paid:true"
p609 "the completion pays the D430 gold through the gold rule" "$(val "$r" TEST_GOLD)" "$(val "$r" TEST_GOLD_WANT)"
p609 "ledger clean, fields valid" "$(val "$r" AUDIT):$(val "$r" PROBLEM)" "true:none"
claims=$(val "$r" TEST_CLAIMS)
r=$(hook --es test_p609 again)
p609 "more rounds pay and mark nothing again" "$(val "$r" SAME):$(val "$r" TEST_CLAIMS)" "true:$claims"
r=$(hook --es test_p609 backup); echo "$r" | grep -E "^(BACKUP|FILE_VERSION|FILE_SAME|OLDER_APP_REFUSES)="
p609 "backup is format $BACKUP_FORMAT_NOW and holds the collection fields and claims exactly" "$(val "$r" BACKUP):$(val "$r" FILE_VERSION):$(val "$r" FILE_SAME)" "ok:$BACKUP_FORMAT_NOW:true"
p609 "an older app (format 28) refuses the file" "$(val "$r" OLDER_APP_REFUSES)" "true"
r=$(hook --es test_p609 touch,restore); echo "$r" | grep -E "^(RESTORE|RESTORED_SAME|PROBLEM)="
p609 "restore brings the clock, marks and the test set's claims back" "$(val "$r" RESTORE):$(val "$r" RESTORED_SAME):$(val "$r" PROBLEM)" "Restored:true:none"
hook --es test_p609 reset > /dev/null
timeout 15 adb shell pidof $PKG > /dev/null && echo "P6-09 ok: app still running" || { echo "P6-09 FAILED: app not running"; p609_fail=$((p609_fail + 1)); }
echo "P6-09 device checks failed: $p609_fail"
crashes=$((crashes + p609_fail))
fi
