# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "MEDIA-C"; then
step "MEDIA-C media card lists and pictures C1 (D650-D655): mock answers settled into a list, mock pictures, Hobbies Test only"
# Made-up title and cards only (MediaCHooks); no AI, no money (the "answers" are written by the hook; the pictures come from
# the free mock route). Names are never printed. `reset` removes the title and its list again at the end.
mc_fail=0
mc() { if [ "$2" = "$3" ]; then echo "MEDIA-C ok: $1"; else echo "MEDIA-C FAILED: $1 (got '$2', expected '$3')"; mc_fail=$((mc_fail + 1)); fi; }
mc_ok() { mc "$1: valid, counts explained, never online" "$(val "$2" PROBLEM)/$(val "$2" INVARIANT)/$(val "$2" CLOUD_CLEAN)" "none/true/true"; }
r=$(hook --es test_create_hero MONK); echo "$r" | head -1
r=$(hook --es test_p511 "round")
r=$(hook --es test_mediac "reset"); mc "on in Hobbies Test, nothing of this hook saved" "$(val "$r" ON)/$(val "$r" SETS)/$(val "$r" MADE)" "true/0/0"
r=$(hook --es test_mediac "add"); mc "a started title without a list wants one" "$(val "$r" WANTED)/$(val "$r" MADE)" "1/1"
r=$(hook --es test_mediac "list")
mc "request carries only title, type and guide" "$(val "$r" BRIEF_OK)" "true"
mc "settle: one card re-asked once; caps 3 Deity, 4 Legendary" "$(val "$r" ASKED)/$(val "$r" CARDS)/$(val "$r" DEITY)/$(val "$r" LEGENDARY)" "1/14/3/4"
mc "story steps and the list written" "$(val "$r" STEPS)/$(val "$r" LIST)/$(val "$r" SETS)" "0-20-40-60-80-100/ok/1"; mc_ok "list" "$r"
r=$(hook --es test_mediac "again"); mc "a list is written once" "$(val "$r" LIST)/$(val "$r" SETS)" "exists/1"
r=$(hook --es test_mediac "round"); mc "the start's cards are earned" "$([ "$(val "$r" OWNED)" -ge 2 ] 2>/dev/null && echo yes || echo no)" "yes"; mc_ok "round" "$r"
r=$(hook --es test_mediac "refuse"); echo "MEDIA-C other askable jobs before the refusal: $(val "$r" OTHER_ASKABLE)"
mc "one card's round 1 refused twice for free" "$(val "$r" R1_REFUSED)" "true"
r=$(hook --es test_mediac "paint")
mc "every owned card painted (mock); the refused one by exactly one gentle round" "$(val "$r" ALL_PAINTED)/$(val "$r" ONE_EACH)/$(val "$r" GENTLE)" "true/true/1"
mc "pictures match owned cards" "$(val "$r" PICTURES)" "$(val "$r" OWNED)"; mc_ok "paint" "$r"
mc_jobs=$(val "$r" JOBS)
r=$(hook --es test_mediac "repaint"); mc "a second pass asks nothing again" "$(val "$r" JOBS)/$(val "$r" ALL_PAINTED)/$(val "$r" GENTLE)" "$mc_jobs/true/1"
# The app must still start with painted media cards saved (this check does not open the card book; that is a phone look).
timeout 60 adb shell am start -W -n $ACT > /dev/null; sleep 5
mc "app still running with painted media cards" "$([ -n "$(timeout 15 adb shell pidof $PKG | tr -d '\r')" ] && echo yes || echo no)" "yes"
r=$(hook --es test_mediac "reset"); mc "removed again by id, hero valid" "$(val "$r" SETS)/$(val "$r" PROBLEM)/$(val "$r" MADE)" "0/none/0"; mc_ok "reset" "$r"
check media-c
echo "MEDIA-C device checks failed: $mc_fail"
crashes=$((crashes + mc_fail))
fi
