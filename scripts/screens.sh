#!/usr/bin/env bash
# B11: visual review evidence. Installs a Hobbies Test APK on the emulator, loads the synthetic save
# (no real data, no credentials) and takes screenshots of Home, Hero and every Settings page, also on a
# narrow screen and with large text. Used by .github/workflows/screens.yml, once for the build BEFORE
# the batch and once for the new build, with the same screen size, data and display settings.
#   bash scripts/screens.sh <apk> <out-dir> <before|after>
# Not a regression test: it only reports what it could not capture.
set -u
APK=$1; OUT=$2; MODE=$3
PKG=com.hobbies.tracker.test
ACT=$PKG/com.hobbies.tracker.MainActivity
mkdir -p "$OUT"
missing=()
log() { echo "[$MODE $(date -u +%H:%M:%S)] $*"; }

shot() { adb exec-out screencap -p > "$OUT/$1.png"; log "shot $1"; }
# The screen's layout as XML. uiautomator sometimes fails under load ("could not get idle state"): try again.
dump() {
  local x=""
  for t in 1 2 3 4; do
    adb shell rm -f /sdcard/ui.xml
    timeout 30 adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1
    x=$(adb shell cat /sdcard/ui.xml 2>/dev/null)
    echo "$x" | grep -q "<hierarchy" && break
    sleep 2
  done
  echo "$x"
}
open_route() { timeout 60 adb shell am start -W -n $ACT --es open_route "$1" > /dev/null; sleep "${2:-5}"; }
home() { adb shell am force-stop $PKG; timeout 60 adb shell am start -W -n $ACT > /dev/null; sleep 6; }
swipe_up() { local h; h=$(adb shell wm size | grep -o '[0-9]*x[0-9]*' | tail -1 | cut -dx -f2); adb shell input swipe 300 $((h * 3 / 4)) 300 $((h / 4)) 400; sleep 2; }

# Screenshots of a scrolling page, one per screen height, until the page stops moving (at most $2 shots).
pages() {
  local name=$1 max=${2:-8} prev="" cur i
  for i in $(seq 1 "$max"); do
    shot "$name-$i"
    cur=$(md5sum < "$OUT/$name-$i.png")   # same pixels as the last shot = the page stopped moving
    [ "$cur" = "$prev" ] && { rm -f "$OUT/$name-$i.png"; break; }
    prev=$cur
    swipe_up
  done
}

tap_text() {
  local x b
  for attempt in 1 2 3 4 5 6; do
    x=$(dump)
    b=$(echo "$x" | grep -o "text=\"${1//&/&amp;}\"[^>]*bounds=\"[^\"]*\"" | head -1 | grep -o 'bounds="[^"]*"' | grep -o '[0-9]\+' | tr '\n' ' ')
    if [ -n "$b" ]; then
      set -- "$1" $b
      adb shell input tap $(( ($2 + $4) / 2 )) $(( ($3 + $5) / 2 ))
      sleep 2
      return 0
    fi
    swipe_up
  done
  return 1
}
# Same as tap_text, but the label must be on the same line as (to the right of) the given row title.
tap_in_row() {
  local x row b y
  for attempt in 1 2 3 4 5 6; do
    x=$(dump)
    row=$(echo "$x" | grep -o "text=\"${1//&/&amp;}\"[^>]*bounds=\"[^\"]*\"" | head -1 | grep -o 'bounds="[^"]*"' | grep -o '[0-9]\+' | tr '\n' ' ')
    if [ -n "$row" ]; then
      set -- "$1" "$2" $row
      y=$(( ($4 + $6) / 2 ))
      # The nearest button with that label (a long hint can make the row tall, so allow up to 600 px).
      b=$(echo "$x" | grep -o "text=\"$2\"[^>]*bounds=\"[^\"]*\"" | grep -o 'bounds="[^"]*"' | while read -r bb; do
            set -- $(echo "$bb" | grep -o '[0-9]\+' | tr '\n' ' ')
            cy=$(( ($2 + $4) / 2 )); d=$(( cy > y ? cy - y : y - cy ))
            [ "$d" -lt 600 ] && echo "$d $(( ($1 + $3) / 2 )) $cy"
          done | sort -n | head -1 | cut -d' ' -f2-)
      [ -n "$b" ] && { adb shell input tap $b; sleep 2; return 0; }
    fi
    swipe_up
  done
  return 1
}
need() { "$@" || { missing+=("$CUR: could not find '${*: -1}'"); log "MISSING $CUR"; }; }

display_normal() { adb shell wm size 1080x2400; adb shell wm density 420; adb shell settings put system font_scale 1.0; sleep 2; }
display_narrow() { adb shell wm size 1080x2400; adb shell wm density 540; adb shell settings put system font_scale 1.0; sleep 2; }   # 320 dp wide
display_large()  { adb shell wm size 1080x2400; adb shell wm density 420; adb shell settings put system font_scale 1.5; sleep 2; }   # largest common text size
display_huge()   { adb shell wm size 1080x2400; adb shell wm density 420; adb shell settings put system font_scale 2.0; sleep 2; }   # Android 14 maximum

hook() {
  adb shell "run-as $PKG rm -f files/test_hook_result.txt"
  timeout 20 adb shell am start -n $ACT > /dev/null; sleep 2
  timeout 20 adb shell am broadcast -n $PKG/com.hobbies.tracker.backup.TestHookReceiver "$@" > /dev/null
  for i in $(seq 1 30); do r=$(adb shell "run-as $PKG cat files/test_hook_result.txt 2>/dev/null" | tr -d '\r'); [ -n "$r" ] && { echo "$r"; return; }; sleep 2; done
}

# ---- Setup: clean install, synthetic save, a hero, a calm status bar.
adb shell pm uninstall $PKG > /dev/null 2>&1
adb install -r "$APK" || { echo "install failed"; exit 1; }
adb shell pm grant $PKG android.permission.POST_NOTIFICATIONS 2>/dev/null
adb shell settings put global sysui_demo_allowed 1
adb shell am broadcast -a com.android.systemui.demo -e command enter > /dev/null
adb shell am broadcast -a com.android.systemui.demo -e command clock -e hhmm 2030 > /dev/null
adb shell am broadcast -a com.android.systemui.demo -e command battery -e level 80 -e plugged false > /dev/null
adb shell am broadcast -a com.android.systemui.demo -e command notifications -e visible false > /dev/null
display_normal
adb push test-fixtures/synthetic-save-v3.json /data/local/tmp/screens.json > /dev/null
timeout 60 adb shell am start -W -n $ACT > /dev/null; sleep 6
adb shell "run-as $PKG sh -c 'mkdir -p files && cp /data/local/tmp/screens.json files/screens.json'"
log "restore: $(hook --es test_restore_file screens.json | tr '\n' ' ')"
log "hero: $(hook --es test_create_hero MONK | tr '\n' ' ')"
sleep 4

capture_core() {   # $1 = prefix
  CUR="$1 home"; home; shot "$1-home"
  CUR="$1 hero"; open_route hero 6; shot "$1-hero"
}

# ---- Normal phone (411 dp wide, normal text)
CUR=home; capture_core normal
if [ "$MODE" = before ]; then
  CUR="settings (one long page)"; open_route settings; pages normal-settings 30
  CUR="bedtime time dialog"; open_route settings; need tap_in_row "Reminder time" "Change"; shot normal-dialog-bedtime-time; adb shell input keyevent BACK; sleep 1
  CUR="scroll apps dialog"; open_route settings; need tap_in_row "Apps to catch" "Choose"; shot normal-dialog-scroll-apps; adb shell input keyevent BACK; sleep 1
  CUR="restore preview dialog"; open_route settings; need tap_text "Backup history"; need tap_text "Restore"; shot normal-dialog-restore-preview; adb shell input keyevent BACK; sleep 1
else
  CUR="settings overview"; open_route settings; pages normal-settings 6
  for key in profile goals car bedtime scroll apps widgets backup about; do
    CUR="settings/$key"; open_route "settings/$key"; pages "normal-settings-$key" 10
  done
  CUR="design system"; open_route settings/design; pages normal-design-system 12
  CUR="bedtime time dialog"; open_route settings/bedtime; need tap_in_row "Reminder time" "Change"; shot normal-dialog-bedtime-time; adb shell input keyevent BACK; sleep 1
  CUR="scroll apps dialog"; open_route settings/scroll; need tap_in_row "Apps to catch" "Choose"; shot normal-dialog-scroll-apps; adb shell input keyevent BACK; sleep 1
  CUR="restore preview dialog"; open_route settings/backup; need tap_text "Backup history"; need tap_text "Restore"; shot normal-dialog-restore-preview; adb shell input keyevent BACK; sleep 1
  CUR="back from a page"; open_route settings/car; adb shell input keyevent BACK; sleep 2; shot normal-back-to-overview
fi

# ---- Narrow phone (320 dp wide)
display_narrow
CUR=narrow; capture_core narrow
if [ "$MODE" = before ]; then CUR="narrow settings"; open_route settings; pages narrow-settings 4
else
  CUR="narrow settings"; open_route settings; pages narrow-settings 3
  for key in bedtime apps; do CUR="narrow settings/$key"; open_route "settings/$key"; pages "narrow-settings-$key" 4; done
fi

# ---- Large text (font scale 1.5) and the largest text (2.0)
display_large
CUR=large; capture_core large
if [ "$MODE" = before ]; then CUR="large settings"; open_route settings; pages large-settings 4
else
  CUR="large settings"; open_route settings; pages large-settings 4
  for key in bedtime car apps; do CUR="large settings/$key"; open_route "settings/$key"; pages "large-settings-$key" 4; done
fi
display_huge
if [ "$MODE" = before ]; then CUR="huge settings"; open_route settings; pages huge-settings 3
else
  CUR="huge settings"; open_route settings; pages huge-settings 3
  CUR="huge settings/goals"; open_route settings/goals; pages huge-settings-goals 3
fi

display_normal
adb shell am broadcast -a com.android.systemui.demo -e command exit > /dev/null
echo "Crash check:"; adb logcat -d | grep -E "FATAL EXCEPTION|Process: com.hobbies.tracker" -A20 | head -60
echo "Could not capture (${#missing[@]}):"; printf '  %s\n' "${missing[@]}"
ls "$OUT" | wc -l
