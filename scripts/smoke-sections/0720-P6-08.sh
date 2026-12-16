# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "P6-08"; then
step "P6-08 museum: trophies, journal, galleries, codex, collections and the walk-in room (read only, Hobbies Test switch)"
# The museum replaces the Hall of Fame on Hobbies Test (Museum.enabled). It only reads what is saved. Checks: the museum
# opens from the deep link, every tab builds without an error, the journal has the core set's +1 and pages, the shipped
# collection catalog loads with no problems and every set is shown, the share preview holds no source ids and notes stay
# off by default, the walk-in room draws, browsing everything leaves the hero file byte-identical, +1 still works.
p608_fail=0
p608() { if [ "$2" = "$3" ]; then echo "P6-08 ok: $1"; else echo "P6-08 FAILED: $1 (got '$2', expected '$3')"; p608_fail=$((p608_fail + 1)); fi; }
hook --es test_p608 set:reset=1,tab=TROPHIES,room=0,real=all,kinds=ALL,period=ALL,still=1 > /dev/null
timeout 60 adb shell am start -W -n $ACT --es open_route hall > /dev/null; sleep 6
sha0=$(val "$(hook --es test_p608 get)" SAVE_SHA)
r=$(hook --es test_p608 get); echo "$r" | grep -E "^(ENABLED|SHOWN|ROWS|REAL|GAME|TROPHIES|SETS|CATALOG|CATALOG_PROBLEMS|GOLD|BALANCED)="
p608 "the museum is switched on in Hobbies Test" "$(val "$r" ENABLED)" "true"
p608 "the museum opened from the Hall of Fame route" "$(val "$r" SHOWN)" "true"
p608 "the shipped collection catalog loads without problems" "$(val "$r" CATALOG_PROBLEMS)" "0"
p608 "every catalog set is shown" "$(val "$r" SETS)" "$(val "$r" CATALOG)"
p608 "the journal has rows (the core set's +1)" "$([ "$(val "$r" ROWS)" -gt 0 ] && echo yes || echo "$(val "$r" ROWS)")" "yes"
p608 "real and game rows add up" "$(( $(val "$r" REAL) + $(val "$r" GAME) ))" "$(val "$r" ROWS)"
adb exec-out screencap -p > smoke/p608-trophies.png
for t in JOURNAL GALLERIES CODEX COLLECTIONS; do
  hook --es test_p608 set:tab=$t,scroll=0 > /dev/null; sleep 3
  traces "p608-$t"
  adb exec-out screencap -p > "smoke/p608-$(echo $t | tr 'A-Z' 'a-z').png"
  r=$(hook --es test_p608 get); p608 "tab $t is composed on screen" "$(val "$r" TAB_SHOWN)" "$t"
done
hook --es test_p608 set:tab=JOURNAL > /dev/null; sleep 2
r=$(hook --es test_p608 get)
p608 "the journal loads its first page (at most 100 rows)" "$([ "$(val "$r" LOADED)" -ge 1 ] && [ "$(val "$r" LOADED)" -le 100 ] && echo yes || echo "$(val "$r" LOADED)")" "yes"
hook --es test_p608 set:real=all,kinds=BOSSES > /dev/null; sleep 2; r=$(hook --es test_p608 get)
p608 "the kind filter narrows the journal" "$([ "$(val "$r" LOADED)" -le "$(val "$r" GAME)" ] && echo yes || echo no)" "yes"
hook --es test_p608 set:kinds=ALL,real=real > /dev/null; sleep 2; r=$(hook --es test_p608 get)
p608 "the real filter keeps only real rows ($(val "$r" LOADED) loaded)" "$([ "$(val "$r" LOADED)" -le "$(val "$r" REAL)" ] && echo yes || echo no)" "yes"
hook --es test_p608 set:real=all,export=1 > /dev/null; sleep 3
adb exec-out screencap -p > smoke/p608-share.png
r=$(hook --es test_p608 get)
p608 "the share preview is built" "$([ "$(val "$r" EXPORT_LEN)" -gt 0 ] && echo yes || echo no)" "yes"
p608 "the share preview holds no source ids" "$(val "$r" EXPORT_IDS)" "0"
hook --es test_p608 set:export=0 > /dev/null; sleep 1
hook --es test_p608 set:room=1 > /dev/null; sleep 5
traces "p608-room"
adb exec-out screencap -p > smoke/p608-room.png
r=$(hook --es test_p608 get)
p608 "the walk-in room is shown" "$(val "$r" ROOM)/$(val "$r" ROOM_SHOWN)" "true/true"
hook --es test_p608 set:room=0,tab=TROPHIES > /dev/null; sleep 2
sha1=$(val "$(hook --es test_p608 get)" SAVE_SHA)
# After the core set's +1 a hero file exists, so "absent" both times proves nothing and fails.
p608 "browsing the museum left the hero file byte-identical" "$([ -n "$sha0" ] && [ "$sha0" != absent ] && [ "$sha0" = "$sha1" ] && echo same || echo "$sha0 -> $sha1")" "same"
r=$(hook --es test_plus_one 1)
p608 "core: +1 after the museum" "$(val "$r" PLUS)" "ok"
adb shell am force-stop $PKG
if [ "$p608_fail" -gt 0 ]; then echo "P6-08: $p608_fail check(s) FAILED"; crashes=$((crashes + 1)); fi
fi
