# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "BIG2"; then
step "BIG2 big test part 2 (D864): big text and small screens on every skin page; lists cut-off, overlapping and too-small parts"
# Hobbies Test only, made-up titles (test_p8home). Every page of each skin is opened on a small screen (the CI emulator's
# own 320 x 640 dp) and with 200 % text on the S26 Ultra's 411 x 891 dp; the Homes also at 130 % text on the small screen.
# Each view is checked from its UI dump (parts off the screen's sides, text over text, two tap targets over each other,
# tap targets under 44 dp) and printed as a small picture. Hard failures: the app stops, or a page's title is missing.
b2_fail=0
b2() { if [ "$2" = "$3" ]; then echo "OK: $1"; else echo "FAILED: $1 (got '$2', expected '$3')"; b2_fail=$((b2_fail + 1)); fi; }
b2_alive() { [ -n "$(timeout 15 adb shell pidof $PKG | tr -d '\r')" ] && echo yes || echo no; }
b2_restart() { adb shell am force-stop $PKG; timeout 60 adb shell am start -W -n $ACT > /dev/null; sleep 7; }
b2_open() { timeout 60 adb shell am start -W -n $ACT --es open_route "$1" > /dev/null; sleep 4; }
b2_shot() {
  adb exec-out screencap -p > "smoke/$1.png"
  python3 -I - "smoke/$1.png" "smoke/$1.jpg" <<'PY' 2> /dev/null && { echo "=====JPG $1"; base64 -w0 "smoke/$1.jpg"; echo; echo "=====END $1"; }
import sys
from PIL import Image
im = Image.open(sys.argv[1]).convert("RGB"); im.thumbnail((480, 1100)); im.save(sys.argv[2], quality=70)
PY
  [ -f "smoke/$1.jpg" ] || show_png "$1"
}
# b2_check <dump name> <label>: prints B2ISSUE lines for this view (informational).
b2_check() { python3 -I - "smoke/$1-ui.xml" "$2" "$(adb shell wm density | grep -o '[0-9]*' | tail -1)" <<'PY'
import re, sys, xml.etree.ElementTree as ET
path, label, dens = sys.argv[1], sys.argv[2], int(sys.argv[3] or 160)
try: root = ET.parse(path).getroot()
except Exception as e: print("B2ISSUE %s dump unreadable" % label); sys.exit(0)
def b(n):
    m = re.findall(r"\d+", n.get("bounds", "")); return tuple(map(int, m)) if len(m) == 4 else None
nodes = [n for n in root.iter("node") if n.get("package", "").startswith("com.hobbies")]
if not nodes: print("B2ISSUE %s no app nodes" % label); sys.exit(0)
W = max(b(n)[2] for n in nodes if b(n)); dp = lambda px: px * 160.0 / dens
parent = {c: p for p in root.iter() for c in p}
def anc(a, c):
    while c in parent:
        c = parent[c]
        if c is a: return True
    return False
def words(n):
    w = (n.get("text") or n.get("content-desc") or "").strip()[:40]
    if not w:  # an unnamed target: name it by the first words inside it
        w = next(((c.get("text") or c.get("content-desc") or "").strip()[:30] for c in n.iter("node") if (c.get("text") or c.get("content-desc") or "").strip()), "")
    x1, y1, x2, y2 = b(n)
    return "%s@%d,%d-%d,%d" % (w, dp(x1), dp(y1), dp(x2), dp(y2))
# A target cut by the edge of a scrolling list (only part of it in view) is not too small: skip it for the size check.
scrolls = [b(n) for n in nodes if n.get("scrollable") == "true" and b(n)]
def cut(n):
    x1, y1, x2, y2 = b(n)
    return any(abs(y2 - s[3]) <= 2 or abs(y1 - s[1]) <= 2 for s in scrolls if s[0] <= x1 and x2 <= s[2] and s[1] <= y1 and y2 <= s[3])
issues = []
texts = [n for n in nodes if (n.get("text") or "").strip() and b(n)]
clicks = [n for n in nodes if n.get("clickable") == "true" and b(n)]
for n in texts + clicks:
    x1, y1, x2, y2 = b(n)
    if x2 - x1 > 0 and (x1 < -2 or x2 > W + 2): issues.append("off-side '%s' %s" % (words(n), (x1, x2)))
for n in clicks:
    x1, y1, x2, y2 = b(n); w, h = dp(x2 - x1), dp(y2 - y1)
    if 0 < min(w, h) < 44 and not cut(n): issues.append("small-target '%s' %.0fx%.0f dp" % (words(n), w, h))
def inter(a, c):
    ax1, ay1, ax2, ay2 = b(a); cx1, cy1, cx2, cy2 = b(c)
    ix, iy = min(ax2, cx2) - max(ax1, cx1), min(ay2, cy2) - max(ay1, cy1)
    return ix > 4 and iy > 4 and ix * iy
for i, a in enumerate(texts):
    for c in texts[i + 1:]:
        if anc(a, c) or anc(c, a): continue
        if inter(a, c): issues.append("text-over-text '%s' / '%s'" % (words(a), words(c)))
for i, a in enumerate(clicks):
    for c in clicks[i + 1:]:
        if anc(a, c) or anc(c, a): continue
        ov = inter(a, c)
        if ov and ov > 0.25 * min((b(a)[2]-b(a)[0])*(b(a)[3]-b(a)[1]), (b(c)[2]-b(c)[0])*(b(c)[3]-b(c)[1])):
            issues.append("target-over-target '%s' / '%s'" % (words(a), words(c)))
for s in sorted(set(issues))[:25]: print("B2ISSUE %s %s" % (label, s))
print("B2VIEW %s issues=%d" % (label, len(set(issues))))
PY
}
r=$(hook --es test_create_hero KNIGHT); echo "$r" | head -1
r=$(hook --es test_p8home wyrm); echo "$r" | head -2
timeout 15 adb logcat -b crash -c > /dev/null 2>&1
B2_SCREENS="home|Home hero|Hero m/companions|Companions world|Village m/wardrobe|Wardrobe library|Library m/cards|Card_book stats|Stats settings|Settings m/sanctuary|Sanctuary"
b2_scale=$(timeout 20 adb shell settings get system font_scale | tr -d '\r'); case $b2_scale in ''|null) b2_scale=1.0 ;; esac
# cfg: name | wm size | wm density | font scale | screens
for cfg in "small|reset|reset|1.0|all" "big|720x1560|280|2.0|all" "smallbig|reset|reset|1.3|home"; do
  IFS='|' read -r cn csize cden cfont cwhich <<< "$cfg"
  # the Homes at 130 % text also get the long made-up titles (the longest words a card has to fit)
  [ "$cn" = smallbig ] && { r=$(hook --es test_p8home long); echo "$r" | head -2; }
  adb shell wm size "$csize"; adb shell wm density "$cden"
  timeout 20 adb shell settings put system font_scale "$cfont" > /dev/null 2>&1; sleep 3
  for s in ARENA ARCHIPELAGO ORBIT; do
    hook --es test_skin "set:$s" > /dev/null
    b2_restart
    for e in $B2_SCREENS; do
      route=${e%%|*}; want=${e#*|}; want=${want//_/ }; n=$(echo "$route" | tr '/' '-')
      [ "$cwhich" = home ] && [ "$route" != home ] && continue
      [ "$route" = home ] && b2_restart || b2_open "$route"
      a=$(b2_alive); b2 "$cn $s $route: the app is still running" "$a" "yes"
      [ "$a" = yes ] || { traces "BIG2-$cn-$s-$n"; b2_restart; continue; }
      dump_ui "b2-$cn-$s-$n" > /dev/null
      b2 "$cn $s $route: shows \"$want\"" "$([ "$(grep -c "text=\"$want\"\|content-desc=\"$want" "smoke/b2-$cn-$s-$n-ui.xml")" -ge 1 ] && echo yes || echo no)" "yes"
      b2_check "b2-$cn-$s-$n" "$cn/$s/$route"
      b2_shot "b2-$cn-$s-$n"
    done
  done
done
adb shell wm size reset; adb shell wm density reset
timeout 20 adb shell settings put system font_scale "$b2_scale" > /dev/null 2>&1; sleep 2
# only this app's crashes count (a size change can make the emulator's own launcher stop; that is not the app)
fatal=$(timeout 15 adb logcat -b crash -d 2> /dev/null | grep -A1 "FATAL EXCEPTION" | grep -c "Process: $PKG")
b2 "no app crash recorded during the section" "$fatal" "0"
[ "$fatal" != 0 ] && timeout 15 adb logcat -b crash -d 2> /dev/null | head -60
hook --es test_skin set:CLASSIC > /dev/null
r=$(hook --es test_p8home clean); echo "$r" | head -1
echo "BIG2 device checks failed: $b2_fail"
crashes=$((crashes + b2_fail))
fi
