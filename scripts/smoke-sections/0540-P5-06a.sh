# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "P5-06a"; then
step "P5-06a encounters (D205-D208): rollout, catch-up win, new-season fight, frozen segment 1, format 22, Hobbies Test only"
# Since P5-06b the reward round switches encounters on itself (after its safety copy); `reset` clears them (TEST ONLY).
# One made-up running series (3 aired episodes): the rollout gives every non-Someday title a fight; catching up wins fight 1
# (no FINISH; the D209 win is checked in the P5-06b section); a new
# season opens fight 2 (own boss run and own drop ids) and freezes fight 1's drops; rounds are idempotent; backup format 22
# (a format-21 app refuses it) brings the fights back exactly. Made-up words only.
p506a_fail=0
p506a() { if [ "$2" = "$3" ]; then echo "P5-06a ok: $1"; else echo "P5-06a FAILED: $1 (got '$2', expected '$3')"; p506a_fail=$((p506a_fail + 1)); fi; }
# Rewards need a hero: a targeted run can reach this section without one (the reset round then puts it on the reward rules).
r=$(hook --es test_create_hero MONK); echo "$r" | head -1
r=$(hook --es test_p506a "reset,round"); p506a "switched on by the round (P5-06b), no fight for the series yet" "$(val "$r" ON)/$(val "$r" FIGHTS)" "true/none"
r=$(hook --es test_p506a "on,add,round"); echo "$r" | grep -E "^(ADD|ROUND|ON|DIAG|ROLLED|FIGHTS|STAGES|AUDIT)="
p506a "switched on: every title has a fight, the new series' fight 1 is open with a stage plan" "$(val "$r" ON)/$(val "$r" ROLLED)/$(val "$r" FIGHTS)/$(val "$r" STAGES)/$(val "$r" AUDIT)" "true/true/s1:ACTIVE:-/15/true"
r=$(hook --es test_p506a "ep:3,catchup,round"); echo "$r" | grep -E "^(FIGHTS|ENC_CLAIMS)="
p506a "catching up wins fight 1 (paid once, P5-06b)" "$(val "$r" FIGHTS)/$(val "$r" WIN_PAID)" "s1:WON:CATCH_UP/1"
r=$(hook --es test_p506a "again"); p506a "more rounds change nothing" "$(val "$r" SAME)" "true"
# Review F1: the new season is seen while the series waits on the Caught up shelf (as in real life); fight 1 freezes at
# the drops it had reached (at least 1 here), and after resuming exactly those are paid, never one past the cap.
r=$(hook --es test_p506a "season,round"); echo "$r" | grep -E "^(FIGHTS|FROZEN|S2_RUN)="
fz=$(val "$r" FROZEN)
p506a "a new season (title still caught up) opens fight 2 with its own boss run; fight 1 frozen at its reached drops" "$(val "$r" FIGHTS)/$([ "${fz:--1}" -ge 1 ] && echo frozen || echo "cap:$fz")/$(val "$r" S2_RUN)" "s1:WON:CATCH_UP|s2:ACTIVE:-/frozen/true"
r=$(hook --es test_p506a "resume,round,plus"); echo "$r" | grep -E "^(PLUS|S1_CLAIMS|S2_CLAIMS|S1_OVER_CAP|AUDIT)="
p506a "resumed: fight 1 pays exactly its reached drops, a +1 pays fight 2's own drops" "$(val "$r" PLUS)/$(val "$r" S1_CLAIMS)/$([ "$(val "$r" S2_CLAIMS)" -ge 1 ] && echo paid || echo none)/$(val "$r" S1_OVER_CAP)/$(val "$r" AUDIT)" "ok/$fz/paid/0/true"

r=$(hook --es test_p506a "backup"); echo "$r" | grep -E "^(BACKUP|FILE_VERSION|FILE_SAME|OLDER_APP_REFUSES)="
p506a "backup format 22 holds the fights; a format-21 app refuses it" "$(val "$r" BACKUP)/$(val "$r" FILE_VERSION)/$(val "$r" FILE_SAME)/$(val "$r" OLDER_APP_REFUSES)" "ok/$BACKUP_FORMAT_NOW/true/true"
r=$(hook --es test_p506a "touch,restore"); echo "$r" | grep -E "^(RESTORE|RESTORED_SAME|ON|FIGHTS)="
p506a "restore brings the fights back exactly" "$(val "$r" RESTORE)/$(val "$r" RESTORED_SAME)/$(val "$r" ON)/$(val "$r" FIGHTS)" "Restored/true/true/s1:WON:CATCH_UP|s2:ACTIVE:-"
r=$(hook --es test_p506a "reset,round"); p506a "cleaned up for later sections" "$(val "$r" FIGHTS)/$(val "$r" AUDIT)" "none/true"
echo "P5-06a device checks failed: $p506a_fail"
crashes=$((crashes + p506a_fail))
fi
