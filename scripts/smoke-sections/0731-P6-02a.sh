# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "P6-02a"; then
step "P6-02a: same-scene reader prototype (D516): one scene as a novel page and as panel-script manga, from a checked sample pack"
# The made-up fixture pack (six coloured panels, pinned hashes; the real file holds the paid manhwa panels and is only on
# the owner's phone). Checks: a pack with one changed byte is refused and shows nothing; the fixture gives one chapter
# whose panels come from the scene's panel script (captions + spoken lines as app text, no speaker ids), the pictures
# are in the library and show in place, the novel is the scene's prose, Watch plays six shots, Back to my own story
# forgets it, and the phone's story.db is never written. Daytime test clock (P6-03 hook) so the motion level is full.
p602a_fail=0
p602a() { if [ "$2" = "$3" ]; then echo "P6-02a ok: $1"; else echo "P6-02a FAILED: $1 (got '$2', expected '$3')"; p602a_fail=$((p602a_fail + 1)); fi; }
p602a_pos() { [ "${1:-0}" -gt 0 ] 2>/dev/null && echo yes || echo no; }
for k in animator_duration_scale transition_animation_scale window_animation_scale; do adb shell settings put global $k 1; done
hook --es test_p603 "clock:12:00,drive:0" > /dev/null
r=$(hook --es test_p602a "close,clean"); db0=$(val "$r" CANON_DB)
r=$(hook --es test_p602a tamper)
p602a "a pack with one changed byte is refused, nothing shown" "$(val "$r" REFUSALS):$(val "$r" SHOWN):$(val "$r" LOADS)" "1:false:0"
r=$(hook --es test_p602a fixture); echo "$r" | grep -E "^(ANSWER|READY|CHAPTERS|PANELS|SCRIPTED|WAITING|SPEAKER_SHOWN|NOVEL_PARAS)="
p602a "the fixture loads: one chapter, six script panels (five with words, panel 2 is silent), all kept, no speaker id shown" "$(val "$r" ANSWER):$(val "$r" READY):$(val "$r" CHAPTERS):$(val "$r" PANELS):$(val "$r" SCRIPTED):$(val "$r" WAITING):$(val "$r" SPEAKER_SHOWN)" "loaded:6:1:6:5:0:0"
p602a "the novel page is the scene's prose (nine paragraphs)" "$(val "$r" NOVEL_PARAS)" "9"
hook --es test_p602a "open:manga" > /dev/null; sleep 4
r=$(hook --es test_p602a get)
p602a "panels: the sample pictures show in place, fixed labels" "$(val "$r" MODE):$(val "$r" ART_READY):$(p602a_pos "$(val "$r" PICTURES)"):$(val "$r" ALT_OK)" "manga:6:yes:true"
hook --es test_p602a "cmd:scroll:5" > /dev/null; sleep 2
hook --es test_p602a "close,open:novel" > /dev/null; sleep 2
r=$(hook --es test_p602a get); p602a "the same chapter as text" "$(val "$r" MODE)" "novel"
hook --es test_p602a "close,open:watch" > /dev/null; sleep 6
r=$(hook --es test_p602a get); p602a "Watch plays the six panels, moving" "$(val "$r" MODE):$(val "$r" SHOTS):$(val "$r" STILL):$(val "$r" LEVEL)" "watch:6:false:FULL"
hook --es test_p602a "cmd:skip" > /dev/null; sleep 2; hook --es test_p602a "cmd:done" > /dev/null; sleep 1
r=$(hook --es test_p602a "close,clean")
p602a "Back to my own story forgets the sample; story.db untouched" "$(val "$r" SHOWN):$(val "$r" OPEN):$(val "$r" CANON_DB)" "false:0:$db0"
hook --es test_p603 "clock:real" > /dev/null
for k in animator_duration_scale transition_animation_scale window_animation_scale; do adb shell settings put global $k 0; done
r=$(hook --es test_plus_one 1)
p602a "core: +1 after reading" "$(val "$r" PLUS)" "ok"
check p602a
echo "P6-02a device checks failed: $p602a_fail"
crashes=$((crashes + p602a_fail))
fi
