# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "P4-10"; then
step "P4-10 Art lab: the AI art test pictures (D148-D151), Hobbies Test only"
# The page opens from its Hobbies Test-only route, decodes the bundled pictures of both runs, the boss stage follows the
# health slider's value, the model switch works, and +1 still works afterwards. Nothing is paid or sent (no network).
p410_fail=0
p410() { if [ "$2" = "$3" ]; then echo "P4-10 ok: $1"; else echo "P4-10 FAILED: $1 (got '$2', expected '$3')"; p410_fail=$((p410_fail + 1)); fi; }
artlab_route() { timeout 60 adb shell am start -W -n $ACT --es open_route settings/artlab > /dev/null; sleep "${1:-6}"; }
r=$(hook --es test_artlab decode)
echo "$r" | grep -E "^(SLOWEST_MS|BIGGEST|HEAP_MB)="
p410 "all 36 bundled pictures decode" "$(val "$r" OK)/$(val "$r" COUNT)" "36/36"
p410 "the Art lab is allowed in Hobbies Test" "$(val "$r" ALLOWED)" "true"
artlab_route 6
r=$(hook --es test_artlab get)
p410 "the Art lab page is shown" "$(val "$r" SHOWN)" "true"
p410 "the page loaded pictures" "$([ "$(val "$r" LOADED)" -ge 3 ] && echo yes || echo "$(val "$r" LOADED)")" "yes"
p410 "no picture failed" "$(val "$r" FAILED)" "0"
p410 "default model is the chosen cheap run (D151)" "$(val "$r" SET)" "cheap"
f1=$(val "$r" SPRITE_FRAMES); sleep 3; r=$(hook --es test_artlab get); f2=$(val "$r" SPRITE_FRAMES)
p410 "the sprite strips play (new frames while shown)" "$([ "${f2:-0}" -gt $(( ${f1:-0} + 10 )) ] && echo yes || echo "first=$f1 second=$f2")" "yes"
echo "P4-10 info: frame gap avg $(val "$r" FRAME_GAP_AVG_MS) ms, max $(val "$r" FRAME_GAP_MAX_MS) ms; heap now $(hook --es test_artlab decode | grep ^HEAP_MB=)"
loaded_before=$(val "$r" LOADED)
adb exec-out screencap -p > smoke/p410-artlab.png; show_png p410-artlab
r=$(hook --es test_artlab set:set=1,hp=20)
p410 "the expensive run can be picked" "$(val "$r" SET)" "rich"
p410 "20% health shows the critical boss" "$(val "$r" BOSS_STAGE)" "3"
artlab_route 5
r=$(hook --es test_artlab get)
p410 "still no failed picture after switching" "$(val "$r" FAILED)" "0"
p410 "the expensive run's pictures were loaded" "$([ "$(val "$r" LOADED)" -gt "${loaded_before:-0}" ] && echo yes || echo "before=$loaded_before after=$(val "$r" LOADED)")" "yes"
echo "P4-10 info: page decode slowest $(val "$r" SLOWEST_PAGE_MS) ms, loaded $(val "$r" LOADED)"
hook --es test_artlab set:set=0,hp=100 > /dev/null
r=$(hook --es test_plus_one 1)
p410 "core: +1 after the Art lab" "$(val "$r" PLUS)" "ok"
check p410
echo "P4-10 device checks failed: $p410_fail"
crashes=$((crashes + p410_fail))

fi
