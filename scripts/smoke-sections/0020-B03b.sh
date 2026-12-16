# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "B03b"; then
step "B03b one day rule"
# 7. B03b: the hero switches to the 04:00 day rule once (a "dayRule" mark and the zone it saw), keeps everything it
#    had, a new backup is the current format and opens again, and a time-zone change is noticed and recorded (no internet needed).
b03b_fail=0
adb shell "run-as $PKG cat files/rpg_state.json" > smoke/b03b-hero-1.json
grep -o '"dayRule":[0-9]*,"dayRuleAt":[0-9]*' smoke/b03b-hero-1.json
grep -o '"zones":\[[^]]*\]' smoke/b03b-hero-1.json
b03b "the hero uses day rule 1" "$(grep -o '"dayRule":[0-9]*' smoke/b03b-hero-1.json | head -1 | cut -d: -f2)" "1"
b03b "the switch-over moment is saved" "$(grep -o '"dayRuleAt":[1-9][0-9]*' smoke/b03b-hero-1.json | wc -l | tr -d ' ')" "1"
b03b "the zone it started in is saved" "$(grep -o '"zones":\[{"from":0,' smoke/b03b-hero-1.json | wc -l | tr -d ' ')" "1"
b03b "gold unchanged by the switch-over" "$(heroval gold)" "$((gold0 - 250))"
b03b "still the same migration record" "$(grep -o '"migration":{[^}]*}' smoke/b03b-hero-1.json)" "$(grep -o '"migration":{[^}]*}' smoke/b03a-hero-2.json)"
r=$(hook --es test_backup_now 1); echo "$r"
b03b "backup after the switch-over" "$(val "$r" BACKUP)" "ok"
newest=$(adb shell "run-as $PKG sh -c 'ls files/backups/'" | tr -d '\r' | grep '^hobbies-.*\.json$' | sort | tail -1)
# The file is pretty-printed ("version": 8 since B18 (Someday shelf, favourites); 7 was B17, 6 was B04b).
b03b "the new backup is the current format ($BACKUP_FORMAT_NOW, BackupFormat.CURRENT)" "$(adb shell "run-as $PKG head -c 200 files/backups/$newest" | tr -d ' \r' | grep -o '"version":[0-9]*' | head -1 | cut -d: -f2)" "$BACKUP_FORMAT_NOW"
adb shell "run-as $PKG sh -c 'cp files/backups/$newest files/b03b.json'"
r=$(hook --es test_restore_file b03b.json); echo "$r"
b03b "the new backup restores" "$(val "$r" RESTORE)" "Restored"
adb shell "run-as $PKG cat files/rpg_state.json" > smoke/b03b-hero-2.json
b03b "restore keeps the day rule and zones exactly" "$(grep -o '"dayRule":[0-9]*,"dayRuleAt":[0-9]*' smoke/b03b-hero-2.json)" "$(grep -o '"dayRule":[0-9]*,"dayRuleAt":[0-9]*' smoke/b03b-hero-1.json)"
# Core check (D32): a +1, the same path as the +1 button, adds exactly one log and the reward round runs without error.
logs0=$(hook --es test_plus_one 1)
echo "$logs0"
n1=$(val "$logs0" LOGS)
r=$(hook --es test_plus_one 1); echo "$r"
b03b "core: +1 works" "$(val "$r" PLUS)" "ok"
b03b "core: +1 adds exactly one log" "$(val "$r" LOGS)" "$((n1 + 1))"
b03b "core: no error from the +1" "$(val "$r" ERROR)" ""
gold1=$(heroval gold)
# Travel: change the emulator's time zone. The app hears TIMEZONE_CHANGED and records the new zone (best effort: if the
# emulator refuses the change, this is reported, not counted).
oldtz=$(adb shell getprop persist.sys.timezone | tr -d '\r')
echo "Emulator zone: $oldtz"
newtz=Asia/Tokyo; [ "$oldtz" = "Asia/Tokyo" ] && newtz=Europe/Brussels
# A manual zone is only accepted with automatic time zone off.
adb shell settings put global auto_time_zone 0
adb shell cmd time_zone_detector suggest_manual_time_zone --zone_id $newtz; echo "zone change exit: $?"
sleep 3
[ "$(adb shell getprop persist.sys.timezone | tr -d '\r')" = "$newtz" ] || { adb shell setprop persist.sys.timezone $newtz; adb shell am broadcast -a android.intent.action.TIMEZONE_CHANGED --es time-zone $newtz > /dev/null 2>&1; }
sleep 8
if [ "$(adb shell getprop persist.sys.timezone | tr -d '\r')" = "$newtz" ]; then
  adb shell "run-as $PKG cat files/rpg_state.json" > smoke/b03b-hero-3.json
  grep -o '"zones":\[[^]]*\]' smoke/b03b-hero-3.json
  b03b "a time-zone change is recorded" "$(grep -o "\"zone\":\"$newtz\"" smoke/b03b-hero-3.json | wc -l | tr -d ' ')" "1"
  b03b "the change keeps gold" "$(heroval gold)" "$gold1"
  adb shell cmd time_zone_detector suggest_manual_time_zone --zone_id "$oldtz" > /dev/null 2>&1 || adb shell service call alarm 3 s16 "$oldtz" > /dev/null 2>&1
  sleep 4
else
  echo "NOTE: the emulator did not change its time zone; the travel check is covered by unit tests only"
fi
timeout 60 adb shell am start -W -n $ACT --es open_route hero > /dev/null
sleep 6
dump_ui b03b-hero
grep -o 'safe until [0-9:APM ]*\|resets then\|Next daily quests at [0-9:APM ]*' smoke/b03b-hero-ui.xml | head -3
adb exec-out screencap -p > smoke/b03b-hero.png
check b03b
echo "B03b device checks failed: $b03b_fail"
crashes=$((crashes + b03b_fail))

fi
