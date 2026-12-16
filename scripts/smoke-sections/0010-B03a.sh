# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "B03a"; then
step "B03a stable rewards"
# 6. B03a: a hero saved by the pre-B03a app (build 101 format, no "stable" part) is migrated once on start,
#    keeps its gold and stickers, and a freeze bought now is not spent on its old missed days.
b03a_fail=0
push_file test-fixtures/b03a/synthetic-save-b03a-legacy-hero.json fixture-b03a.json
r=$(hook --es test_restore_file fixture-b03a.json); echo "$r"
b03a "restore the legacy-hero save" "$(val "$r" RESTORE)" "Restored"
# The app runs a reward round right after a restore, so the hero may already be migrated here; what matters is
# that nothing earned changed: the save's own gold (1840) and the old XP and level in the migration note.
gold0=$(heroval gold)
b03a "gold of the restored save kept" "$gold0" "1840"
# Restart: the reward round at start migrates the hero once.
adb shell am force-stop $PKG
timeout 60 adb shell am start -W -n $ACT --es open_route hero > /dev/null
sleep 12
adb shell "run-as $PKG cat files/rpg_state.json" > smoke/b03a-hero-1.json
grep -o '"stable":{"version":[0-9]*' smoke/b03a-hero-1.json
grep -o '"migration":{[^}]*}' smoke/b03a-hero-1.json
b03a "migrated to stable version 1" "$(grep -o '"stable":{"version":[0-9]*' smoke/b03a-hero-1.json | grep -o '[0-9]*$')" "1"
b03a "gold unchanged by the migration" "$(heroval gold)" "$gold0"
# Again: nothing changes (idempotent).
adb shell am force-stop $PKG
timeout 60 adb shell am start -W -n $ACT --es open_route hero > /dev/null
sleep 10
adb shell "run-as $PKG cat files/rpg_state.json" > smoke/b03a-hero-2.json
b03a "second start: same migration record" "$(grep -o '"migration":{[^}]*}' smoke/b03a-hero-2.json)" "$(grep -o '"migration":{[^}]*}' smoke/b03a-hero-1.json)"
# The old engine's XP for this fixed save depends on the run date: its last log is 2026-11-30, so from 2026-12-02 the
# old Flame Keeper streak bonus has ended (12721 -> 12168) and later missed days lower it further, never below the
# level-16 floor (12000). The exact before == after value is checked by StableRewardsTest; here: level 16 kept and
# the XP within the old rules' range for this save.
mig=$(grep -o '"migration":{[^}]*}' smoke/b03a-hero-2.json)
mxp=$(echo "$mig" | grep -o '"xp":[0-9]*' | grep -o '[0-9]*$'); mlv=$(echo "$mig" | grep -o '"level":[0-9]*' | grep -o '[0-9]*$')
b03a "migration kept the old level (16) and an old-rules XP (12000-12721)" "$([ "$mlv" = 16 ] && [ "${mxp:-0}" -ge 12000 ] && [ "${mxp:-0}" -le 12721 ] && echo ok || echo "xp=$mxp level=$mlv")" "ok"
# D29: every freeze the old engine spent on past days is given back once. Like the XP above, how many it spent for this
# fixed save depends on the run date (2 until 2026-12-02, 3 from the 2026-12-03 game day: one more missed day since the
# fixture's last log), so the check compares with the migration record's own count (at least 2) instead of a fixed 2.
# The exact count on a pinned date stays in StableRewardsTest.
spent=$(echo "$mig" | grep -o '"freezesSpentOnPastDays":[0-9]*' | grep -o '[0-9]*$')
b03a "D29: the freezes spent on old days are given back once (as many as the migration counted, at least 2)" "$(n=$(grep -o '"id":"comp:freeze:b03a[^"]*"' smoke/b03a-hero-2.json | wc -l | tr -d ' '); [ "$n" = "${spent:-x}" ] && [ "$n" -ge 2 ] && echo ok || echo "given back $n, counted ${spent:-none}")" "ok"
b03a "second start: same freezes" "$(grep -o '"tokens":\[[^]]*\]' smoke/b03a-hero-2.json)" "$(grep -o '"tokens":\[[^]]*\]' smoke/b03a-hero-1.json)"
check b03a-migrate
dump_ui b03a-hero
adb exec-out screencap -p > smoke/b03a-hero.png
# Buy a streak freeze (synthetic gold) the way the shop does it, through the test hook: it must be recorded with its time
# and stay unused. (B03b closeout: replaces the scroll-and-tap search for the shop row, which depended on the small
# emulator screen; the shop's wording is covered by unit tests.)
r=$(hook --es test_buy_freeze 1); echo "$r"
b03a "the shop sells the freeze" "$(val "$r" BUY)" "Ok"
adb shell "run-as $PKG cat files/rpg_state.json" > smoke/b03a-hero-3.json
b03a "a bought freeze is recorded with its time" "$(grep -o '"id":"buy:[0-9]*:[0-9]*"' smoke/b03a-hero-3.json | wc -l | tr -d ' ')" "1"
b03a "250 gold paid once" "$(heroval gold)" "$((gold0 - 250))"
check b03a-shop
echo "B03a device checks failed: $b03a_fail"
crashes=$((crashes + b03a_fail))

fi
