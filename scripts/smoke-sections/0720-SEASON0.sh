# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "SEASON0"; then
step "SEASON0 season-0 series (D520): one active series with season 0 no longer stops the reward round, Home or the Detail editor, Hobbies Test only"
# The web edit box and the Claude connector could store a season of 0; the phone's take(season - 1) then threw in every
# reward round (no XP, loot or quests for ANY title) and on Home. A made-up series only, stored with season 0 exactly as
# such an edit would; titles never printed. The rules are unit-tested (SeasonZeroTest).
s0_fail=0
s0() { if [ "$2" = "$3" ]; then echo "SEASON0 ok: $1"; else echo "SEASON0 FAILED: $1 (got '$2', expected '$3')"; s0_fail=$((s0_fail + 1)); fi; }
r=$(hook --es test_create_hero MONK); echo "$r" | head -1
r=$(hook --es test_season0 "reset,add,round,hero,fraction,cards"); echo "$r" | grep -E "^(SEASON|ROUND|HERO|NEXT|FRACTION|CARDS|BASE)="
s0 "a series stored with season 0" "$(val "$r" SEASON)" "0"
s0 "the reward round runs with it active" "$(val "$r" ROUND)" "ok"
s0 "the hero and the next reward list are worked out" "$(val "$r" HERO)" "ok"
s0 "its progress reads as season 1 (3 of 24 episodes)" "$(val "$r" FRACTION)" "0.125"
s0 "the card book still passes the backup check" "$(val "$r" CARDS)" "ok"
# Review N1: where milestone cards have started, the season-0 title's baseline is stored as season 1 (0 on the old code).
echo "SEASON0 milestone baseline: $(val "$r" BASE)"
s0 "its milestone baseline is season 1 (or milestone cards not started here)" "$(case "$(val "$r" BASE)" in 1|none) echo ok ;; *) val "$r" BASE ;; esac)" "ok"
r=$(hook --es test_season0 "plus"); echo "$r" | grep -E "^(PLUS|ROUND)="
s0 "a +1 on it and the round after it" "$(val "$r" PLUS)/$(val "$r" ROUND)" "ok/ok"
# Home shows the series' progress bar (Progress.fraction): the app must still be running after opening it.
timeout 60 adb shell am start -W -n $ACT > /dev/null; sleep 5
s0 "Home with the season-0 series open, app still running" "$([ -n "$(timeout 15 adb shell pidof $PKG | tr -d '\r')" ] && echo yes || echo no)" "yes"
# Review F1: a negative season (connector) must not leave a card baseline the backup check refuses.
r=$(hook --es test_season0 "negative,round,cards"); echo "$r" | grep -E "^(SEASON|ROUND|CARDS)="
s0 "season -1: the round runs and the card book passes the backup check" "$(val "$r" SEASON)/$(val "$r" ROUND)/$(val "$r" CARDS)" "-1/ok/ok"
r=$(hook --es test_season0 "detail,round"); echo "$r" | grep -E "^(SEASON_AFTER|COUNTS_AFTER|ROUND)="
s0 "the Detail editor writes it as season 1" "$(val "$r" SEASON_AFTER)/$(val "$r" COUNTS_AFTER)/$(val "$r" ROUND)" "1/12,12/ok"
hook --es test_season0 reset > /dev/null
check season0
echo "SEASON0 device checks failed: $s0_fail"
crashes=$((crashes + s0_fail))
fi
