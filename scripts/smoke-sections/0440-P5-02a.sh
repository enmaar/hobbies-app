# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "P5-02a"; then
step "P5-02a next reward bar (D178), Hobbies Test only"
# The bar on the real hero: on Hero by default, on Home only after the Settings switch; every number has a unit, unknown
# lengths show no number, calm wording, the pin wins; computing and showing it never changes the saved hero or its claims;
# its choices stay on this phone (never in a game backup).
p502a_fail=0
p502a() { if [ "$2" = "$3" ]; then echo "P5-02a ok: $1"; else echo "P5-02a FAILED: $1 (got '$2', expected '$3')"; p502a_fail=$((p502a_fail + 1)); fi; }
r=$(hook --es test_p502a get)
if [ "$(val "$r" SHOWN)" = "nohero" ]; then hook --es test_create_hero MONK | head -2; r=$(hook --es test_p502a get); fi
echo "$r" | grep -E "^(HOME_ON|PIN|COUNT|SHOWN|KINDS|UNITS_OK|UNKNOWN_NUMBERS|CALM_WORDS)="
p502a "Home switch off by default, nothing pinned" "$(val "$r" HOME_ON)/$(val "$r" PIN)" "false/none"
p502a "the bar has a next reward (level always qualifies)" "$([ "$(val "$r" SHOWN)" != none ] && [ -n "$(val "$r" SHOWN)" ] && echo yes || echo no)" "yes"
p502a "every number has a unit; unknown shows no number; calm words" "$(val "$r" UNITS_OK)/$(val "$r" UNKNOWN_NUMBERS)/$(val "$r" CALM_WORDS)" "true/0/0"
p502a "computing the bar never changes the saved hero or claims" "$(val "$r" HERO_HASH)/$(val "$r" CLAIMS)" "$(val "$r" HERO_HASH_BEFORE)/$(val "$r" CLAIMS_BEFORE)"
timeout 60 adb shell am start -W -n $ACT --es open_route hero > /dev/null; sleep 6
dump_ui p502a-hero > /dev/null
# The bar is the item right below the hero card in a lazy list: since the hero card grew (P5-04a..P5-08a) it can sit
# below the first screen and is then not in the dump. Scroll down (at most 4 times), as the P4-07 settings check does.
if ! grep -q 'Next reward' smoke/p502a-hero-ui.xml; then
  echo "P5-02a: bar not on the first Hero screen ($(grep -o 'text="[^"]\{1,40\}"' smoke/p502a-hero-ui.xml | head -6 | tr '\n' ' ')); scrolling"
  # The Hobbies Test hero card carries the motion and companion test pickers, so it can take more than one screen.
  for i in 1 2 3 4; do
    swipe_down_once 600 edge; sleep 2; dump_ui p502a-hero > /dev/null
    grep -q 'Next reward' smoke/p502a-hero-ui.xml && break
    echo "P5-02a: scroll $i: $(grep -o 'text="[^"]\{1,40\}"' smoke/p502a-hero-ui.xml | head -4 | tr '\n' ' ')"
  done
fi
p502a "Hero shows the bar" "$(grep -c 'Next reward' smoke/p502a-hero-ui.xml | awk '{print ($1>0)?"yes":"no"}')" "yes"
adb shell am force-stop $PKG; sleep 2; timeout 60 adb shell am start -W -n $ACT > /dev/null; sleep 8
dump_ui p502a-home-off > /dev/null
# B1a Sanctuary (D788): "Today" (always on the first view) proves Home; What now? may sit just below it now.
p502a "a fresh start opens on Home (Today is there, the Hero tiles are not)" "$(grep -c 'text="Today"' smoke/p502a-home-off-ui.xml | awk '{print ($1>0)?"yes":"no"}')/$(grep -c 'content-desc="Sticker book, ' smoke/p502a-home-off-ui.xml)" "yes/0"
p502a "Home has no bar while the switch is off" "$(grep -c 'Next reward' smoke/p502a-home-off-ui.xml)" "0"
r=$(hook --es test_p502a "home:on,pin:level")
p502a "switch on and pin the level: the bar shows it" "$(val "$r" HOME_ON)/$(val "$r" PIN)/$(val "$r" SHOWN)" "true/level/level"
p502a "pinning never changes the saved hero" "$(val "$r" HERO_HASH)" "$(val "$r" HERO_HASH_BEFORE)"
adb shell am force-stop $PKG; sleep 2; timeout 60 adb shell am start -W -n $ACT > /dev/null; sleep 8
dump_ui p502a-home-on > /dev/null
cp smoke/p502a-home-on-ui.xml smoke/p502a-home-on0-ui.xml   # the unscrolled view proves Home below
# B1a: the bar sits after every moment (round 2, F10), a few scrolls down; swipes follow the screen size.
psz=$(adb shell wm size | grep -o '[0-9]*x[0-9]*' | tail -1); psw=${psz%x*}; psh=${psz#*x}
for ps in 1 2 3 4 5 6; do
  grep -q 'Next reward' smoke/p502a-home-on-ui.xml && break
  adb shell input swipe $((psw / 2)) $((psh * 7 / 10)) $((psw / 2)) $((psh * 3 / 10)) 400; sleep 2; dump_ui p502a-home-on > /dev/null
done
p502a "again on Home" "$(grep -c -e 'text="Today"' -e 'What now' smoke/p502a-home-on0-ui.xml | awk '{print ($1>0)?"yes":"no"}')/$(grep -c 'content-desc="Sticker book, ' smoke/p502a-home-on-ui.xml)" "yes/0"
p502a "Home shows the bar after the switch" "$(grep -c 'Next reward' smoke/p502a-home-on-ui.xml | awk '{print ($1>0)?"yes":"no"}')" "yes"
rb=$(hook --es test_backup_now 1); echo "$rb" | head -2
p502anewest=$(adb shell "run-as $PKG sh -c 'ls files/backups/'" | tr -d '\r' | grep '^hobbies-.*\.json$' | sort | tail -1)
# The choices would show up as "onHome" (the switch) if they ever leaked into the backed-up settings or UI extra.
p502a "the bar's choices are not in the game backup" "$(adb shell "run-as $PKG grep -c -e onHome -e reward_bar files/backups/$p502anewest" | tr -d '\r')" "0"
r=$(hook --es test_p502a "home:off,pin:")
p502a "switched off and unpinned again" "$(val "$r" HOME_ON)/$(val "$r" PIN)" "false/none"
check p502a
echo "P5-02a device checks failed: $p502a_fail"
crashes=$((crashes + p502a_fail))
fi
