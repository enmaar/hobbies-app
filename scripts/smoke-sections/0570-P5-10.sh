# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "P5-10"; then
step "P5-10 companion expeditions (D219, D224 A): only genuine +1s, at most 2 gifts a game day, rounds alone pay nothing, ledger clean, Hobbies Test only"
p510_fail=0
p510() { if [ "$2" = "$3" ]; then echo "P5-10 ok: $1"; else echo "P5-10 FAILED: $1 (got '$2', expected '$3')"; p510_fail=$((p510_fail + 1)); fi; }
hook --es test_ui set: > /dev/null
r=$(hook --es test_create_hero MONK); echo "$r" | head -1
r=$(hook --es test_p50910 "reset,add,round,round,round,gifton"); echo "$r" | grep -E "^(GIFTS_ON|EXP|WHERE)="
p510 "gifts switched on for the test, companion with the hero" "$(val "$r" GIFTS_ON)/$(val "$r" WHERE)" "true/HERO"
e0=$(val "$r" EXP)
r=$(hook --es test_p50910 "round,round,round")
p510 "rounds and app opens alone bring nothing" "$(val "$r" EXP)" "$e0"
r=$(hook --es test_p50910 "plus:20"); echo "$r" | grep -E "^(PLUS|PLUS_LOGS|EXP|EXP_TODAY_MAX|AUDIT)="
p510 "20 separate +1 logs" "$(val "$r" PLUS_LOGS)" "20"
p510 "20 genuine +1s: some expedition gifts, at most 2 on a game day, ledger clean" "$([ "$(val "$r" EXP)" -gt "$e0" ] && echo some || echo none)/$([ "$(val "$r" EXP_TODAY_MAX)" -le 2 ] && echo capped || echo "$(val "$r" EXP_TODAY_MAX)")/$(val "$r" AUDIT)" "some/capped/true"
e1=$(val "$r" EXP); g1=$(val "$r" GOLD)
r=$(hook --es test_p50910 "round,round")
p510 "more rounds pay nothing more" "$(val "$r" EXP)/$(val "$r" GOLD)" "$e1/$g1"
hero_route510() { timeout 60 adb shell am start -W -n $ACT --es open_route "${2:-hero}" > /dev/null; sleep "${1:-5}"; }
hero_route510 4
r=$(hook --es test_plus_one 1)
p510 "core: +1 with expeditions on" "$(val "$r" PLUS)" "ok"
r=$(hook --es test_p50910 "reset,round"); p510 "cleaned up, ledger clean" "$(val "$r" AUDIT)" "true"
check p510
echo "P5-10 device checks failed: $p510_fail"
crashes=$((crashes + p510_fail))
fi
