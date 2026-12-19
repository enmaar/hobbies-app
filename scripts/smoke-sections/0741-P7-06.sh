# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "P7-06"; then
step "P7-06 C1 hero display rows (D606): view v2 sections and today's row built from the real hero, allow-list, never-list, strict read"
# The real hero and history of Hobbies Test, in memory (nothing goes online: Hobbies Test has no online profile). The
# section contract, privacy pairs, reader rules, the change key and the writes on a real database are unit tested
# (P706ViewTest, P706GuardTest, P706TodayTest, P706SyncDbTest); this checks the same code on the device build.
p706_fail=0
p706() { if [ "$2" = "$3" ]; then echo "P7-06 ok: $1"; else echo "P7-06 FAILED: $1 (got '$2', expected '$3')"; p706_fail=$((p706_fail + 1)); fi; }
r=$(hook --es test_create_hero MONK); echo "$r" | head -1
r=$(hook --es test_p706 rows); echo "$r" | grep -E "^(VIEW_V|VIEW_READ|SEC_UNKNOWN|SEC_HIDDEN|SIZE_OK|TODAY|TODAY_READ|TODAY_SECS|TODAY_SAME|LEAK)="
p706_vv=$(grep -o 'const val V = [0-9]*' app/src/main/java/com/hobbies/tracker/cloud/HeroView.kt | grep -o '[0-9]*$')
p706 "the view is version $p706_vv, reads back strictly, every section known and shown, under the size cap" "$(val "$r" VIEW_V):$(val "$r" VIEW_READ):$(val "$r" SEC_UNKNOWN):$(val "$r" SEC_HIDDEN):$(val "$r" SIZE_OK)" "$p706_vv:ok:none:0:true"
p706 "today's row is built, reads back strictly with its sections, and the same clock builds the same row" "$(val "$r" TODAY):$(val "$r" TODAY_READ):$(val "$r" TODAY_SAME)" "built:ok:true"
[ "$(val "$r" TODAY_SECS)" -ge 3 ] 2>/dev/null && echo "P7-06 ok: today's row shows at least numbers, streak and progress" || { echo "P7-06 FAILED: today's sections ($(val "$r" TODAY_SECS))"; p706_fail=$((p706_fail + 1)); }
p706 "no never-listed or private key in either row" "$(val "$r" LEAK)" "none"
timeout 15 adb shell pidof $PKG > /dev/null && echo "P7-06 ok: app still running" || { echo "P7-06 FAILED: app not running"; p706_fail=$((p706_fail + 1)); }
echo "P7-06 device checks failed: $p706_fail"
crashes=$((crashes + p706_fail))
fi
