# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "P7-01"; then
step "P7-01: Discover (Library › Discover), new titles from free sources ranked on the phone, Someday add, AI only on tap"
# The page reads the owner's list READ ONLY, fetches the free sources (AniList, TVmaze, Open Library, Steam) through the
# app's https transport, ranks on the phone and keeps feedback in the phone-only files/discovery.json (D271). Checks:
# every listed title traces to a source answer, feedback changes the order and survives a restart, offline keeps the last
# result with an honest line, "Add to Someday" adds exactly one Someday title through Quick Add (no pick, no Up next,
# nothing else changed), "Ask AI why" in Hobbies Test is the free local mock (D272 B), and the owner's titles and logs
# are otherwise untouched. Screenshots (=====PNG) are for the owner.
# When the runner has no internet, the live checks are reported as info and only the honest-empty checks run.
p701_fail=0
p701() { if [ "$2" = "$3" ]; then echo "P7-01 ok: $1"; else echo "P7-01 FAILED: $1 (got '$2', expected '$3')"; p701_fail=$((p701_fail + 1)); fi; }
discover_route() { timeout 60 adb shell am start -W -n $ACT --es open_route discover > /dev/null; sleep "${1:-6}"; }
# D437 (P5-15 full run): earlier sections in the same shard can leave big moments / vault lines that the open screen
# takes a moment later (a hero write that is not this section's). Open the app and wait until the hero is quiet first.
# D437: reveal every vault line earlier sections left unseen (a later screen would hand it over mid-section).
hook --es test_p603 settleall > /dev/null
hero_quiet test_p701
r=$(hook --es test_p701 "reset,load,get"); echo "$r" | grep -E "^(TOP|CATS|TRACE|FILE|LIB)="
lib0=$(val "$r" LIB); hero0=$(val "$r" HERO_FIELDS); herof0=$(val "$r" HERO)
p701 "default list size is 10 (D273)" "$(val "$r" TOP)" "10"
p701 "the daily refresh is on by default but waits until Discover was used" "$(val "$r" DAILY)/$(val "$r" BG_ALLOWED)" "true/false"
# The real page opens from a link (review F1: the route must be allowed, and the screen itself must be drawn).
discover_route 8; dump_ui p701-open > /dev/null
p701 "the Discover page opens (not Home)" "$(grep -c 'New for you' smoke/p701-open-ui.xml)/$(grep -c 'text="Refresh"' smoke/p701-open-ui.xml)" "1/1"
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
  r=$(hook --es test_p701 "clear,cat:MANGA,get")
  if [ "$(val "$r" N_MANGA)" -ge 4 ] 2>/dev/null; then
    r=$(hook --es test_p701 "like:3")
    p701 "Like moves the 4th manga up" "$([ "$(val "$r" RANK_OF_ACTED)" -ge 0 ] && [ "$(val "$r" RANK_OF_ACTED)" -lt 3 ] && echo up || echo "at $(val "$r" RANK_OF_ACTED)")" "up"
    k=$(val "$r" ACTED_ON); r=$(hook --es test_p701 "unlike:$(val "$r" RANK_OF_ACTED)")
    p701 "Undo removes the like" "$(val "$r" ACTED_ON)/$(echo "$r" | grep -c "^FEEDBACK=.*LIKE:-:$k")" "$k/0"
  else echo "P7-01 info: fewer than 4 manga, like check skipped"; fi
  # List size (D273): 5 shows at most 5, back to 10.
  r=$(hook --es test_p701 "top:5,cat:ANIME,get")
  p701 "list size 5 shows at most 5" "$(val "$r" TOP)/$([ "$(val "$r" N_ANIME)" -le 5 ] && echo ok || echo "$(val "$r" N_ANIME)")" "5/ok"
  r=$(hook --es test_p701 "top:10,get"); p701 "list size back to 10" "$(val "$r" TOP)" "10"
  # AI only on tap (D272 B): Hobbies Test answers with the free local mock; the payload holds only the allowed fields.
  r=$(hook --es test_p701 "cat:ANIME,ai"); echo "$r" | grep -E "^(AI|AI_PAYLOAD|AI_TAPS)="
  p701 "Ask AI why answers with the free test mock" "$(val "$r" AI)" "reason:test=true"
  p701 "the AI payload has no ids, keys or links" "$(echo "$r" | grep "^AI_PAYLOAD=" | grep -cE 'disc:|http|"id"|"key"')" "0"
  r=$(hook --es test_p701 "get"); p701 "the daily refresh and reloads never ask the AI (only the tap did)" "$(val "$r" AI_TAPS)" "1"
  # The reasons sheet and the Someday preview, for the owner.
  hook --es test_p701 "cat:ANIME,ask" > /dev/null; discover_route 8
  adb exec-out screencap -p > smoke/p701-reasons.png; show_png p701-reasons
  # Someday checks use the first category that lists a title (review F9: an empty anime list must not fail them).
  r=$(hook --es test_p701 "get"); sc=""
  for c in ANIME MANGA SERIES GAME AUDIOBOOK; do [ "$(val "$r" TOP_$c)" != "none" ] && [ -n "$(val "$r" TOP_$c)" ] && { sc=$c; break; }; done
  if [ -n "$sc" ]; then
  hook --es test_p701 "cat:$sc,preview" > /dev/null; discover_route 8
  dump_ui p701-preview > /dev/null
  p701 "the Someday preview is drawn" "$(grep -c 'Add to Someday?' smoke/p701-preview-ui.xml)" "1"
  adb exec-out screencap -p > smoke/p701-someday-preview.png; show_png p701-someday-preview
  hook --es test_p701 "cat:$sc" > /dev/null; adb shell am force-stop $PKG
  # Add to Someday (AC5): exactly one new title, Someday only, carrying the source id; every other title unchanged.
  r=$(hook --es test_p701 "load,cat:$sc,someday"); echo "$r" | grep -E "^(ACTED_ON|ADD_RESULT|ADDED|ADDED_ID|OTHERS_SAME|SOMEDAY_ONLY)="
  added=$(val "$r" ADDED_ID)
  p701 "Add to Someday adds one title, Someday only, nothing else changed ($sc)" "$([ "$added" -gt 0 ] 2>/dev/null && echo one || echo none)/$(val "$r" SOMEDAY_ONLY)/$(val "$r" OTHERS_SAME)" "one/true/true"
  r2=$(hook --es test_p701 "cat:$sc,get")
  p701 "an added title leaves Discover (already in your lists)" "$(echo "$r2" | grep -c "^SAMPLE_${sc}_[0-9]*=$(val "$r" ACTED_ON)|")" "0"
  hook --es test_p701 "unadd:${added:-0}" > /dev/null
  # A double tap saves once (review F2): two adds at the same moment give one new title.
  r=$(hook --es test_p701 "load,cat:$sc,twice"); echo "$r" | grep -E "^(TWICE_RESULTS|TWICE_NEW)="
  p701 "a double tap on Add adds one title" "$(val "$r" TWICE_NEW)" "1"
  hook --es test_p701 "unadd:$(val "$r" ADDED_ID)" > /dev/null
  else echo "P7-01 info: no category lists a title, Someday checks skipped"; fi
  # The daily switch (review F8): on after a refresh, off stops the background refresh, on again.
  r=$(hook --es test_p701 "daily:0"); p701 "Refresh once a day off: no background refresh" "$(val "$r" DAILY)/$(val "$r" BG_ALLOWED)" "false/false"
  r=$(hook --es test_p701 "daily:1"); p701 "Refresh once a day on again" "$(val "$r" DAILY)/$(val "$r" BG_ALLOWED)" "true/true"
  # Offline: every source fails, every category keeps its last list and says so (never an empty fake list).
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
p701 "the owner's titles and logs are untouched after clean-up" "$(val "$r" LIB)" "$lib0"
# D437: the saved hero (per-field hashes) is what must stay untouched; the in-memory hash is printed for information.
[ "$(val "$r" HERO)" = "$herof0" ] || echo "P7-01 info: in-memory hero hash moved ($herof0 -> $(val "$r" HERO)); saved fields compared below"
p701 "the hero's save is untouched" "$(val "$r" HERO_FIELDS)" "$hero0"
r=$(hook --es test_p701 "reset,get"); p701 "cleaned up for later sections" "$(val "$r" FILE)" "false"
check p701
echo "P7-01 device checks failed: $p701_fail"
crashes=$((crashes + p701_fail))
fi
