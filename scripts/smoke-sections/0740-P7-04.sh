# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "P7-04"; then
step "P7-04 hero sync contract (P7-04a, D530-D533): online hero row with heroFormat, display row allow-list, newer/malformed format refused"
# The real hero of Hobbies Test, in memory (nothing goes online: Hobbies Test has no online profile). The section contract,
# the 20 interleavings, the two-row atomic write and the format gate on a real database are unit tested
# (P704aGoldenTest, P704aGuardTest, P704aViewTest, P704aSyncDbTest); this checks the same code on the device build.
p704_fail=0
p704() { if [ "$2" = "$3" ]; then echo "P7-04 ok: $1"; else echo "P7-04 FAILED: $1 (got '$2', expected '$3')"; p704_fail=$((p704_fail + 1)); fi; }
r=$(hook --es test_create_hero MONK); echo "$r" | head -1
r=$(hook --es test_p704a view); echo "$r" | grep -E "^(FORMAT|PENDING|LEDGER|VIEW_KEYS|VIEW_READ|VIEW_V|LEAK)="
# Review B-M1 (media cards A): the expected heroFormat is read from the code, like BACKUP_FORMAT_NOW.
p704_hf=$(grep -o 'const val HERO_FORMAT = [0-9]*' app/src/main/java/com/hobbies/tracker/rpg/HeroSections.kt | grep -o '[0-9]*$')
p704 "the online hero row carries heroFormat $p704_hf (media cards A: 3), no pending entries and no ledger" "$(val "$r" FORMAT):$(val "$r" PENDING):$(val "$r" LEDGER)" "$p704_hf:0:0"
# P7-06 C1 (D606): the view version is read from the code (v2 adds its sections).
p704_vv=$(grep -o 'const val V = [0-9]*' app/src/main/java/com/hobbies/tracker/cloud/HeroView.kt | grep -o '[0-9]*$')
p704 "the display row has only allow-listed keys, reads back strictly, version $p704_vv, nothing private" "$(val "$r" VIEW_KEYS):$(val "$r" VIEW_READ):$(val "$r" VIEW_V):$(val "$r" LEAK)" "ok:ok:$p704_vv:none"
r=$(hook --es test_p704a "newer,bad"); echo "$r" | grep -E "^(NEWER|BAD)_"
p704 "a hero written by a newer app never replaces this one" "$(val "$r" NEWER_REFUSED):$(val "$r" NEWER_SAME)" "true:true"
p704 "a hero with a malformed format never replaces this one" "$(val "$r" BAD_REFUSED):$(val "$r" BAD_SAME)" "true:true"
r=$(hook --es test_p704a same); echo "$r" | grep -E "^SAME_"
p704 "the phone's own online copy replaces the hero and nothing changes" "$(val "$r" SAME_OK):$(val "$r" SAME_SAME)" "true:true"
timeout 15 adb shell pidof $PKG > /dev/null && echo "P7-04 ok: app still running" || { echo "P7-04 FAILED: app not running"; p704_fail=$((p704_fail + 1)); }
echo "P7-04 device checks failed: $p704_fail"
crashes=$((crashes + p704_fail))
fi
