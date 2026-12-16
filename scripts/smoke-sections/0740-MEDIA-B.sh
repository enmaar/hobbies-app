# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "MEDIA-B"; then
step "MEDIA-B media card shelves (D570-D574): switched off by default, then made-up titles shown in story order with hidden locked names, Hobbies Test only"
# Display only: nothing here changes the save. Made-up titles and cards only (MediaCardsHooks); names never printed.
mb_fail=0
mb() { if [ "$2" = "$3" ]; then echo "MEDIA-B ok: $1"; else echo "MEDIA-B FAILED: $1 (got '$2', expected '$3')"; mb_fail=$((mb_fail + 1)); fi; }
r=$(hook --es test_mediacards "clear"); mb "switched off in the app (no source)" "$(val "$r" ON)" "false"
r=$(hook --es test_mediacards "fill,view,owned,shop"); echo "$r" | grep -E "^(TITLES|CARDS|READY|LOCKED|BACK|HIDDEN_NAMES|OWNED|COPIES|PACKS|WAITING)="
mb "two made-up titles, 20 cards" "$(val "$r" TITLES)/$(val "$r" CARDS)" "2/20"
mb "unlocked at 40 % and at the start: 15 ready, 5 still ahead" "$(grep '^READY=' <<< "$r" | head -1 | cut -d= -f2)/$(val "$r" LOCKED)" "15/5"
mb "the spoiler card ahead shows the plain back" "$(val "$r" BACK)" "1"
mb "no hidden name is ever spoken" "$(val "$r" HIDDEN_NAMES)" "0"
mb "made-up copies show as owned" "$(grep '^OWNED=' <<< "$r" | tail -1 | cut -d= -f2)/$(val "$r" COPIES)" "2/3"
mb "shop packs with cards waiting" "$(val "$r" PACKS)/$(val "$r" WAITING)" "2/6"
# The Hero screen (card book and shop) opens with the shelves filled: the app must still be running.
timeout 60 adb shell am start -W -n $ACT > /dev/null; sleep 5
mb "app still running with the shelves filled" "$([ -n "$(timeout 15 adb shell pidof $PKG | tr -d '\r')" ] && echo yes || echo no)" "yes"
r=$(hook --es test_mediacards "clear"); mb "cleared again" "$(val "$r" ON)" "false"
check media-b
echo "MEDIA-B device checks failed: $mb_fail"
crashes=$((crashes + mb_fail))
fi
