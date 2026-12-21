#!/usr/bin/env bash
# Phase 8 design input (read-only capture, owner GO 2026-12-20): screenshots, layout dumps, short recordings and
# baseline numbers of ONE Hobbies Test build (the signed Phase 7 build), with the synthetic save only (no real data,
# no credentials, no network accounts). Changes no app code. Used by .github/workflows/p8-capture.yml.
#   bash scripts/p8-capture.sh <apk> <out-dir> <part A|B|C>
#   A = daily screens + settings + lab pages (1080x2400); B = Hero, world, readers, museum, state matrix (720x1600, lighter
#   for the CI software GPU, same 411 dp layout); C = offline/denied/crowded states, baseline numbers, recordings (720x1600).
# Writes <out>/03_screens/*.png (+ *-ui.xml), <out>/04_flows/F*.mp4, <out>/capture_index.csv, <out>/flows.csv,
# <out>/measurements.txt and <out>/missing.txt. Best effort: a step that can't be captured is listed, never retried in a loop.
set -u
APK=$1; OUT=$2; PART=${3:-A}
PKG=com.hobbies.tracker.test
ACT=$PKG/com.hobbies.tracker.MainActivity
S=$OUT/03_screens; F=$OUT/04_flows
mkdir -p "$S" "$F"
IDX=$OUT/capture_index.csv; FLOWS=$OUT/flows.csv; MEAS=$OUT/measurements.txt; MISS=$OUT/missing.txt
echo "id,file,area,state,display,how" > "$IDX"
echo "id,journey,file,seconds,taps,scrolls,notes" > "$FLOWS"
: > "$MEAS"; : > "$MISS"
AREA=daily; STATE=default; DISPLAY=normal
log() { echo "[p8 $(date -u +%H:%M:%S)] $*"; }
miss() { echo "$*" >> "$MISS"; log "MISSING $*"; }

dump() {
  local x="" t a
  for a in 1 2 3 4; do
    for t in 1 2 3; do
      adb shell rm -f /sdcard/ui.xml
      timeout 30 adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1
      x=$(adb shell cat /sdcard/ui.xml 2>/dev/null)
      echo "$x" | grep -q "<hierarchy" && break
      sleep 2
    done
    sys_anr_clear "$x" || break
  done
  echo "$x"
}
# 2026-12-20 (capture run 13): a "Pixel Launcher isn't responding" dialog covered every H2 picture. Like smoke.sh's
# sys_anr_clear: tap Wait (then Close app) on a System UI / launcher dialog only, and dump again. A dialog of the app
# itself is never dismissed (it stays in the picture and in missing.txt).
sys_anr_clear() {
  local who b btn=Wait
  who=$(echo "$1" | grep -o 'text="[^"]* isn\(&apos;\|'"'"'\)t responding"' | head -1 | sed 's/^text="//; s/ isn.*//')
  case "$who" in "System UI"|*Launcher*) ;; "") return 1 ;; *) miss "\"$who isn't responding\" dialog on screen"; return 1 ;; esac
  ANR_SEEN=$((${ANR_SEEN:-0} + 1)); [ "$ANR_SEEN" -gt 1 ] && btn="Close app"
  b=$(echo "$1" | grep -o "text=\"$btn\"[^>]*bounds=\"[^\"]*\"" | head -1 | grep -o 'bounds="[^"]*"' | grep -o '[0-9]\+' | tr '\n' ' ')
  [ -z "$b" ] && return 1
  set -- $b
  adb shell input tap $(( ($1 + $3) / 2 )) $(( ($2 + $4) / 2 )) >&2
  log "dismissed \"$who isn't responding\" with $btn (system dialog, not the app; seen $ANR_SEEN times)" >&2
  sleep 3
  return 0
}
# B1b round 2: the launcher's "isn't responding" window is not always in the app's layout dump (R3-empty-home on 1302
# showed it only in the picture). Ask the window manager instead; when it lists that dialog, close system dialogs
# (shell may) and, if it stays, press Back once (cancel = Wait on that dialog). Only when the window is really there.
anr_focus() { adb shell dumpsys window 2>/dev/null | grep -E 'mCurrentFocus=.*(Application Not Responding|isn.t responding)' | head -1; }
anr_window() { [ -n "$(anr_focus)" ]; }
anr_window_clear() {
  local f; f=$(anr_focus); [ -z "$f" ] && return 0
  # Review A1: the app's own "isn't responding" is evidence, never dismissed.
  case "$f" in *"$PKG"*|*"Hobbies"*) miss "the app's own \"isn't responding\" dialog on screen"; return 1 ;; esac
  adb shell am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS > /dev/null 2>&1; sleep 2
  [ -n "$(anr_focus)" ] && { adb shell input keyevent KEYCODE_BACK; sleep 2; }
  log "closed a focused system \"isn't responding\" window before a picture"
  [ -z "$(anr_focus)" ]
}
# Review B2: which dock label shows right now (Hobbies Test logs it; the label is hidden from accessibility).
dock_named() { adb logcat -d -s P8Dock:I 2>/dev/null | grep -o 'named=[a-z]*' | tail -1 | cut -d= -f2; }
expect_named() { local n; n=$(dock_named); [ "$n" = "$2" ] && log "$1: dock named=$n (as expected)" || miss "$1: dock label named=${n:-unknown}, expected $2"; }
# shot <id> <how>: screenshot + layout dump + one index row.
alive() { [ "$(timeout 10 adb get-state 2>/dev/null)" = device ]; }
shot() {
  alive || { miss "emulator lost before $1: part $PART stops here"; finish; exit 0; }
  dump > /dev/null   # clears a system "isn't responding" dialog before the picture is taken
  anr_window_clear
  adb exec-out screencap -p > "$S/$1.png"
  dump > "$S/$1-ui.xml"
  anr_window && { anr_window_clear; adb exec-out screencap -p > "$S/$1.png"; dump > "$S/$1-ui.xml"; anr_window && miss "$1: a system dialog was on screen"; }
  # Round 3 (F12): a system dialog that appeared during the picture is cleared and the picture taken once more.
  if grep -q "isn't responding\|isn&apos;t responding" "$S/$1-ui.xml"; then
    dump > /dev/null; sleep 2; adb exec-out screencap -p > "$S/$1.png"; dump > "$S/$1-ui.xml"
    grep -q "isn't responding\|isn&apos;t responding" "$S/$1-ui.xml" && miss "$1: a system dialog was on screen"
  fi
  echo "$1,03_screens/$1.png,$AREA,$STATE,$DISPLAY,\"${2:-}\"" >> "$IDX"
  log "shot $1"
}
open_route() { timeout 60 adb shell am start -W -n $ACT --es open_route "$1" > /dev/null; sleep "${2:-5}"; }
open_item() { timeout 60 adb shell am start -W -n $ACT --el open_item "$1" > /dev/null; sleep "${2:-5}"; }
# B1a: a cold start opens the start tab (Home); if anything else is showing (open_route can't ask for Home), tap the
# Home tab and say so in missing.txt when even that fails, so no picture is filed under the wrong screen.
home() {
  adb shell am force-stop $PKG; timeout 60 adb shell am start -W -n $ACT > /dev/null; sleep 6
  dump | grep -q 'text="Today"' && return 0
  tap_any "Home"; sleep 2; dump | grep -q 'text="Today"' || miss "Home did not open (state $STATE, display $DISPLAY)"
}
H() { adb shell wm size | grep -o '[0-9]*x[0-9]*' | tail -1 | cut -dx -f2; }
W() { adb shell wm size | grep -o '[0-9]*x[0-9]*' | tail -1 | cut -dx -f1; }
swipe_up() { local h w; h=$(H); w=$(W); adb shell input swipe $((w * 97 / 100)) $((h * 3 / 4)) $((w * 97 / 100)) $((h / 4)) 400; sleep 2; }
swipe_down() { local h w; h=$(H); w=$(W); adb shell input swipe $((w * 97 / 100)) $((h / 4)) $((w * 97 / 100)) $((h * 3 / 4)) 400; sleep 2; }
# pages <id> <max> <how>: top, middle and bottom of a long screen, one shot per screen height until it stops moving.
pages() {
  local name=$1 max=${2:-6} prev="" cur i
  for i in $(seq 1 "$max"); do
    shot "$name-p$i" "${3:-} (page $i)"
    cur=$(md5sum < "$S/$name-p$i.png")
    if [ "$cur" = "$prev" ]; then rm -f "$S/$name-p$i.png" "$S/$name-p$i-ui.xml"; sed -i "/^$name-p$i,/d" "$IDX"; break; fi
    prev=$cur
    swipe_up
  done
}
# tap_any <text-or-description prefix>: taps the first node whose text or spoken label starts with it.
# tap_exact <label>: like tap_any, but the whole text/label must match (B1a: "Save" also starts "Save-Point Warden").
tap_exact() {
  local x b
  for attempt in 1 2 3; do
    x=$(dump)
    b=$(echo "$x" | grep -oE "(text|content-desc)=\"${1//&/&amp;}\"[^>]*bounds=\"[^\"]*\"" | head -1 | grep -o 'bounds="[^"]*"' | grep -o '[0-9]\+' | tr '\n' ' ')
    if [ -n "$b" ]; then set -- "$1" $b; LAST_TAP_MS=$(date +%s%3N); adb shell input tap $(( ($2 + $4) / 2 )) $(( ($3 + $5) / 2 )); sleep 2; return 0; fi
    sleep 1
  done
  return 1
}
tap_any() {
  local x b
  for attempt in 1 2 3; do
    x=$(dump)
    b=$(echo "$x" | grep -oE "(text|content-desc)=\"${1//&/&amp;}[^\"]*\"[^>]*bounds=\"[^\"]*\"" | head -1 | grep -o 'bounds="[^"]*"' | grep -o '[0-9]\+' | tr '\n' ' ')
    if [ -n "$b" ]; then set -- "$1" $b; LAST_TAP_MS=$(date +%s%3N); adb shell input tap $(( ($2 + $4) / 2 )) $(( ($3 + $5) / 2 )); sleep 2; return 0; fi
    sleep 1
  done
  return 1
}
hook() {
  adb shell "run-as $PKG rm -f files/test_hook_result.txt"
  timeout 20 adb shell am start -n $ACT > /dev/null; sleep 2
  timeout 20 adb shell am broadcast -n $PKG/com.hobbies.tracker.backup.TestHookReceiver "$@" > /dev/null
  for i in $(seq 1 30); do r=$(adb shell "run-as $PKG cat files/test_hook_result.txt 2>/dev/null" | tr -d '\r'); [ -n "$r" ] && { echo "$r"; return; }; sleep 2; done
}
# display <name> <dp-width> <font scale>: the size in px is per part; density is worked out so the width is <dp-width> dp.
display() {
  DISPLAY=$1; local d=$(( PXW * 160 / $2 )); adb shell wm size ${PXW}x${PXH}; adb shell wm density "$d"; adb shell settings put system font_scale "$3"; sleep 3
}
case $PART in A|H*) PXW=1080; PXH=2400 ;; *) PXW=720; PXH=1600 ;; esac
finish() {
  adb shell settings put system show_touches 0 2>/dev/null
  adb shell am broadcast -a com.android.systemui.demo -e command exit > /dev/null 2>&1
  echo "Crash check:"; adb logcat -d 2>/dev/null | grep -E "FATAL EXCEPTION" -A12 | head -40
  log "done part $PART: $(ls "$S" | grep -c png) screenshots, $(ls "$F" | grep -c mp4) recordings, $(wc -l < "$MISS") missing"
}
# Recordings: screenrecord in the background, touches shown (Android's own developer option).
REC_PID=""; REC_T0=0; REC_TAPS=0; REC_SCROLLS=0
rec_start() { adb shell rm -f /sdcard/rec.mp4; adb shell screenrecord --time-limit 60 --bit-rate 4000000 /sdcard/rec.mp4 & REC_PID=$!; REC_T0=$(date +%s); REC_T0MS=$(date +%s%3N); REC_TAPS=0; REC_SCROLLS=0; sleep 1; }
tap() { REC_TAPS=$((REC_TAPS + 1)); "$@"; }
scroll() { REC_SCROLLS=$((REC_SCROLLS + 1)); "$@"; }
rec_stop() {   # rec_stop <id> <journey> <notes>
  sleep 1; adb shell pkill -INT screenrecord 2>/dev/null; wait "$REC_PID" 2>/dev/null; sleep 2
  local secs=$(( $(date +%s) - REC_T0 ))
  adb pull /sdcard/rec.mp4 "$F/$1.mp4" > /dev/null 2>&1 || { miss "recording $1"; return; }
  [ -s "$F/$1.mp4" ] || { miss "recording $1 (empty)"; rm -f "$F/$1.mp4"; return; }
  echo "$1,\"$2\",04_flows/$1.mp4,$secs,$REC_TAPS,$REC_SCROLLS,\"$3\"" >> "$FLOWS"
  log "recorded $1 (${secs}s)"
}

# B1a round 2 (F12): timestamped marks inside a recording (ms after the recording started), checked against the video.
MARKS=$OUT/flow_marks.csv; [ -f "$MARKS" ] || echo "flow,ms,event" > "$MARKS"
REC_ID=""; REC_T0MS=0
mark() { echo "$REC_ID,$(( $(date +%s%3N) - REC_T0MS )),\"$1\"" >> "$MARKS"; }
rec_begin() { REC_ID=$1; rec_start; mark "recording started (screenrecord launched 1 s earlier)"; }
# A tap's mark uses the moment the tap was sent (LAST_TAP_MS), not the time after the helper's own wait.
markt() { echo "$REC_ID,$(( ${LAST_TAP_MS:-$(date +%s%3N)} - REC_T0MS )),\"$1\"" >> "$MARKS"; }
# tap_not <prefix> <skip>: the first node starting with <prefix> whose text/label does not contain <skip>.
tap_not() {
  local x b
  x=$(dump)
  b=$(echo "$x" | grep -oE "(text|content-desc)=\"${1}[^\"]*\"[^>]*bounds=\"[^\"]*\"" | grep -v "$2" | head -1 | grep -o 'bounds="[^"]*"' | grep -o '[0-9]\+' | tr '\n' ' ')
  [ -z "$b" ] && return 1
  set -- $b; LAST_TAP_MS=$(date +%s%3N); adb shell input tap $(( ($1 + $3) / 2 )) $(( ($2 + $4) / 2 )); sleep 2
}
FRAC='[0-9]* of [0-9]* moments'
# Round 3 (F12): tap_safe <exact text or spoken label>: the node with exactly this text or label; swipe until its 48 dp clickable row is fully
# between the status bar and the dock/navigation (both measured from the dump), then tap its centre. 1 = not found.
tap_safe() {
  local i x b top bot lim
  for i in 1 2 3 4 5 6; do
    x=$(dump)
    b=$(echo "$x" | grep -oE "(text|content-desc)=\"${1}\"[^>]*bounds=\"[^\"]*\"" | head -1 | grep -o 'bounds="[^"]*"' | grep -o '[0-9]\+' | tr '\n' ' ')
    lim=$(echo "$x" | grep -oE '(content-desc="Continue bar options"|content-desc="Session running[^"]*"|text="Home")[^>]*bounds="[^"]*"' | grep -o 'bounds="\[[0-9]*,[0-9]*\]' | grep -o '[0-9]*\]$' | tr -d ']' | sort -n | head -1)
    if [ -n "$b" ]; then
      set -- "$1" $b; top=$(( $3 - 60 )); bot=$(( $5 + 60 ))
      # B1b: a target inside the dock itself (the resting +1 and timer) is always in reach: tap it as it is.
      if [ -n "$lim" ] && [ "$3" -ge $(( lim - 160 )) ] && [ "$5" -gt "$lim" ]; then LAST_TAP_MS=$(date +%s%3N); adb shell input tap $(( ($2 + $4) / 2 )) $(( ($3 + $5) / 2 )); sleep 2; return 0; fi
      # B1b round 2 (capture run 37): the last row can't scroll higher, so a target fully above the dock (10 px clear) is
      # tapped as it is instead of scrolling forever.
      if [ "$top" -gt 150 ] && { [ "$bot" -lt "$(( ${lim:-2000} - 100 ))" ] || [ "$5" -lt "$(( ${lim:-2000} - 10 ))" ]; }; then LAST_TAP_MS=$(date +%s%3N); adb shell input tap $(( ($2 + $4) / 2 )) $(( ($3 + $5) / 2 )); sleep 2; return 0; fi
      [ "$top" -le 150 ] && swipe_down_small || swipe_up_small
    else swipe_up_small; fi
  done
  return 1
}
# B1b round 2: scroll Home slowly until the focus title (the first "P8 Sanctuary manga" text) ends just under the
# status bar; 1 = found and scrolled. Slow swipe = no fling; the touch slop (8 dp) is added to the distance.
title_under_shade() {   # [dp below the status bar the title's bottom should end at; default -2 = fully under it]
  local b top bot dpi sb slop dist y0 off=${1:--2}
  b=$(dump | grep -oE 'text="P8 Sanctuary manga"[^>]*bounds="[^"]*"' | head -1 | grep -o '[0-9]\+' | tail -4 | tr '\n' ' ')
  [ -z "$b" ] && return 1
  set -- $b; bot=$4
  dpi=$(adb shell wm density | grep -o '[0-9]\+' | tail -1); sb=$(( 24 * dpi / 160 )); slop=$(( 8 * dpi / 160 ))
  # Start inside the list (72% of the height), never on the dock or the tabs (capture run 31 started on the dock).
  dist=$(( bot - sb - off * dpi / 160 + slop )); y0=$(( $(H) * 72 / 100 ))
  [ "$dist" -le 0 ] && return 1
  adb shell input swipe $(( $(W) * 97 / 100 )) $y0 $(( $(W) * 97 / 100 )) $(( y0 - dist )) 2500; sleep 3
  return 0
}
# Scroll Home until a text is on screen (at most 10 swipes; 2.0 text needs more); 1 = never seen.
to_text() { local i; for i in 1 2 3 4 5 6 7 8 9 10; do dump | grep -qF "text=\"$1\"" && { swipe_small_if_low "$1"; return 0; }; swipe_up_small; done; return 1; }
swipe_small_if_low() { local b; b=$(dump | grep -oE "text=\"$1\"[^>]*bounds=\"[^\"]*\"" | head -1 | grep -o '[0-9]\+' | tail -1); [ -n "$b" ] && [ "$b" -gt $(( $(H) * 62 / 100 )) ] && swipe_up_small; return 0; }
swipe_up_small() { local h w; h=$(H); w=$(W); adb shell input swipe $((w * 97 / 100)) $((h * 6 / 10)) $((w * 97 / 100)) $((h * 4 / 10)) 500; sleep 2; }
swipe_down_small() { local h w; h=$(H); w=$(W); adb shell input swipe $((w * 97 / 100)) $((h * 4 / 10)) $((w * 97 / 100)) $((h * 6 / 10)) 500; sleep 2; }
fp() { hook --es test_fingerprint 1 | tr -d '\r' | grep -E '^FINGERPRINT=' | head -1; }
# same_fp <label> <before> <after>: the save is unchanged; an empty fingerprint (hook timed out) is a miss, never a pass.
# B2a: tap "Undo" using the bounds in a shot's saved ui dump (no new dump: the lane lasts ~10 s and dumps are slow).
tap_from_xml() { local n; n=$(grep -o "text=\"$2\"[^>]*bounds=\"\[[0-9]*,[0-9]*\]\[[0-9]*,[0-9]*\]\"" "$1" 2>/dev/null | head -1 | grep -o '[0-9][0-9]*' | tail -4 | tr '\n' ' ')
  set -- $n; [ $# -eq 4 ] || return 1; adb shell input tap $(( ($1 + $3) / 2 )) $(( ($2 + $4) / 2 )); }
same_fp() { if [ -z "$2" ] || [ -z "$3" ]; then miss "$1: fingerprint missing"; elif [ "$2" = "$3" ]; then log "$1: no write ($3)"; else miss "$1: the save changed ($2 -> $3)"; fi
  echo "$1,fingerprint_before,$2" >> "$MEAS"; echo "$1,fingerprint_after,$3" >> "$MEAS"; }
# Round 2 review: never leave a session running into the next pictures (Save only if the dock shows it).
stop_timer() { dump | grep -q 'text="Save"' && { tap_exact "Save" || miss "R2: a timer could not be saved"; }; return 0; }
end_of_home() { local i; for i in 1 2 3 4 5 6; do swipe_up; done; }

# ---------------------------------------------------------------- setup
adb shell pm uninstall $PKG > /dev/null 2>&1
adb install -r "$APK" || { echo "install failed"; exit 1; }
adb shell pm grant $PKG android.permission.POST_NOTIFICATIONS 2>/dev/null
adb shell settings put global sysui_demo_allowed 1
adb shell am broadcast -a com.android.systemui.demo -e command enter > /dev/null
adb shell am broadcast -a com.android.systemui.demo -e command clock -e hhmm 1930 > /dev/null
adb shell am broadcast -a com.android.systemui.demo -e command battery -e level 80 -e plugged false > /dev/null
adb shell am broadcast -a com.android.systemui.demo -e command notifications -e visible false > /dev/null
display normal 411 1.0
echo "device: $(adb shell getprop ro.product.model | tr -d '\r'), Android $(adb shell getprop ro.build.version.release | tr -d '\r'), $(adb shell wm size | tail -1 | tr -d '\r'), $(adb shell wm density | tail -1 | tr -d '\r')" >> "$MEAS"
echo "apk_bytes=$(stat -c %s "$APK")" >> "$MEAS"

# ---------------------------------------------------------------- 1. empty app (first start, no titles, no hero)
if [ "$PART" = A ]; then
AREA=daily; STATE=empty
home; shot S-empty-home "first start, no titles"
open_route library; shot S-empty-library "first start"
open_route hero 6; shot S-empty-hero "first start, no hero (class picker entry)"
open_route stats; shot S-empty-stats "first start"
fi

# Round 3 (F12): an empty Home (no titles yet) on the after build too.
if [ "$PART" = H2 ]; then AREA=home; STATE=empty; home; shot R3-empty-home "first start: no titles and no hero, so no eligible boss and no boss slot (after build)"; fi
# ---------------------------------------------------------------- 2. synthetic save + the owner's class (Knight)
adb push test-fixtures/synthetic-save-v3.json /data/local/tmp/p8.json > /dev/null
adb shell "run-as $PKG sh -c 'mkdir -p files && cp /data/local/tmp/p8.json files/p8.json'"
log "restore: $(hook --es test_restore_file p8.json | tr '\n' ' ' | head -c 300)"
log "hero: $(hook --es test_create_hero KNIGHT | tr '\n' ' ' | head -c 200)"
log "kobo on: $(hook --es test_p403 on | tr '\n' ' ' | head -c 200)"
sleep 4

# ---------------------------------------------------------------- H. Home-only before/after set (B1a; part H1 = before, H2 = after)
# The same synthetic save, clock and order for both builds, so the pictures compare like for like.
if [ "${PART#H}" != "$PART" ]; then
AREA=home; STATE=default
home; shot H-home "Home 411 dp, text 1.0"; swipe_up; shot H-home-p2 "Home scrolled"
home; if tap_any "Up next"; then shot H-upnext-tap "tap on the Up next line"; adb shell input keyevent BACK; sleep 2; shot H-upnext-back "Back after the Up next tap"; else miss "Up next line on Home"; fi
home; if tap_any "Start a session timer"; then sleep 3; shot H-timer "session running on the focus title"; tap_exact "Save" || tap_any "Stop the session timer" || true; sleep 2; else miss "timer start on Home"; fi
home; if tap_any "More for"; then if tap_any "Start a session timer"; then sleep 3; home; shot H-timer-other "session running for another title (top pick kept)"; tap_exact "Save" || true; sleep 2; else adb shell input keyevent BACK; miss "row menu timer"; fi; else miss "row menu"; fi
hook --es test_bar "set:onHome=false" > /dev/null; home; shot H-dock-off "Continue bar off on Home"; hook --es test_bar "set:onHome=true" > /dev/null
hook --es test_ui "set:density=COMPACT" > /dev/null; home; shot H-compact "density Compact"
hook --es test_ui "set:density=LARGE" > /dev/null; home; shot H-large "density Large"
hook --es test_ui "set:density=NORMAL" > /dev/null
display w360 360 1.0; home; shot H-360 "360 dp"
display t130 411 1.3; home; shot H-t130 "411 dp, text 1.3"
display t200 411 2.0; home; shot H-t200 "411 dp, text 2.0"
display w360t200 360 2.0; home; shot H-360t200 "360 dp, text 2.0"
display normal 411 1.0
# B1a Sanctuary (D788), after build only: the bundled Ink Wyrm on Home through a real fight (test_p8home), the
# details under the fraction, the boss view from the strip, 360 dp + 2x text and landscape. The before build has no
# such hook, so these exist on the "after" side only (said so in the index).
if [ "$PART" = H2 ]; then
  log "wyrm: $(hook --es test_p8home wyrm | tr '\n' ' ' | head -c 120)"
  home; shot H-wyrm "Home with an Ink Wyrm fight (made-up manga, real +1)"
  home; if tap_any "1 of" || tap_any "0 of" || tap_any "2 of"; then shot H-today-details "today's details opened from the fraction"; else miss "fraction tap"; fi
  home; if tap_any "Boss Ink Wyrm"; then sleep 2; shot H-wyrm-view "boss view opened from the strip"; adb shell input keyevent BACK; sleep 1; else miss "boss strip tap"; fi
  # Motion (original speed, touches shown): today's details open/close, then the boss strip -> boss view -> Back.
  home; rec_start; { tap_any "1 of" || tap_any "0 of" || tap_any "2 of"; }; sleep 3; { tap_any "1 of" || tap_any "0 of" || tap_any "2 of"; }; sleep 2
  tap_any "Boss Ink Wyrm"; sleep 4; adb shell input keyevent BACK; sleep 3; rec_stop F-B1a "Home: fraction -> details -> close; boss strip -> boss view -> Back" "made-up manga with an Ink Wyrm fight"
  display w360t200 360 2.0; home; shot H-wyrm-360t200 "Ink Wyrm, 360 dp, text 2.0"
  # Round 3 (F03): the same fight at 1.3x and 2x text on 411 dp (long made-up title on the focus card).
  display t130 411 1.3; home; shot R3-wyrm-t130 "Ink Wyrm, 411 dp, text 1.3"
  display t200 411 2.0; home; shot R3-wyrm-t200 "Ink Wyrm, 411 dp, text 2.0"
  display normal 411 1.0
  adb shell settings put system accelerometer_rotation 0; adb shell settings put system user_rotation 1; sleep 3
  home; shot H-land "landscape (no window)"; adb shell settings put system user_rotation 0; sleep 3
  # ---- B1a round 2 (Art Director F01-F12): the focused evidence list, after build only.
  STATE=r2
  home; end_of_home; shot R2-home-end "Home 411 dp scrolled to its last action"
  home; if tap_any "What now"; then shot R2-whatnow "What now sheet"; adb shell input keyevent BACK; sleep 2; shot R2-whatnow-closed "What now dismissed"; else miss "R2: What now"; fi
  # A timer on another title than the top pick, then today's details open and closed with it running (F08, F09).
  home; if tap_any "More for"; then if tap_any "Start a session timer"; then sleep 3; home; shot R2-timer-other "timer on another title (dock names it)"
      tap_any "$FRAC" && shot R2-today-open-timer "Today open with a running timer (window folded)" || miss "R2: fraction with timer"
      tap_any "$FRAC" && shot R2-today-closed-timer "Today closed again, timer running" || true
      display w360 360 1.0; home; shot R2-360-timer-other "360 dp, timer on another title"
      tap_any "$FRAC" && shot R2-360-today-open-timer "360 dp, Today open with timer" || miss "R2: 360 fraction with timer"
      tap_any "$FRAC" && shot R3-360-today-closed-timer "360 dp, Today closed again, timer on another title" || miss "R3: 360 close Today"
      display normal 411 1.0; home; tap_exact "Save" || true; sleep 2
    else adb shell input keyevent BACK; miss "R2: row menu timer"; fi; else miss "R2: row menu"; fi
  home; if tap_any "Start a session timer"; then sleep 3; shot R2-timer-focus "timer on the focus title"
      display w360 360 1.0; home; shot R2-360-timer-focus "360 dp, timer on the focus title"
      tap_any "$FRAC" && shot R3-360-focus-today-open "360 dp, Today open, timer on the focus title" || miss "R3: 360 Today with focus timer"
      tap_any "$FRAC" && shot R3-360-focus-today-closed "360 dp, Today closed, timer on the focus title" || true
      display normal 411 1.0; home; tap_exact "Save" || true; sleep 2
    else miss "R2: focus timer"; fi
  display w360 360 1.0; home; shot R2-360 "360 dp, no timer"; display normal 411 1.0
  # A second real boss identity (Paper Oni: no bundled art yet = the title's cover with the damage tint, F11).
  log "oni: $(hook --es test_p8home oni | tr '\n' ' ' | head -c 120)"
  home; shot R2-oni "Paper Oni fight on Home (no art: cover fallback)"
  home; if tap_any "Boss Paper Oni"; then sleep 2; shot R2-oni-view "Paper Oni boss view"; adb shell input keyevent BACK; sleep 1; else miss "R2: oni strip"; fi
  # Recording R7: identity switch Wyrm -> Oni -> Wyrm through the strip (F07: never the wrong picture).
  log "wyrm again: $(hook --es test_p8home wyrm | tr '\n' ' ' | head -c 60)"
  home; rec_begin R7-identities; mark "Home, Ink Wyrm strip"
  if tap_any "Boss Ink Wyrm"; then markt "tap Ink Wyrm strip"; sleep 3; LAST_TAP_MS=$(date +%s%3N); adb shell input keyevent BACK; markt "Back"; else mark "MISSED: Boss Ink Wyrm"; fi; sleep 2
  hook --es test_p8home oni > /dev/null; mark "Paper Oni becomes the quick pick (test hook)"; sleep 3
  if tap_any "Boss Paper Oni"; then markt "tap Paper Oni strip"; sleep 3; LAST_TAP_MS=$(date +%s%3N); adb shell input keyevent BACK; markt "Back"; else mark "MISSED: Boss Paper Oni"; fi; sleep 2
  hook --es test_p8home wyrm > /dev/null; mark "Ink Wyrm is the quick pick again (test hook)"; sleep 3
  if tap_any "Boss Ink Wyrm"; then markt "tap Ink Wyrm strip"; sleep 3; LAST_TAP_MS=$(date +%s%3N); adb shell input keyevent BACK; markt "Back"; else mark "MISSED: Boss Ink Wyrm"; fi; sleep 2
  rec_stop R7-identities "Boss identity switch: Ink Wyrm -> Paper Oni -> Ink Wyrm, each opened from the strip" "test hook switches the quick pick between two made-up manga"
  # Recording R2: Today open/close with a timer, then the boss view cold (first open after start) and warm.
  home; tap_any "Start a session timer" || true; sleep 2
  adb shell am force-stop $PKG; timeout 60 adb shell am start -W -n $ACT > /dev/null; sleep 5
  rec_begin R2-today-boss; mark "Home after a cold start, timer running"
  tap_any "$FRAC" && markt "tap fraction: Today open"; sleep 3; tap_any "$FRAC" && markt "tap fraction: Today closed"; sleep 2
  if tap_any "Boss Ink Wyrm"; then markt "tap strip: boss view (cold, first open)"; sleep 4; LAST_TAP_MS=$(date +%s%3N); adb shell input keyevent BACK; markt "Back"; else mark "MISSED: Boss Ink Wyrm"; fi; sleep 2
  if tap_any "Boss Ink Wyrm"; then markt "tap strip: boss view (warm, second open)"; sleep 4; LAST_TAP_MS=$(date +%s%3N); adb shell input keyevent BACK; markt "Back"; else mark "MISSED: Boss Ink Wyrm"; fi; sleep 2
  if tap_any "Boss Ink Wyrm"; then markt "tap strip: boss view (third open)"; sleep 3; LAST_TAP_MS=$(date +%s%3N); adb shell input keyevent BACK; markt "Back"; else mark "MISSED: Boss Ink Wyrm"; fi; sleep 2
  rec_stop R2-today-boss "Today open/close with timer, then boss view cold, warm, repeat -> Back" "timer on the focus title"
  # Recording R5: timer Save.
  rec_begin R5-timer-save; mark "Home, timer running"; sleep 2; tap_exact "Save" && markt "tap Save"; sleep 4
  rec_stop R5-timer-save "Timer Save from the dock" "timer started before the recording"
  stop_timer
  # Round 3 (F12): R1 again, on the exact secondary car "Up next" (scrolled into the safe area first). Back is pressed
  # only after the dump proves the car queue is open (both car titles on screen); no log may be written by the trip.
  home; F0=$(fp); rec_begin R3-car-queue; mark "Home top"
  if tap_safe "Up next · Test Audiobook: Second Journey"; then markt "tap car Up next · Second Journey"; sleep 3
    Q=$(dump); if echo "$Q" | grep -q 'Now &amp; up next\|Now & up next' && echo "$Q" | grep -q "The Long Road" && echo "$Q" | grep -q "Second Journey" && ! echo "$Q" | grep -q 'text="Up next · Test Audiobook'; then mark "car queue open: Now & up next, The Long Road + Second Journey"; shot R3-car-queue "car queue opened from Home's Up next line"
      LAST_TAP_MS=$(date +%s%3N); adb shell input keyevent BACK; markt "Back"; sleep 2; shot R3-car-queue-back "Back: Home again"
    else mark "WRONG DESTINATION: car queue not found"; miss "R3: car Up next did not open the car queue"; fi
  else mark "MISSED: car Up next"; miss "R3: car Up next not found in the safe area"; fi; sleep 1
  rec_stop R3-car-queue "Home -> car Up next (Second Journey) -> car queue -> Back" "exact target, inside the safe viewport"
  F1=$(fp); same_fp R3-car-queue "$F0" "$F1"
  home; F0=$(fp); rec_begin R3-empty-add; mark "Home top"
  if tap_safe "Add next"; then markt "tap Add next (empty Up next)"; sleep 3
    if dump | grep -q 'text="Add next"\|text="Today"'; then mark "WRONG DESTINATION: still on Home"; miss "R3: Add next did not leave Home"
    else shot R3-add-next "empty Add next: the add screen for this moment"; LAST_TAP_MS=$(date +%s%3N); adb shell input keyevent BACK; markt "Back (cancel, nothing added)"; sleep 2; fi
  else mark "MISSED: Add next"; miss "R3: Add next not found in the safe area"; fi
  rec_stop R3-empty-add "Home -> Add next -> add screen -> Back (cancel)" "moment without Up next"
  F1=$(fp); same_fp R3-empty-add "$F0" "$F1"
  # Recording R3: a real +1 on the Wyrm's own title -> HP -> Undo.
  log "wyrm for +1/Undo: $(hook --es test_p8home wyrm | tr '\n' ' ' | head -c 60)"
  home; F0=$(fp); rec_begin R3-plus-undo; mark "Home, Ink Wyrm strip with HP"
  # Each snackbar undoes one step and a new one replaces it, so the pairs are +1 -> Undo, twice.
  tap_safe "Add 1 chapter to P8 Sanctuary manga" && markt "tap +1 (1)" || mark "MISSED: +1 (1)"; sleep 3; tap_any "Undo" && markt "tap Undo (1)" || mark "MISSED: Undo (1)"; sleep 3
  tap_safe "Add 1 chapter to P8 Sanctuary manga" && markt "tap +1 (2)" || mark "MISSED: +1 (2)"; sleep 3; tap_any "Undo" && markt "tap Undo (2)" || mark "MISSED: Undo (2)"; sleep 3
  rec_stop R3-plus-undo "Real +1 -> Undo, twice, on the boss's own title (F13: current and next change together)" "made-up manga"
  # B2a: the strip's own log of each confirmed hit (Hobbies Test only): what it saw and whether it played.
  adb logcat -d -s P8Hit:I | grep -o 'hit=.*' | tail -4 | sed 's/^/B2a,strip_log,/' | tr -d '\r' >> "$MEAS"
  F1=$(fp); same_fp R3-plus-undo "$F0" "$F1"
  # Round 3 (F12): a boss whose title has no known length (an RPG): truthful words, no bar. Undone afterwards.
  home; F0=$(fp); if tap_safe "Add 1 hour to Test RPG: Crystal Saga"; then sleep 3
      if dump | grep -q 'Test RPG: Crystal Saga · '; then shot R3-unknown-length-boss "after +1 on an RPG with no known length: its boss on Home"; else miss "R3: the Home boss did not switch to the Crystal Saga fight"; fi
      tap_any "Undo" || miss "R3: undo after RPG +1"; sleep 2
    else miss "R3: +1 on Test RPG: Crystal Saga"; fi
  F1=$(fp); same_fp R3-unknown-length-undo "$F0" "$F1"
  # Recording R4: +1 on an unrelated title (the strip must not change or claim the hit).
  home; rec_begin R4-plus-other; mark "Home"
  tap_not "Add 1" "P8 Sanctuary" && markt "tap +1 on another title"; sleep 3; tap_any "Undo" && markt "tap Undo"; sleep 3
  rec_stop R4-plus-other "+1 on another title (audiobook) then Undo: the eligible-boss rule may switch the Home boss (seen: Minotaur -> Gryphon -> Minotaur)" "boss switching is the existing rule; B2a must attribute damage only to the affected fight"
  # B2a (D792): stills of the feedback lane (two lines: what was saved, the boss's HP change) and of Undo; then the still
  # versions: app Motion Off (lane only, the strip changes in place) and bedtime (test clock 23:30, "Saved. Goodnight.").
  log "wyrm for B2a: $(hook --es test_p8home wyrm | tr '\n' ' ' | head -c 60)"
  home; F0=$(fp); P0=$(hook --es test_fingerprint 1 | tr -d '\r')
  if tap_safe "Add 1 chapter to P8 Sanctuary manga"; then sleep 1.2; shot B2a-lane "after +1 on the Wyrm's own title: lane = what was saved + Ink Wyrm HP lost, Undo beside it"
    { tap_from_xml "$S/B2a-lane-ui.xml" Undo || tap_any "Undo"; } && { sleep 1.5; shot B2a-undone "after Undo: progress and HP back, no reverse hit"; } || miss "B2a: Undo"
    if grep -q 'HP · Ink Wyrm' "$S/B2a-lane-ui.xml"; then echo "B2a,lane_hp_line,yes" >> "$MEAS"; else miss "B2a: lane has no Ink Wyrm HP line"; fi
  else miss "B2a: +1 on the Wyrm title"; fi
  F1=$(fp); echo "F17,B2a-lane-undo_fingerprint,$F0 -> $F1" >> "$MEAS"
  # F17 (AD closeout): which saved parts and hero fields differ after +1 -> Undo (report only; nothing is fixed here).
  P1=$(hook --es test_fingerprint 1 | tr -d '\r')
  echo "F17,parts_before,$(echo "$P0" | grep '^PARTS=' | cut -d= -f2-)" >> "$MEAS"; echo "F17,parts_after,$(echo "$P1" | grep '^PARTS=' | cut -d= -f2-)" >> "$MEAS"
  HB=$(echo "$P0" | grep '^HERO_FIELDS=' | cut -d= -f2- | tr ', ' '\n\n'); HA=$(echo "$P1" | grep '^HERO_FIELDS=' | cut -d= -f2- | tr ', ' '\n\n')
  echo "F17,hero_fields_changed,$(diff <(echo "$HB") <(echo "$HA") | grep '^>' | sed 's/^> //' | tr '\n' ' ')" >> "$MEAS"
  hook --es test_ui "set:density=NORMAL,motion=OFF" > /dev/null
  home; F0=$(fp); rec_begin B2a-motion-off; mark "Home, app Motion Off"
  tap_safe "Add 1 chapter to P8 Sanctuary manga" && markt "tap +1" || mark "MISSED: +1"; sleep 3; tap_any "Undo" && markt "tap Undo" || mark "MISSED: Undo"; sleep 2
  rec_stop B2a-motion-off "App Motion Off: +1 -> lane + HP changes in place (no light, recoil or figure) -> Undo" "made-up manga"
  F1=$(fp); echo "F17,B2a-motion-off_fingerprint,$F0 -> $F1" >> "$MEAS"
  hook --es test_ui "set:density=NORMAL,motion=FULL" > /dev/null
  home; hook --es test_p603 clock:23:30 > /dev/null; sleep 3; F0=$(fp)
  if tap_safe "Add 1 chapter to P8 Sanctuary manga"; then sleep 1.2; shot B2a-bedtime "bedtime clock 23:30: lane says Saved. Goodnight., no hit, no HP line"
    { tap_from_xml "$S/B2a-bedtime-ui.xml" Undo || tap_any "Undo"; } || miss "B2a: bedtime Undo"; sleep 2
  else miss "B2a: bedtime +1"; fi
  hook --es test_p603 clock:real > /dev/null
  F1=$(fp); echo "F17,B2a-bedtime_fingerprint,$F0 -> $F1" >> "$MEAS"
  # Round 3 (F14): the boss view under each motion setting, one recording each. Android's three animation scales are
  # saved first and put back afterwards; app Motion is set with the Settings preference (test_ui), never inferred.
  A0=$(adb shell settings get global animator_duration_scale | tr -d '\r'); T0=$(adb shell settings get global transition_animation_scale | tr -d '\r'); W0=$(adb shell settings get global window_animation_scale | tr -d '\r')
  echo "R3-motion,system_scales_before,animator=$A0 transition=$T0 window=$W0" >> "$MEAS"
  log "wyrm for motion: $(hook --es test_p8home wyrm | tr '\n' ' ' | head -c 60)"
  boss_trip() { if tap_any "Boss Ink Wyrm"; then markt "tap strip"; sleep 3; LAST_TAP_MS=$(date +%s%3N); adb shell input keyevent BACK; markt "Back"; else mark "MISSED: Boss Ink Wyrm"; fi; sleep 2; }
  for m in FULL REDUCED OFF; do
    hook --es test_ui "set:density=NORMAL,motion=$m" > /dev/null
    home; rec_begin R3-motion-app-$m; mark "Home, app Motion $m, Android scales unchanged"; boss_trip
    rec_stop R3-motion-app-$m "App Motion $m (Settings): boss view open -> Back" "Android scales $A0/$T0/$W0"
  done
  hook --es test_ui "set:density=NORMAL,motion=FULL" > /dev/null
  adb shell settings put global animator_duration_scale 0; adb shell settings put global transition_animation_scale 0; adb shell settings put global window_animation_scale 0
  home; rec_begin R3-motion-android-off; mark "Home, Android: all three animation scales 0 (Remove animations), app Motion Full"; boss_trip
  rec_stop R3-motion-android-off "Android Remove animations (all three scales 0): boss view open -> Back" "app Motion Full; Android itself removes the window fade here, so this is not the F14 proof (that is R3-motion-app-OFF)"
  adb shell settings put global animator_duration_scale "${A0:-1}"; adb shell settings put global transition_animation_scale "${T0:-1}"; adb shell settings put global window_animation_scale "${W0:-1}"
  [ "$A0" = null ] && adb shell settings delete global animator_duration_scale > /dev/null; [ "$T0" = null ] && adb shell settings delete global transition_animation_scale > /dev/null; [ "$W0" = null ] && adb shell settings delete global window_animation_scale > /dev/null
  echo "R3-motion,system_scales_after,animator=$(adb shell settings get global animator_duration_scale | tr -d '\r') transition=$(adb shell settings get global transition_animation_scale | tr -d '\r') window=$(adb shell settings get global window_animation_scale | tr -d '\r')" >> "$MEAS"
  hook --es test_p603 drive:1 > /dev/null
  home; rec_begin R3-motion-car; mark "Home, car driving (calm)"; boss_trip
  rec_stop R3-motion-car "Car calm (driving): boss view open -> Back (calm keeps the short system fade; only Motion Off removes it)" "test hook: car connected just now, cleared afterwards"
  hook --es test_p603 drive:0 > /dev/null
  home; hook --es test_p603 clock:23:30 > /dev/null; sleep 3; rec_begin R3-motion-bedtime; mark "Home, bedtime clock 23:30 (calm)"; boss_trip
  rec_stop R3-motion-bedtime "Bedtime calm (test clock 23:30): boss view open -> Back (calm keeps the short system fade)" "in-memory test clock, no restart"
  hook --es test_p603 clock:real > /dev/null
  home; hook --es test_p612 set:saver=on > /dev/null; sleep 3; rec_begin R3-motion-saver; mark "Home, battery saver on (app follows it)"; boss_trip
  rec_stop R3-motion-saver "Battery saver: boss view open -> Back (saver calms living scenes only; motion level unchanged)" "test hook forces the app's saver state"
  hook --es test_p612 set:saver=auto > /dev/null
  # Optional cards switched on: they sit after every moment (F10).
  hook --es test_p502a home:on > /dev/null; hook --es test_p605 set:preview=1 > /dev/null; hook --es test_p610 set:welcome=1 > /dev/null
  home; hook --es test_p610 set:breakdays=8 > /dev/null; sleep 3; shot R2-optional-top "optional cards on: first view"
  end_of_home; shot R2-optional-end "optional cards on: after every moment"
  hook --es test_p502a home:off > /dev/null; hook --es test_p605 set:preview=0 > /dev/null; hook --es test_p610 set:welcome=0,breakdays=0 > /dev/null
  home; stop_timer
  # ---- B1b (Home visual fidelity pass, owner card 2026-12-21): the resting dock, its named target once the panel is
  # scrolled away, the shade under the status bar, the dock's +1 -> Undo (no write) and long-press amount sheet.
  STATE=b1b
  log "wyrm for B1b: $(hook --es test_p8home wyrm | tr '\n' ' ' | head -c 60)"
  home; shot B1b-home "B1b: resting dock [Timer] [+1 chapter] [More] bound to the focus title"
  home; swipe_up_small; swipe_up_small; shot B1b-scrolled "B1b: scrolled a little: shade under the status bar"
  # Round 2 (B1b-F01): scroll slowly until the focus title's bottom sits just under the status bar (title not readable,
  # boss still on screen): the dock must name the title. Then fully scrolled, then back to the top (plain label).
  home; sleep 1; expect_named B1b-home false
  home; title_under_shade 6 && { sleep 1; shot B1b-r2-edge "B1b-F01: focus title partly under the 12 dp status shade (bottom ~6 dp below the bar): not fully readable, so the dock names it"; expect_named B1b-r2-edge true; } || miss "B1b-r2: focus title for the edge scroll"
  home; title_under_shade && { sleep 1; shot B1b-r2-part "B1b-F01: focus title under the status bar, boss still visible: the dock names the title"; expect_named B1b-r2-part true; } || miss "B1b-r2: focus title for the partial scroll"
  home; swipe_up; swipe_up; shot B1b-dock-named "B1b-F01: focus panel scrolled away: the dock names its title"; expect_named B1b-dock-named true
  home; rec_begin B1b-r2-dock-name; mark "Home at the top: plain +1 chapter"
  title_under_shade && mark "slow scroll done: title under the bar (dock named)" || mark "MISSED: partial scroll"; sleep 3
  swipe_up; mark "scrolled further (still named)"; sleep 3
  swipe_down; swipe_down; swipe_down; mark "back to the top (plain label again)"; sleep 3
  rec_stop B1b-r2-dock-name "B1b-F01: the dock names the focus title while it cannot be read, and goes back to the plain label at the top" "made-up manga with the Ink Wyrm fight"
  home; F0=$(fp); rec_begin B1b-dock-plus-undo; mark "Home, resting dock"
  tap_safe "Add 1 chapter to P8 Sanctuary manga" && markt "tap dock +1" || mark "MISSED: dock +1"; sleep 3; tap_any "Undo" && markt "tap Undo" || mark "MISSED: Undo"; sleep 3
  rec_stop B1b-dock-plus-undo "Dock +1 on the focus title -> Undo" "made-up manga with the Ink Wyrm fight"
  F1=$(fp); same_fp B1b-dock-plus-undo "$F0" "$F1"
  home; b=$(dump | grep -oE 'content-desc="Add 1 chapter to P8 Sanctuary manga"[^>]*bounds="[^"]*"' | head -1 | grep -o '[0-9]\+' | tail -4 | tr '\n' ' ')
  if [ -n "$b" ]; then set -- $b; adb shell input swipe $(( ($1 + $3) / 2 )) $(( ($2 + $4) / 2 )) $(( ($1 + $3) / 2 )) $(( ($2 + $4) / 2 )) 900; sleep 2; shot B1b-dock-amount "dock +1 held: the amount sheet (nothing saved)"; adb shell input keyevent BACK; sleep 2; else miss "B1b: dock +1 for the long press"; fi
  home; if tap_any "Continue bar options"; then shot B1b-dock-more "dock More menu"; adb shell input keyevent BACK; sleep 1; else miss "B1b: dock More"; fi
  hook --es test_bar "set:onHome=false" > /dev/null; home; shot B1b-dock-off "Continue bar off on Home: the panel keeps +1 and timer"; hook --es test_bar "set:onHome=true" > /dev/null
  display w360 360 1.0; home; shot B1b-360 "B1b 360 dp"; display t130 411 1.3; home; shot B1b-t130 "B1b text 1.3 (one-line bar, panel keeps its row)"
  display normal 411 1.0
  # Round 2 (B1b-F02): long current and queued titles in a row (made-up Bedtime series), +1 / More beside the current
  # title, Up next under it; the row's Up next opens the queue and its +1 logs the CURRENT title (then Undo).
  log "long: $(hook --es test_p8home long | tr '\n' ' ' | head -c 60)"
  # Review A2/B8: a daytime app clock, so Smart order never makes the Bedtime title the focus; checked on every shot below.
  hook --es test_p603 clock:14:00 > /dev/null
  home; to_text "The Quiet Detectives of Holloway Lane" && shot B1b-r2-long "B1b-F02: long current and queued titles (made-up), +1 and More beside the current title" || miss "B1b-r2: long-title row"
  display w360 360 1.0; home; to_text "The Quiet Detectives of Holloway Lane" && shot B1b-r2-long-360 "B1b-F02: long titles at 360 dp"
  display t130 411 1.3; home; to_text "The Quiet Detectives of Holloway Lane" && shot B1b-r2-long-t130 "B1b-F02: long titles at text 1.3"
  display w360t200 360 2.0; home; { to_text "The Quiet Detectives of Holloway Lane" && shot B1b-r2-long-360t200 "B1b-F02: long titles at 360 dp, text 2.0 (progress may wrap, never cut)" || miss "B1b-r2-long-360t200: long-title row not found"; }
  display normal 411 1.0
  home; to_text "The Quiet Detectives of Holloway Lane"; F0=$(fp); rec_begin B1b-r2-row; mark "Home, the long-title Bedtime row"
  tap_safe "Up next · Holloway's Holistic Investigation Bureau" && markt "tap the row's Up next" || mark "MISSED: row Up next"; sleep 3
  shot B1b-r2-row-queue "B1b-F02: the row's Up next opened the Bedtime queue"; adb shell input keyevent BACK; sleep 2; mark "Back"
  tap_safe "Add 1 episode to The Quiet Detectives of Holloway Lane" && markt "tap the row's +1 (current title)" || mark "MISSED: row +1"; sleep 2
  shot B1b-r2-row-plus "B1b-F02: right after the row's +1 on the current title (episode moved on, Undo offered)"; tap_any "Undo" && markt "tap Undo" || mark "MISSED: Undo"; sleep 3
  rec_stop B1b-r2-row "B1b-F02: row Up next opens the queue; row +1 logs the current title, then Undo" "made-up long-title Bedtime series"
  F1=$(fp); same_fp B1b-r2-row "$F0" "$F1"
  dump | grep -qF 'content-desc="Start a session timer for P8 Sanctuary manga"' || miss "B1b-r2-long*: the focus was not the made-up manga (row shots may show the panel)"
  hook --es test_p603 clock:real > /dev/null
  # Shared palette spot check on unchanged tabs (no layout change in this pass).
  home; tap_any "Hero" && { sleep 3; shot B1b-r2-tab-hero "palette spot check: Hero (unchanged layout)"; }
  home; tap_any "Stats" && { sleep 3; shot B1b-r2-tab-stats "palette spot check: Stats (unchanged layout)"; }
  home; tap_any "Settings" && { sleep 3; shot B1b-r2-tab-settings "palette spot check: Settings (unchanged layout)"; }
  log "clean: $(hook --es test_p8home clean | tr '\n' ' ' | head -c 80)"
  home; shot R2-no-made-up-boss "after clean: Home with the save's own boss (or none)"
fi
log "crowd: $(hook --es test_p709m "seed:400:3000,sizes" | tr '\n' ' ' | head -c 120)"
home; shot H-crowded "400 made-up titles"
finish; exit 0
fi

# ---------------------------------------------------------------- 3. default populated pass (411 dp, text 1.0)
STATE=default
if [ "$PART" = A ]; then
AREA=daily
home; pages S-home 6 "Home tab"
open_route library; pages S-library 5 "Library tab"
for id in 1 3 4 5 7 8 10; do open_item $id; pages "S-detail-$id" 6 "title detail id $id (open_item)"; adb shell input keyevent BACK; sleep 1; done
open_route stats; pages S-stats 6 "Stats tab"
for r in week releases discover habits; do open_route $r 6; pages "S-$r" 5 "open_route $r"; done
timeout 60 adb shell am start -W -n $ACT -a com.hobbies.tracker.WHAT_NOW > /dev/null; sleep 5; shot S-whatnow "What now sheet (shortcut action)"; adb shell input keyevent BACK; sleep 1
timeout 60 adb shell am start -W -n $ACT -a android.intent.action.SEND -t text/plain --es android.intent.extra.TEXT "Test Manga: Paper Fists" > /dev/null; sleep 5
shot S-quickadd "Quick add from a shared title (nothing saved)"; adb shell input keyevent BACK; sleep 1
home; tap_any "Up next" && { shot S-upnext-tap "tap on the Up next line"; adb shell input keyevent BACK; sleep 1; } || miss "Up next line on Home"
# +1, its feedback and Undo (the snackbar), then a running timer.
home; if tap_any "Add 1"; then shot S-plus1 "+1 tapped (feedback, Undo)"; tap_any "Undo" && shot S-undo "Undo tapped" || miss "Undo after +1"; else miss "+1 button on Home"; fi
home; if tap_any "Start a session timer"; then sleep 3; shot S-timer-running "session timer running on Home"; open_route hero 6; shot S-timer-hero "running timer seen from Hero"; home; { tap_any "Stop" || tap_exact "Save"; } && { shot S-timer-stop "timer stop"; adb shell input keyevent BACK; } || miss "timer stop control"; else miss "timer start on Home"; fi

AREA=settings
open_route settings; pages S-settings 6 "Settings tab"
for key in profile appearance home goals car bedtime scroll notifications apps widgets backup about history rituals story cardpacks habits; do
  open_route "settings/$key" 6; pages "S-settings-$key" 6 "Settings > $key"
done
AREA=test-only-proof
for key in design artlab pictures genqueue workshop privatebox cinema storyengine characters paidpreview village regions sanctuary widgetlab; do
  open_route "settings/$key" 6; pages "S-lab-$key" 4 "Hobbies Test only: settings/$key"
done

fi
if [ "$PART" = B ]; then
AREA=fantasy
open_route hero 6; pages S-hero 8 "Hero tab (Knight)"
for sec in overview bosses quests stickers skills shop wardrobe companions; do open_route "hero/$sec" 6; pages "S-hero-$sec" 6 "hero/$sec"; done
for m in MAP STRIP REGIONS SANCTUARY; do
  hook --es test_p605 "set:mode=$m" > /dev/null; open_route world 8; shot "S-world-$m" "village screen, mode $m"
done
hook --es test_p607p "set:view=MEMORIAL" > /dev/null; open_route settings/sanctuary 6; shot S-memorial "sanctuary proof, memorial view"
hook --es test_p607p "set:view=GROUNDS" > /dev/null; open_route settings/sanctuary 6; shot S-grounds "sanctuary proof, expedition grounds"
open_route hall 6; pages S-museum 4 "museum / hall"
open_route museum 6; pages S-museum-proof 3 "museum proof (Hobbies Test)"
# Story readers and the reveal (the proof page's own players; synthetic story only, no future chapters unlocked).
for p in scene reveal manga novel; do
  open_route settings/cinema 5; hook --es test_p602p "play:$p" > /dev/null; sleep 4; shot "S-player-$p" "cinema proof: play:$p"
  hook --es test_p602p close > /dev/null; sleep 1
done
open_route hero/stickers 6; tap_any "★" && { shot S-card-open "first card in the book opened"; adb shell input keyevent BACK; } || miss "open a card from the book"

fi
# ---------------------------------------------------------------- 4. state matrix on the key surfaces
KEY_ROUTES="home hero library hero/stickers hero/companions settings/cinema"
key_pass() {   # key_pass <prefix>
  for r in $KEY_ROUTES; do open_route "$r" 6; shot "$1-$(echo "$r" | tr '/' '_')" "$r"; done
  open_item 1; shot "$1-detail_1" "title detail id 1"; adb shell input keyevent BACK
  hook --es test_p605 "set:mode=SANCTUARY" > /dev/null; open_route world 8; shot "$1-world_sanctuary" "world, sanctuary"
}
if [ "$PART" = B ]; then
AREA=matrix
STATE=narrow;  display w360 360 1.0; key_pass M-360
STATE=text130; display t130 411 1.3; key_pass M-t130
STATE=text200; display t200 411 2.0; key_pass M-t200
STATE=text200-360; display w360t200 360 2.0; open_route home; shot M-360t200-home "home"; open_route hero 6; shot M-360t200-hero "hero"
display normal 411 1.0
STATE=compact; hook --es test_ui "set:density=COMPACT" > /dev/null; home; shot M-compact-home "density COMPACT"; open_route library; shot M-compact-library "density COMPACT"
STATE=large-density; hook --es test_ui "set:density=LARGE" > /dev/null; home; shot M-large-home "density LARGE"; open_route library; shot M-large-library "density LARGE"
hook --es test_ui "set:density=NORMAL" > /dev/null
STATE=still; hook --es test_ui "set:motion=OFF" > /dev/null; home; shot M-still-home "Motion Off"; open_route hero 6; shot M-still-hero "Motion Off"
hook --es test_ui "set:motion=FULL" > /dev/null
STATE=saver; hook --es test_p612 "set:saver=on" > /dev/null; open_route hero 6; shot M-saver-hero "battery mode on"; hook --es test_p605 "set:mode=STRIP" > /dev/null; open_route world 8; shot M-saver-world "battery mode on, walk"; hook --es test_p612 "set:saver=auto" > /dev/null
STATE=bedtime; hook --es test_p603 "clock:23:15" > /dev/null; home; shot M-bedtime-home "quiet-hours clock 23:15"; open_route hero 6; shot M-bedtime-hero "quiet-hours clock 23:15"
hook --es test_p603 "clock:real" > /dev/null
STATE=car; hook --es test_p603 "drive:1" > /dev/null; home; shot M-car-home "drive mode on (simulated)"; open_route hero 6; shot M-car-hero "drive mode on"; hook --es test_p603 "drive:0" > /dev/null
# Heavy screens last (the CI software GPU lost the emulator on the year review once at 1080x2400).
AREA=daily; STATE=default; open_route year 6; pages S-year 5 "open_route year"
fi
if [ "$PART" = C ]; then
AREA=matrix
STATE=offline; adb shell svc wifi disable; adb shell svc data disable; sleep 3
open_route discover 6; shot M-offline-discover "network off"; home; shot M-offline-home "network off"; open_route settings/profile 5; shot M-offline-profile "network off"
adb shell svc wifi enable; adb shell svc data enable; sleep 3
STATE=denied; adb shell pm revoke $PKG android.permission.POST_NOTIFICATIONS 2>/dev/null; open_route settings/notifications 5; shot M-denied-notifications "notifications permission denied"; adb shell pm grant $PKG android.permission.POST_NOTIFICATIONS 2>/dev/null
STATE=crowded; log "crowd: $(hook --es test_p709m "seed:400:3000,sizes" | tr '\n' ' ' | head -c 200)"
open_route library; pages M-crowded-library 3 "400 made-up titles"; home; shot M-crowded-home "400 made-up titles"
hook --es test_p605 "set:mode=MAP,crowd=500" > /dev/null; open_route world 8; shot M-crowded-world "village with 500 residents"
hook --es test_p605 "set:crowd=0" > /dev/null
STATE=default

# ---------------------------------------------------------------- 5. baseline numbers (emulator; same methods as P7-09M)
frames() {
  open_route "$1" 6; timeout 20 adb shell dumpsys gfxinfo $PKG reset > /dev/null
  local w h x i; w=$(W); h=$(H); x=$((w * 97 / 100))
  for i in 1 2 3 4 5 6; do adb shell input swipe $x $((h * 80 / 100)) $x $((h * 30 / 100)) 250; sleep 1; done
  for i in 1 2 3; do adb shell input swipe $x $((h * 30 / 100)) $x $((h * 80 / 100)) 250; sleep 1; done
  local g; g=$(timeout 20 adb shell dumpsys gfxinfo $PKG | tr -d '\r')
  echo "FRAMES route=$1 crowded=$2 total=$(echo "$g" | grep -m1 'Total frames rendered' | grep -o '[0-9]*$') janky=$(echo "$g" | grep -m1 'Janky frames:' | sed 's/.*Janky frames: //') p50=$(echo "$g" | grep -m1 '^50th percentile' | grep -o '[0-9]*ms') p90=$(echo "$g" | grep -m1 '^90th percentile' | grep -o '[0-9]*ms') p95=$(echo "$g" | grep -m1 '^95th percentile' | grep -o '[0-9]*ms') p99=$(echo "$g" | grep -m1 '^99th percentile' | grep -o '[0-9]*ms')" >> "$MEAS"
  echo "MEM route=$1 crowded=$2 $(timeout 20 adb shell dumpsys meminfo $PKG | tr -d '\r' | grep -E '^ *TOTAL PSS|^ *TOTAL:' | head -1 | tr -s ' ')" >> "$MEAS"
}
for r in home library hero hero/stickers hero/companions world; do frames "$r" 400; done
log "clean: $(hook --es test_p709m clean | tr '\n' ' ' | head -c 120)"
for r in home library hero hero/stickers hero/companions world settings/cinema; do frames "$r" 0; done
cold() { local i t ts=""; for i in 1 2 3 4 5; do timeout 20 adb shell am force-stop $PKG; sleep 2; t=$(timeout 60 adb shell am start -W -n $ACT 2>/dev/null | tr -d '\r' | grep '^TotalTime' | grep -o '[0-9]*'); [ -n "$t" ] && ts="$ts $t"; sleep 4; done; echo "COLD_START_MS runs:$(echo $ts)" >> "$MEAS"; }
warm() { local i t ts=""; for i in 1 2 3 4 5; do adb shell input keyevent HOME; sleep 2; t=$(timeout 60 adb shell am start -W -n $ACT 2>/dev/null | tr -d '\r' | grep '^TotalTime' | grep -o '[0-9]*'); [ -n "$t" ] && ts="$ts $t"; sleep 3; done; echo "WARM_START_MS runs:$(echo $ts)" >> "$MEAS"; }
cold; warm
hook --es test_p709m "seed:1:0,plus:6,sizes,snap,clean" | grep -E '^(PLUS_|SNAP_|ITEMS|LOGS|OPS|RPG_KB|ERROR)' | sed 's/^/PLUS1 /' >> "$MEAS"
echo "INSTALLED $(adb shell dumpsys package $PKG | tr -d '\r' | grep -m1 -E 'codePath' )" >> "$MEAS"
echo "DISKSTATS $(adb shell dumpsys diskstats | tr -d '\r' | grep -A3 -i 'Package Names' | head -4 | tr '\n' ' ' | head -c 400)" >> "$MEAS"

# ---------------------------------------------------------------- 6. recordings F01-F12 (emulator, touches shown, no edits)
adb shell settings put system show_touches 1
adb shell settings put system pointer_location 0
adb shell am force-stop $PKG; sleep 2
rec_start; timeout 60 adb shell am start -W -n $ACT > /dev/null; sleep 5; tap tap_any "Add 1"; sleep 2; tap tap_any "Undo"; sleep 3; rec_stop F01 "Cold start -> current title -> +1 -> Undo" "cold start by am start"
home; rec_start; tap tap_any "Start a session timer"; sleep 4; adb shell input keyevent HOME; sleep 4; timeout 30 adb shell am start -n $ACT > /dev/null; sleep 4; tap tap_any "Stop" || tap tap_exact "Save"; sleep 4; rec_stop F02 "Start timer -> leave -> return -> stop/save" "pause control not separate; see notes in 09_gaps"
home; rec_start; timeout 30 adb shell am start -n $ACT -a com.hobbies.tracker.WHAT_NOW > /dev/null; sleep 5; scroll swipe_up; sleep 2; adb shell input keyevent BACK; sleep 2; rec_stop F03 "What now -> look at choices" "choice not tapped (would start a title)"
open_route library; rec_start; tap tap_any "Search all moments"; adb shell input text "Test"; sleep 3; adb shell input keyevent BACK; sleep 1; scroll swipe_up; sleep 2; rec_stop F04 "Library search (add title and reorder not recorded)" "add/reorder would write; see 09_gaps"
open_route library; rec_start; tap tap_any "Now & up next"; sleep 2; scroll swipe_up; tap tap_any "Test RPG"; sleep 4; scroll swipe_up; sleep 2; adb shell input keyevent BACK; sleep 3; rec_stop F06 "Library filter -> detail -> Back (scroll kept?)" "progress correction not saved"
home; rec_start; tap tap_any "Hero"; sleep 4; scroll swipe_up; tap tap_any "Wardrobe"; sleep 4; adb shell input keyevent BACK; sleep 2; tap tap_any "Home"; sleep 3; rec_stop F07 "Home -> Hero -> wardrobe -> back to logging" ""
hook --es test_p605 "set:mode=MAP" > /dev/null; rec_start; open_route world 6; tap tap_any "Walk the village"; sleep 5; tap tap_any "Sanctuary"; sleep 5; adb shell input keyevent BACK; sleep 3; rec_stop F08 "Map -> walk -> sanctuary -> back" "companion tap and Continue from world not scripted"
rec_start; open_route hero/companions 6; scroll swipe_up; sleep 2; scroll swipe_down; adb shell input keyevent BACK; sleep 2; rec_stop F09 "Companions list (evolution not triggered: it would write)" "earned evolution needs a real save change"
rec_start; open_route hero/stickers 6; scroll swipe_up; tap tap_any "★"; sleep 3; adb shell input keyevent BACK; sleep 3; rec_stop F10 "Card book -> open card -> Back to position" "no eligible reveal in the synthetic save"
open_route settings/cinema 5; rec_start; hook --es test_p602p "play:manga" > /dev/null; sleep 8; hook --es test_p602p close > /dev/null; hook --es test_p602p "play:novel" > /dev/null; sleep 8; hook --es test_p602p close > /dev/null; sleep 2; rec_stop F11 "Story readers: manhwa then novel (proof story)" "started by test hook, not by taps"
rec_start; hook --es test_p603 "clock:23:15" > /dev/null; home; sleep 3; open_route hero 5; hook --es test_p603 "clock:real,drive:1" > /dev/null; home; sleep 3; hook --es test_p603 "drive:0" > /dev/null; hook --es test_ui "set:motion=OFF" > /dev/null; open_route hero 5; hook --es test_ui "set:motion=FULL" > /dev/null; sleep 2; rec_stop F12 "Bedtime clock, car mode, still mode (simulated)" "states set by test hooks"
miss "F05 finish -> reward/recap -> next title: not recorded (finishing writes the save; the B17 recap screenshots in existing_fullrun cover the look)"
fi
finish
