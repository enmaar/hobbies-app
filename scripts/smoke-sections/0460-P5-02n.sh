# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "P5-02n"; then
step "P5-02b numbers (D291 Balanced): sized quests and busy day, Hobbies Test only"
# Today becomes a sized day (normal / easy / hard from the owner's history; hook "pull-sized", test only); each quest
# shows its pay by size (30 / 25 / 45); "Busy day" turns the open quests easy through the real store, changes no gold,
# turns the all-quests bonus off and can't be used twice; the day survives a restart; the ledger audit stays clean.
p502n_fail=0
p502n() { if [ "$2" = "$3" ]; then echo "P5-02n ok: $1"; else echo "P5-02n FAILED: $1 (got '$2', expected '$3')"; p502n_fail=$((p502n_fail + 1)); fi; }
if [ "$(hook --es test_p502a get | grep '^SHOWN=' | cut -d= -f2)" = "nohero" ]; then hook --es test_create_hero MONK | head -2; fi
r=$(hook --es test_p502b "round"); echo "$r" | grep -E "^(ROUND|SWITCHED|SAFETY)="
p502n "switched with its safety copy" "$(val "$r" SWITCHED)" "true"
r=$(hook --es test_p502b "pull-sized"); echo "$r" | grep -E "^(RULE|TIERS|QUEST_GOLD|BUSY_OPEN|BONUS_OPEN|HOBBIES|GOLD|AUDIT)="
n=$(val "$r" HOBBIES); [ "${n:-0}" -gt 3 ] && n=3
p502n "the device run has at least one hobby going" "$([ "${n:-0}" -ge 1 ] && echo yes || echo no)" "yes"; [ "${n:-0}" -ge 1 ] || n=1
want_t=$(echo "adventure+easy+epic" | cut -d+ -f1-"$n"); want_g=$(echo "30+25+45" | cut -d+ -f1-"$n")
p502n "today is sized: normal, easy, hard in order, paying 30 / 25 / 45" "$(val "$r" RULE)/$(val "$r" TIERS)/$(val "$r" QUEST_GOLD)" "2/$want_t/$want_g"
g0=$(val "$r" GOLD)
p502n "the device run has an open quest to make easy (proves the busy path)" "$(val "$r" BUSY_OPEN)" "true"
r=$(hook --es test_p502b "busy"); echo "$r" | grep -E "^(BUSY|TIERS|BUSY_OPEN|BONUS_OPEN|GOLD|AUDIT)="
p502n "busy day saved: no gold change, bonus off, nothing left to turn easy, ledger clean" "$(val "$r" BUSY)/$(val "$r" GOLD)/$(val "$r" BONUS_OPEN)/$(val "$r" BUSY_OPEN)/$(val "$r" AUDIT)" "true/$g0/false/false/true"
p502n "at least one quest is now a busy-day easy one" "$(val "$r" TIERS | grep -c busy)" "1"
t=$(val "$r" TIERS)
r=$(hook --es test_p502b "busy"); echo "$r" | grep -E "^(BUSY|BUSY_OPEN)="
p502n "a second busy tap changes nothing" "$(val "$r" BUSY)/$(val "$r" BUSY_OPEN)" "false/false"
adb shell am force-stop $PKG; sleep 2; timeout 60 adb shell am start -W -n $ACT > /dev/null; sleep 6
r=$(hook --es test_p502b get)
p502n "the busy day survives a restart" "$(val "$r" RULE)/$(val "$r" TIERS)/$(val "$r" AUDIT)" "2/$t/true"
check p502n
echo "P5-02n device checks failed: $p502n_fail"
crashes=$((crashes + p502n_fail))
fi
