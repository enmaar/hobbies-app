# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "P7-08"; then
step "P7-08: confirmed history import on the save (synthetic fixtures): dormant, no reward flood, wake, undo, asset pack"
# D720-D724: the page's own Import route writes the ticked titles after a safety copy, as dormant history: the hero's XP,
# gold, level, run records, big moments and current picks stay exactly the same. A library change between preview and
# Import writes nothing. A +1 wakes one imported title (its imported drops were claimed without pay). A note on an
# imported finish never wakes it. Undo removes the untouched titles and keeps the used one. An asset pack of the phone's
# own pictures adds nothing new and replaces nothing; one changed byte refuses all. Numbers only in the log.
p708s_fail=0
p708s() { if [ "$2" = "$3" ]; then echo "P7-08 ok: $1"; else echo "P7-08 FAILED: $1 (got '$2', expected '$3')"; p708s_fail=$((p708s_fail + 1)); fi; }
r=$(hook --es test_p708s "get"); echo "$r"
p708s "backup format 33" "$(val "$r" FORMAT)" "33"
items0=$(val "$r" ITEMS)
r=$(hook --es test_p708s "stale"); [ -z "$r" ] && r=$(hook_late 90); echo "$r"
p708s "a library change between preview and Import writes nothing" "$(val "$r" STALE)" "true"
r=$(hook --es test_p708s "import:goodreads.csv+mal-anime.xml"); [ -z "$r" ] && r=$(hook_late 120); echo "$r"
p708s "Import wrote every ticked title, after a safety copy" "$(val "$r" IMP):$(val "$r" COPY)" "done:true"
t=$(val "$r" IMP_TITLES); p708s "titles written = titles ticked" "${t%/*}" "${t#*/}"
p708s "every imported title is dormant with a valid mark" "$(val "$r" DORMANT):$(val "$r" MARKS_OK)" "${t%/*}:true"
p708s "no reward flood (XP, gold, level, run records, big moments)" "$(val "$r" XP_SAME):$(val "$r" GOLD_SAME):$(val "$r" LEVEL_SAME):$(val "$r" RUNS_SAME):$(val "$r" MOMENTS_SAME)" "true:true:true:true:true"
p708s "current picks unchanged" "$(val "$r" PICKS_SAME)" "true"
r=$(hook --es test_p708s "wake"); [ -z "$r" ] && r=$(hook_late 90); echo "$r"
p708s "the wake check has a hero and both reward rounds ran" "$(val "$r" WAKE_HERO):$(val "$r" WAKE_ROUND0):$(val "$r" WAKE_ROUND1)" "true:ok:ok"
p708s "a +1 wakes one imported title (imported drops claimed without pay)" "$(val "$r" WAKE):$(val "$r" WAKE_AWAKE):$(val "$r" WAKE_PRECLAIMED)" "ok:true:true"
p708s "the claims are in the hero file on disk, and the ledger paid no imported reward" "$(val "$r" WAKE_PERSISTED):$(val "$r" WAKE_UNPAID)" "true:true"
if [ "$(val "$r" WAKE_XP)" -ge 0 ] 2>/dev/null && [ "$(val "$r" WAKE_XP)" -lt 500 ] 2>/dev/null; then echo "P7-08 ok: the +1 paid $(val "$r" WAKE_XP) XP (only the new progress)"; else p708s "the +1 pays only new progress (< 500 XP)" "$(val "$r" WAKE_XP)" "<500"; fi
r=$(hook --es test_p708s "finplus"); [ -z "$r" ] && r=$(hook_late 90); echo "$r"
p708s "a note on an imported finish keeps it history and pays nothing" "$(val "$r" FIN_DORMANT):$(val "$r" FIN_XP_SAME)" "true:true"
r=$(hook --es test_p708s "undo"); [ -z "$r" ] && r=$(hook_late 90); echo "$r"
p708s "undo keeps only the titles used or changed since (the woken one and the noted finish)" "$(val "$r" UNDO_KEPT):$(val "$r" UNDO_LEFT)" "2:2"
r=$(hook --es test_p708s "get"); echo "$r"
p708s "after undo: the library holds the two kept titles more" "$(val "$r" ITEMS)" "$((items0 + 2))"
hook --es test_p411 import > /dev/null
r=$(hook --es test_p708s "pack"); [ -z "$r" ] && r=$(hook_late 120); echo "$r"
p708s "own pack: nothing new added, nothing replaced" "$(val "$r" PACK_ADDED):$(val "$r" PACK_HERE):$(val "$r" PACK_BLOBS_SAME)" "0:$(val "$r" PACK_ENTRIES):true"
p708s "one changed byte refuses the whole pack" "$(val "$r" PACK_TAMPER_REFUSED)" "true"
# The page, for the owner.
adb shell wm size 720x1440; adb shell wm density 300; sleep 3
timeout 60 adb shell am start -W -n $ACT --es open_route settings/history > /dev/null; sleep 6
adb exec-out screencap -p > smoke/p708-page.png; show_png p708-page
adb shell wm size reset; adb shell wm density reset; sleep 3
check p708s
echo "P7-08 device checks failed: $p708s_fail"
crashes=$((crashes + p708s_fail))
fi
