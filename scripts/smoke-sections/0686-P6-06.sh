# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "P6-06"; then
step "P6-06+07 regions and sanctuary: the village's Regions and Sanctuary views from the save (D411/D412, Hobbies Test only, G06/G22 open)"
# Route `world`; the view is picked with test_p605 set:mode=REGIONS|SANCTUARY. Regions: derived from the save (switched-on
# moments, finished titles per family, story chapters), locked places nameless, open only from real activity or story
# (D260 A), tap-to-walk with an NPC card, every place a row. Sanctuary: the save's companions and expedition history
# through the P6-07p picture (read only). Viewing and walking never change the hero's gold or claims (AC7).
p606_fail=0
p606() { if [ "$2" = "$3" ]; then echo "P6-06 ok: $1"; else echo "P6-06 FAILED: $1 (got '$2', expected '$3')"; p606_fail=$((p606_fail + 1)); fi; }
adb shell am force-stop $PKG
timeout 60 adb shell am start -W -n $ACT --es open_route world > /dev/null; sleep 8
hook --es test_p605 set:mode=REGIONS,facts=save > /dev/null; hook --es test_p606 set:facts=save > /dev/null; sleep 4
r=$(hook --es test_p606 get); echo "$r" | grep -E "^(FACTS|OPEN|LOCKED|SAVE_ON|SAVE_FINISHED|SAVE_CHAPTERS|GOLD|CLAIMED)="
gold0=$(val "$r" GOLD); claimed0=$(val "$r" CLAIMED)
p606 "regions are read from the save" "$(val "$r" FACTS)/$(val "$r" SAVE_MATCH)" "save/true"
p606 "the village is always open" "$(val "$r" OPEN | tr '|' '\n' | grep -c '^rgn:village$')" "1"
p606 "locked places show no name" "$(val "$r" LOCKED_NAMED)" "0"
# D260 A with made-up facts (memory only): nothing finished -> only the village; a finished car title opens the road.
r=$(hook --es test_p606 set:on=CAR+QUICK+DECK+BIG_SCREEN+BEDTIME,finished=,chapters=0)
p606 "nothing finished: only the village, Kobo's region hidden" "$(val "$r" OPEN)/$(val "$r" LOCKED)" "rgn:village/6"
r=$(hook --es test_p606 set:finished=CAR:1); p606 "a finished car title opens the Long Road" "$(val "$r" OPEN)" "rgn:village|rgn:road"
r=$(hook --es test_p606 tap:rgn:keep); p606 "a locked place can't be walked to" "$(val "$r" AT)/$(val "$r" CARD)" "rgn:village/"
r=$(hook --es test_p606 tap:rgn:road); p606 "tap the road: the hero walks there and its NPC speaks" "$(val "$r" AT)/$([ -n "$(val "$r" CARD)" ] && echo card)" "rgn:road/card"
r=$(hook --es test_p606 set:chapters=1); p606 "one story chapter: the ford stays locked" "$(val "$r" OPEN | tr '|' '\n' | grep -c '^rgn:ford$')" "0"
r=$(hook --es test_p606 set:chapters=2); p606 "two story chapters open the ford" "$(val "$r" OPEN | tr '|' '\n' | grep -c '^rgn:ford$')" "1"
p606 "still no locked name" "$(val "$r" LOCKED_NAMED)" "0"
hook --es test_p606 set:facts=save > /dev/null; hook --es test_p606 home > /dev/null
# Sanctuary: the real save's companions and trips, through the same picture as the proof.
hook --es test_p605 set:mode=SANCTUARY > /dev/null; sleep 6
r=$(hook --es test_p606 get); echo "$r" | grep -E "^(SANCT_|MEMORIAL|TRIPS|SAVE_COMPANIONS|SAVE_TRIPS)"
p606 "the sanctuary shows the save, not the demo" "$(val "$r" SANCT_LIVE)/$(val "$r" SANCT_ERROR)" "true/none"
p606 "every companion of the save is there" "$(val "$r" SANCT_ALL)" "$(val "$r" SAVE_COMPANIONS)"
for v in GROUNDS MEMORIAL SANCTUARY; do
  r=$(hook --es test_p606 view:$v); sleep 2; r=$(hook --es test_p606 get)
  p606 "$v view opens without an error" "$(val "$r" SANCT_VIEW)/$(val "$r" SANCT_ERROR)" "$v/none"
  p606 "$v: the list is the save's list" "$(val "$r" SANCT_ROWS)" "$(val "$r" SAVE_ROWS)"
done
p606 "the grounds list the save's expeditions" "$(val "$r" TRIPS)" "$(val "$r" SAVE_TRIPS)"
# AC7: looking, walking and switching views changed nothing.
p606 "the hero's gold and claims are unchanged" "$(val "$r" GOLD)/$(val "$r" CLAIMED)" "$gold0/$claimed0"
hook --es test_p605 set:mode=MAP > /dev/null
check p606-regions
echo "P6-06 device checks failed: $p606_fail"
crashes=$((crashes + p606_fail))
fi
