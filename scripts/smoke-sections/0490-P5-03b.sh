# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "P5-03b"; then
step "P5-03b reward vault (D184, D187-D189), Hobbies Test only"
# The one-time move of an older hero's night stash and big-moment queue into the vault needs its own checked safety copy
# (a refused copy moves nothing; the old lines stay); with it every old line becomes a ready legacy line, once. A waiting
# night/car line is handed over once at the next lively moment; "Reveal all" with the card's token reveals, and a token
# from before a restore changes nothing. Nothing here pays: gold and claims stay. The vault never goes online; backup
# format 19 (a format-18 app refuses it) brings it back exactly through the real restore engine; it survives a restart.
# The screen's own hand-over (MainActivity) is paused for the section (test only), so it can't race the hooks' hand-over.
p503b_fail=0
p503b() { if [ "$2" = "$3" ]; then echo "P5-03b ok: $1"; else echo "P5-03b FAILED: $1 (got '$2', expected '$3')"; p503b_fail=$((p503b_fail + 1)); fi; }
if [ "$(hook --es test_p502a get | grep '^SHOWN=' | cut -d= -f2)" = "nohero" ]; then hook --es test_create_hero MONK | head -2; fi
r=$(hook --es test_p503b "pause,round,quiet,big"); l0=$(val "$r" LEGACY); k0=$(val "$r" SAFETY_N)
r=$(hook --es test_p503b "legacy,fault:copy,round"); echo "$r" | grep -E "^(ROUND|VAULT_VERSION|STASH|PENDING_PLAIN|LEGACY|GOLD|CLAIMS|AUDIT)="
p503b "a refused safety copy moves nothing; the old lines stay; no copy written" "$(val "$r" VAULT_VERSION)/$(val "$r" STASH)/$(val "$r" PENDING_PLAIN)/$(val "$r" LEGACY)/$(val "$r" SAFETY_N)" "0/2/1/$l0/$k0"
g0=$(val "$r" GOLD); c0=$(val "$r" CLAIMS)
r=$(hook --es test_p503b "round"); echo "$r" | grep -E "^(ROUND|VAULT_VERSION|STASH|PENDING_PLAIN|LEGACY|SAFETY_N|GOLD|CLAIMS|AUDIT)="
p503b "with its own new checked copy the old lines move in once, as legacy lines" "$([ "$(val "$r" SAFETY_N)" != "$k0" ] && echo new || echo old)/$(val "$r" VAULT_VERSION)/$(val "$r" STASH)/$(val "$r" PENDING_PLAIN)/$(val "$r" LEGACY)" "new/1/0/0/$((l0 + 3))"
p503b "the move pays and takes nothing; ledger clean" "$(val "$r" GOLD)/$(val "$r" CLAIMS)/$(val "$r" AUDIT)" "$g0/$c0/true"
r=$(hook --es test_p503b "round"); echo "$r" | grep -E "^(LEGACY)="
p503b "a second round moves nothing again" "$(val "$r" LEGACY)" "$((l0 + 3))"
# ChatGPT F02: reading what to show uses nothing up (the screen marks a line only once it was really on screen).
r=$(hook --es test_p503b "peek"); echo "$r" | grep -E "^(PEEK_BIG|PEEK_QUIET|UNSEEN)="
p503b "reading what to show uses nothing up" "$(val "$r" PEEK_BIG)/$(val "$r" PEEK_QUIET)/$(val "$r" UNSEEN)" "1/2/3"
r=$(hook --es test_p503b "big,waitline,quiet"); echo "$r" | grep -E "^(BIG_SHOWN|QUIET_SHOWN|WAITING|UNSEEN)="
p503b "the old big moment plays once; the waiting and old stash lines are handed over once" "$(val "$r" BIG_SHOWN)/$(val "$r" QUIET_SHOWN)/$(val "$r" WAITING)/$(val "$r" UNSEEN)" "1/3/0/0"
r=$(hook --es test_p503b "quiet,big"); echo "$r" | grep -E "^(BIG_SHOWN|QUIET_SHOWN)="
p503b "nothing is shown twice" "$(val "$r" BIG_SHOWN)/$(val "$r" QUIET_SHOWN)" "0/0"
# A real reward round (the +1 button's path) writes the vault line of today's first win itself (producer, not a hook).
hook --es test_p503a "freshday,on,plus" > /dev/null
r=$(hook --es test_p503b "token"); echo "$r" | grep -E "^(FIRST_LINE)="
# (That +1 may pay a first win, a chest or a quest step: the reveal check below compares with what it left.)
g0=$(val "$r" GOLD); c0=$(val "$r" CLAIMS)
p503b "the real round wrote today's first-win line (shown now or waiting)" "$(val "$r" FIRST_LINE | sed -e 's/^revealed:/shown:/' -e 's/^waiting:/shown:/')" "shown:first-win"
hook --es test_p503a "off" > /dev/null
r=$(hook --es test_p503b "waitline,token,reveal"); echo "$r" | grep -E "^(REVEAL|UNSEEN|GOLD|CLAIMS|CLOUD_HAS_VAULT|AUDIT)="
p503b "Reveal all with the card's token reveals; pays nothing; never online" "$(val "$r" REVEAL)/$(val "$r" UNSEEN)/$(val "$r" GOLD)/$(val "$r" CLAIMS)/$(val "$r" CLOUD_HAS_VAULT)/$(val "$r" AUDIT)" "true/0/$g0/$c0/false/true"
r=$(hook --es test_p503b "waitline"); n=$(val "$r" ENTRIES)
adb shell am force-stop $PKG; sleep 2; timeout 60 adb shell am start -W -n $ACT > /dev/null; sleep 6
r=$(hook --es test_p503b "pause,token"); echo "$r" | grep -E "^(ENTRIES|UNSEEN)="
p503b "the vault survives a restart (lines kept; the screen may have shown the waiting one)" "$(val "$r" ENTRIES)" "$n"
r=$(hook --es test_p503b "waitline,backup"); echo "$r" | grep -E "^(BACKUP|FILE_VERSION|FILE_SAME|OLDER_APP_REFUSES)="
p503b "backup (format 19 or later, the current one) holds the vault; a format-18 app refuses it" "$(val "$r" BACKUP)/$(val "$r" FILE_VERSION)/$(val "$r" FILE_SAME)/$(val "$r" OLDER_APP_REFUSES)" "ok/$BACKUP_FORMAT_NOW/true/true"
u=$(hook --es test_p503b "token" | grep '^UNSEEN=' | cut -d= -f2)
r=$(hook --es test_p503b "touch,restore,reveal"); echo "$r" | grep -E "^(RESTORE|RESTORED_SAME|REVEAL|UNSEEN|AUDIT)="
p503b "restore brings the vault back exactly; a reveal from before the restore changes nothing" "$(val "$r" RESTORE)/$(val "$r" RESTORED_SAME)/$(val "$r" REVEAL)/$(val "$r" UNSEEN)/$(val "$r" AUDIT)" "Restored/true/false/$u/true"
hook --es test_p503b "quiet,resume" > /dev/null
echo "P5-03b device checks failed: $p503b_fail"
crashes=$((crashes + p503b_fail))
fi
