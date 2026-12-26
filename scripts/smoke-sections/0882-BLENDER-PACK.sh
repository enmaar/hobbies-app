# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "BLENDER-PACK"; then
step "BLENDER-PACK the private Blender pack import (D938): in use only when complete, a bad part changes nothing, save untouched"
# A tiny made-up pack goes through the real import on the device (Hobbies Test hook); no private picture is in CI.
bp_fail=0
bp() { if [ "$2" = "$3" ]; then echo "BLENDER-PACK ok: $1"; else echo "BLENDER-PACK FAILED: $1 (got '$2', expected '$3')"; bp_fail=$((bp_fail + 1)); fi; }
bp_save() { fp; }
hook --es test_blenderpack remove > /dev/null
before=$(bp_save)
r=$(hook --es test_blenderpack part1); echo "$r" | grep BLENDER_
bp "one part is not used yet" "$(val "$r" BLENDER_SET)/$(val "$r" BLENDER_WAITING)" "none/1/2"
r=$(hook --es test_blenderpack part2); echo "$r" | grep BLENDER_
bp "both parts: the pack is in use" "$(val "$r" BLENDER_SET)/$(val "$r" BLENDER_FILES)/$(val "$r" BLENDER_PLACES)/$(val "$r" BLENDER_WAITING)" "00000000000000aa/3/2/none"
r=$(hook --es test_blenderpack bad); echo "$r" | grep BLENDER_
bp "a part with a broken picture is refused, the pack stays" "$(val "$r" BLENDER_SET)/$(val "$r" BLENDER_WAITING)/$(val "$r" BLENDER_MESSAGE)" "00000000000000aa/none/A picture in this pack can't be shown (app/world/arena-paint.webp)."
adb shell am force-stop $PKG; timeout 60 adb shell am start -W -n $ACT > /dev/null; sleep 7
r=$(hook --es test_blenderpack get)
bp "still there after a restart" "$(val "$r" BLENDER_SET)" "00000000000000aa"
timeout 60 adb shell am start -W -n $ACT --es open_route settings/appearance > /dev/null; sleep 5
BPW=$(adb shell wm size | grep -o '[0-9]*x[0-9]*' | tail -1 | cut -dx -f1); BPH=$(adb shell wm size | grep -o '[0-9]*x[0-9]*' | tail -1 | cut -dx -f2)
bp_seen=no
for i in 1 2 3 4 5 6 7 8 9 10; do
  dump_ui blender-pack > /dev/null
  if grep -q 'text="Look at the places"' smoke/blender-pack-ui.xml; then bp_seen=yes; break; fi
  adb shell input swipe $((BPW / 2)) $((BPH * 70 / 100)) $((BPW / 2)) $((BPH * 35 / 100)) 700; sleep 2
done
bp "Settings shows the loaded pack" "$bp_seen" "yes"
r=$(hook --es test_blenderpack remove)
bp "removed" "$(val "$r" BLENDER_SET)/$(val "$r" BLENDER_WAITING)" "none/none"
after=$(bp_save)
bp "the save is the same before and after" "$([ -n "$before" ] && [ "$before" = "$after" ] && echo same || echo "$before -> $after")" "same"
echo "BLENDER-PACK device checks failed: $bp_fail"
crashes=$((crashes + bp_fail))
fi
