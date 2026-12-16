# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "P5-PAID"; then
step "P5-PAID preview (D375): a checked paid picture pack shown read only (Settings > About > Paid pictures preview), Hobbies Test only"
# The built-in made-up sample pack (scripts/paid-pack.py --fixture: synthetic shapes, no lab picture) goes through the
# app's own pack check: 2 bosses x 2 stages, 1 companion (look + 4 piece sheets with 5 pieces each), every picture a
# cut-out. A changed byte and an opaque (boxed) picture are refused and show nothing. The preview never writes into the
# picture library or hero packs (nothing kept); only a cache copy, deleted on Clear. Button presses go through the hook.
p5paid_fail=0
p5paid() { if [ "$2" = "$3" ]; then echo "P5-PAID ok: $1"; else echo "P5-PAID FAILED: $1 (got '$2', expected '$3')"; p5paid_fail=$((p5paid_fail + 1)); fi; }
r=$(hook --es test_p5paid clear); kept0=$(val "$r" KEPT_FILES)
r=$(hook --es test_p5paid sample)
p5paid "the sample pack is accepted" "$(val "$r" ERROR)" "none"
p5paid "ten pictures: 2 bosses x 2 stages, 1 companion look + 4 sheets, 1 hero look" "$(val "$r" PICTURES)/$(val "$r" BOSSES)/$(val "$r" BOSS_STAGES)/$(val "$r" COMPANIONS)" "10/2/2/1"
p5paid "four piece sheets with five pieces each" "$(val "$r" PIECE_SHEETS)/$(val "$r" PIECES)" "4/20"
p5paid "every picture decodes on the phone with see-through corners (D318)" "$(val "$r" CUTOUT)" "true"
p5paid "only a cache copy is made" "$(val "$r" CACHED)" "true"
timeout 60 adb shell am start -W -n $ACT --es open_route settings/paidpreview > /dev/null; sleep 5
r=$(hook --es test_p5paid get)
p5paid "the page draws the pack's pictures" "$([ "$(val "$r" DRAWN)" -ge 2 ] 2>/dev/null && echo yes || echo "drawn=$(val "$r" DRAWN)")" "yes"
adb exec-out screencap -p > smoke/p5paid-preview.png; show_png p5paid-preview
r=$(hook --es test_p5paid tampered)
p5paid "a changed picture byte is refused" "$(val "$r" ERROR | grep -c "doesn't match")/$(val "$r" PICTURES)/$(val "$r" CACHED)" "1/0/false"
r=$(hook --es test_p5paid boxed)
p5paid "an opaque (boxed) picture is refused (D318)" "$(val "$r" ERROR | grep -c "cut out")/$(val "$r" PICTURES)" "1/0"
r=$(hook --es test_p5paid sample); r=$(hook --es test_p5paid clear)
p5paid "Clear forgets the pack and deletes the cache copy" "$(val "$r" PICTURES)/$(val "$r" CACHED)" "0/false"
p5paid "nothing was kept: picture library and hero packs unchanged, no paid file" "$(val "$r" KEPT_FILES)/$(val "$r" PAID_FILES)" "$kept0/0"
check p5paid
echo "P5-PAID device checks failed: $p5paid_fail"
crashes=$((crashes + p5paid_fail))

fi
