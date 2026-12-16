# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "P6-02p"; then
step "P6-02/03 proof: cinematic scene, vault reveal and readers (Settings > About > Cinematic proof), Hobbies Test only"
# A made-up scene over the P4-10 lab pictures, in memory only (nothing saved, synced, paid or sent). Checks: the page and
# its pictures load, car and bedtime never present, the scene plays to its end, Skip and Back end it, still panels when
# motion is off (no frame loop), the step-up reveal is revealed only when Full shows (D254), Later keeps it ready, a
# revoked line never opens, locked chapters are only counted, the manga reader shows the missing-art frame, +1 still
# works. Button presses go through the hooks (tap:...), not screen taps. Recordings for the owner go into the log.
p602p_fail=0
p602p() { if [ "$2" = "$3" ]; then echo "P6-02p ok: $1"; else echo "P6-02p FAILED: $1 (got '$2', expected '$3')"; p602p_fail=$((p602p_fail + 1)); fi; }
cinema_route() { timeout 60 adb shell am start -W -n $ACT --es open_route settings/cinema > /dev/null; sleep "${1:-5}"; }
p602p_rec() { # name seconds: records in the background into /sdcard/<name>.mp4; the caller waits on $rec_pid
  adb shell screenrecord --time-limit "$2" --bit-rate 1800000 "/sdcard/$1.mp4" > /dev/null 2>&1 & rec_pid=$!; }
p602p_dump() { if adb pull "/sdcard/$1.mp4" "smoke/$1.mp4" > /dev/null 2>&1; then echo "=====MP4 $1"; base64 -w 4000 "smoke/$1.mp4"; echo "=====END $1"; else echo "P6-02p info: no recording for $1"; fi; }
for k in animator_duration_scale transition_animation_scale window_animation_scale; do adb shell settings put global $k 1; done
hook --es test_ui set: > /dev/null
cinema_route 6
r=$(hook --es test_p602p set:situation=DAY,still=0,start=2); echo "$r" | grep -E "^(SHOW|PICTURES|LIST)="
p602p "the Hobbies Test may show the proof" "$(val "$r" ALLOWED)" "true"
p602p "daytime, moving: a scene plays in full" "$(val "$r" SHOW)" "FULL"
p602p "the scene has 8 shots" "$(val "$r" SHOTS)" "8"
p602p "every proof picture is loaded (sharp)" "$([ "$(val "$r" PICTURES)" -ge 9 ] && echo yes || echo "$(val "$r" PICTURES)")" "yes"
p602p "no proof picture is missing" "$(val "$r" PICTURES_MISSING)" "0"
p602p "locked chapters are only counted" "$(val "$r" LIST)" "Chapter 1 · The valley at dawn|Chapter 2 · Rain on the training yard|Chapter 3 · The Lantern Road|2 more chapters to unlock"
p602p "no locked title anywhere (list, picture text)" "$(val "$r" LEAK)" "false"
# Car and bedtime: nothing presents (D187/D188); the line stays ready.
w0=$(val "$r" WAITS)
r=$(hook --es test_p602p set:situation=CAR); p602p "car: shows nothing" "$(val "$r" SHOW)" "WAIT"
r=$(hook --es test_p602p play:scene); p602p "car: the scene does not open" "$(val "$r" PLAYED):$(val "$r" OPEN)" "false:none"
r=$(hook --es test_p602p set:situation=BEDTIME); r=$(hook --es test_p602p play:reveal)
p602p "bedtime: the reveal does not open, the line stays ready" "$(val "$r" PLAYED):$(val "$r" OPEN):$(val "$r" STATE)" "false:none:ready"
p602p "both waits were counted" "$(val "$r" WAITS)" "$((w0 + 2))"
# The scene, recorded in full at a bigger, sharper screen size.
hook --es test_p602p set:situation=DAY > /dev/null
adb shell wm size 720x1440; adb shell wm density 300; sleep 3; cinema_route 5
r=$(hook --es test_p602p get); e0=$(val "$r" ENDS)
# Emulator finding (first run): the size change recreated the page and the old page wiped the new one's pictures.
p602p "after the screen-size change the pictures are still loaded" "$([ "$(val "$r" PICTURES)" -ge 9 ] && echo yes || echo "$(val "$r" PICTURES)")" "yes"
p602p_rec p602p-scene 36; sleep 1
r=$(hook --es test_p602p play:scene); play_at=$(date +%s); p602p "daytime: the scene opens" "$(val "$r" PLAYED):$(val "$r" OPEN)" "true:scene"
a=$(hook --es test_p602p get); sleep 3; b=$(hook --es test_p602p get)
p602p "the scene is drawn frame by frame" "$([ "$(val "$b" FRAMES)" -gt $(( $(val "$a" FRAMES) + 30 )) ] && echo yes || echo "$(val "$a" FRAMES) -> $(val "$b" FRAMES)")" "yes"
p602p "it is moving, not still" "$(val "$b" LAST_STILL)" "false"
wait "$rec_pid"
# Review F7: wait for the scene's own length too (not only the recording), plus a margin.
left=$(( play_at + $(val "$r" TOTAL_MS) / 1000 + 3 - $(date +%s) )); [ "$left" -gt 0 ] && sleep "$left"
r=$(hook --es test_p602p get)
p602p "the scene ran to its end by itself (last shot, end card)" "$(val "$r" ENDS):$(val "$r" SHOT):$(val "$r" OPEN)" "$((e0 + 1)):7:scene"
p602p "the last shot's picture text is the plain description" "$(val "$r" ALT)" "The hero in shining robes."
p602p_dump p602p-scene
# Skip (button) and Back both end it at once.
s0=$(val "$r" SKIPS)
hook --es test_p602p tap:again > /dev/null; sleep 2
r=$(hook --es test_p602p tap:skip); sleep 1; r=$(hook --es test_p602p get)
p602p "Skip ends the scene at once" "$(val "$r" ENDS):$(val "$r" SKIPS)" "$((e0 + 2)):$((s0 + 1))"
hook --es test_p602p tap:again > /dev/null; sleep 2
adb shell input keyevent 4; sleep 2; r=$(hook --es test_p602p get)
p602p "Back ends it too" "$(val "$r" ENDS):$(val "$r" SKIPS)" "$((e0 + 3)):$((s0 + 2))"
hook --es test_p602p close > /dev/null
# Still (as with Remove animations): panels, no frame loop, the next panel on a press.
hook --es test_p602p set:still=1 > /dev/null
p602p_rec p602p-still 9; sleep 1
r=$(hook --es test_p602p play:scene); sleep 2
a=$(hook --es test_p602p get); sleep 3; b=$(hook --es test_p602p get)
p602p "still: drawn as a still panel" "$(val "$b" LAST_STILL):$(val "$b" SHOT)" "true:0"
p602p "still: no frame loop" "$([ "$(val "$b" FRAMES)" -le $(( $(val "$a" FRAMES) + 3 )) ] && echo yes || echo "$(val "$a" FRAMES) -> $(val "$b" FRAMES)")" "yes"
r=$(hook --es test_p602p tap:next); sleep 1; p602p "still: next panel on a press" "$(val "$(hook --es test_p602p get)" SHOT)" "1"
wait "$rec_pid"; p602p_dump p602p-still
hook --es test_p602p close > /dev/null; hook --es test_p602p set:still=0 > /dev/null
# Android's Remove animations wins even over the proof's daytime choice.
for k in animator_duration_scale transition_animation_scale window_animation_scale; do adb shell settings put global $k 0; done
p602p "Remove animations: still" "$(val "$(hook --es test_p602p get)" SHOW)" "STILL"
for k in animator_duration_scale transition_animation_scale window_animation_scale; do adb shell settings put global $k 1; done
# The vault reveal (D254): starts at Hint, Later keeps it ready, Full reveals it, a revealed line opens at Full.
hook --es test_p602p reset > /dev/null
r=$(hook --es test_p602p play:reveal); sleep 4; r=$(hook --es test_p602p get)
p602p "the reveal opens at its own level (Hint)" "$(val "$r" OPEN):$(val "$r" LEVEL_SHOWN):$(val "$r" STATE)" "reveal:2:ready"
l0=$(val "$r" LATERS); r=$(hook --es test_p602p tap:later); sleep 1; r=$(hook --es test_p602p get)
p602p "Later before Full: closed, still ready, shows again" "$(val "$r" OPEN):$(val "$r" STATE):$(val "$r" LATERS)" "none:ready:$((l0 + 1))"
f0=$(val "$r" FULL_SHOWN)
p602p_rec p602p-reveal 16; sleep 1
hook --es test_p602p play:reveal > /dev/null; sleep 4
hook --es test_p602p tap:next > /dev/null; sleep 2
r=$(hook --es test_p602p get); p602p "one level more: Preview, not revealed yet" "$(val "$r" LEVEL_SHOWN):$(val "$r" STATE)" "3:ready"
hook --es test_p602p tap:next > /dev/null; sleep 2
r=$(hook --es test_p602p get); p602p "Full: revealed once" "$(val "$r" LEVEL_SHOWN):$(val "$r" STATE):$(val "$r" FULL_SHOWN)" "4:revealed:$((f0 + 1))"
wait "$rec_pid"; p602p_dump p602p-reveal
hook --es test_p602p close > /dev/null
r=$(hook --es test_p602p play:reveal); p602p "a revealed line opens again" "$(val "$r" PLAYED)" "true"
sleep 2; r=$(hook --es test_p602p get)
p602p "a revealed line opens straight at Full and stays revealed" "$(val "$r" OPEN):$(val "$r" LEVEL_SHOWN):$(val "$r" STATE)" "reveal:4:revealed"
hook --es test_p602p close > /dev/null
# Reveal all (the skip) reveals at once; a revoked line never opens.
hook --es test_p602p set:start=1 > /dev/null
hook --es test_p602p play:reveal > /dev/null; sleep 4
r=$(hook --es test_p602p get); p602p "a Secret line opens at Secret" "$(val "$r" OPEN):$(val "$r" LEVEL_SHOWN):$(val "$r" STATE)" "reveal:1:ready"
hook --es test_p602p tap:all > /dev/null; sleep 2
r=$(hook --es test_p602p get); p602p "Reveal all from Secret: revealed" "$(val "$r" LEVEL_SHOWN):$(val "$r" STATE)" "4:revealed"
hook --es test_p602p close > /dev/null; hook --es test_p602p reset > /dev/null; hook --es test_p602p revoke > /dev/null
r=$(hook --es test_p602p play:reveal); p602p "a revoked line never opens" "$(val "$r" PLAYED):$(val "$r" OPEN):$(val "$r" STATE)" "false:none:revoked"
hook --es test_p602p reset > /dev/null
r=$(hook --es test_p602p tap:next); p602p "a press with no view open is dropped" "$(val "$r" TAPPED)" "false"
# Review F1: the real buttons work after scrolling the page (found by text in a UI dump, then tapped).
cinema_route 4
for i in 1 2 3; do adb shell input swipe 360 1200 360 300 600; sleep 1; done
timeout 30 adb shell uiautomator dump /sdcard/p602p.xml > /dev/null 2>&1
xy=$(adb shell cat /sdcard/p602p.xml | tr '>' '\n' | grep 'text="Read as novel"' | grep -o 'bounds="[^"]*"' | head -1 | tr -c '0-9' ' ' | awk '{print int(($1+$3)/2), int(($2+$4)/2)}')
if [ -n "$xy" ]; then adb shell input tap $xy; sleep 2; else echo "P6-02p info: Read as novel not found in the UI dump"; fi
r=$(hook --es test_p602p get); p602p "after scrolling, Read as novel opens the reader (real tap)" "$(val "$r" OPEN)" "novel"
hook --es test_p602p close > /dev/null
# The readers: vertical manga with the missing-art frame, and the novel page.
r=$(hook --es test_p602p play:manga); sleep 3
p602p "the manga reader opens" "$(val "$(hook --es test_p602p get)" OPEN)" "manga"
p602p_rec p602p-manga 14; sleep 1
for i in 1 2 3 4 5 6 7; do adb shell input swipe 360 1150 360 350 900; sleep 0.8; done
wait "$rec_pid"; r=$(hook --es test_p602p get)
p602p "only the one late picture shows the waiting frame" "$(val "$r" MISSING_SHOWN)" "1"
p602p "the reader scrolled through the panels" "$([ "$(val "$r" MANGA_PANELS)" -ge 7 ] && echo yes || echo "$(val "$r" MANGA_PANELS)")" "yes"
p602p "the picture that hasn't arrived shows its calm frame" "$([ "$(val "$r" MISSING_SHOWN)" -ge 1 ] && echo yes || echo no)" "yes"
p602p_dump p602p-manga
hook --es test_p602p close > /dev/null
p602p_rec p602p-novel 7; sleep 1
r=$(hook --es test_p602p play:novel); sleep 3; adb shell input swipe 360 1150 360 500 900; sleep 2
wait "$rec_pid"
p602p "the novel page opens" "$(val "$(hook --es test_p602p get)" OPEN):$([ "$(val "$(hook --es test_p602p get)" NOVEL_SHOWN)" -ge 1 ] && echo yes)" "novel:yes"
p602p_dump p602p-novel
hook --es test_p602p close > /dev/null; hook --es test_p602p set:situation=AUTO > /dev/null
adb shell wm size reset; adb shell wm density reset; sleep 3
# The real situation (AUTO) with Motion Off in Settings: never the full show.
hook --es test_ui set:motion=OFF > /dev/null
p602p "real situation + Motion Off: not the full show" "$([ "$(val "$(hook --es test_p602p get)" SHOW)" != FULL ] && echo yes || echo no)" "yes"
hook --es test_ui set: > /dev/null
r=$(hook --es test_plus_one 1)
p602p "core: +1 after the proof" "$(val "$r" PLUS)" "ok"
for k in animator_duration_scale transition_animation_scale window_animation_scale; do adb shell settings put global $k 0; done
check p602p
echo "P6-02p device checks failed: $p602p_fail"
crashes=$((crashes + p602p_fail))

fi
