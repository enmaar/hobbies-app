# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "MEDIA-C"; then
step "MEDIA-C media card lists and pictures C1+C2 (D650-D657): list + check on the mock text routes, settled into a list with card backs, mock pictures, Hobbies Test only"
# Made-up title and cards only (MediaCHooks); no AI, no money (the list, its check and the pictures come from the free
# in-app mock routes). Names are never printed. `reset` removes the title and its list again at the end.
mc_fail=0
mc() { if [ "$2" = "$3" ]; then echo "MEDIA-C ok: $1"; else echo "MEDIA-C FAILED: $1 (got '$2', expected '$3')"; mc_fail=$((mc_fail + 1)); fi; }
mc_ok() { mc "$1: valid, counts explained, never online" "$(val "$2" PROBLEM)/$(val "$2" INVARIANT)/$(val "$2" CLOUD_CLEAN)" "none/true/true"; }
r=$(hook --es test_create_hero MONK); echo "$r" | head -1
r=$(hook --es test_p511 "round")
r=$(hook --es test_mediac "reset"); mc "on in Hobbies Test, nothing of this hook saved" "$(val "$r" ON)/$(val "$r" SETS)/$(val "$r" MADE)" "true/0/0"
r=$(hook --es test_mediac "add"); mc "a started title without a list wants one" "$(val "$r" WANTED)/$(val "$r" MADE)" "1/1"
r=$(hook --es test_mediac "list"); echo "MEDIA-C list: leftover script $(val "$r" LEFTOVER_SCRIPT), waiting $(val "$r" WAITING), refused $(val "$r" REFUSED)"
mc "C2: one list and one check asked, read, settled and frozen (mock text routes)" "$(val "$r" ASKED)/$(val "$r" CHECKS)/$(val "$r" INSTALLED)/$(val "$r" LIST)/$(val "$r" SETS)" "1/1/1/ok/1"
mc "C2: every card has its back; spoilers only Legendary+ late (D656); no file left" "$([ "$(val "$r" BACKS)" = "$(val "$r" CARDS)" ] && echo yes || echo no)/$(val "$r" SPOILERS_OK)/$(val "$r" KEPT)" "yes/true/0"; mc_ok "list" "$r"
r=$(hook --es test_mediac "again"); mc "C2: a frozen list asks nothing again" "$(val "$r" ASKED)/$(val "$r" CHECKS)/$(val "$r" INSTALLED)/$(val "$r" SETS)" "0/0/0/1"
r=$(hook --es test_mediac "lose"); mc "C2: the list leaves the save (as an older restore would)" "$(val "$r" SETS)" "0"
r=$(hook --es test_mediac "back"); mc "C2: the same list comes back free, nothing bought again (M4)" "$([ "$(val "$r" REDELIVERED)" -ge 1 ] 2>/dev/null && echo yes || echo no)/$(val "$r" ASKED)/$(val "$r" CHECKS)/$(val "$r" SAME)/$(val "$r" SETS)/$(val "$r" KEPT)" "yes/0/0/true/1/0"; mc_ok "back" "$r"
# C2: the mock list has 5-12 cards, so the start (0-20 %) may hold a single earned card (C1's fixed list held two).
r=$(hook --es test_mediac "fail"); mc "C3a: a cancelled list is never asked again by itself, it waits for the owner's tap" "$(val "$r" ASKED_AFTER_CANCEL)/$(val "$r" ENDED)/$(val "$r" RETRYABLE)" "0/true/1"
r=$(hook --es test_mediac "retry"); mc "C3a: the owner's Try again asks it once more and the list is frozen" "$(val "$r" RETRIED)/$(val "$r" INSTALLED)/$(val "$r" RETRYABLE)/$(val "$r" SETS)" "1/1/0/2"; mc_ok "retry" "$r"
r=$(hook --es test_mediac "round"); mc "the start's cards are earned" "$([ "$(val "$r" OWNED)" -ge 1 ] 2>/dev/null && echo yes || echo no)" "yes"; mc_ok "round" "$r"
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
