# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "P5-09"; then
step "P5-09 companion lifecycle (D218): sync abandon waits, confirmed fall once, memorial, Undo window, revival, scenes, backup/restore, Hobbies Test only"
# One made-up manga as the quick pick with its companion. An Abandoned status without the phone's confirm (what a sync or
# the web does) only makes the companion wait; the confirm's path makes it fall once (a second confirm is refused), with a
# memorial row and one story scene; a resume inside the Undo window is the Undo (no memorial, scene withdrawn); a later
# resume revives the same companion (memorial stays). Nothing here pays or takes anything. Made-up words only.
p509_fail=0
W=$(adb shell wm size | grep -o '[0-9]*x[0-9]*' | tail -1 | cut -dx -f1)
p509() { if [ "$2" = "$3" ]; then echo "P5-09 ok: $1"; else echo "P5-09 FAILED: $1 (got '$2', expected '$3')"; p509_fail=$((p509_fail + 1)); fi; }
hook --es test_ui set: > /dev/null
r=$(hook --es test_create_hero MONK); echo "$r" | head -1
r=$(hook --es test_p50910 "reset,add,round,round,round"); echo "$r" | grep -E "^(ADD|LIFE|WHERE|AUDIT)="
p509 "the made-up manga's companion walks with the hero" "$(val "$r" WHERE)/$(val "$r" LIFE)" "HERO/-"
g0=$(val "$r" GOLD); c0=$(val "$r" CLAIMS)
r=$(hook --es test_p50910 "abandon,round,round")
p509 "abandoned without the confirm (sync / web): it waits, never falls" "$(val "$r" WHERE)/$(val "$r" LIFE)/$(val "$r" WAITING)" "WAITING/-/1"
r=$(hook --es test_p50910 "fall")
p509 "the confirm: one fall, memorial row, one story scene" "$(val "$r" FALL)/$(val "$r" LIFE)/$(val "$r" WHERE)/$(val "$r" MEMORIAL)/$(val "$r" SCENES)" "SAVED/f/MEMORIAL/1/F"
r=$(hook --es test_p50910 "fall,round")
p509 "a second confirm makes no second fall" "$(val "$r" FALL)/$(val "$r" LIFE)" "REFUSED/f"
# The look for the VDES-07 card: the Companions part with the memorial (and the sanctuary if any), printed as PNGs.
timeout 60 adb shell am start -W -n $ACT --es open_route hero/companions > /dev/null; sleep 6
# Swipes use the screen height (the emulator screen can be small) and start above the bottom +1 bar, so they scroll
# down to Waiting, Sanctuary and Memorial.
H=$(adb shell wm size | grep -o '[0-9]*x[0-9]*' | tail -1 | cut -dx -f2); [ -z "$H" ] && H=640
adb exec-out screencap -p > smoke/p509-companions-1.png
for n in 2 3 4 5; do
  adb shell input swipe $((W / 2)) $((H * 62 / 100)) $((W / 2)) $((H * 12 / 100)) 900; sleep 2
  adb exec-out screencap -p > smoke/p509-companions-$n.png
done
check p509-memorial
for n in 1 2 3 4 5; do show_png p509-companions-$n; done
r=$(hook --es test_p50910 "resume")
p509 "resumed inside the Undo window: the fall is undone, no memorial, scene withdrawn" "$(val "$r" LIFE)/$(val "$r" WHERE)/$(val "$r" MEMORIAL)/$(val "$r" SCENES)" "u/HERO/0/F-"
r=$(hook --es test_p50910 "abandon,fall,backdate,resume,round")
p509 "a later resume revives the same companion; the memorial stays" "$(val "$r" LIFE)/$(val "$r" WHERE)/$(val "$r" MEMORIAL)/$(val "$r" SCENES)" "ufr/HERO/1/FR"
p509 "the whole lifecycle paid and took nothing (gold, claims, ledger)" "$(val "$r" GOLD)/$(val "$r" CLAIMS)/$(val "$r" AUDIT)" "$g0/$c0/true"
r=$(hook --es test_p50910 "backup"); echo "$r" | grep -E "^(BACKUP|FILE_VERSION|FILE_SAME)="
p509 "backup holds the life events exactly (format $BACKUP_FORMAT_NOW)" "$(val "$r" BACKUP)/$(val "$r" FILE_VERSION)/$(val "$r" FILE_SAME)" "ok/$BACKUP_FORMAT_NOW/true"
r=$(hook --es test_p50910 "touch,restore"); echo "$r" | grep -E "^(RESTORE|RESTORED_SAME|LIFE)="
p509 "restore brings them back exactly" "$(val "$r" RESTORE)/$(val "$r" RESTORED_SAME)/$(val "$r" LIFE)" "Restored/true/ufr"
# ChatGPT F02/F06: the app's own Abandon confirm (LifeConfirm with the real ports). A token from before a restore started
# changes nothing at all; a fresh one moves the title and makes the one new fall.
r=$(hook --es test_p50910 "stalefall")
p509 "confirm on a save that changed since the dialog: nothing moves, no fall" "$(val "$r" FALL)/$(val "$r" PLACE)/$(val "$r" LIFE)" "STALE/NOW/ufr"
r=$(hook --es test_p50910 "confirm")
p509 "the app's Abandon confirm: title abandoned and one new fall" "$(val "$r" FALL)/$(val "$r" LIFE)/$(val "$r" WHERE)" "SAVED/ufrf/MEMORIAL"
check p509
echo "P5-09 device checks failed: $p509_fail"
crashes=$((crashes + p509_fail))
fi
