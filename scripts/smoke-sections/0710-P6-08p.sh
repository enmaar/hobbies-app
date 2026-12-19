# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "P6-08p"; then
step "P6-08p museum proof: trophy room, journal, halls, collections and monuments (read-only), Hobbies Test only"
# The proof only reads saved history (or an in-memory demo history); it writes, pays, claims and stores nothing.
# Checks: the screen draws (HD-2D hall frames are counted), every tab opens, the demo history has its "not recorded" rows and a
# monument, 5 000 rows page by 100 without a gap or repeat on the device, the hero file is unchanged after browsing the
# phone's own history, Motion Off stands still, +1 still works. Screenshots go into the log.
p608p_fail=0
p608p() { if [ "$2" = "$3" ]; then echo "P6-08p ok: $1"; else echo "P6-08p FAILED: $1 (got '$2', expected '$3')"; p608p_fail=$((p608p_fail + 1)); fi; }
museum_route() { timeout 60 adb shell am start -W -n $ACT --es open_route museum > /dev/null; sleep "${1:-5}"; }
hook --es test_ui set: > /dev/null
# Diagnostics: earlier runs lost the emulator as soon as this screen redrew continuously. Keep the phone's log and the
# runner's memory while the section runs, and print their tails if the device goes away.
adb logcat -c 2>/dev/null; adb logcat -v time > smoke/p608p-logcat.txt 2>&1 &
p608p_lc=$!
( while sleep 3; do echo "$(date +%T) $(free -m | awk '/Mem:/{print "used=" $3 "M avail=" $7 "M"}') load=$(cut -d' ' -f1 /proc/loadavg) $(ps -C qemu-system-x86_64-headless,qemu-system-x86_64 -o rss= 2>/dev/null | awk '{s+=$1} END {print "qemu_rss=" int(s/1024) "M"}')"; done ) > smoke/p608p-host.txt 2>&1 &
p608p_host=$!
# Diagnostics (Phase 7 full run, shard 7 lost the device on the phone's own history): the app's CPU, threads and drawn
# frames every 5 s, so a runaway redraw or a busy loop shows up in the log if the device goes away.
( while sleep 5; do echo "== $(date +%T) $(timeout 8 adb shell "top -b -n 1 -m 6 2>/dev/null | tail -n 7" | tr -d '\r' | tr '\n' '|') frames=$(timeout 8 adb shell dumpsys gfxinfo "$PKG" 2>/dev/null | tr -d '\r' | awk -F': ' '/Total frames rendered/{print $2}')"; done ) > smoke/p608p-app.txt 2>&1 &
p608p_app=$!
# If the device goes away, say why (phone log, runner memory) and skip the rest of the section.
p608p_alive=1
p608p_lost() {
  echo "P6-08p FAILED: the emulator went away ($1)"; p608p_fail=$((p608p_fail + 1)); p608p_alive=0
  echo "P6-08p: crash, kill and memory lines in the phone log:"
  grep -E "FATAL|AndroidRuntime|Process: com.hobbies|lowmemorykiller|lmkd|Fatal signal|DEBUG   :|OutOfMemory|ANR in|hobbies.tracker.test.*(died|Killing)|EGL_emulation.*hobbies|gralloc|GLConsumer" smoke/p608p-logcat.txt | grep -v "D/BtGatt" | tail -n 60
  echo "P6-08p: last phone log lines:"; tail -n 30 smoke/p608p-logcat.txt
  echo "P6-08p: runner memory and load (every 3 s):"; grep -v "qemu_rss=0M" smoke/p608p-host.txt | tail -n 25
  echo "P6-08p: app CPU and frames (every 5 s, last samples):"; tail -n 40 smoke/p608p-app.txt
  echo "P6-08p: kernel messages:"; sudo dmesg 2>/dev/null | grep -i -E "oom|killed process|out of memory|qemu|segfault|trap" | tail -n 20
}
# p608p_ok <where>: false (and the diagnostics printed once) when the device is gone.
p608p_ok() {
  [ "$p608p_alive" = 1 ] || return 1
  if timeout 15 adb get-state > /dev/null 2>&1; then return 0; fi
  p608p_lost "$1"; return 1
}
r=$(hook --es test_p608p get)
p608p "the Hobbies Test may show the proof" "$(val "$r" ALLOWED)" "true"
# Read-only: the hero file is the same before and after browsing the phone's own history in every tab.
h0=$(adb shell "run-as $PKG sha256sum files/rpg_state.json 2>/dev/null" | tr -d '\r' | cut -d' ' -f1)
# Phase 7 full run (50502307408, shard 7, both tries): the emulator's software GPU went away while drawing the phone's own
# history with every card frame, cover and glow; the same app passed the same section order in a targeted run
# (50511473496) and in the Phase 6 run, so this is the known emulator limit, not an app change. This read-only browse only
# proves "opens, every tab, hero file unchanged", so it draws the tabs without frames, covers and glow, like HALLS below;
# the framed look is still drawn and screenshotted on the demo history.
hook --es test_p608p set:demo=0,still=1,tab=TROPHIES,off=live+frame+aura+cover > /dev/null
museum_route 5
p608p_ok "opening the museum on the phone's own history"
for tb in JOURNAL HALLS COLLECTIONS TROPHIES; do p608p_ok "own history, before tab $tb" || break; hook --es test_p608p set:tab=$tb > /dev/null; sleep 2; done
if p608p_ok "own history, after the tabs"; then
r=$(hook --es test_p608p get)
p608p "the proof opened on the phone's own history" "$(val "$r" SHOWN):$(val "$r" DEMO_SHOWN)" "true:false"
h1=$(adb shell "run-as $PKG sha256sum files/rpg_state.json 2>/dev/null" | tr -d '\r' | cut -d' ' -f1)
p608p "browsing changed nothing in the hero file" "$([ -n "$h0" ] && [ "$h0" = "$h1" ] && echo same || echo "'$h0' -> '$h1'")" "same"
fi
if p608p_ok "before the demo"; then
# Part 1, still: the demo history (in memory only) with the hall held still: counts and a screenshot of every tab.
hook --es test_p608p set:demo=1,rows=400,tab=TROPHIES,filter=all,still=1,off= > /dev/null
sleep 3; echo "P6-08p: app memory after the demo switch: $(adb shell dumpsys meminfo "$PKG" | grep -E 'TOTAL PSS|Native Heap  |Java Heap|Graphics' | tr -s ' ' | tr -d '\r' | tr '\n' '|')"
# Screenshots at the emulator's own small size: its software GPU needs seconds per frame of this screen, and at
# 720x1440 it lost the device in some runs (larger owner screenshots were taken once and kept in the project files).
museum_route 6
b=$(hook --es test_p608p get)
p608p "13 trophies in the demo trophy room" "$(val "$b" TROPHIES)" "13"
p608p "history rows from every source (more than the 400 logs)" "$([ "$(val "$b" ROWS)" -gt 400 ] && echo yes || echo "$(val "$b" ROWS)")" "yes"
p608p "unknown times are shown as not recorded" "$([ "$(val "$b" NOT_RECORDED)" -ge 1 ] && echo yes || echo no)" "yes"
p608p "real and RPG rows both exist" "$([ "$(val "$b" REAL)" -gt 0 ] && [ "$(val "$b" RPG)" -gt 0 ] && echo yes || echo "$(val "$b" REAL)/$(val "$b" RPG)")" "yes"
p608p "at least one monument stands (a complete card set)" "$([ "$(val "$b" MONUMENTS)" -ge 1 ] && echo yes || echo "$(val "$b" MONUMENTS)")" "yes"
adb exec-out screencap -p > smoke/p608p-hall.png; show_png p608p-hall
fi
# The list is moved with a hook that jumps to a row (one frame each), not a finger fling.
if [ "$p608p_alive" = 1 ]; then
hook --es test_p608p set:scroll=3 > /dev/null; sleep 4
adb exec-out screencap -p > smoke/p608p-trophies.png; show_png p608p-trophies
# The emulator's software GPU goes away now and then on a screen full of framed cards (HALLS passed on eca85af and
# 416660f, lost on 78eac81). So HALLS is opened with its card frames, covers and live glow left out and no extra
# gallery screenshot (the owner's phone-size screenshots show the full look); JOURNAL and COLLECTIONS keep their
# still frames and only leave out the live glow.
for tb in HALLS JOURNAL COLLECTIONS; do
  parts=live; [ "$tb" = HALLS ] && parts=live+frame+aura+cover
  hook --es test_p608p set:tab=$tb,scroll=3,off=$parts > /dev/null; museum_route 4
  n=$(echo "$tb" | tr 'A-Z' 'a-z')
  adb exec-out screencap -p > "smoke/p608p-$n.png"; show_png "p608p-$n"
  if ! timeout 15 adb get-state > /dev/null 2>&1; then p608p_lost "screenshots, tab $tb"; break; fi
done
fi
if [ "$p608p_alive" = 1 ]; then
r=$(hook --es test_p608p get)
p608p "the card gallery shows owned cards" "$([ "$(val "$r" CARDS)" -gt 0 ] && echo yes || echo "$(val "$r" CARDS)")" "yes"
hook --es test_p608p set:tab=JOURNAL,filter=all > /dev/null; museum_route 3
p608p "the journal loads its first page of 100" "$(val "$(hook --es test_p608p get)" LOADED)" "100"
# Fewer RPG rows than a page: the RPG filter loads exactly those (a fresh value, not the earlier one).
hook --es test_p608p set:filter=rpg > /dev/null; sleep 2; r=$(hook --es test_p608p get)
p608p "the RPG filter loads all RPG rows ($(val "$r" RPG))" "$(val "$r" LOADED)" "$(val "$r" RPG)"
hook --es test_p608p set:filter=all > /dev/null
# B39-T01: 5 000 rows keyset-paged by 100 on the device.
r=$(hook --es test_p608p page:5000)
p608p "5 000-row history: every row once, in order (${r//$'\n'/ })" "$(val "$r" PAGED_UNIQUE):$(val "$r" PAGED_IN_ORDER)" "true:true"
check p608p-looks
# Part 2, motion (last, so a lost device cannot cost the screenshots). The emulator's software GPU needs seconds per
# frame of this hall and goes away under full motion (runs 7751efe..eca85af), so the "moves at FULL" rule is proven by
# the unit test MuseumProofTest.hallMovesOnlyAtFullOrForcedAndNeverAtMotionOff, the still checks above count drawn
# frames (FRAMES), and the device checks only the cheap half: with force on, Motion Off still holds the hall still.
hook --es test_p608p set:off= > /dev/null
hook --es test_ui set:motion=OFF > /dev/null
# force stays on and still is off: Motion Off must win over force.
hook --es test_p608p set:top=1,still=0,force=1 > /dev/null
museum_route 5
a=$(val "$(hook --es test_p608p get)" FRAMES); sleep 12; b=$(val "$(hook --es test_p608p get)" FRAMES)
p608p "Motion Off: the hall stands still" "$([ -n "$a" ] && [ -n "$b" ] && [ "$b" -le $(( a + 1 )) ] && echo yes || echo "$a -> $b")" "yes"
# Hold still before the owner's motion level comes back (else force would start the motion again).
hook --es test_p608p set:still=1,force=0 > /dev/null
hook --es test_ui set: > /dev/null
hook --es test_p608p set:demo=0 > /dev/null
r=$(hook --es test_plus_one 1)
p608p "core: +1 after the museum" "$(val "$r" PLUS)" "ok"
check p608p
fi
echo "P6-08p: app CPU and frames, last samples:"; tail -n 6 smoke/p608p-app.txt
kill "$p608p_lc" "$p608p_host" "$p608p_app" 2>/dev/null
echo "P6-08p device checks failed: $p608p_fail"
crashes=$((crashes + p608p_fail))

fi
