# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "P5-PAIDIMP"; then
step "P5-PAIDIMP import (D385-D387): a paid picture pack imported, wardrobe look attached with the hero's look key, boss and companion pictures in the library, Hobbies Test only"
# The built-in made-up pack (synthetic shapes, Hobbies Test only) goes through the real import: pictures kept outside the
# save first, then library rows (bosses, companion sheets) and the due base look (the P5-05a attach rules) with the hero's
# random look key (F05, never online). A changed byte is refused with nothing kept. Again, and after the key left the save
# (a format-24 restore), nothing changes: same look id, same key. The test companion gets painted pieces.
p5pi_fail=0
p5pi() { if [ "$2" = "$3" ]; then echo "P5-PAIDIMP ok: $1"; else echo "P5-PAIDIMP FAILED: $1 (got '$2', expected '$3')"; p5pi_fail=$((p5pi_fail + 1)); fi; }
if [ "$(hook --es test_p502a get | grep '^SHOWN=' | cut -d= -f2)" = "nohero" ]; then hook --es test_create_hero MONK | head -2; fi
r=$(hook --es test_p504a "reset,start,edit,make,choose,approve"); echo "$r" | grep -E "^(APPROVE|SHOWN)="
r=$(hook --es test_p505a "reset,round"); echo "$r" | grep -E "^(ACTIVE|PEAK)="
r=$(hook --es test_p508a "reset,add,round"); echo "$r" | grep -E "^(ADD|ROUND|ON|MINE)="
r=$(hook --es test_p5paidi "reset,map,oldbackup,tampered"); echo "$r" | grep -E "^(MAP|ERROR|STASH|OLD_BACKUP)="
p5pi "an older backup is made before the import (for the restore steps)" "$(val "$r" OLD_BACKUP)" "ok"
p5pi "a changed picture byte is refused, nothing kept" "$(val "$r" ERROR | grep -c "doesn't match")/$(val "$r" STASH)" "1/0"
r=$(hook --es test_p5paidi "import"); echo "$r" | grep -E "^(ERROR|STASH|BOSS_ROWS|CMP_ROWS|BOSS_FILES|LOOK|LOOK_PAID|KEY|KEY_FILE|KEY_SAME|KEY_ONLINE|KEPT_OK)="
p5pi "the made-up pack is imported (10 pictures kept)" "$(val "$r" ERROR)/$(val "$r" STASH)/$(val "$r" KEPT_OK)" "none/10/true"
p5pi "both boss stages are readable from the library" "$(val "$r" BOSS_FILES)" "2"
p5pi "four companion piece sheets are in the library" "$([ "$(val "$r" CMP_ROWS)" -ge 4 ] 2>/dev/null && echo yes || echo "$(val "$r" CMP_ROWS)")" "yes"
p5pi "the due base look is attached with the pack's picture" "$(val "$r" LOOK)/$(val "$r" LOOK_PAID)" "ready/true"
p5pi "the hero has a look key, kept outside the save too, never online (F05)" "$(val "$r" KEY)/$(val "$r" KEY_SAME)/$(val "$r" KEY_ONLINE)" "true/true/false"
id1=$(val "$r" LOOK_ID); n1=$(val "$r" LOOKS)
r=$(hook --es test_p5paidi "refresh")
p5pi "a second pass adds nothing (same look id, same looks)" "$(val "$r" LOOK_ID)/$(val "$r" LOOKS)/$(val "$r" STASH)" "$id1/$n1/10"
r=$(hook --es test_p5paidi "dropkey,refresh")
p5pi "a save without its key gets the same key back from this phone (format-24 restore)" "$(val "$r" KEY)/$(val "$r" KEY_SAME)/$(val "$r" LOOK_ID)" "true/true/$id1"
r=$(hook --es test_p5paidi "load")
p5pi "the test companion gets its painted pieces (seven on the rig)" "$(val "$r" CMP_PAINTED)/$(val "$r" CMP_PIECES)" "true/7"
# Review r1: the hook's pieces are dropped again, so the Hero page's own pass must load them and the scene draw paid ones.
r=$(hook --es test_p5paidi "clearpieces")
p5pi "the painted pieces are dropped before the Hero page opens" "$(val "$r" CMP_PAINTED)" "false"
d0=$(val "$r" PAID_DRAWN)
timeout 60 adb shell am start -W -n $ACT --es open_route home > /dev/null; sleep 2
timeout 60 adb shell am start -W -n $ACT --es open_route hero > /dev/null; sleep 6
r=$(hook --es test_p5paidi get)
if [ "$(val "$r" CALM)" = "true" ]; then
  # Quiet hours (the runner's night) or the car: the Hero page's picture pass must stay away (D387); free art is drawn.
  p5pi "at night / in the car the Hero page loads no painted pieces (free art stays)" "$(val "$r" CMP_PAINTED)/$(val "$r" PAID_DRAWN)" "false/${d0:-0}"
else
  p5pi "the Hero page loads the painted pieces itself and the scene draws them" "$(val "$r" CMP_PAINTED)/$([ "$(val "$r" PAID_DRAWN)" -gt "${d0:-0}" ] 2>/dev/null && echo yes || echo "before=$d0 after=$(val "$r" PAID_DRAWN)")" "true/yes"
fi
adb exec-out screencap -p > smoke/p5paidimp-hero.png; show_png p5paidimp-hero
# The Hero page runs its own look pass whenever the hero changes: leave it, so later steps and sections run alone.
timeout 60 adb shell am start -W -n $ACT --es open_route home > /dev/null; sleep 2
# ChatGPT F02/F03: the older backup (no imported look) restored, then the pass: the look comes back under the same name.
# Committed, but the library step fails: in one hook call (no other pass in between) the older backup is restored, its
# library has no paid rows, and the first new row's registration fails. The pass says what is left; the next pass
# finishes it and tells the screens (a row became READY, so the picture revision moves).
r=$(hook --es test_p5paidi "restoreold,fault:register:new,refresh"); echo "$r" | grep -E "^(RESTORE|RESTORED_LOOK|LOOK_NAMES|ERROR|STASH|PENDING|REVISION|LOOK|BOSS_ROWS)="
p5pi "the older backup is restored (the imported look isn't in it)" "$(val "$r" RESTORE)/$(val "$r" RESTORED_LOOK)" "Restored/false"
p5pi "a committed import whose library step failed says what is left" "$(val "$r" STASH)/$([ "$(val "$r" PENDING)" -ge 1 ] 2>/dev/null && echo some || echo "$(val "$r" PENDING)")" "10/some"
rv=$(val "$r" REVISION)
r=$(hook --es test_p5paidi "refresh")
p5pi "after the older restore the look comes back, same name, same picture" "$(val "$r" LOOK)/$(val "$r" LOOK_ID)/$(val "$r" LOOK_PAID)/$(val "$r" PENDING)" "ready/$id1/true/0"
p5pi "the next pass finishes it and tells the screens (revision up)" "$([ "$(val "$r" REVISION)" -gt "${rv:-0}" ] 2>/dev/null && echo up || echo "$rv->$(val "$r" REVISION)")" "up"
# An import and a restore at the same time: nothing half-done; the next pass finishes, same name.
r=$(hook --es test_p5paidi "racerestore"); echo "$r" | grep -E "^(RACE_IMPORT|RESTORE|JOURNAL)="
p5pi "import and restore at the same time: both finish, no import left open" "$(val "$r" RACE_IMPORT)/$(val "$r" RESTORE)/$(val "$r" JOURNAL)" "true/Restored/false"
r=$(hook --es test_p5paidi "refresh")
p5pi "after the race the pass sets everything up again, same name" "$(val "$r" LOOK)/$(val "$r" LOOK_ID)/$(val "$r" PENDING)/$(val "$r" STASH)" "ready/$id1/0/10"
b0=$(val "$r" BOSS_ROWS)
# Interrupted imports (a full disk or the app killed at each step) leave the phone as it was.
r=$(hook --es test_p5paidi "dropsample,fault:keep:3,import"); echo "$r" | grep -E "^(ERROR|STASH|SAMPLE_FILES|JOURNAL)="
p5pi "stopped while keeping pictures: nothing kept, no import left open" "$(val "$r" ERROR | grep -c "couldn't be kept")/$(val "$r" STASH)/$(val "$r" SAMPLE_FILES)/$(val "$r" JOURNAL)" "1/0/0/false"
r=$(hook --es test_p5paidi "fault:stash,import")
p5pi "stopped before the list is written: nothing kept, no import left open" "$(val "$r" ERROR | grep -c "couldn't be kept")/$(val "$r" STASH)/$(val "$r" SAMPLE_FILES)/$(val "$r" JOURNAL)" "1/0/0/false"
r=$(hook --es test_p5paidi "import")
p5pi "imported again after its list was lost: same rows, same look, nothing new" "$(val "$r" ERROR)/$(val "$r" STASH)/$(val "$r" BOSS_ROWS)/$(val "$r" LOOK_ID)/$(val "$r" PENDING)" "none/10/$b0/$id1/0"
# A key that can't be kept outside the save: no key is put in the save (nothing made under it); the next try works.
r=$(hook --es test_p5paidi "dropkey,wipekeys,fault:key,ensure"); echo "$r" | grep -E "^(WIPED|ENSURED|KEY|KEY_FILE)="
p5pi "a key that can't be kept outside the save never reaches the save" "$(val "$r" ENSURED)/$(val "$r" KEY)/$(val "$r" KEY_FILE)" "false/false/0"
r=$(hook --es test_p5paidi "ensure")
p5pi "the next try keeps a key first, then names it in the save" "$(val "$r" ENSURED)/$(val "$r" KEY)/$(val "$r" KEY_SAME)" "true/true/true"
p5pi "an attached look keeps its id whatever key comes next" "$(val "$r" LOOK_ID)" "$id1"
# Leave no started wardrobe behind: the next section's new hero would otherwise get looks from the Hero page's own pass.
hook --es test_p5paidi reset > /dev/null; hook --es test_p508a reset > /dev/null; hook --es test_p505a reset > /dev/null
check p5pi
echo "P5-PAIDIMP device checks failed: $p5pi_fail"
crashes=$((crashes + p5pi_fail))
fi
