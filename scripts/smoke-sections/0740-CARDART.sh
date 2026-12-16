# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "CARDART"; then
step "CARDART sticker card pictures (D565-D567): a made-up card pack through the real import, kept outside the save, owned cards drawn painted in the card book, Hobbies Test only"
# The made-up pack uses the app's own sticker pictures for up to three owned cards (no painted card leaves the owner's files).
# A changed byte or an import killed half-way leaves nothing behind; a good import keeps exactly its cards; the card book
# then draws those owned cards as painted cards. Nothing in the hero file changes (counts, gold, claims stay).
cart_fail=0
cart() { if [ "$2" = "$3" ]; then echo "CARDART ok: $1"; else echo "CARDART FAILED: $1 (got '$2', expected '$3')"; cart_fail=$((cart_fail + 1)); fi; }
r=$(hook --es test_create_hero MONK); echo "$r" | head -1
r=$(hook --es test_p511 "round,pack,pack,pack")
r=$(hook --es test_p512 "round"); g0=$(val "$r" GOLD); c0=$(val "$r" CLAIMS); n0=$(val "$r" COUNTS)
# Owned cards into the cabinet (display fields only): the cabinet row sits right under the card book's header.
r=$(hook --es test_p512 "fill"); echo "$r" | grep -E "^(FAV|FAV_ADDED)="; cab=$(val "$r" FAV)
r=$(hook --es test_cardart "reset,tampered"); echo "$r" | grep -E "^(IMPORT|KEPT|JOURNAL|DIR_FILES)="
cart "a changed picture byte is refused, nothing kept" "$(val "$r" IMPORT)/$(val "$r" ERROR | grep -c "doesn't match")/$(val "$r" KEPT)/$(val "$r" DIR_FILES)" "false/1/0/0"
r=$(hook --es test_cardart "fault:keep:2,import"); echo "$r" | grep -E "^(IMPORT|KEPT|JOURNAL|DIR_FILES|FAILAT)="
cart "an import that fails on its last picture leaves nothing (no list, no pictures, no journal)" "$(val "$r" IMPORT)/$(val "$r" KEPT)/$(val "$r" DIR_FILES)/$(val "$r" JOURNAL)/$(val "$r" FAILAT)" "false/0/0/false/none"
r=$(hook --es test_cardart "import"); echo "$r" | grep -E "^(IMPORT|ERROR|KEPT|OWNED_SHOWN|JOURNAL|DIR_FILES)="
cart "the made-up pack is kept (three cards, three pictures, owned cards among them)" "$(val "$r" IMPORT)/$(val "$r" KEPT)/$(val "$r" DIR_FILES)/$([ "$(val "$r" OWNED_SHOWN)" -ge 1 ] 2>/dev/null && echo owned || echo "$(val "$r" OWNED_SHOWN)")" "true/3/3/owned"
d0=$(val "$r" DRAWN)
timeout 60 adb shell am start -W -n $ACT --es open_route hero/stickers > /dev/null; sleep 6
# The cabinet (painted cards first) may start below the fold on a small emulator screen: scroll to it, as P5-12 does.
dump_ui cardart-book > /dev/null
grep -q "text=\"⭐ Cabinet $cab/9\"" smoke/cardart-book-ui.xml || { scroll_to "⭐ Cabinet $cab/9" > /dev/null; sleep 2; }
adb exec-out screencap -p > smoke/cardart-book.png; show_png cardart-book
r=$(hook --es test_cardart "get")
cart "the card book draws the owned cards painted" "$([ "$(val "$r" DRAWN)" -gt "${d0:-0}" ] 2>/dev/null && echo yes || echo "before=$d0 after=$(val "$r" DRAWN)")" "yes"
timeout 60 adb shell am start -W -n $ACT --es open_route home > /dev/null; sleep 2
r=$(hook --es test_p512 "get"); echo "$r" | grep -E "^(PROBLEM|AUDIT)="
cart "the hero file is untouched (gold, claims, card counts)" "$(val "$r" GOLD)/$(val "$r" CLAIMS)/$(val "$r" COUNTS)/$(val "$r" PROBLEM)" "$g0/$c0/$n0/none"
r=$(hook --es test_cardart "reset"); cart "reset forgets the pictures" "$(val "$r" KEPT)/$(val "$r" DIR_FILES)" "0/0"
echo "CARDART device checks failed: $cart_fail"
crashes=$((crashes + cart_fail))
fi
