# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "F1-SKIN"; then
step "F1-SKIN Phase 8 F1 (D816): three skins + the current look; switching keeps the timer and Undo, writes nothing else; same actions in every skin"
# Hobbies Test only. Made-up titles only (test_p8home). Everything this section changes is put back at its end.
sk_fail=0
sk() { if [ "$2" = "$3" ]; then echo "OK: $1"; else echo "FAILED: $1 (got '$2', expected '$3')"; sk_fail=$((sk_fail + 1)); fi; }
sk_bounds() { grep -o "$2[^>]*bounds=\"[^\"]*\"" "smoke/$1" | head -1 | grep -o 'bounds="[^"]*"' | grep -o '[0-9]\+' | tr '\n' ' '; }
sk_tap() { local b; b=$(sk_bounds "$1" "$2"); [ -z "$b" ] && return 1; set -- $b; adb shell input tap $(( ($1 + $3) / 2 )) $(( ($2 + $4) / 2 )); }
# The actions on a screen (review A F2): every tappable element with the words it says (its own and its children's
# text and content-desc, digits taken out because timers and counts move on), plus how many there are. The one line that
# is meant to differ (the Appearance note about a skin's own main color) is left out.
sk_actions() { python3 -I - "smoke/$1-ui.xml" <<'PY'
import re, sys, xml.etree.ElementTree as ET
try: root = ET.parse(sys.argv[1]).getroot()
except Exception: sys.exit(0)
out = set(); n = 0
def words(node):
    w = [node.get("text", ""), node.get("content-desc", "")]
    for c in node.iter():
        if c is not node: w += [c.get("text", ""), c.get("content-desc", "")]
    return " / ".join(re.sub(r"[0-9]", "", x).strip() for x in w if x and x.strip())
for node in root.iter("node"):
    if node.get("clickable") == "true":
        w = words(node)
        if "uses its own main color" in w: continue
        if w.replace("✓ ", "") in ("Current look", "Arena", "Archipelago", "Orbit"): continue
        n += 1
        # The skin chips on the Appearance page mark the chosen one ("✓ Arena"): the same four chips in every skin.
        w = w.replace("✓ ", "")
        if w in ("Current look", "Arena", "Archipelago", "Orbit"): continue
        out.add(w)
print("TAPPABLE %d" % n)
for w in sorted(out): print(w)
PY
}
# Review B F1 (positive control): the colour of the tab bar's empty left edge (the app's canvas, C.Bg) in a screenshot,
# next to the "Stats" tab label of the same screen's dump: prints yes when it is the expected skin's canvas.
sk_canvas() { python3 -I - "smoke/$1.png" "smoke/$1-ui.xml" "$2" <<'PY'
import re, sys, struct, zlib
png, xml, want = sys.argv[1], sys.argv[2], sys.argv[3]
m = re.search(r'text="Stats"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', open(xml, encoding="utf-8", errors="replace").read())
if not m: print("no-tab"); sys.exit(0)
y = (int(m.group(2)) + int(m.group(4))) // 2
d = open(png, "rb").read(); pos = 8; idat = b""; w = h = bpp = 0
while pos < len(d):
    n, t = struct.unpack(">I4s", d[pos:pos + 8]); c = d[pos + 8:pos + 8 + n]; pos += 12 + n
    if t == b"IHDR": w, h, depth, ct = struct.unpack(">IIBB", c[:10]); bpp = {2: 3, 6: 4}.get(ct, 0)
    elif t == b"IDAT": idat += c
raw = zlib.decompress(idat); stride = w * bpp; prev = bytearray(stride); row = None
for r in range(y + 1):
    f = raw[r * (stride + 1)]; line = bytearray(raw[r * (stride + 1) + 1:(r + 1) * (stride + 1)])
    for i in range(stride):
        a = line[i - bpp] if i >= bpp else 0; b = prev[i]; cc = prev[i - bpp] if i >= bpp else 0
        if f == 1: line[i] = (line[i] + a) & 255
        elif f == 2: line[i] = (line[i] + b) & 255
        elif f == 3: line[i] = (line[i] + (a + b) // 2) & 255
        elif f == 4:
            p0 = a + b - cc; pa, pb, pc = abs(p0 - a), abs(p0 - b), abs(p0 - cc)
            line[i] = (line[i] + (a if pa <= pb and pa <= pc else b if pb <= pc else cc)) & 255
    prev = line; row = line
px = tuple(row[3 * bpp:3 * bpp + 3]); exp = tuple(int(want[i:i + 2], 16) for i in (0, 2, 4))
print("yes" if all(abs(px[i] - exp[i]) <= 6 for i in range(3)) else "no(%02X%02X%02X)" % px)
PY
}
# Parity view (round 3, reviewers A/B): scrolling gave different cut-off rows and skipped rows per skin, so each screen is
# read in ONE view on a temporarily wider and taller screen at half density (same for every skin; lazy lists compose all
# their rows). One dump per screen, compared whole: every tappable element's words and their count.
sk_screen() {
  local name=$1
  dump_ui "$name" > /dev/null
  sk_actions "$name" > "smoke/$name.txt"
}
sk_home() { adb shell am force-stop $PKG; timeout 60 adb shell am start -W -n $ACT > /dev/null; sleep 7; }

# 1. The real app's look is the default: Hobbies Test starts in the current look, and the skin has its own phone-only file.
r=$(hook --es test_skin snap); echo "$r"
sk "starts in the current look" "$(val "$r" SKIN)" "CLASSIC"

# 2. Switch safety: a running timer and a pending Undo survive switching through all three skins and back.
T="P8 Sanctuary manga"
r=$(hook --es test_p8home wyrm); echo "$r" | head -2
r=$(hook --es test_skin timer); echo "$r"
sk "a session timer runs on the made-up manga" "$(val "$r" TIMER | cut -d@ -f1)" "8800000000"
sk_home
dump_ui sk-before > /dev/null
sk "Home shows the running session" "$(grep -c "content-desc=\"Session running: $T" smoke/sk-before-ui.xml)" "1"
# Review A F1: the Undo lasts about 10 s, so everything between the +1 and the Undo tap is kept short: the counts
# before the +1 come first, the switch cycle starts right after the tap, and the Undo is tapped at the place the
# mid-switch screen showed it, as soon as the cycle ends.
r0=$(hook --es test_skin snap); echo "$r0"
sk_home
dump_ui sk-before2 > /dev/null
t0=$(date +%s)
sk_tap sk-before2-ui.xml "content-desc=\"Add 1 chapter to $T\"" && echo "Tapped the +1" || echo "FAILED: no +1 for $T"
sleep 1
( hook --es test_skin cycle > smoke/sk-cycle.txt ) &
sk_bg=$!
sleep 3
dump_ui sk-mid > /dev/null
undo_at=$(sk_bounds sk-mid-ui.xml 'text="Undo"')
wait $sk_bg
r=$(cat smoke/sk-cycle.txt); echo "$r"
sk "mid-switch: the +1's Undo is still offered" "$(grep -c 'text="Undo"' smoke/sk-mid-ui.xml)" "1"
sk "mid-switch: the session still runs" "$(grep -c "content-desc=\"Session running: $T" smoke/sk-mid-ui.xml)" "1"
sk "the cycle ends on the skin it started from" "$(val "$r" SKIN)" "CLASSIC"
sk "timer unchanged by switching" "$(val "$r" TIMER)" "$(val "$r0" TIMER)"
sk "the +1 is saved once, switching adds or removes no log" "$(val "$r" LOGS)" "$(( $(val "$r0" LOGS) + 1 ))"
sk "no reward claimed or taken back by switching" "$(val "$r" CLAIMED)" "$(val "$r0" CLAIMED)"
sk "no celebration replayed" "$(val "$r" FX)" "0"
# WRITES covers every file of the app (databases, settings, the hero file rpg_state.json): "none" means no data at all
# was written while the skins switched, so no reward, Undo state or progress can have changed.
sk "no other file written (only the skin's own)" "$(val "$r" WRITES)" "none"
sk "the skin has its own phone-only file" "$(val "$r" SKIN_FILE)" "yes"
if [ -n "$undo_at" ]; then
  set -- $undo_at
  adb shell input tap $(( ($1 + $3) / 2 )) $(( ($2 + $4) / 2 ))
  took=$(( $(date +%s) - t0 ))
  echo "Undo tapped ${took}s after the +1"
  sleep 3
  r=$(hook --es test_skin snap); echo "$r"
  if [ "$took" -gt 9 ]; then echo "FAILED: the script was too slow (${took}s after the +1; the Undo lasts about 10 s): not an app failure"; sk_fail=$((sk_fail + 1))
  else sk "Undo still works after switching (the +1 is gone again)" "$(val "$r" LOGS)" "$(val "$r0" LOGS)"; fi
else
  echo "FAILED: no Undo on the mid-switch screen"; sk_fail=$((sk_fail + 1))
fi
r=$(hook --es test_skin untimer); echo "$r"
r=$(hook --es test_p8home clean); echo "$r" | head -1

# 3. Parity: every screen offers the same actions in every skin.
WH=$(adb shell wm size | grep -o '[0-9]*x[0-9]*' | tail -1); W=${WH%x*}; H=${WH#*x}; [ -z "$W" ] && { W=320; H=640; }
DEN=$(adb shell wm density | grep -o '[0-9]*' | tail -1); [ -z "$DEN" ] && DEN=420
for s in CLASSIC ARENA ARCHIPELAGO ORBIT; do
  hook --es test_skin "set:$s" > /dev/null
  sk_home
  adb exec-out screencap -p > "smoke/sk-$s-home.png"
  dump_ui "sk-$s-home" > /dev/null
  # Review B F1: the chosen skin is really on screen after a restart (kept on this phone), in state and in pixels.
  r=$(hook --es test_skin snap)
  sk "$s is on screen after an app restart" "$(val "$r" SKIN)" "$s"
  case $s in CLASSIC) bg=100E19 ;; ARENA) bg=071629 ;; ARCHIPELAGO) bg=002228 ;; ORBIT) bg=090C10 ;; esac
  sk "$s: the Home screenshot shows the skin's canvas" "$(sk_canvas "sk-$s-home" $bg)" "yes"
  # Round 4: Android caps the taller size (320x640 became 320x1920) and refuses a quarter density, so the last Settings
  # row and the last chips of a sideways chip row were cut off in the wider-font skins. The screen is made twice as wide
  # too and drawn at half density: four times the room in dp across, the same for every skin. All undone right after.
  adb shell wm size "$((W * 2))x$((H * 5))"; adb shell wm density "$((DEN / 2))"; sleep 3
  [ "$s" = CLASSIC ] && echo "parity view: $(adb shell wm size | tr '\r\n' '  ') $(adb shell wm density | tr '\r\n' '  ')"
  sk "$s: the parity view is drawn larger and at half density" "$(adb shell wm density | grep -c Override)" "1"
  sk_home; sk_screen "sk-$s-p-home"
  for route in hero library stats settings settings/appearance; do
    n=$(echo "$route" | tr '/' '-')
    # D850: in a skin, Library / Stats / Settings are the Mythic screens; their full current lists (one tap away there)
    # must keep exactly the current look's actions.
    open=$route
    if [ "$s" != CLASSIC ]; then case $route in library) open=m/libraryall ;; stats) open=m/statsall ;; settings) open=m/settingsall ;; esac; fi
    timeout 60 adb shell am start -W -n $ACT --es open_route "$open" > /dev/null; sleep 5
    sk_screen "sk-$s-p-$n"
  done
  adb shell wm size reset; adb shell wm density reset; sleep 3
done
# P1 (D820): Home and Hero have each skin's own composition now (different words, same features), so their feature
# lists are checked by P1-SKIN; every other screen still offers exactly the same actions.
for n in home hero library stats settings settings-appearance; do
  c=$(grep -c . "smoke/sk-CLASSIC-p-$n.txt")
  sk "the current look's $n lists its actions ($c lines, at least 5)" "$([ "$c" -ge 5 ] && echo yes || echo no)" "yes"
done
for s in ARENA ARCHIPELAGO ORBIT; do
  for n in library stats settings settings-appearance; do
    d=$(diff "smoke/sk-CLASSIC-p-$n.txt" "smoke/sk-$s-p-$n.txt" | grep '^[<>]' | head -8)
    # D850 (Mythic Library E): the same number of actions; only the add button is worded differently ("Add" / "Add a
    # title"), so for the Library a difference in that one button's words alone is not a lost action (big test part 1).
    [ "$n" = library ] && [ "$(head -1 "smoke/sk-CLASSIC-p-$n.txt")" = "$(head -1 "smoke/sk-$s-p-$n.txt")" ] \
      && [ -z "$(echo "$d" | grep -v '^[<>] *$' | grep -v 'Add')" ] && d=""
    sk "$s $n: the same actions as the current look ($(head -1 "smoke/sk-CLASSIC-p-$n.txt"))" "${d:-same}" "same"
  done
done
# Negative control (review B N2): the same list with one action taken out must compare as different.
sed '3d' smoke/sk-CLASSIC-p-home.txt > smoke/sk-control.txt
sk "control: one missing action is seen" "$(diff -q smoke/sk-CLASSIC-p-home.txt smoke/sk-control.txt > /dev/null && echo same || echo differ)" "differ"
hook --es test_skin set:CLASSIC > /dev/null
for s in ARENA ARCHIPELAGO ORBIT; do show_png "sk-$s-home"; done
check f1-skin
echo "F1-SKIN device checks failed: $sk_fail"
crashes=$((crashes + sk_fail))
fi
