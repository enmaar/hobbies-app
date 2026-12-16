# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "P6-03"; then
step "P6-03: celebration reveal (D252 full + waits, D254 show once): build-up and Skip, step-up vault reveal, car and quiet hours"
# Real hero, store and screen with made-up test lines (vault:smoke603...; removed at the end). Checks: a line opens at its
# own level after a build-up, one level per Reveal, Later keeps it ready, Full reveals it once (saved), a revealed line
# replays at Full without saving, Reveal all from Secret, rewards never change (gold, claims, ledger, stickers), nothing
# opens in the car or in quiet hours (the test clock), an open reveal closes when quiet hours begin, waiting and revoked
# lines never open, Remove animations gives a still reveal and a still card, a big moment builds up (a win scene for a
# boss), Back skips the build-up to the card and it is then marked shown, a big moment in quiet hours waits and plays
# once the day comes. Presses go through the hooks (tap:...) or the real Back key. Recordings for the owner in the log.
p603_fail=0
p603() { if [ "$2" = "$3" ]; then echo "P6-03 ok: $1"; else echo "P6-03 FAILED: $1 (got '$2', expected '$3')"; p603_fail=$((p603_fail + 1)); fi; }
p603_rec() { adb shell screenrecord --time-limit "$2" --bit-rate 1800000 "/sdcard/$1.mp4" > /dev/null 2>&1 & rec_pid=$!; }
p603_dump() { if adb pull "/sdcard/$1.mp4" "smoke/$1.mp4" > /dev/null 2>&1; then echo "=====MP4 $1"; base64 -w 4000 "smoke/$1.mp4"; echo "=====END $1"; else echo "P6-03 info: no recording for $1"; fi; }
p603_restart() { adb shell am force-stop $PKG; timeout 60 adb shell am start -W -n $ACT > /dev/null; sleep 6; }
for k in animator_duration_scale transition_animation_scale window_animation_scale; do adb shell settings put global $k 1; done
hook --es test_ui set: > /dev/null
p603_restart
r=$(hook --es test_p603 "pause,clock:12:00,drive:0,get")
g0=$(val "$r" GOLD); c0=$(val "$r" CLAIMS); l0=$(val "$r" LEDGER); s0=$(val "$r" STICKERS)
p603 "daytime, not driving: the full show" "$(val "$r" STYLE)" "FULL"
# The step-up reveal: Hint line, build-up, Later keeps it ready.
r=$(hook --es test_p603 "line:2,open"); p603 "a Hint line opens" "$(val "$r" OPENED)" "true"
sleep 3; r=$(hook --es test_p603 get)
p603 "it opens at its own level after a build-up, not revealed yet" "$(val "$r" OPEN):$(val "$r" LEVEL_SHOWN):$(val "$r" STATE):$(val "$r" BUILDS):$(val "$r" STILL)" "line:2:ready:1:false"
r=$(hook --es test_p603 tap:later); sleep 1; r=$(hook --es test_p603 get)
p603 "Later before Full: closed, still ready" "$(val "$r" OPEN):$(val "$r" STATE):$(val "$r" LATERS)" "none:ready:1"
# Again, step by step to Full (recorded).
p603_rec p603-reveal 14; sleep 1
hook --es test_p603 open > /dev/null; sleep 3
hook --es test_p603 tap:next > /dev/null; sleep 2
r=$(hook --es test_p603 get); p603 "one level more: Preview, still not revealed" "$(val "$r" LEVEL_SHOWN):$(val "$r" STATE):$(val "$r" SAVED)" "3:ready:0"
hook --es test_p603 tap:next > /dev/null; sleep 3
r=$(hook --es test_p603 get)
p603 "Full: revealed and saved once" "$(val "$r" LEVEL_SHOWN):$(val "$r" STATE):$(val "$r" SAVED):$(val "$r" FULL_SHOWN)" "4:revealed:1:1"
p603 "TalkBack text at Full is the line's own" "$(val "$r" ALT)" "Test chest. +1 test gold"
wait "$rec_pid"; p603_dump p603-reveal
hook --es test_p603 tap:done > /dev/null; sleep 1
r=$(hook --es test_p603 open); sleep 2; r=$(hook --es test_p603 get)
p603 "a revealed line replays at Full and saves nothing" "$(val "$r" OPEN):$(val "$r" LEVEL_SHOWN):$(val "$r" STATE):$(val "$r" SAVED)" "line:4:revealed:1"
hook --es test_p603 tap:done > /dev/null; sleep 1
# Secret + Reveal all.
hook --es test_p603 "line:1,open" > /dev/null; sleep 3
r=$(hook --es test_p603 get); p603 "a Secret line opens at Secret" "$(val "$r" LEVEL_SHOWN):$(val "$r" STATE)" "1:ready"
p603 "Secret tells nothing (TalkBack)" "$(val "$r" ALT)" "Something is waiting. Reveal it when you like."
hook --es test_p603 tap:all > /dev/null; sleep 3
r=$(hook --es test_p603 get); p603 "Reveal all from Secret: revealed" "$(val "$r" LEVEL_SHOWN):$(val "$r" STATE):$(val "$r" SAVED)" "4:revealed:2"
hook --es test_p603 tap:done > /dev/null; sleep 1
# Car and quiet hours: nothing opens; an open reveal closes when quiet hours begin.
r=$(hook --es test_p603 "line:3,drive:1,open"); p603 "driving: it does not open" "$(val "$r" STYLE):$(val "$r" OPENED):$(val "$r" MSG):$(val "$r" OPEN)" "WAIT:false:driving:none"
r=$(hook --es test_p603 "drive:0,clock:22:30,open"); p603 "quiet hours: it does not open" "$(val "$r" STYLE):$(val "$r" OPENED):$(val "$r" MSG):$(val "$r" STATE)" "WAIT:false:quiet:ready"
r=$(hook --es test_p603 "clock:12:00,open"); p603 "daytime again: it opens" "$(val "$r" OPENED)" "true"
sleep 2; hook --es test_p603 clock:22:30 > /dev/null; sleep 8
r=$(hook --es test_p603 get); p603 "quiet hours begin while open: it closes, the line stays ready" "$(val "$r" OPEN):$(val "$r" STATE):$(val "$r" CLOSED_BY_WAIT)" "none:ready:1"
hook --es test_p603 clock:12:00 > /dev/null
r=$(hook --es test_p603 "waitline,open"); p603 "a waiting line never opens" "$(val "$r" OPENED):$(val "$r" MSG)" "false:waiting"
r=$(hook --es test_p603 "line:3,revoke,open"); p603 "a revoked line never opens" "$(val "$r" OPENED):$(val "$r" MSG):$(val "$r" STATE)" "false:revoked:revoked"
# Remove animations: a still reveal (no build-up, no sound).
for k in animator_duration_scale transition_animation_scale window_animation_scale; do adb shell settings put global $k 0; done
r=$(hook --es test_p603 get); b0=$(val "$r" BUILDS); n0=$(val "$r" SOUNDS)
r=$(hook --es test_p603 "line:2,open"); sleep 2; r=$(hook --es test_p603 get)
p603 "Remove animations: still, no build-up" "$(val "$r" STYLE):$(val "$r" STILL):$(val "$r" BUILDS):$(val "$r" LEVEL_SHOWN)" "QUIET:true:$b0:2"
hook --es test_p603 tap:all > /dev/null; sleep 2
r=$(hook --es test_p603 get); p603 "still: Reveal all reveals, no sound" "$(val "$r" STATE):$(val "$r" SOUNDS)" "revealed:$n0"
hook --es test_p603 tap:done > /dev/null
for k in animator_duration_scale transition_animation_scale window_animation_scale; do adb shell settings put global $k 1; done
r=$(hook --es test_p603 get)
p603 "viewing never changed a reward (gold, claims, ledger, stickers)" "$(val "$r" GOLD):$(val "$r" CLAIMS):$(val "$r" LEDGER):$(val "$r" STICKERS)" "$g0:$c0:$l0:$s0"
# Big moments: a boss win builds up as a short win scene; Back skips to the card; then it is marked shown.
hook --es test_p603 "clean,pause,settle" > /dev/null
p603_restart
hook --es test_p603 "pause,clock:12:00,settle,resume" > /dev/null; sleep 3
p603_rec p603-big 12; sleep 1
hook --es test_p603 big:kill > /dev/null
for i in $(seq 1 10); do r=$(hook --es test_p603 get); [ "$(val "$r" BIG_CARDS)" -ge 1 ] && break; sleep 1; done
p603 "a boss win plays with a win-scene build-up, then the card" "$(val "$r" WIN_BUILDS):$(val "$r" BUILD_MS):$(val "$r" BIG_CARDS)" "1:2000:1"
wait "$rec_pid"; p603_dump p603-big
r=$(hook --es test_p603 get); p603 "after the card it is marked shown" "$(val "$r" PHASE):$(val "$r" BIG_STATE)" "none:revealed"
# Back during the build-up (TEST ONLY: the build-up slowed ten times, so the real Back key lands inside it).
hook --es test_p603 "slow:10,big:level" > /dev/null; sleep 1
r=$(hook --es test_p603 get); p603 "the next big moment is building up" "$(val "$r" PHASE):$(val "$r" BIG_CARDS)" "build:1"
adb shell input keyevent 4; sleep 1
r=$(hook --es test_p603 get); p603 "Back during the build-up skips straight to the card" "$(val "$r" BIG_SKIPS):$(val "$r" BIG_CARDS)" "1:2"
sleep 4; r=$(hook --es test_p603 "slow:1,get"); p603 "skipped is still shown once: marked shown" "$(val "$r" PHASE):$(val "$r" BIG_STATE)" "none:revealed"
# Quiet hours: a big moment waits, then plays once the day comes.
hook --es test_p603 "clock:22:30,big:level" > /dev/null; sleep 6
r=$(hook --es test_p603 get); p603 "quiet hours: the big moment waits" "$(val "$r" PHASE):$(val "$r" BIG_STATE):$(val "$r" BIG_BUILDS)" "none:ready:2"
hook --es test_p603 clock:12:00 > /dev/null
st=""; for i in $(seq 1 45); do sleep 2; r=$(hook --es test_p603 get); st=$(val "$r" BIG_STATE); [ "$st" = revealed ] && break; done
p603 "daytime: it plays (build-up, card) and is marked shown" "$st:$(val "$r" BIG_BUILDS)" "revealed:3"
# Remove animations: a still card, no build-up.
for k in animator_duration_scale transition_animation_scale window_animation_scale; do adb shell settings put global $k 0; done
p603_restart
hook --es test_p603 "clock:12:00,big:level" > /dev/null; sleep 4
r=$(hook --es test_p603 get); p603 "Remove animations: a still card, no build-up" "$(val "$r" QUIET_CARDS):$(val "$r" BIG_BUILDS)" "1:0"
hook --es test_p603 clean > /dev/null
r=$(hook --es test_plus_one 1)
p603 "core: +1 after the celebrations" "$(val "$r" PLUS)" "ok"
check p603
echo "P6-03 device checks failed: $p603_fail"
crashes=$((crashes + p603_fail))

fi
