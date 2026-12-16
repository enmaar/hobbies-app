# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "P7-01"; then
step "P7-01 proof: Discover, new titles from free sources ranked on the phone (Hobbies Test only, debug page)"
# The page reads the owner's list READ ONLY, fetches the free sources (AniList, TVmaze, Open Library, Steam) through the
# app's https transport, ranks on the phone and keeps feedback in the phone-only files/discovery.json (D271). Checks:
# every listed title traces to a source answer, feedback changes the order and survives a restart, offline keeps the last
# result with an honest line, the owner's titles and logs are untouched. Screenshots (=====PNG) are for the owner.
# When the runner has no internet, the live checks are reported as info and only the honest-empty checks run.
p701_fail=0
p701() { if [ "$2" = "$3" ]; then echo "P7-01 ok: $1"; else echo "P7-01 FAILED: $1 (got '$2', expected '$3')"; p701_fail=$((p701_fail + 1)); fi; }
discover_route() { timeout 60 adb shell am start -W -n $ACT --es open_route settings/discover > /dev/null; sleep "${1:-6}"; }
r=$(hook --es test_p701 "reset,load,get"); echo "$r" | grep -E "^(ALLOWED|CATS|TRACE|FILE|LIB)="
lib0=$(val "$r" LIB)
p701 "the proof page is allowed in Hobbies Test" "$(val "$r" ALLOWED)" "true"
p701 "Kobo off (default): no e-book category" "$(val "$r" CATS)" "GAME|MANGA|ANIME|SERIES|AUDIOBOOK"
p701 "nothing fetched yet: an honest empty list, no file" "$(val "$r" TRACE)/$(val "$r" FILE)" "empty/false"
r=$(hook --es test_p701 "refresh"); [ -z "$r" ] && r=$(hook_late 150)
echo "$r" | grep -E "^(N_|STATUS_|TOP_|SAMPLE_|TRACE|SHOWN|FILE|NOTES)"
if [ "$(val "$r" SHOWN)" -gt 0 ] 2>/dev/null; then
  p701 "every listed title traces to a stored source answer (key, source name, rating or 'No rating')" "$(val "$r" TRACE)" "true"
  p701 "the phone-only file was written" "$(val "$r" FILE)" "true"
  for c in GAME MANGA ANIME SERIES AUDIOBOOK; do
    n=$(val "$r" N_$c); echo "P7-01 info: $c shows $n titles · $(val "$r" STATUS_$c)"
  done
  # Screenshots for the owner, one per category (covers load from the sources).
  adb shell wm size 720x1440; adb shell wm density 300; sleep 3
  for c in ANIME MANGA SERIES GAME AUDIOBOOK; do
    hook --es test_p701 "cat:$c" > /dev/null; discover_route 8
    adb exec-out screencap -p > "smoke/p701-$c.png"; show_png "p701-$c"
  done
  # Feedback: "Not my genre" hides the top anime, also after a restart; Like moves a lower manga up.
  r=$(hook --es test_p701 "cat:ANIME,get"); top=$(val "$r" TOP_ANIME)
  if [ "$top" != "none" ]; then
    r=$(hook --es test_p701 "dislike:NOT_MY_GENRE")
    p701 "Not for me hides the top anime" "$(val "$r" ACTED_ON)/$(val "$r" RANK_OF_ACTED)" "$top/-1"
    adb shell am force-stop $PKG
    r=$(hook --es test_p701 "load,get")
    p701 "after a restart it stays hidden (phone-only file)" "$(echo "$r" | grep -c "^FEEDBACK=.*DISLIKE:NOT_MY_GENRE:$top")/$([ "$(val "$r" TOP_ANIME)" != "$top" ] && echo gone || echo still)" "1/gone"
  else echo "P7-01 info: no anime listed, dislike check skipped"; fi
  # Review F6: clear the anime feedback first, so taste shared across categories can't move the manga list.
  r=$(hook --es test_p701 "clear,cat:MANGA,get")
  if [ "$(val "$r" N_MANGA)" -ge 4 ] 2>/dev/null; then
    r=$(hook --es test_p701 "like:3")
    p701 "Like moves the 4th manga up" "$([ "$(val "$r" RANK_OF_ACTED)" -ge 0 ] && [ "$(val "$r" RANK_OF_ACTED)" -lt 3 ] && echo up || echo "at $(val "$r" RANK_OF_ACTED)")" "up"
    k=$(val "$r" ACTED_ON); r=$(hook --es test_p701 "unlike:$(val "$r" RANK_OF_ACTED)")
    p701 "Undo removes the like" "$(val "$r" ACTED_ON)/$(echo "$r" | grep -c "^FEEDBACK=.*LIKE:-:$k")" "$k/0"
  else echo "P7-01 info: fewer than 4 manga, like check skipped"; fi
  # The reasons sheet, for the owner.
  hook --es test_p701 "cat:ANIME,ask" > /dev/null; discover_route 8
  adb exec-out screencap -p > smoke/p701-reasons.png; show_png p701-reasons
  # Offline: every source fails, every category keeps its last list and says so (never an empty fake list).
  # (review M3: checked on a category that was fresh before, not a fixed one; the order must stay the same too, M1)
  r0=$(hook --es test_p701 "get"); before=$(val "$r0" SHOWN)
  fresh=$(echo "$r0" | grep -m1 "^STATUS_[A-Z]*=Fresh from " | sed 's/^STATUS_\([A-Z]*\)=.*/\1/')
  r=$(hook --es test_p701 "offline,cat:${fresh:-ANIME}"); echo "$r" | grep -E "^(STATUS_|SHOWN)="
  p701 "offline keeps every last list" "$(val "$r" SHOWN)" "$before"
  p701 "offline is said honestly ($fresh)" "$(echo "$r" | grep -c "^STATUS_$fresh=Offline · showing the result of ")" "1"
  p701 "offline keeps the same order ($fresh)" "$(echo "$r" | grep "^SAMPLE_${fresh}_" | cut -d'|' -f1)" "$(echo "$r0" | grep "^SAMPLE_${fresh}_" | cut -d'|' -f1)"
  discover_route 8; adb exec-out screencap -p > smoke/p701-offline.png; show_png p701-offline
  adb shell wm size reset; adb shell wm density reset; sleep 3
else
  echo "P7-01 info: no source answered on this runner (no internet?); live checks skipped"
  p701 "no answer = no titles, never invented" "$(val "$r" TRACE)" "empty"
  p701 "every category says the source didn't answer" "$(echo "$r" | grep -c "^STATUS_.*=Source didn't answer")" "5"
fi
r=$(hook --es test_p701 "get")
p701 "the owner's titles and logs are untouched (read only)" "$(val "$r" LIB)" "$lib0"
r=$(hook --es test_p701 "reset,get"); p701 "cleaned up for later sections" "$(val "$r" FILE)" "false"
check p701
echo "P7-01 device checks failed: $p701_fail"
crashes=$((crashes + p701_fail))
fi
