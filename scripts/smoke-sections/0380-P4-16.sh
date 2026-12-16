# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "P4-16"; then
step "P4-16 gym visits and fitness rules (D162), Hobbies Test only"
# A SYNTHETIC public sample spot and injected readings only; the hook never prints spots, readings, times or dates. Visits
# go through the real fitness store on the real private box: one visit per game day whatever the route, undo stops
# counting, automatic stays count only after a confirmed 30-minute stay, the saved hero never moves, nothing private lands
# in a backed-up or shared place, a new phone gets visits back with the recovery code, and the 14-day test window cleans up.
p416_fail=0
p416() { if [ "$2" = "$3" ]; then echo "P4-16 ok: $1"; else echo "P4-16 FAILED: $1 (got '$2', expected '$3')"; p416_fail=$((p416_fail + 1)); fi; }
adb shell pm grant $PKG android.permission.ACCESS_FINE_LOCATION 2>/dev/null
adb shell pm grant $PKG android.permission.ACCESS_COARSE_LOCATION 2>/dev/null
adb shell pm grant $PKG android.permission.ACCESS_BACKGROUND_LOCATION 2>/dev/null
r=$(hook --es test_p412b "reset,on"); p416 "the private box is on" "$(val "$r" BOX_ON)" "true"
r=$(hook --es test_p416 "clock:0,on"); echo "$r" | grep -E "^(ON|SPOT|FITNESS_ON|SPOTS)="
p416 "fitness on with one (synthetic) gym spot" "$(val "$r" FITNESS_ON)/$(val "$r" SPOTS)" "true/1"
r=$(hook --es test_p416 "fix:far,checkin"); p416 "too far: Couldn't confirm the place" "$(val "$r" CHECKIN)/$(val "$r" LIVE_VISITS)" "FIT-E04/0"
r=$(hook --es test_p416 "fix:mock,checkin"); p416 "a mock location never checks" "$(val "$r" CHECKIN)/$(val "$r" LIVE_VISITS)" "FIT-E04/0"
r=$(hook --es test_p416 "fix:in,checkin"); p416 "inside the circle: one checked visit, 40 XP" "$(val "$r" CHECKIN)/$(val "$r" LIVE_VISITS)/$(val "$r" GYM_XP)" "OK/1/40"
r=$(hook --es test_p416 "checkin,visit:0:tap,visit:0:auto"); p416 "one visit per game day, whatever the route" "$(val "$r" LIVE_VISITS)/$(val "$r" VISIT_CLAIMS)/$(val "$r" GYM_XP)" "1/1/40"
p416 "gym visits never change the saved hero" "$(val "$r" HERO_HASH)" "$(val "$r" HERO_HASH_BEFORE)"
r=$(hook --es test_p416 "unvisit:0"); p416 "Undo: the XP stops counting, the claim stays" "$(val "$r" GYM_XP)/$(val "$r" VISIT_CLAIMS)" "0/1"
r=$(hook --es test_p416 "visit:0:tap"); p416 "marked again: the same claim counts again (paid once)" "$(val "$r" VISIT)/$(val "$r" GYM_XP)/$(val "$r" VISIT_CLAIMS)" "OK/40/1"
r=$(hook --es test_p416 "visit:3:tap"); p416 "3 days ago can't be changed" "$(val "$r" VISIT)/$(val "$r" LIVE_VISITS)" "FIT-E01/1"
# Automatic stay (the test switch, 14-day window): enter, a confirmed reading after 31 minutes = one automatic visit.
r=$(hook --es test_p416 "clock:1440,auto:on,fix:in,event:enter"); p416 "automatic check on; enter opens a stay" "$(val "$r" AUTO)/$(val "$r" AUTO_ACTIVE)/$(val "$r" PRESENCE)" "OK/true/1"
r=$(hook --es test_p416 "clock:1471,event:alarm"); p416 "a confirmed 30-minute stay counts one automatic visit" "$(val "$r" EVENT)/$(val "$r" LIVE_VISITS)/$(val "$r" AUTO_METHODS)/$(val "$r" PRESENCE)" "count:OK/2/1/0"
hook --es test_p416 "clock:2880,event:enter" > /dev/null
r=$(hook --es test_p416 "fix:far,clock:2911,event:alarm"); p416 "a pass-by (outside at the check) never counts" "$(val "$r" EVENT)/$(val "$r" LIVE_VISITS)/$(val "$r" PRESENCE)" "close/2/0"
hook --es test_p416 "fix:in,clock:2920,event:enter" > /dev/null
r=$(hook --es test_p416 "clock:2930,event:alarm"); p416 "too short a stay waits, counts nothing yet" "$(val "$r" EVENT)/$(val "$r" LIVE_VISITS)/$(val "$r" PRESENCE)" "wait/2/1"
r=$(hook --es test_p416 "clock:3200,event:alarm"); p416 "a stale stay (over 4 hours) closes without a visit" "$(val "$r" EVENT)/$(val "$r" LIVE_VISITS)/$(val "$r" PRESENCE)" "close/2/0"
p416 "automatic visits never change the saved hero" "$(val "$r" HERO_HASH)" "$(val "$r" HERO_HASH_BEFORE)"
# Backup, then a leak check over every backed-up or shared place, then a new phone restores the box with the code.
r=$(hook --es test_p412b backup); p416 "a game backup with the box pointer is written" "$(val "$r" BACKUP)/$(val "$r" DAILY_HAS_POINTER)" "ok/true"
r=$(hook --es test_p416 leakcheck); echo "$r" | grep -E "^LEAK"
p416 "no gym id, record kind, spot or setting in any backed-up or shared place" "$(val "$r" LEAKS)" "0"
r=$(hook --es test_p412b "backup,newphone,restore:right"); p416 "a new phone restores the box with the code" "$(val "$r" RESTORE_CODE)" "OK"
r=$(hook --es test_p416 "clock:2880,reconcile"); p416 "visits and gym XP came back exactly" "$(val "$r" FITNESS_ON)/$(val "$r" LIVE_VISITS)/$(val "$r" VISIT_CLAIMS)" "true/2/2"
# The Settings > Habits page (with the Fitness card) renders, no crash.
hook --es test_p416 "clock:0" > /dev/null
timeout 60 adb shell am start -W -n $ACT --es open_route settings/habits > /dev/null; sleep 6
check p416-settings
# 14 days later the Hobbies Test window ends by itself: detection off, the saved spot deleted (C09 cleanup).
r=$(hook --es test_p416 "clock:22000,daychange"); p416 "after 14 days the day change alone switches the test off and removes the spot" "$(val "$r" AUTO_ACTIVE)/$(val "$r" SPOTS)/$(val "$r" PRESENCE)" "false/0/0"
r=$(hook --es test_p416 "clock:0,delete"); p416 "Delete fitness data: visits gone, claims kept" "$(val "$r" DELETE)/$(val "$r" GYM_XP)/$(val "$r" LIVE_VISITS)/$(val "$r" VISIT_CLAIMS)/$(val "$r" FITNESS_ON)" "OK/0/0/2/false"
hook --es test_p412b reset > /dev/null
check p416
echo "P4-16 device checks failed: $p416_fail"
crashes=$((crashes + p416_fail))
fi
