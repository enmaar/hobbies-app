# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "B12-B14"; then
step "B12-B14 look, Home and Continue bar"
# 10. B12–B14 (synthetic save): the look is saved, kept after a restart, sent to the online profile (prefs.ui), travels in
#     a backup and restores exactly; the chosen start tab opens first; every card density keeps the +1 button.
b12_fail=0
r=$(hook --es test_ui get); echo "$r"
b12 "the default look is stored as {}" "$(val "$r" UI)" "{}"
LOOK='{"density":"COMPACT","textSize":"LARGER","covers":false,"motion":"REDUCED","holo":"SOFT","accent":"ROSE","startTab":"HERO"}'
r=$(hook --es test_ui set:density=COMPACT,textSize=LARGER,covers=false,motion=REDUCED,holo=SOFT,accent=ROSE,startTab=HERO); echo "$r"
b12 "the look is saved" "$(val "$r" UI)" "$LOOK"
b12 "the look goes to the online profile (read back from its ui.* fields)" "$(val "$r" UI_SYNC)" "$LOOK"
b12 "closeout: one settings field per choice (17 since P4-03), no nested ui object" "$(val "$r" UI_SYNC_FIELDS)" "17"
adb shell am force-stop $PKG
timeout 60 adb shell am start -W -n $ACT > /dev/null
sleep 8
r=$(hook --es test_ui get)
b12 "the look is kept after a restart" "$(val "$r" UI)" "$LOOK"
dump_ui b12-start-tab
# The Hero tab's node(s), printed for the log (Compose may put the label and the selected state on different nodes).
grep -o '<node[^>]*"Hero"[^>]*>' smoke/b12-start-tab-ui.xml | head -3
# Opened on Hero = Home's "Today" heading (always on Home's first view since B1a Sanctuary, D788) is not on screen
# while the tab bar is.
started_on_hero=no
grep -q 'text="Today"' smoke/b12-start-tab-ui.xml || { grep -q '"Library' smoke/b12-start-tab-ui.xml && started_on_hero=yes; }
b12 "the app opens on the chosen start tab (Hero)" "$started_on_hero" "yes"
adb exec-out screencap -p > smoke/b12-start-hero.png
r=$(hook --es test_backup_now 1); echo "$r"
b12 "a backup with the look" "$(val "$r" BACKUP)" "ok"
daily=$(adb shell "run-as $PKG sh -c 'ls files/backups/'" | tr -d '\r' | grep '^hobbies-.*\.json$' | sort | tail -1)
adb shell "run-as $PKG sh -c 'cp files/backups/$daily files/b12.json'"
b12 "the backup file holds extras.ui" "$(adb shell "run-as $PKG cat files/b12.json" | grep -c '"density": "COMPACT"')" "1"
r=$(hook --es test_ui set:); echo "$r"
b12 "back to the default look" "$(val "$r" UI)" "{}"
r=$(hook --es test_restore_file b12.json); echo "$r"
b12 "restore the backup" "$(val "$r" RESTORE)" "Restored"
r=$(hook --es test_ui get)
b12 "the restore brings the look back exactly" "$(val "$r" UI)" "$LOOK"
r=$(hook --es test_plus_one 1); echo "$r"
b12 "core: +1 after the restore" "$(val "$r" PLUS)" "ok"
for d in COMPACT NORMAL LARGE; do
  hook --es test_ui set:density=$d > /dev/null
  n=$(plus_on_home b12-home-$d)
  [ "${n:-0}" -ge 1 ] && b12 "$d cards keep the +1 button on Home" "yes" "yes" || b12 "$d cards keep the +1 button on Home" "none found" "yes"
  adb exec-out screencap -p > smoke/b12-home-$d.png
done
hook --es test_ui set:density=COMPACT,textSize=LARGEST > /dev/null
n=$(plus_on_home b12-home-largest)
[ "${n:-0}" -ge 1 ] && b12 "largest text: +1 still on Home" "yes" "yes" || b12 "largest text: +1 still on Home" "none found" "yes"
timeout 60 adb shell am start -W -n $ACT --es open_route settings/appearance > /dev/null
sleep 5
dump_ui b12-appearance > /dev/null
b12 "Settings › Appearance opens with its live preview" "$(grep -c 'text="Live preview"' smoke/b12-appearance-ui.xml)" "1"
# B13: your own Home order and a hidden moment are saved, synced, kept in a backup and restored exactly; Home shows
#      the "hidden" line (titles stay in Library); Settings › Home & moments opens.
ORDER='{"homeOrder":"PINNED","momentOrder":["BEDTIME","CAR","QUICK","KOBO","DECK","BIG_SCREEN"],"hidden":["DECK"]}'
# (Single quotes inside, so the phone's shell passes the | through instead of reading it as a pipe.)
r=$(hook --es test_ui "'set:homeOrder=PINNED,momentOrder=BEDTIME|CAR|QUICK|KOBO|DECK|BIG_SCREEN,hidden=DECK'"); echo "$r"
b12 "B13: your order and a hidden moment are saved" "$(val "$r" UI)" "$ORDER"
b12 "B13: they go to the online profile (ui.* fields)" "$(val "$r" UI_SYNC)" "$ORDER"
n=$(plus_on_home b13-home-hidden)
# The "hidden" line is at the end of Home: scroll to its "Change" link first.
scroll_to "Change" > /dev/null
dump_ui b13-home-hidden-end > /dev/null
b12 "B13: Home says one moment is hidden" "$(grep -c '1 hidden: [^"]*Their titles stay in Library.' smoke/b13-home-hidden-end-ui.xml)" "1"
[ "${n:-0}" -ge 1 ] && b12 "B13: +1 still on Home with your order" "yes" "yes" || b12 "B13: +1 still on Home with your order" "none found" "yes"
adb exec-out screencap -p > smoke/b13-home-order.png
r=$(hook --es test_backup_now 1); echo "$r"
b12 "B13: a backup with the order" "$(val "$r" BACKUP)" "ok"
daily=$(adb shell "run-as $PKG sh -c 'ls files/backups/'" | tr -d '\r' | grep '^hobbies-.*\.json$' | sort | tail -1)
adb shell "run-as $PKG sh -c 'cp files/backups/$daily files/b13.json'"
hook --es test_ui set: > /dev/null
r=$(hook --es test_restore_file b13.json); echo "$r"
b12 "B13: restore the backup" "$(val "$r" RESTORE)" "Restored"
r=$(hook --es test_ui get)
b12 "B13: the restore brings the order and hidden moment back" "$(val "$r" UI)" "$ORDER"
timeout 60 adb shell am start -W -n $ACT --es open_route settings/home > /dev/null
sleep 5
dump_ui b13-home-settings > /dev/null
b12 "B13: Settings › Home & moments opens" "$(grep -c 'text="Order on Home"' smoke/b13-home-settings-ui.xml)" "1"
# B14: the Continue bar has its own space above the tabs; per-screen switches, Hide for today and one line work; on
#      Home it steps aside while the top card is the same moment; its choices never reach sync or a backup.
hook --es test_ui set: > /dev/null
r=$(hook --es test_bar get); echo "$r"
b12 "B14: default bar choices are stored as {}" "$(val "$r" BAR)" "{}"
b12 "B14: bar choices are not sent to the online profile" "$(val "$r" BAR_SYNCED)" "false"
b12 "B14: the bar shows on Hero" "$(bar_on hero b14-hero)" "1"
adb exec-out screencap -p > smoke/b14-hero-bar.png
# At the top of Home the bar steps aside only when the top card is mostly on screen (depends on the emulator's screen
# size), so that rule is covered by ContinueBarRulesTest; here it is printed for the report.
echo "B14 info: Continue bars at the top of Home: $(bar_on home b14-home-top)"
W=$(adb shell wm size | grep -o '[0-9]*x[0-9]*' | tail -1 | cut -dx -f1); H=$(adb shell wm size | grep -o '[0-9]*x[0-9]*' | tail -1 | cut -dx -f2)
[ -z "$W" ] && { W=320; H=640; }
for i in 1 2 3 4 5 6; do adb shell input swipe $((W / 2)) $((H * 3 / 4)) $((W / 2)) $((H / 4)) 300; sleep 1; done; sleep 2
dump_ui b14-home-scrolled > /dev/null
b12 "B14: after scrolling down Home, the bar comes back" "$(grep -c 'content-desc="Continue bar options"' smoke/b14-home-scrolled-ui.xml)" "1"
adb exec-out screencap -p > smoke/b14-home-scrolled.png
hook --es test_bar set:onHero=false > /dev/null
b12 "B14: switched off on Hero" "$(bar_on hero b14-hero-off)" "0"
r=$(hook --es test_bar set:hiddenOn=today); echo "$r"
b12 "B14: Hide for today hides it" "$(bar_on hero b14-hero-hidden)" "0"
b12 "B14: Hide for today is not sent to the online profile" "$(val "$r" BAR_SYNCED)" "false"
hook --es test_bar set:small=true > /dev/null
b12 "B14: one-line bar on Hero" "$(bar_on hero b14-hero-small)" "1"
adb exec-out screencap -p > smoke/b14-hero-small.png
hook --es test_ui set:textSize=LARGEST > /dev/null
hook --es test_bar set: > /dev/null
b12 "B14: largest text still shows the bar (one line)" "$(bar_on hero b14-hero-largest)" "1"
hook --es test_ui set: > /dev/null
timeout 60 adb shell am start -W -n $ACT --es open_route settings/home > /dev/null; sleep 5
scroll_to "Continue bar" > /dev/null 2>&1
dump_ui b14-settings > /dev/null
b12 "B14: Settings › Home & moments has the Continue bar switches" "$(grep -c 'text="On Hero"' smoke/b14-settings-ui.xml)" "1"
hook --es test_ui set: > /dev/null
check b12
echo "B12-B14 device checks failed: $b12_fail"
crashes=$((crashes + b12_fail))

fi
