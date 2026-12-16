# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "P4-13b"; then
step "P4-13b AI Workshop (D160), Hobbies Test only, on the free mock"
# The owner's "Do this first" puts a companion ahead of a hero and a boss victory without changing any key; the Workshop
# page's texts come only from its fixed tables (nothing from a target, entitlement, job ID or key; CI logs are public).
p413b_fail=0
p413b() { if [ "$2" = "$3" ]; then echo "P4-13b ok: $1"; else echo "P4-13b FAILED: $1 (got '$2', expected '$3')"; p413b_fail=$((p413b_fail + 1)); fi; }
r=$(hook --es test_p413 get)
if [ "$(val "$r" HISTORY_SET)" != "true" ]; then hook --es test_create_hero MONK | head -3; fi
# Room for exactly two mock pictures this month (as in the P4-13 section): the order decides who waits.
r=$(hook --es test_p413 "ceiling:2000,run,get"); sends0=$(val "$r" SENDS); committed0=$(val "$r" COMMITTED)
r=$(hook --es test_p413 "ceiling:$((committed0 + 110)),plan:companion:b1,plan:boss:b1,plan:hero:b1")
r=$(hook --es test_p413 "first:lab.p4-13.companion-b1"); echo "$r" | grep -E "^PRIORITY"
p413b "Do this first on the companion: done, same job and keys" "$(val "$r" PRIORITY)/$(val "$r" PRIORITY_KEYS_SAME)" "DONE/true"
r=$(hook --es test_p413 workshop); echo "$r" | grep -E "^WS_"
p413b "the Workshop shows the companion first, fixed texts only" "$(val "$r" WS_LINES | cut -d'|' -f1)" "Companion evolution/Your art is on its way/first"
p413b "no target, entitlement, job ID or key in any Workshop text" "$(val "$r" WS_LEAK)" "false"
# The real page renders on the device (reviews A-3 / B-4): opened by its route, composed, its lines listed, no crash.
timeout 60 adb shell am start -W -n $ACT --es open_route settings/workshop > /dev/null; sleep 7
check p413b-workshop
r=$(hook --es test_p413 workshop)
p413b "the AI Workshop page is shown and lists its lines" "$(val "$r" WS_PAGE_SHOWN)/$([ "$(val "$r" WS_PAGE_LINES)" -ge 3 ] 2>/dev/null && echo 3+ || val "$r" WS_PAGE_LINES)" "true/3+"
r=$(hook --es test_p413 run); echo "$r" | grep -E "^(RUN_|SENDS|SEND_ORDER)"
p413b "two sends this month: the marked companion, then the hero" "$(( $(val "$r" SENDS) - sends0 ))/$(val "$r" SEND_ORDER | awk -F'>' '{print $(NF-1)">"$NF}')" "2/companion>hero"
p413b "the boss victory waits for budget (never dropped)" "$(val "$r" RUN_DEFERRED)" "1"
r=$(hook --es test_p413 "normal:lab.p4-13.companion-b1"); p413b "a finished picture can't be re-ordered" "$(val "$r" PRIORITY)" "REFUSED"
r=$(hook --es test_p413 "ceiling:2000,run")
echo "P4-13b checks failed: $p413b_fail"
crashes=$((crashes + p413b_fail))
fi
