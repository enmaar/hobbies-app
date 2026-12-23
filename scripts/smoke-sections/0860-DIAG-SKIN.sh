# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "DIAG-SKIN"; then
step "DIAG-SKIN big test part 1: why the CI emulator dies on the skin Homes (host memory, guest log, frames)"
# Diagnosis only (Hobbies Test, made-up titles). Watches the emulator's host memory and the guest log while each skin
# Home stays open, so a death shows whether the host ran out of memory, its graphics crashed, or the app looped.
dg_q=$(pgrep -f qemu-system | head -1)
echo "DIAG qemu pid=$dg_q"
( while true; do
    echo "$(date -u +%T) qemu_rss_mb=$(( $(ps -o rss= -p "$dg_q" 2>/dev/null || echo 0) / 1024 )) host_avail_mb=$(free -m | awk '/Mem:/{print $7}') guest_avail_kb=$(timeout 4 adb shell "grep MemAvailable /proc/meminfo" 2>/dev/null | tr -s ' ' | cut -d' ' -f2)"
    sleep 3
  done ) > smoke/diag-mem.txt 2>&1 &
dg_mon=$!
timeout 10 adb logcat -c > /dev/null 2>&1
( timeout 900 adb logcat -v threadtime > smoke/diag-logcat.txt 2>&1 ) &
dg_log=$!
r=$(hook --es test_create_hero KNIGHT); echo "$r" | head -1
r=$(hook --es test_p8home wyrm); echo "$r" | head -2
dg_alive() { [ -n "$(timeout 15 adb shell pidof $PKG | tr -d '\r')" ] && echo yes || echo no; }
for s in ORBIT ARCHIPELAGO ARENA; do
  echo "DIAG $(date -u +%T) skin $s"
  hook --es test_skin "set:$s" > /dev/null
  adb shell am force-stop $PKG; timeout 60 adb shell am start -W -n $ACT > /dev/null
  timeout 10 adb shell dumpsys gfxinfo $PKG reset > /dev/null 2>&1
  sleep 20
  echo "DIAG $(date -u +%T) $s after 20 s: alive=$(dg_alive)"
  timeout 20 adb shell dumpsys gfxinfo $PKG 2>/dev/null | grep -E "Total frames|Janky|Total GPU memory|Total memory|ColorBuffer|Layer|RenderNode|Pipeline|Caches" | head -20 | sed "s/^/DIAG $s gfx: /"
  timeout 20 adb shell dumpsys meminfo $PKG 2>/dev/null | grep -E "Graphics|GL mtrack|EGL mtrack|TOTAL PSS|Native Heap" | head -8 | sed "s/^/DIAG $s mem: /"
  sleep 25
  a=$(dg_alive); echo "DIAG $(date -u +%T) $s after 45 s: alive=$a"
  [ "$a" = yes ] || { echo "DIAG device state: $(timeout 5 adb get-state 2>&1)"; break; }
done
sleep 5
kill $dg_mon 2> /dev/null; kill $dg_log 2> /dev/null
echo "===== DIAG host and guest memory every 3 s"; cat smoke/diag-mem.txt
echo "===== DIAG guest log, last 250 lines"; tail -250 smoke/diag-logcat.txt
echo "===== DIAG guest log, graphics/memory lines"
grep -iE "gralloc|egl|hwui|opengl|colorbuffer|lowmem|lmkd|OutOfMemory|SurfaceFlinger.*fail|renderthread|goldfish|ANR in|FATAL" smoke/diag-logcat.txt | tail -80
echo "===== DIAG host kernel messages"; sudo dmesg 2>/dev/null | tail -40
echo "===== DIAG emulator processes"; pgrep -af qemu-system | cut -c1-200
fi
