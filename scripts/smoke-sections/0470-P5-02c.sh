# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "P5-02c"; then
step "P5-02c local game master (D181), Hobbies Test only"
# The game master on the real hero: on by default (owner card 2026-12-14), words only; a calm input shows nothing;
# tampered proposals (a key that isn't today's open quest, a locked fact or choice, reward words) are rejected; computing
# it never changes the saved hero or its claims; its switch stays on this phone (never in a game backup); Hero shows the
# line under "Daily quests" (Hobbies Test runs at any hour, so the screen check is skipped in quiet hours).
p502c_fail=0
p502c() { if [ "$2" = "$3" ]; then echo "P5-02c ok: $1"; else echo "P5-02c FAILED: $1 (got '$2', expected '$3')"; p502c_fail=$((p502c_fail + 1)); fi; }
r=$(hook --es test_p502c get)
if [ "$(val "$r" SHOWN)" = "nohero" ]; then hook --es test_create_hero MONK | head -2; r=$(hook --es test_p502c get); fi
echo "$r" | grep -E "^(GM_ON|CALM_NOW|SHOWN|CALM_SILENT|FOCUS_OK|REWARD_WORDS|BAD_KEY|BAD_FACT|BAD_CHOICE|BAD_WORDS)="
p502c "on by default" "$(val "$r" GM_ON)" "true"
p502c "the game master has a line on the real hero" "$(val "$r" SHOWN)" "yes"
p502ccalm=$(val "$r" CALM_NOW)
p502c "silent in a calm moment; focus is an open quest; no reward words" "$(val "$r" CALM_SILENT)/$(val "$r" FOCUS_OK)/$(val "$r" REWARD_WORDS)" "true/true/0"
p502c "tampered proposals rejected" "$(val "$r" BAD_KEY)/$(val "$r" BAD_FACT)/$(val "$r" BAD_CHOICE)/$(val "$r" BAD_WORDS)" "rejected/rejected/rejected/rejected"
p502c "computing it never changes the saved hero or claims" "$(val "$r" HERO_HASH)/$(val "$r" CLAIMS)" "$(val "$r" HERO_HASH_BEFORE)/$(val "$r" CLAIMS_BEFORE)"
timeout 60 adb shell am start -W -n $ACT --es open_route hero/quests > /dev/null; sleep 6
scroll_to "Daily quests" > /dev/null 2>&1
dump_ui p502c-hero > /dev/null
# Quiet hours (21:00-04:00 device time) or driving: the line must be absent; otherwise it must be there.
if [ "$p502ccalm" = true ]; then p502c "calm right now: Hero has no game master line" "$(grep -c 'Game master: ' smoke/p502c-hero-ui.xml)" "0"
else p502c "Hero shows the game master line" "$(grep -c 'Game master: ' smoke/p502c-hero-ui.xml | awk '{print ($1>0)?"yes":"no"}')" "yes"; fi
r=$(hook --es test_p502c "gm:off")
p502c "switched off" "$(val "$r" GM_ON)" "false"
rb=$(hook --es test_backup_now 1); echo "$rb" | head -2
p502cnewest=$(adb shell "run-as $PKG sh -c 'ls files/backups/'" | tr -d '\r' | grep '^hobbies-.*\.json$' | sort | tail -1)
p502c "the switch is not in the game backup" "$(adb shell "run-as $PKG grep -c -e game_master -e gameMaster files/backups/$p502cnewest" | tr -d '\r')" "0"
r=$(hook --es test_p502c "gm:on")
p502c "switched on again" "$(val "$r" GM_ON)" "true"
check p502c
echo "P5-02c device checks failed: $p502c_fail"
crashes=$((crashes + p502c_fail))
fi
