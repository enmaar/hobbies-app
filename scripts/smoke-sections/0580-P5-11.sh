# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "P5-11"; then
step "P5-11 card migration (D225-D228): rollout after a checked safety copy, every id and count kept, records, format 24, Hobbies Test only"
# The card book rolls out only after a checked safety copy (fail closed); every sticker id and count stays exactly as it was
# (golden: the counts at reset), unfolded ledger payments become records and the rest is legacy (date unknown), so
# legacy + records - used = counts; more rounds change nothing; a real pack purchase gets its records in the same save;
# milestone cards start at the fixed D338 time (owner card Rule A) and a 25 % crossing grants once; backup format 24 (a format-23 app refuses it) brings the book back exactly;
# a pre-P5-11 save restores without a book and rolls out again, paying nothing. Made-up data only.
p511_fail=0
p511() { if [ "$2" = "$3" ]; then echo "P5-11 ok: $1"; else echo "P5-11 FAILED: $1 (got '$2', expected '$3')"; p511_fail=$((p511_fail + 1)); fi; }
r=$(hook --es test_create_hero MONK); echo "$r" | head -1
r=$(hook --es test_p511 "reset,failcopy,round"); echo "$r" | grep -E "^(ROUND|ON|COPY_TAG_FILES|PROBLEM)="
copies0=$(val "$r" COPY_TAG_FILES)
p511 "the rollout and the milestone start wait when the safety copy fails (fail closed)" "$(val "$r" ON)/$(val "$r" MS_ON)/$(val "$r" COUNTS_SAME)" "false/false/true"
r=$(hook --es test_p511 "round"); echo "$r" | grep -E "^(ROUND|ON|COUNTS_SAME|INV|LEGACY|ACQ|USED|MS_ON|ENTS|PROBLEM|AUDIT|COPY_TAG_FILES)="
p511 "rolled out after a checked safety copy: ids and counts kept, invariant, milestones started (D338) with nothing paid for the past" "$(val "$r" ON)/$(val "$r" COUNTS_SAME)/$(val "$r" INV)/$(val "$r" MS_ON)/$(val "$r" ENTS)/$(val "$r" PROBLEM)/$([ "$(val "$r" COPY_TAG_FILES)" -gt "${copies0:-0}" ] && echo copy || echo nocopy)/$(val "$r" AUDIT)" "true/true/true/true/0/none/copy/true"
g0=$(val "$r" GOLD); c0=$(val "$r" CLAIMS)
r=$(hook --es test_p511 "again"); p511 "more rounds change nothing and pay nothing" "$(val "$r" SAME)/$(val "$r" GOLD)/$(val "$r" CLAIMS)" "true/$g0/$c0"
a0=$(val "$r" ACQ)
r=$(hook --es test_p511 "pack"); echo "$r" | grep -E "^(PACK|ACQ|INV)="
p511 "a bought pack gets its records in the same save" "$(val "$r" PACK)/$([ "$(val "$r" ACQ)" -ge $(( ${a0:-0} + 3 )) ] && echo rec || echo "acq=$(val "$r" ACQ)")/$(val "$r" INV)/$(val "$r" AUDIT)" "Ok/rec/true/true"
r=$(hook --es test_p511 "backup"); echo "$r" | grep -E "^(BACKUP|FILE_VERSION|FILE_SAME|OLDER_APP_REFUSES)="
p511 "backup format 24 holds the card book; a format-23 app refuses it" "$(val "$r" BACKUP)/$(val "$r" FILE_VERSION)/$(val "$r" FILE_SAME)/$(val "$r" OLDER_APP_REFUSES)" "ok/$BACKUP_FORMAT_NOW/true/true"
r=$(hook --es test_p511 "touch,restore"); echo "$r" | grep -E "^(RESTORE|RESTORED_SAME|ON|INV)="
p511 "restore brings the card book back exactly" "$(val "$r" RESTORE)/$(val "$r" RESTORED_SAME)/$(val "$r" ON)/$(val "$r" INV)" "Restored/true/true/true"
r=$(hook --es test_p511 "oldrestore"); echo "$r" | grep -E "^(OLD_RESTORE|ON|COUNTS_SAME)="
g1=$(val "$r" GOLD); c1=$(val "$r" CLAIMS)
p511 "a pre-P5-11 save restores without a book, counts kept" "$(val "$r" OLD_RESTORE)/$(val "$r" ON)/$(val "$r" COUNTS_SAME)" "Restored/false/true"
r=$(hook --es test_p511 "round"); p511 "then the rollout again: same counts, invariant, nothing paid" "$(val "$r" ON)/$(val "$r" COUNTS_SAME)/$(val "$r" INV)/$(val "$r" GOLD)/$(val "$r" CLAIMS)/$(val "$r" AUDIT)" "true/true/true/$g1/$c1/true"
# D338: milestone cards switched on (owner card Rule A). A made-up manga: its progress at first sight pays nothing; crossing
# 25 % grants one Common milestone card with its vault line, once; backup + restore keep it and never grant it again.
r=$(hook --es test_p511 "msadd,round"); echo "$r" | grep -E "^(MSADD|MS_ON|ENTS|MS_VAULT)="
p511 "milestones started again after the old restore; a new title's start pays nothing" "$(val "$r" MSADD)/$(val "$r" MS_ON)/$(val "$r" ENTS)/$(val "$r" MS_VAULT)" "ok/true/0/0"
r=$(hook --es test_p511 "msch:30,round"); echo "$r" | grep -E "^(ENTS|MS_VAULT|INV|PROBLEM|AUDIT)="
p511 "crossing 25 % grants one milestone card with its vault line (record, ledger clean)" "$(val "$r" ENTS)/$(val "$r" MS_VAULT)/$(val "$r" INV)/$(val "$r" PROBLEM)/$(val "$r" AUDIT)" "1/1/true/none/true"
m0=$(val "$r" CLAIMS)
r=$(hook --es test_p511 "again"); p511 "more rounds grant nothing again" "$(val "$r" SAME)/$(val "$r" ENTS)/$(val "$r" CLAIMS)" "true/1/$m0"
r=$(hook --es test_p511 "backup,touch,restore,round"); echo "$r" | grep -E "^(BACKUP|RESTORE|RESTORED_SAME|ENTS|MS_VAULT)="
p511 "backup + restore keep the milestone card exactly; no second grant" "$(val "$r" BACKUP)/$(val "$r" RESTORE)/$(val "$r" ENTS)/$(val "$r" CLAIMS)/$(val "$r" INV)/$(val "$r" PROBLEM)" "ok/Restored/1/$m0/true/none"
r=$(hook --es test_p511 "msdone,round"); p511 "made-up title removed; the card stays owned" "$(val "$r" MSDONE)/$(val "$r" ENTS)/$(val "$r" INV)" "ok/1/true"
r=$(hook --es test_plus_one 1)
p511 "core: +1 after the card migration" "$(val "$r" PLUS)" "ok"
r=$(hook --es test_p511 "round"); p511 "the +1's round keeps the invariant" "$(val "$r" INV)/$(val "$r" PROBLEM)" "true/none"
echo "P5-11 device checks failed: $p511_fail"
crashes=$((crashes + p511_fail))
fi
