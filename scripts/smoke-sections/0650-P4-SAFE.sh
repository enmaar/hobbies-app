# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "P4-SAFE"; then
step "P4 safety closeout (ChatGPT Phase 4 audit items 2-6), Hobbies Test only"
# (3) A restore on a phone without number floors (a fresh install) sets them at once past every title/session number the
#     restored hero was already paid for. (5) Private prayer marks change nothing in the public channels (online-profile
#     sync rows, status row, widget data, queued AI jobs); the NEGATIVE CONTROL plants a private-looking needle in a public
#     setting and the same check must see it, then puts the setting back. Synthetic public sample place only.
psafe_fail=0
psafe() { if [ "$2" = "$3" ]; then echo "P4-SAFE ok: $1"; else echo "P4-SAFE FAILED: $1 (got '$2', expected '$3')"; psafe_fail=$((psafe_fail + 1)); fi; }
r=$(hook --es test_p406 claimfloors); echo "$r" | grep -E "^(FLOORS_CLEARED|CF_)"
psafe "fixture restore on a phone without floors (rewarded-then-deleted title and session)" "$(val "$r" FLOORS_CLEARED)/$(val "$r" CF_RESTORE)/$(val "$r" CF_SET_AT_RESTORE)" "true/Restored/true"
psafe "a new title and a new session get numbers above the rewarded ones; original save back" "$(val "$r" CF_NEW_ITEM_ABOVE)/$(val "$r" CF_NEW_LOG_ABOVE)/$(val "$r" CF_BACK)" "true/true/Restored"
r=$(hook --es test_p412b "reset,on"); psafe "the private box is on" "$(val "$r" BOX_ON)" "true"
r=$(hook --es test_p415 "setup,channels"); a_sync=$(val "$r" CHANNEL_SYNC); a_status=$(val "$r" CHANNEL_STATUS); a_widget=$(val "$r" CHANNEL_WIDGET); a_ai=$(val "$r" CHANNEL_AI)
psafe "before: no private needle in any public channel" "$(val "$r" CHANNEL_LEAKS)" "0"
r=$(hook --es test_p415 "mark:0:dhuhr,mark:0:asr,mark:1:isha,unmark:1:isha,channels"); echo "$r" | grep -E "^(MARK|UNMARK|CHANNEL_)"
psafe "prayer marks and an unmark: sync rows unchanged" "$(val "$r" CHANNEL_SYNC)" "$a_sync"
psafe "prayer marks and an unmark: status row unchanged" "$(val "$r" CHANNEL_STATUS)" "$a_status"
psafe "prayer marks and an unmark: widget data unchanged" "$(val "$r" CHANNEL_WIDGET)" "$a_widget"
psafe "prayer marks and an unmark: queued AI jobs unchanged" "$(val "$r" CHANNEL_AI)" "$a_ai"
psafe "after: no private needle in any public channel" "$(val "$r" CHANNEL_LEAKS)/$(val "$r" PRIVATE_XP)" "0/16"
r=$(hook --es test_p415 "plant,channels")
psafe "negative control: a planted needle IS seen (sync, status, widget changed; leaks found)" "$([ "$(val "$r" CHANNEL_SYNC)" != "$a_sync" ] && [ "$(val "$r" CHANNEL_STATUS)" != "$a_status" ] && [ "$(val "$r" CHANNEL_WIDGET)" != "$a_widget" ] && echo seen || echo missed)/$([ "$(val "$r" CHANNEL_LEAKS)" -ge 3 ] 2>/dev/null && echo leaks || echo none)" "seen/leaks"
r=$(hook --es test_p415 "unplant,channels")
psafe "the control is undone: channels back as before" "$(val "$r" CHANNEL_SYNC)/$(val "$r" CHANNEL_STATUS)/$(val "$r" CHANNEL_WIDGET)/$(val "$r" CHANNEL_LEAKS)" "$a_sync/$a_status/$a_widget/0"
hook --es test_p415 delete > /dev/null
hook --es test_p412b reset > /dev/null
check psafe
echo "P4-SAFE device checks failed: $psafe_fail"
crashes=$((crashes + psafe_fail))
fi
