# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "P6-02b"; then
step "P6-02b: story readers (D426-D429): novel, vertical panels, cinematic player, pictures on their way, reading place"
# A made-up story in memory (ReaderWorld through the real rules and the spoiler wall; the phone's story.db is never
# touched). Checks: only readable chapters are listed (locked ones neither listed nor counted, only "on their way"),
# panels show "picture on its way" until the picture is in the library and then show it in place (no new chapter), the
# reading place and "new" marks stay on this phone (a new phone forgets them), Back closes, the cinematic plays the
# chapter's pictures with Skip, waits while driving, is still with Remove animations, export has every readable chapter
# and nothing locked. Daytime test clock (P6-03 hook) so the motion level is full. Recordings for the owner in the log.
p602b_fail=0
p602b() { if [ "$2" = "$3" ]; then echo "P6-02b ok: $1"; else echo "P6-02b FAILED: $1 (got '$2', expected '$3')"; p602b_fail=$((p602b_fail + 1)); fi; }
p602b_rec() { adb shell screenrecord --time-limit "$2" --bit-rate 1800000 "/sdcard/$1.mp4" > /dev/null 2>&1 & rec_pid=$!; }
p602b_dump() { if adb pull "/sdcard/$1.mp4" "smoke/$1.mp4" > /dev/null 2>&1; then echo "=====MP4 $1"; base64 -w 4000 "smoke/$1.mp4"; echo "=====END $1"; else echo "P6-02b info: no recording for $1"; fi; }
p602b_restart() { adb shell am force-stop $PKG; timeout 60 adb shell am start -W -n $ACT > /dev/null; sleep 6; }
p602b_pos() { [ "${1:-0}" -gt 0 ] 2>/dev/null && echo yes || echo no; }
for k in animator_duration_scale transition_animation_scale window_animation_scale; do adb shell settings put global $k 1; done
p602b_restart
hook --es test_p603 "clock:12:00,drive:0" > /dev/null
r=$(hook --es test_p602b get); db0=$(val "$r" CANON_DB)
r=$(hook --es test_p602b "clean,world"); echo "$r" | grep -E "^(ACTIVE|SHELVES|CHAPTERS|NEW|ON_THE_WAY|LEAK)="
p602b "the book: two stories, three readable chapters, all new, two on their way, nothing locked" "$(val "$r" ACTIVE):$(val "$r" SHELVES):$(val "$r" CHAPTERS):$(val "$r" NEW):$(val "$r" ON_THE_WAY):$(val "$r" LEAK)" "true:2:3:3:2:0"
# Panels before any picture is here: the words, and calm "picture on its way" frames.
r=$(hook --es test_p602b "open:1:manga"); sleep 3; r=$(hook --es test_p602b get)
p602b "chapter 1 opens as panels: frames on their way, no picture yet, fixed labels" "$(val "$r" OPEN):$(val "$r" MODE):$(p602b_pos "$(val "$r" PENDING)"):$(val "$r" PICTURES):$(val "$r" ALT_OK)" "1:manga:yes:0:true"
p602b "opening it took the New mark off that chapter only" "$(val "$r" NEW):$(val "$r" SEEN)" "2:1"
p602b_rec p602b-panels 14; sleep 1
r=$(hook --es test_p602b art); p602b "two pictures stored in the library (local lab files)" "$(val "$r" ART)" "2/2"
sleep 6; r=$(hook --es test_p602b get)
p602b "they appear in place in the open reader" "$(val "$r" ART_READY):$(p602b_pos "$(val "$r" PICTURES)"):$(val "$r" OPENS)" "2:yes:1"
hook --es test_p602b "cmd:scroll:3" > /dev/null; sleep 2
r=$(hook --es test_p602b land); p602b "the late picture lands" "$(val "$r" LAND)" "1/1"
sleep 6; r=$(hook --es test_p602b get)
p602b "it appears in place: same chapter, no new chapter, nothing reopened" "$(val "$r" ART_READY):$(val "$r" CHAPTERS):$(val "$r" ON_THE_WAY):$(val "$r" OPENS)" "3:3:2:1"
wait "$rec_pid"; p602b_dump p602b-panels
# The reading place: kept on this phone, Back closes, opening again starts where it was.
hook --es test_p602b "cmd:scroll:2" > /dev/null; sleep 2
r=$(hook --es test_p602b get); p602b "the panel place is saved" "$(val "$r" INDEX):$(val "$r" POS_M1_MANGA)" "2:2"
adb shell input keyevent 4; sleep 1
r=$(hook --es test_p602b get); p602b "Back closes the reader" "$(val "$r" OPEN):$(val "$r" MODE)" "0:none"
hook --es test_p602b "open:1:manga" > /dev/null; sleep 2
r=$(hook --es test_p602b get); p602b "opening it again starts at the same panel" "$(val "$r" INDEX)" "2"
# The novel: the same chapter as text, its own place.
hook --es test_p602b "close,open:2:novel" > /dev/null; sleep 2
r=$(hook --es test_p602b get); p602b "chapter 2 as text" "$(val "$r" OPEN):$(val "$r" MODE):$(p602b_pos "$(val "$r" NOVEL)"):$(val "$r" NEW)" "2:novel:yes:1"
# The cinematic: the chapter's pictures, Skip, then back to reading.
p602b_rec p602b-watch 12; sleep 1
hook --es test_p602b "close,open:1:watch" > /dev/null; sleep 6
r=$(hook --es test_p602b get); p602b "Watch plays the chapter's three pictures, moving" "$(val "$r" MODE):$(val "$r" SHOTS):$(val "$r" STILL):$(val "$r" LEVEL):$(val "$r" WATCH_STARTS):$(val "$r" ALT_OK)" "watch:3:false:FULL:1:true"
hook --es test_p602b "cmd:skip" > /dev/null; sleep 2
r=$(hook --es test_p602b get); p602b "Skip ends it (end card)" "$(val "$r" SKIPS):$(val "$r" WATCH_ENDS)" "1:1"
hook --es test_p602b "cmd:done" > /dev/null; sleep 2
r=$(hook --es test_p602b get); p602b "Done goes back to reading" "$(val "$r" MODE)" "novel"
wait "$rec_pid"; p602b_dump p602b-watch
# Driving: the scene waits (reading stays possible).
r=$(hook --es test_p602b "close,drive:1,open:1:watch"); p602b "while driving Watch waits" "$(val "$r" ANSWER):$(val "$r" REFUSED):$(val "$r" MODE)" "refused:1:none"
hook --es test_p602b drive:0 > /dev/null
# Export and a new phone.
r=$(hook --es test_p602b get); p602b "export: every readable chapter, nothing locked" "$(val "$r" EXPORT_CHAPTERS):$(val "$r" EXPORT_LEAK):$(val "$r" LEAK)" "3:0:0"
r=$(hook --es test_p602b newphone); p602b "a new phone forgets the marks only" "$(val "$r" SEEN):$(val "$r" NEW):$(val "$r" POS_M1_MANGA):$(val "$r" CHAPTERS)" "0:3:0:3"
# Remove animations: the cinematic shows still panels, tap for the next.
for k in animator_duration_scale transition_animation_scale window_animation_scale; do adb shell settings put global $k 0; done
p602b_restart
hook --es test_p603 "clock:12:00" > /dev/null
hook --es test_p602b "world,art,land,open:1:watch" > /dev/null; sleep 6
r=$(hook --es test_p602b get); p602b "Remove animations: still panels (motion level off)" "$(val "$r" MODE):$(val "$r" STILL):$(val "$r" LEVEL):$(val "$r" WATCH_ENDS)" "watch:true:OFF:0"
hook --es test_p602b "cmd:next" > /dev/null; sleep 1; hook --es test_p602b "cmd:next" > /dev/null; sleep 1; hook --es test_p602b "cmd:next" > /dev/null; sleep 1
r=$(hook --es test_p602b get); p602b "tapping through the three panels ends it" "$(val "$r" WATCH_ENDS)" "1"
# Back to the CI baseline (animations off), as the other sections leave it.
r=$(hook --es test_p602b clean); hook --es test_p603 "clock:real" > /dev/null
p602b "clean: back to the phone's own story, whose store was never touched" "$(val "$r" OPEN):$(val "$r" CANON_DB)" "0:$db0"
r=$(hook --es test_plus_one 1)
p602b "core: +1 after reading" "$(val "$r" PLUS)" "ok"
check p602b
echo "P6-02b device checks failed: $p602b_fail"
crashes=$((crashes + p602b_fail))
fi
