# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "P5-07a"; then
step "P5-07a boss on Home (D214 = A, D324): face-and-shoulders card with the locked stage plan, Hobbies Test only"
# Uses the P5-06a hook (TEST ONLY) to switch encounters on and add one made-up running series with a +1, then opens Home
# and reads the boss card's description: the boss, its HP and "Stage n of 7" from the fight's locked 15 % plan (no
# "(preview)" marker). Stages, ids and pictures are display only in P5-07a (nothing saved or paid); the stage rules, the
# gallery lock (B30-T03) and the hit trigger are unit-tested (P507aTest).
p507a_fail=0
p507a() { if [ "$2" = "$3" ]; then echo "P5-07a ok: $1"; else echo "P5-07a FAILED: $1 (got '$2', expected '$3')"; p507a_fail=$((p507a_fail + 1)); fi; }
r=$(hook --es test_create_hero MONK); echo "$r" | head -1
r=$(hook --es test_p506a "reset,on,add,ep:1,round,plus"); echo "$r" | grep -E "^(ON|FIGHTS|STAGES|PLUS)="
p507a "a fight with a locked stage plan exists" "$(val "$r" ON)/$(val "$r" STAGES)" "true/15"
adb shell am force-stop $PKG; timeout 60 adb shell am start -W -n $ACT > /dev/null; sleep 6
# B1a: the boss row sits after your moments now: scroll Home to its end before reading it.
sz=$(adb shell wm size | grep -o '[0-9]*x[0-9]*' | tail -1); sw=${sz%x*}; sh=${sz#*x}
for k in 1 2 3; do adb shell input swipe $((sw / 2)) $((sh * 7 / 10)) $((sw / 2)) $((sh / 5)) 300; sleep 1; done
dump_ui p507a-home
p507a "Home shows the boss card with its stage line" "$(grep -c 'content-desc="Boss [^"]*Stage [0-9]* of 7' smoke/p507a-home-ui.xml)" "1"
p507a "the stage line is the fight's locked plan, not the switched-off preview" "$(grep -c 'content-desc="Boss [^"]*(preview)' smoke/p507a-home-ui.xml)" "0"
r=$(hook --es test_p506a "reset,round"); p507a "cleaned up for later sections (fights are on since P5-06b)" "$(val "$r" FIGHTS)" "none"
echo "P5-07a device checks failed: $p507a_fail"
crashes=$((crashes + p507a_fail))
fi
