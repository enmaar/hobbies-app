# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "P6-11"; then
step "P6-11 endgame ranks display (D269 A, looks only, save-free), Hobbies Test only"
# Ranks follow the saved hero's level (30/40/50/65/80, never below the highest level reached); the Settings switch is
# off by default and stays on this phone; showing ranks never changes the saved hero, claims or gold. The badge is
# checked on the real Hero screen through a memory-only preview level (the test hero is far below level 30).
p611_fail=0
p611() { if [ "$2" = "$3" ]; then echo "P6-11 ok: $1"; else echo "P6-11 FAILED: $1 (got '$2', expected '$3')"; p611_fail=$((p611_fail + 1)); fi; }
r=$(hook --es test_p611 get)
if [ "$(val "$r" RANK)" = "nohero" ]; then hook --es test_create_hero MONK | head -2; r=$(hook --es test_p611 get); fi
echo "$r" | grep -E "^(RANKS_ON|PREVIEW|LEVEL|PEAK|RANK|NEXT_LEVEL|BADGE_SHOWN)="
p611 "switch off by default, no badge" "$(val "$r" RANKS_ON)/$(val "$r" BADGE_SHOWN)" "false/none"
lvl=$(val "$r" LEVEL); want=0; for t in 30 40 50 65 80; do [ "${lvl:-0}" -ge $t ] && want=$((want + 1)); done
p611 "the real hero's rank matches its level" "$(val "$r" RANK)" "$want"
r=$(hook --es test_p611 "calc:29/0,calc:30/0,calc:49/50,calc:200/200")
p611 "level starts and the highest level reached" "$(echo "$r" | grep '^RANK_CALC=' | cut -d= -f2 | tr '\n' ' ')" "0 1 3 5 "
r=$(hook --es test_p611 "on,preview:52")
p611 "switch on with a preview level shows rank 3" "$(val "$r" RANKS_ON)/$(val "$r" BADGE_SHOWN)" "true/3"
p611 "ranks never change the saved hero, claims or gold" "$(val "$r" HERO_HASH)/$(val "$r" CLAIMS)/$(val "$r" GOLD)" "$(val "$r" HERO_HASH_BEFORE)/$(val "$r" CLAIMS_BEFORE)/$(val "$r" GOLD_BEFORE)"
timeout 60 adb shell am start -W -n $ACT --es open_route hero > /dev/null; sleep 6
dump_ui p611-hero > /dev/null
for i in 1 2 3; do
  grep -q 'rank 3 of 5' smoke/p611-hero-ui.xml && break
  swipe_down_once 600 edge; sleep 2; dump_ui p611-hero > /dev/null
done
p611 "Hero shows the rank badge" "$(grep -c 'rank 3 of 5' smoke/p611-hero-ui.xml | awk '{print ($1>0)?"yes":"no"}')" "yes"
adb exec-out screencap -p > smoke/p611-hero.png
# P6-11b (D685-D687, backup format 32): the opt-in ascension marks through the real store. The test hero is lifted to
# level 66 (rank 4 reached) for this part only (TEST ONLY) and written back exactly at the end. Looks only: nothing else
# in the hero moves.
r=$(hook --es test_p611 "preview:,lift:66")
echo "$r" | grep -E "^(AVAILABLE|HELD|MARKS|PROBLEM)="
p611 "lifted hero: rank 1 can be taken, none taken yet" "$(val "$r" AVAILABLE)/$(val "$r" HELD)" "1/0"
h0=$(val "$r" HERO_HASH_BEFORE)
r=$(hook --es test_p611 "failcopy,ascend:1")
p611 "first ascension without its safety copy writes nothing (fail closed)" "$(val "$r" RESULT)/$(val "$r" HELD)/$(val "$r" MARKS)" "NO_BACKUP/0/0"
r=$(hook --es test_p611 "ascend:2")
p611 "ranks are taken in order" "$(val "$r" RESULT)/$(val "$r" HELD)" "REFUSED/0"
r=$(hook --es test_p611 "ascend:1")
p611 "rank 1 taken after a checked safety copy" "$(val "$r" RESULT)/$(val "$r" HELD)/$(val "$r" COPY_AT | awk '{print ($1>0)?"copy":"none"}')" "SAVED/1/copy"
r=$(hook --es test_p611 "ascend:2,ascend:3")
p611 "ranks 2 and 3 taken" "$(val "$r" HELD)/$(val "$r" ASC_TITLES)" "3/3"
p611 "ascending changed nothing else in the hero (claims, gold, level, ledger)" "$(val "$r" OTHER_HASH)" "$(val "$r" OTHER_BEFORE)"
r=$(hook --es test_p611 "cancel:3")
p611 "Undo inside the window adds a cancel mark" "$(val "$r" RESULT)/$(val "$r" HELD)/$(val "$r" MARKS)/$(val "$r" CANCELS)" "SAVED/2/4/1"
r=$(hook --es test_p611 "ascend:3")
p611 "the rank can be taken again" "$(val "$r" RESULT)/$(val "$r" HELD)/$(val "$r" UNDOABLE)" "SAVED/3/3"
r=$(hook --es test_p611 "delayed:3")
p611 "a delayed Undo never cancels the rank taken again" "$(val "$r" DELAYED_STEPS)/$(val "$r" RESULT)/$(val "$r" HELD)/$(val "$r" PROBLEM)" "SAVED/SAVED/REFUSED/3/none"
r=$(hook --es test_p611 "age,cancel:3")
p611 "after the window the rank stays" "$(val "$r" RESULT)/$(val "$r" HELD)/$(val "$r" UNDOABLE)/$(val "$r" PROBLEM)" "REFUSED/3/none/none"
r=$(hook --es test_p611 backup); echo "$r" | grep -E "^(BACKUP|FILE_VERSION|FILE_SAME|OLDER_APP_REFUSES)="
p611 "backup is format $BACKUP_FORMAT_NOW, holds the marks, a format-31 app refuses it" "$(val "$r" BACKUP):$(val "$r" FILE_VERSION):$(val "$r" FILE_SAME):$(val "$r" OLDER_APP_REFUSES)" "ok:$BACKUP_FORMAT_NOW:true:true"
r=$(hook --es test_p611 "touch,restore"); echo "$r" | grep -E "^(RESTORE|RESTORED_SAME|HELD|PROBLEM)="
p611 "restore brings the marks back exactly" "$(val "$r" RESTORE):$(val "$r" RESTORED_SAME):$(val "$r" HELD):$(val "$r" PROBLEM)" "Restored:true:3:none"
r=$(hook --es test_p611 "stale:4")
p611 "a tap from before the restore saves nothing" "$(val "$r" RESULT)/$(val "$r" HELD)/$(val "$r" AVAILABLE)" "BLOCKED/3/4"
timeout 60 adb shell am start -W -n $ACT --es open_route hero > /dev/null; sleep 6
dump_ui p611b-hero > /dev/null
for i in 1 2 3; do
  grep -q 'rank 3 of 5' smoke/p611b-hero-ui.xml && break
  swipe_down_once 600 edge; sleep 2; dump_ui p611b-hero > /dev/null
done
p611 "Hero shows the rank taken (3), not the rank reached (4)" "$(grep -c 'rank 3 of 5' smoke/p611b-hero-ui.xml | awk '{print ($1>0)?"yes":"no"}')/$(grep -c 'rank 4 of 5' smoke/p611b-hero-ui.xml)" "yes/0"
adb exec-out screencap -p > smoke/p611b-hero.png
r=$(hook --es test_p611 "ascend:4")
p611 "rank 4 taken" "$(val "$r" RESULT)/$(val "$r" HELD)" "SAVED/4"
r=$(hook --es test_p611 "ascend:5")
p611 "rank 5 is not reached at level 66" "$(val "$r" RESULT)/$(val "$r" HELD)" "REFUSED/4"
r=$(hook --es test_p611 "unlift,backup")  # a fresh newest backup of the real test hero for the later sections
p611 "the test hero is written back exactly" "$(val "$r" UNLIFT)/$(val "$r" HERO_HASH)/$(val "$r" HELD)" "ok/$h0/0"
r=$(hook --es test_p611 "off,preview:")
p611 "switch off again, preview cleared" "$(val "$r" RANKS_ON)/$(val "$r" PREVIEW)/$(val "$r" BADGE_SHOWN)" "false/none/none"
timeout 60 adb shell am start -W -n $ACT --es open_route hero > /dev/null; sleep 5
dump_ui p611-hero-off > /dev/null
# The dump must show the hero card's level line (the right part of the screen), then no rank text at all.
for i in 1 2 3; do grep -q 'text="[^"]*Level [0-9]' smoke/p611-hero-off-ui.xml && break; adb shell input swipe 300 400 300 1200 600; sleep 2; dump_ui p611-hero-off > /dev/null; done
p611 "with the switch off Hero shows the level line but no badge" "$(grep -c 'text="[^"]*Level [0-9]' smoke/p611-hero-off-ui.xml | awk '{print ($1>0)?"yes":"no"}')/$(grep -cE 'rank [0-9] of 5|Ascension' smoke/p611-hero-off-ui.xml)" "yes/0"
check p611
echo "P6-11 device checks failed: $p611_fail"
crashes=$((crashes + p611_fail))
fi
