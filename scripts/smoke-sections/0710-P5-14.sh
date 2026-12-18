# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "P5-14"; then
step "P5-14 crafting (D229/D230): craft a missing card with gold + spares, double tap refused, Undo exact, no gold refused, backup round trip, Hobbies Test only"
# Owner numbers card "Mid + pity, Deity not craftable": a craft is one `craft:<n>` entry (class craft), never takes the
# last copy of a card, gives no gold back for spares; a stale quote / double tap / no gold writes nothing; Undo within
# 5 minutes puts gold and counts back exactly, once; the craft counter survives a backup and restore. Made-up data only.
p514_fail=0
p514() { if [ "$2" = "$3" ]; then echo "P5-14 ok: $1"; else echo "P5-14 FAILED: $1 (got '$2', expected '$3')"; p514_fail=$((p514_fail + 1)); fi; }
r=$(hook --es test_create_hero MONK); echo "$r" | head -1
r=$(hook --es test_p514 "round,gold"); echo "$r" | grep -E "^(GOLD_ADDED|INV|PROBLEM|AUDIT)="
# Spare copies to craft with (the retired pack stays reachable for Hobbies Test hooks only).
r=$(hook --es test_p511 "pack,pack,pack,pack,pack,pack,pack,pack,pack,pack,pack,pack,pack,pack,pack,pack,pack,pack,pack,pack")
r=$(hook --es test_p514 "find,craft,again"); echo "$r" | grep -E "^(FOUND|Q_GOLD|Q_NEED|CRAFT|CRAFT_GOLD|CRAFT_OWNED|LAST_KEPT|CRAFT_REF|AGAIN_REFUSED|AGAIN_SAME|CRAFTS|INV|PROBLEM|AUDIT)="
q_gold=$(val "$r" Q_GOLD)
p514 "a missing card is crafted for exactly its quoted gold" "$(val "$r" FOUND)/$(val "$r" CRAFT)/$(val "$r" CRAFT_OWNED)/$(val "$r" CRAFT_GOLD)" "yes/ok/true/$q_gold"
# ChatGPT F01: the ref is craft:<n>:<16 hex nonce>, so it is never reused after a restore.
p514 "one craft entry, last copies kept, books balance" "$(val "$r" CRAFT_REF | sed -E 's#^craft:1:[0-9a-f]{16}/#craft:1:x/#')/$(val "$r" LAST_KEPT)/$(val "$r" INV)/$(val "$r" PROBLEM)/$(val "$r" AUDIT)" "craft:1:x/craft/true/true/none/true"
p514 "a double tap crafts nothing" "$(val "$r" AGAIN_REFUSED)/$(val "$r" AGAIN_SAME)" "true/true"
# ChatGPT F02: an Undo for another craft than the last one is refused and writes nothing.
r=$(hook --es test_p514 "undostale"); echo "$r" | grep -E "^(UNDOSTALE_REFUSED|UNDOSTALE_SAME)="
p514 "an Undo for another craft is refused, nothing written" "$(val "$r" UNDOSTALE_REFUSED)/$(val "$r" UNDOSTALE_SAME)" "true/true"
r=$(hook --es test_p514 "undo,undo2"); echo "$r" | grep -E "^(UNDO|UNDO_BACK|UNDO2_REFUSED|CRAFTS|INV|PROBLEM|AUDIT)="
p514 "Undo puts gold and cards back exactly, once" "$(val "$r" UNDO)/$(val "$r" UNDO_BACK)/$(val "$r" UNDO2_REFUSED)/$(val "$r" INV)/$(val "$r" PROBLEM)/$(val "$r" AUDIT)" "ok/true/true/true/none/true"
r=$(hook --es test_p514 "find,poor,craft"); echo "$r" | grep -E "^(FOUND|POOR_REFUSED|POOR_SAME|CRAFT|CRAFTS|INV|PROBLEM|AUDIT)="
p514 "no gold: refused, nothing written; then a second craft" "$(val "$r" POOR_REFUSED)/$(val "$r" POOR_SAME)/$(val "$r" CRAFT)/$(val "$r" CRAFTS)/$(val "$r" INV)/$(val "$r" PROBLEM)" "true/true/ok/2/true/none"
# Review A-F2: a third craft after the backup, so the restore must really bring the counters back (crafts 2, pity EPIC 2).
r=$(hook --es test_p514 "pityseed,backup,find,craft,pityclear"); echo "$r" | grep -E "^(PITY_SEEDED|BACKUP|FILE_CRAFTS|CRAFT|CRAFTS|PITY_CLEARED)="
p514 "backup carries the craft and pity counters; a third craft and a cleared counter after it" "$(val "$r" PITY_SEEDED)/$(val "$r" BACKUP)/$(val "$r" FILE_CRAFTS)/$(val "$r" CRAFT)/$(val "$r" CRAFTS)/$(val "$r" PITY_CLEARED)" "true/ok/true/ok/3/true"
# ChatGPT F01: after the restore (crafts back to 2) the next craft is number 3 again, but with a ref never used before.
r=$(hook --es test_p514 "restore,find,craft"); echo "$r" | grep -E "^(RESTORE|CRAFTS_BACK|CRAFT|CRAFT_NEW_REF|CRAFTS|INV|PROBLEM|AUDIT)="
p514 "restore brings the counters back exactly" "$(val "$r" RESTORE)/$(val "$r" CRAFTS_BACK)" "Restored/true"
p514 "a craft after the restore gets a new, never used ref" "$(val "$r" CRAFT)/$(val "$r" CRAFT_NEW_REF)/$(val "$r" CRAFTS)/$(val "$r" INV)/$(val "$r" PROBLEM)/$(val "$r" AUDIT)" "ok/true/3/true/none/true"
timeout 60 adb shell am start -W -n $ACT --es open_route hero/stickers > /dev/null; sleep 6
dump_ui p514-book > /dev/null
# Full-run fix (2026-12-18): with milestone cards (an earlier section) the spoiler switch pushes the hint below the screen
# edge; scroll the book once (in the side padding, where no card takes the drag) and look again.
if ! grep -q 'Tap a missing card to craft it' smoke/p514-book-ui.xml 2>/dev/null; then swipe_down_once 1200 edge; sleep 2; dump_ui p514-book > /dev/null; fi
# Full-run fix (2026-12-18): when the hint is missing, print what the screen shows instead (CI artifacts can't be read here).
grep -q 'Tap a missing card to craft it' smoke/p514-book-ui.xml 2>/dev/null || echo "P5-14 card book screen texts: $(grep -o 'text="[^"]\{1,60\}' smoke/p514-book-ui.xml 2>/dev/null | cut -c7- | grep -v '^$' | head -30 | tr '\n' '|')"
p514 "the card book says missing cards can be crafted" "$(grep -c 'Tap a missing card to craft it' smoke/p514-book-ui.xml | tr -d ' ')" "1"
# Review A-F3 (D230): the shop sells no sticker pack any more (the streak freeze row proves the shop is on screen).
timeout 60 adb shell am start -W -n $ACT --es open_route hero/shop > /dev/null; sleep 6
dump_ui p514-shop > /dev/null
grep -q 'text="Streak freeze"' smoke/p514-shop-ui.xml || { scroll_to "Streak freeze" > /dev/null; dump_ui p514-shop > /dev/null; }
p514 "the shop has no sticker pack" "$(grep -c 'text="Streak freeze"' smoke/p514-shop-ui.xml | tr -d ' ')/$(grep -c 'text="Sticker pack"' smoke/p514-shop-ui.xml | tr -d ' ')" "1/0"
echo "P5-14 device checks failed: $p514_fail"
crashes=$((crashes + p514_fail))
fi
