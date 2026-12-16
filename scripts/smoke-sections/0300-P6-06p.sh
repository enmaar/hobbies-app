# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "P6-06p"; then
step "P6-06 proof: world map regions (Settings > About > Regions proof), Hobbies Test only"
# Made-up facts in memory (nothing saved, synced, paid or rewarded). The page is opened (a crash fails `check`); the hook
# reads the page's own state and walks at once (the animated walk is the owner's look check). Checks: only the village is open at
# first, locked places show no name, a finished title opens its family's region, the hero walks to an open place and
# its NPC card shows, a locked place can't be entered, a switched-off moment hides its region and switching it on brings
# it back open (derived, not stored), a validated story unlock opens the story place, every place is also a list row.
p606p_fail=0
p606p() { if [ "$2" = "$3" ]; then echo "P6-06p ok: $1"; else echo "P6-06p FAILED: $1 (got '$2', expected '$3')"; p606p_fail=$((p606p_fail + 1)); fi; }
timeout 60 adb shell am start -W -n $ACT --es open_route settings/regions > /dev/null; sleep 5
r=$(hook --es test_p606p reset); p606p "the Hobbies Test may show the proof" "$(val "$r" ALLOWED)" "true"
p606p "start: 7 places (Kobo off), only the village open, locked places unnamed" "$(val "$r" VISIBLE):$(val "$r" OPEN):$(val "$r" LOCKED):$(val "$r" LOCKED_NAMED)" "7:rgn:village:6:0"
p606p "every place and the 5 shortcuts are list rows" "$(val "$r" ROWS):$(val "$r" SHORTCUTS)" "12:5"
r=$(hook --es test_p606p tap:rgn:road); p606p "a locked place can't be entered (no walk, no card)" "$(val "$r" AT):$(val "$r" CARD)" "rgn:village:"
r=$(hook --es test_p606p finish:CAR); p606p "a finished audiobook opens the road" "$(val "$r" OPEN)" "rgn:village|rgn:road"
r=$(hook --es test_p606p tap:rgn:road); p606p "the hero walks to the road and its NPC speaks" "$(val "$r" AT):$(val "$r" CARD | grep -c carter)" "rgn:road:1"
hook --es test_p606p kobo:on > /dev/null; r=$(hook --es test_p606p finish:KOBO); p606p "Kobo on + a finished book opens the stacks" "$(val "$r" VISIBLE):$(val "$r" OPEN)" "8:rgn:village|rgn:road|rgn:stacks"
r=$(hook --es test_p606p kobo:off); p606p "Kobo off hides the stacks" "$(val "$r" VISIBLE):$(val "$r" OPEN)" "7:rgn:village|rgn:road"
r=$(hook --es test_p606p kobo:on); p606p "Kobo on again: the stacks are back open (derived, nothing lost)" "$(val "$r" OPEN)" "rgn:village|rgn:road|rgn:stacks"
r=$(hook --es test_p606p story:on); p606p "a read story chapter opens the ford" "$(val "$r" OPEN):$(val "$r" LOCKED_NAMED)" "rgn:village|rgn:road|rgn:stacks|rgn:ford:0"
r=$(hook --es test_p606p tap:rgn:ford); p606p "the ford's hermit speaks" "$(val "$r" AT):$(val "$r" CARD | grep -c hermit)" "rgn:ford:1"
adb shell input keyevent 4; sleep 2
check p606p
echo "P6-06p device checks failed: $p606p_fail"
crashes=$((crashes + p606p_fail))

fi
