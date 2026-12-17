# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "P5-08a"; then
step "P5-08a real companions (D215-D217): rollout with safety copy, forms, scene, clip, rename, format 23, Hobbies Test only"
# One made-up manga (100 chapters) as the quick pick. The rollout waits for its checked safety copy (fail closed); every
# started title then has one companion, all rollout forms baseline (no clip, nothing paid); progress past 33 % / 66 % reaches
# the next form with a waiting clip, never back; the clip plays in the Companions list (not at night) and is marked shown;
# finishing gives the final form; the real companions move around the hero in the living scene; backup format 23 (a
# format-22 app refuses it) brings them back exactly. Made-up words only.
p508a_fail=0
p508a() { if [ "$2" = "$3" ]; then echo "P5-08a ok: $1"; else echo "P5-08a FAILED: $1 (got '$2', expected '$3')"; p508a_fail=$((p508a_fail + 1)); fi; }
hero_route8a() { timeout 60 adb shell am start -W -n $ACT --es open_route "${2:-hero}" > /dev/null; sleep "${1:-5}"; }
for k in animator_duration_scale transition_animation_scale window_animation_scale; do adb shell settings put global $k 1; done
hook --es test_ui set: > /dev/null
r=$(hook --es test_create_hero MONK); echo "$r" | head -1
hook --es test_scene set:style=CINEMATIC,sky=dusk > /dev/null
hook --es test_p508p set:on=0 > /dev/null
r=$(hook --es test_p508a "reset,failcopy,add,round"); echo "$r" | grep -E "^(ADD|ROUND|ON|COUNT|COPY_TAG_FILES|COPY_TAG_NEWEST)="
copies0=$(val "$r" COPY_TAG_NEWEST)
p508a "the rollout waits when its safety copy fails (fail closed)" "$(val "$r" ON)/$(val "$r" COUNT)" "false/0"
r=$(hook --es test_p508a "round"); echo "$r" | grep -E "^(ROUND|ON|ROLLED|BASE_ONLY|MINE|COUNT|COPY_TAG_FILES|COPY_TAG_NEWEST|AUDIT)="
p508a "rolled out after a checked safety copy: every started title has a companion, all baseline" "$(val "$r" ON)/$(val "$r" ROLLED)/$(val "$r" BASE_ONLY)/$([ "$(val "$r" COPY_TAG_NEWEST)" -gt "${copies0:-0}" ] && echo copy || echo nocopy)/$(val "$r" AUDIT)" "true/true/true/copy/true"
p508a "the made-up manga's companion starts in form 1, no clip waiting" "$(val "$r" MINE | cut -d: -f1-2)/$(val "$r" MINE_ID | cut -d: -f1)" "0:0/cmp"
r=$(hook --es test_p508a "again"); p508a "more rounds change nothing" "$(val "$r" SAME)" "true"
r=$(hook --es test_p508a "ch:50,round"); p508a "50 %: form 2 with its clip waiting" "$(val "$r" MINE | cut -d: -f1-2)" "1:1"
r=$(hook --es test_p508a "ch:20,round"); p508a "back to 20 % (an Undo): the form stays" "$(val "$r" MINE | cut -d: -f1)" "1"
# Review r1 A-F1: the forms above came with real progress (its boss drops pay); companion writes alone pay nothing.
r=$(hook --es test_p508a get); gold0=$(val "$r" GOLD); claims0=$(val "$r" CLAIMS)
r=$(hook --es test_p508a "rename:Biscuit,again"); p508a "rename through the store" "$(val "$r" RENAME)/$(val "$r" MINE | cut -d: -f3)" "SAVED/7"
p508a "companion writes and rounds pay nothing (gold, claims, ledger)" "$(val "$r" GOLD)/$(val "$r" CLAIMS)/$(val "$r" AUDIT)" "$gold0/$claims0/true"
# The living scene: the real companions are drawn around the hero and move (sleep at night, D188).
# D437 (P5-15 full run): since P6-03 (#148) the Hero screen first plays unseen big moments (the 50 % form above made one),
# which covers the scene; mark them shown so the scene itself is what opens.
hook --es test_p603 settle > /dev/null
adb shell am force-stop $PKG
hero_route8a 7
a=$(hook --es test_p508a get); sleep 3; b=$(hook --es test_p508a get)
night=$(val "$b" NIGHT)
p508a "real companions are painted while the Hero scene is shown" "$([ "$(val "$b" SCENE_FRAMES)" -gt $(( $(val "$a" SCENE_FRAMES) + 10 )) ] && echo yes || echo "first=$(val "$a" SCENE_FRAMES) second=$(val "$b" SCENE_FRAMES)")" "yes"
p508a "the made-up manga's companion stands in the scene (newest first, at most 3)" "$(val "$b" SCENE_MINE)/$([ "$(val "$b" SCENE_DRAWN)" -ge 1 ] && [ "$(val "$b" SCENE_DRAWN)" -le 3 ] && echo ok || echo "$(val "$b" SCENE_DRAWN)")" "true/ok"
p508a "it idles by day and sleeps at night (night=$night)" "$(val "$b" SCENE_ACTION)" "$([ "$night" = true ] && echo SLEEP || echo IDLE)"
p508a "its pieces move (pose a moment later differs)" "$([ "$(val "$a" SCENE_POSE)" != "$(val "$b" SCENE_POSE)" ] && echo yes || echo "same $(val "$a" SCENE_POSE)")" "yes"
p508a "the scene itself is built without an error" "$(val "$(hook --es test_scene get)" ERROR)" "none"
# ChatGPT F06: a clip cut off by leaving the app (Home key a second in) is not counted; it still waits.
if [ "$night" != true ]; then
  hero_route8a 1 hero/companions
  adb shell input keyevent KEYCODE_HOME; sleep 5
  p508a "F06: a clip cut off by leaving the app is not counted (still waiting)" "$(val "$(hook --es test_p508a get)" MINE | cut -d: -f2)" "1"
fi
# The Companions list: the waiting clip plays (about 3 s) and is marked shown; at night it keeps waiting (D188).
hero_route8a 8 hero/companions
r=$(hook --es test_p508a get)
if [ "$night" = true ]; then p508a "at night the clip keeps waiting" "$(val "$r" MINE | cut -d: -f2)" "1"; hook --es test_p508a "shown" > /dev/null
else p508a "the evolution clip played in the Companions list and is marked shown" "$(val "$r" MINE | cut -d: -f2)" "0"; fi
check p508a-list
# Leftovers pass 5: every earlier passing run was by day; at night (real clock) the rename below never took. Rename isn't
# a night feature, so at night pin the Hobbies Test clock to midday and open the list afresh (the clip is already shown).
if [ "$night" = true ]; then hook --es test_p603 clock:12:00 > /dev/null; hero_route8a 3 hero/overview; hero_route8a 8 hero/companions; fi
# ChatGPT F07: a rename through the real dialog (Rename > type > Save) is saved; the dialog closes after the save.
# (P5-09+10 added lines to each row: scroll a little when the first row's buttons are below the fold.)
# (Leftovers pass 5: screen-sized swipes; the old fixed 540/1500 swipe was off the 320x640 emulator, and with more
# companions in the list, e.g. after P4-13, the first row's buttons sit below the fold.)
if tap_text "Rename" > /dev/null || { swipe_down_once; sleep 2; tap_text "Rename" > /dev/null; } || { swipe_down_once; sleep 2; tap_text "Rename" > /dev/null; }; then
  sleep 1; adb shell input keyevent KEYCODE_MOVE_END
  for k in 1 2 3 4 5 6 7 8 9 10; do adb shell input keyevent KEYCODE_DEL; done
  adb shell input text "Pip"; sleep 1
  tap_text "Save" > /dev/null; sleep 3
fi
p508a "F07: renamed through the dialog (name length 3)" "$(val "$(hook --es test_p508a get)" MINE | cut -d: -f3)" "3"
[ "$night" = true ] && hook --es test_p603 clock:real > /dev/null
# For a failure above: the texts on the last screen read (Hobbies Test, made-up words only), to see what covered the list.
if [ "$(val "$(hook --es test_p508a get)" MINE | cut -d: -f3)" != 3 ]; then timeout 30 adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1; adb shell cat /sdcard/ui.xml > smoke/tap.xml 2>/dev/null; grep -o 'text="[^"]\{1,40\}' smoke/tap.xml 2>/dev/null | head -40 | tr '\n' ' '; echo; fi
# Review r1 A-F5: leave the list first, so a clip can't save while the backup below is checked.
hero_route8a 3 hero/overview
r=$(hook --es test_p508a "finish,round"); echo "$r" | grep -E "^(FINISH|MINE|WITH_HERO)="
p508a "finished: the final form (4 of 4), its clip waiting, now in the sanctuary" "$(val "$r" FINISH)/$(val "$r" MINE | cut -d: -f1-2)" "ok/3:2"
r=$(hook --es test_p508a "backup"); echo "$r" | grep -E "^(BACKUP|FILE_VERSION|FILE_SAME|OLDER_APP_REFUSES)="
p508a "backup format 23 holds the companions; a format-22 app refuses it" "$(val "$r" BACKUP)/$(val "$r" FILE_VERSION)/$(val "$r" FILE_SAME)/$(val "$r" OLDER_APP_REFUSES)" "ok/$BACKUP_FORMAT_NOW/true/true"
r=$(hook --es test_p508a "touch,restore"); echo "$r" | grep -E "^(RESTORE|RESTORED_SAME|ON|MINE)="
p508a "restore brings the companions back exactly" "$(val "$r" RESTORE)/$(val "$r" RESTORED_SAME)/$(val "$r" ON)/$(val "$r" MINE | cut -d: -f1)" "Restored/true/true/3"
# AC12: a save from before the rollout (format 22) restores with no companions; the next round rolls out again, baseline
# only, paying nothing.
r=$(hook --es test_p508a "oldrestore"); echo "$r" | grep -E "^(OLD_RESTORE|ON|COUNT)="
g1=$(val "$r" GOLD); c1=$(val "$r" CLAIMS)
p508a "a pre-rollout save restores with no companions" "$(val "$r" OLD_RESTORE)/$(val "$r" ON)/$(val "$r" COUNT)" "Restored/false/0"
r=$(hook --es test_p508a "round"); p508a "then the rollout again: baseline only, nothing paid" "$(val "$r" ON)/$(val "$r" BASE_ONLY)/$(val "$r" MINE | cut -d: -f2)/$(val "$r" GOLD)/$(val "$r" CLAIMS)" "true/true/0/$g1/$c1"
hero_route8a 4
r=$(hook --es test_plus_one 1)
p508a "core: +1 with the companions on screen" "$(val "$r" PLUS)" "ok"
r=$(hook --es test_p508a "reset,round"); p508a "cleaned up: rolled out again, baseline only" "$(val "$r" ON)/$(val "$r" BASE_ONLY)/$(val "$r" AUDIT)" "true/true/true"
hook --es test_scene set:style=CINEMATIC,sky=now > /dev/null
for k in animator_duration_scale transition_animation_scale window_animation_scale; do adb shell settings put global $k 0; done
check p508a
echo "P5-08a device checks failed: $p508a_fail"
crashes=$((crashes + p508a_fail))
fi
