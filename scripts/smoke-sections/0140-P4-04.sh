# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "P4-04"; then
step "P4-04 metadata, keys, ranking, re-created card, future logs"
# 8l. P4-04 (D111-D117): through the real repository, stores and rules (Hobbies Test hook, synthetic "P404" titles, fake
# look-up answers, no key or network): a future log is not counted yet; a look-up chapter count gives "Only 2 chapters
# left" (never while ongoing, never over your own count); a name matching two works is not chosen and cannot be saved
# until picked; the IGDB key travels only in the request body; the card's saved state shows the same title again.
p404_fail=0
r=$(hook --es test_p404 run); echo "$r"
p404 "no error in the P4-04 scenario" "$(val "$r" ERROR)" ""
p404 "D117: a future log is left out of the week" "$(val "$r" FUTURE_LEFT_OUT)" "true"
p404 "D117: it counts once its time has come" "$(val "$r" FUTURE_COUNTS_LATER)" "true"
p404 "D115: look-up chapters give 'Only 2 chapters left'" "$(val "$r" LOOKUP_ALMOST)" "Only 2 chapters left"
p404 "D115: an ongoing look-up makes no claim" "$(val "$r" ONGOING_NO_CLAIM)" "true"
p404 "D115: your own chapter count wins" "$(val "$r" OWN_WINS)" "true"
p404 "D112: two possible works: nothing chosen" "$(val "$r" AMBIGUOUS_NOT_CHOSEN)" "true"
p404 "D112: Add is blocked until a choice" "$(val "$r" AMBIGUOUS_BLOCKED)" "true"
p404 "D112: an un-chosen title is never saved" "$(val "$r" UNCHOSEN_NOT_SAVED)" "true"
p404 "D112: picking a match unblocks Add" "$(val "$r" PICK_UNBLOCKS)" "true"
p404 "D112: one clear match is used" "$(val "$r" CLEAR_MATCH_USED)" "true"
p404 "D114: a refused key says so" "$(val "$r" KEY_CHECK)" "REFUSED"
p404 "D114: the key is not in any address" "$(val "$r" SECRET_NOT_IN_URL)" "true"
p404 "D114: the key travels in the body" "$(val "$r" SECRET_IN_BODY)" "true"
p404 "D114: the check texts never contain a key" "$(val "$r" CHECK_TEXT_NO_SECRET)" "true"
p404 "D111: the overview lists every service" "$(val "$r" OVERVIEW_LINES)" "7"
p404 "D116: the card's saved state round-trips" "$(val "$r" SHOWN_ROUNDTRIP)" "true"
p404 "D116: a re-created card shows the same title" "$(val "$r" REPLAY_SAME)" "true"
p404 "D116: an ineligible title falls back to the calm card" "$(val "$r" REPLAY_INELIGIBLE_CALM)" "true"
p404 "the checks wrote no log" "$(val "$r" NO_LOG_WRITTEN)" "true"
p404 "one current pick per moment" "$(val "$r" ONE_PICK_PER_MOMENT)" "true"
# D116 on the real card: open it, turn the screen (Android re-creates the card), and the catch is still recorded once.
# The screen text is compared before and after; a dump that fails is reported, not retried (D32).
r=$(hook --es test_p404 card); echo "$r"; cid=$(val "$r" CATCH_ID)
sleep 4
dump_ui p404-card-before > /dev/null
t1=$(grep -o 'text="[^"]*\(is waiting\|Quick pause\|It.s late\|Time to wind down\)"' smoke/p404-card-before-ui.xml | head -1)
rot0=$(adb shell settings get system accelerometer_rotation | tr -d '\r')
adb shell settings put system accelerometer_rotation 0
adb shell settings put system user_rotation 1; sleep 4
adb shell settings put system user_rotation 0; sleep 4
dump_ui p404-card-after > /dev/null
t2=$(grep -o 'text="[^"]*\(is waiting\|Quick pause\|It.s late\|Time to wind down\)"' smoke/p404-card-after-ui.xml | head -1)
echo "Card before: $t1 / after: $t2"
# Review round 1: an unreadable card is a failed check, not a note.
p404 "D116: the card text was readable before turning" "$([ -n "$t1" ] && echo yes || echo no)" "yes"
p404 "D116: the turned card shows the same suggestion" "$t2" "$t1"
r=$(hook --es test_p404 "card_state:$cid"); echo "$r"
p404 "D116: the re-created card recorded its catch once" "$(val "$r" CARD_RECORDED)" "1"
# The card after turning was rebuilt from its saved state (replay), not planned anew (the old code always planned).
p404 "D116: the re-created card replayed its first suggestion" "$(val "$r" CARD_REPLAYED_SAME)" "true"
adb shell settings put system accelerometer_rotation "${rot0:-1}"
adb shell input keyevent KEYCODE_BACK; sleep 1
# Closeout (external review 8.4, correction 4): the same catch opened again WITHOUT the card's saved state (as after the
# app was restarted) still replays its first suggestion and is recorded once.
# Internal review round 1: the reopen must add exactly one new "replay" creation and show the same text on screen.
cn0=$(val "$(hook --es test_p404 "card_state:$cid")" CARD_CREATIONS | tr '|' '\n' | grep -c .)
r=$(hook --es test_p404 "card_again:$cid"); echo "$r"; sleep 4
dump_ui p404-card-again > /dev/null
t3=$(grep -o 'text="[^"]*\(is waiting\|Quick pause\|It.s late\|Time to wind down\)"' smoke/p404-card-again-ui.xml | head -1)
echo "Card reopened: $t3"
r=$(hook --es test_p404 "card_state:$cid"); echo "$r"
made=$(val "$r" CARD_CREATIONS | tr '|' '\n')
p404 "closeout: the reopen built exactly one new card" "$(echo "$made" | grep -c .)" "$((cn0 + 1))"
p404 "closeout: the new card was a replay" "$(echo "$made" | tail -1 | cut -d: -f1)" "replay"
p404 "closeout: the reopened card shows the same suggestion" "$t3" "$t1"
p404 "closeout: a card opened again without saved state is still recorded once" "$(val "$r" CARD_RECORDED)" "1"
p404 "closeout: and replays its first suggestion" "$(val "$r" CARD_REPLAYED_SAME)" "true"
adb shell input keyevent KEYCODE_BACK; sleep 1
# With "Learn from pop-ups" off nothing is recorded; reopened without saved state the card still replays (from memory).
r=$(hook --es test_p404 card_nolearn); echo "$r"; nid=$(val "$r" CATCH_ID); sleep 4
r=$(hook --es test_p404 "card_again:$nid"); echo "$r"; sleep 4
r=$(hook --es test_p404 "card_state:$nid"); echo "$r"
p404 "closeout: learning off records nothing" "$(val "$r" CARD_RECORDED)" "0"
p404 "closeout: learning off still replays the first suggestion" "$(val "$r" CARD_REPLAYED_SAME)" "true"
adb shell input keyevent KEYCODE_BACK; sleep 1
r=$(hook --es test_p404 learn_on); echo "$r"
# Correction 4: a Shorts card whose first suggestion (a manga) is now on the Someday shelf shows the calm card, and its
# button says and does the same thing (opens What now); the catch stays recorded once.
r=$(hook --es test_p404 shorts_calm); echo "$r"; sid=$(val "$r" CATCH_ID); sleep 4
dump_ui p404-shorts-calm > /dev/null
# (The dump writes emoji outside the basic plane, like 👋, as character references, so only the words are matched.)
p404 "closeout: the Shorts card shows the calm headline" "$(grep -c 'text="[^"]*Quick pause"' smoke/p404-shorts-calm-ui.xml)" "1"
p404 "closeout: its button matches the calm card" "$(grep -c 'text="✨ Find something better"' smoke/p404-shorts-calm-ui.xml)" "1"
p404 "closeout: no stale manga button" "$(grep -c 'Read a chapter instead' smoke/p404-shorts-calm-ui.xml)" "0"
tap_text "✨ Find something better" > /dev/null; sleep 4
focus=$(adb shell dumpsys window | grep -m1 'mCurrentFocus' | tr -d '\r')
echo "Focus after the calm button: $focus"
p404 "closeout: the calm button opens the app (What now)" "$(echo "$focus" | grep -c 'com.hobbies.tracker.MainActivity')" "1"
r=$(hook --es test_p404 "card_state:$sid"); echo "$r"
p404 "closeout: the calm Shorts catch is recorded once" "$(val "$r" CARD_RECORDED)" "1"
p404 "closeout: the calm button records a hobby answer" "$(val "$r" CARD_ANSWER)" "HOBBY"
# Correction 1: attaching info to a saved title through the real repository, with an edit made during the look-up.
r=$(hook --es test_p404 meta_keep); echo "$r"
p404 "closeout: the look-up was written" "$(val "$r" META_WROTE)" "true"
p404 "closeout: the cover and info were updated" "$(val "$r" META_COVER_UPDATED)" "true"
p404 "closeout: the saved title was kept" "$(val "$r" META_TITLE_KEPT)" "true"
p404 "closeout: the edit made during the look-up was kept" "$(val "$r" META_EDIT_KEPT)" "true"
p404 "closeout: your own numbers were kept" "$(val "$r" META_OWN_KEPT)" "true"
p404 "closeout: an empty number was filled in" "$(val "$r" META_EMPTY_FILLED)" "true"
# D968: the calm button above left What now open on top of every page; close it first.
for _ in 1 2 3; do
  dump_ui p404-before-apps > /dev/null; grep -q 'text="✨ What now?"' smoke/p404-before-apps-ui.xml || break
  adb shell input keyevent KEYCODE_BACK; sleep 1
done
timeout 60 adb shell am start -W -n $ACT --es open_route settings/apps > /dev/null; sleep 4
dump_ui p404-apps > /dev/null
p404 "D111: Connected apps shows the overview" "$(grep -c 'text="Overview"' smoke/p404-apps-ui.xml)" "1"
grep -q 'text="Overview"' smoke/p404-apps-ui.xml || { echo "On screen:"; grep -o 'text="[^"]\+"' smoke/p404-apps-ui.xml | head -25; }
r=$(hook --es test_plus_one 1); echo "$r"
p404 "core: +1 after the P4-04 checks" "$(val "$r" PLUS)" "ok"
check p404
echo "P4-04 device checks failed: $p404_fail"
crashes=$((crashes + p404_fail))

fi
