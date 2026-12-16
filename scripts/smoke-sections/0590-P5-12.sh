# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "P5-12"; then
step "P5-12/13 card book (D346): Card book screen, cabinet of nine, spoiler mode, display writes only, backup round trip, Hobbies Test only"
# The card book shows on Hero (D231 tile); the cabinet takes owned cards up to nine and refuses the tenth and any missing
# card; reordering, spoiler mode and revealing change only the display fields (no gold, claim, count or ledger change);
# a backup carries cabinet, revealed cards and spoiler mode and a restore brings them back. Made-up data only.
p512_fail=0
p512() { if [ "$2" = "$3" ]; then echo "P5-12 ok: $1"; else echo "P5-12 FAILED: $1 (got '$2', expected '$3')"; p512_fail=$((p512_fail + 1)); fi; }
r=$(hook --es test_create_hero MONK); echo "$r" | head -1
r=$(hook --es test_p511 "round,pack,pack,pack,pack,pack,pack")
r=$(hook --es test_p512 "round"); echo "$r" | grep -E "^(FAV|INV|PROBLEM|AUDIT)="
g0=$(val "$r" GOLD); c0=$(val "$r" CLAIMS); n0=$(val "$r" COUNTS)
r=$(hook --es test_p512 "missing,fill,move,sticker,spoil"); echo "$r" | grep -E "^(FAV_ADDED|FAV_REFUSED_AT_MAX|MOVED|MISSING_REFUSED|REVEAL_STICKER_REFUSED|SPOIL|FAV)="
p512 "the cabinet holds nine owned cards and refuses the tenth" "$(val "$r" FAV)/$(val "$r" FAV_REFUSED_AT_MAX)" "9/true"
p512 "reorder, missing card refused, sticker has no spoiler, spoiler mode" "$(val "$r" MOVED)/$(val "$r" MISSING_REFUSED)/$(val "$r" REVEAL_STICKER_REFUSED)/$(val "$r" SPOIL)" "true/true/true/show>hide"
p512 "display writes change no gold, claim, count or ledger" "$(val "$r" GOLD)/$(val "$r" CLAIMS)/$(val "$r" COUNTS)/$(val "$r" INV)/$(val "$r" PROBLEM)/$(val "$r" AUDIT)" "$g0/$c0/$n0/true/none/true"
r=$(hook --es test_p512 "backup,touch,restore"); echo "$r" | grep -E "^(BACKUP|FILE_FAV_SAME|RESTORE|FAV_BACK|FAV)="
p512 "backup carries the cabinet and spoiler mode; restore brings them back" "$(val "$r" BACKUP)/$(val "$r" FILE_FAV_SAME)/$(val "$r" RESTORE)/$(val "$r" FAV_BACK)/$(val "$r" FAV)" "ok/true/Restored/true/9"
# D437 (P5-15): since P6-03 the Hero screen first plays unseen big moments (earlier sections leave some); mark them shown.
hook --es test_p603 settle > /dev/null
timeout 60 adb shell am start -W -n $ACT --es open_route hero/stickers > /dev/null; sleep 6
dump_ui p512-book > /dev/null
# The cabinet row sits under the book's info block; on a small emulator screen it starts below the fold.
p512_book=$(grep -c 'text="Card book: [0-9]* of [0-9]*"' smoke/p512-book-ui.xml | tr -d ' ')
grep -q 'text="⭐ Cabinet 9/9"' smoke/p512-book-ui.xml || { scroll_to "⭐ Cabinet 9/9" > /dev/null; dump_ui p512-cabinet > /dev/null; cp smoke/p512-cabinet-ui.xml smoke/p512-book-ui.xml; }
p512 "Hero opens the card book with the cabinet" "$p512_book/$(grep -c 'text="⭐ Cabinet 9/9"' smoke/p512-book-ui.xml | tr -d ' ')" "1/1"
adb exec-out screencap -p > smoke/p512-book.png
echo "P5-12 device checks failed: $p512_fail"
crashes=$((crashes + p512_fail))
fi
