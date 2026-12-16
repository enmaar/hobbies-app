# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "B17"; then
step "B17 completion flow"
# 8b. B17: one completion transaction and one recap for every way of finishing (Hobbies Test hook, the same calls as the
#     screens): exact finish time, one FINISH log, the queued title promoted in the same save and nothing opened, Finish
#     twice = once, one recap and one boss reward kept for it (never a second "Boss defeated" moment), Bedtime promotes
#     nothing and its recap waits for the next game day, rating/note/quote never touch the completion or rewards, a linked
#     app reaching the end only asks. Then a restart and a backup round trip: nothing lost, nothing twice, quote kept.
b17_fail=0
gold_b17=$(heroval gold)
r=$(hook --es test_b17 run); echo "$r"
b17 "no error in the completion scenario" "$(val "$r" ERROR)" ""
b17 "finished with exactly one FINISH log" "$(val "$r" FINISH_A)" "FINISHED/1"
b17 "the finish time is exactly the time given" "$(val "$r" FINISHED_AT_EXACT)" "true"
b17 "the FINISH log has that same time" "$(val "$r" FINISH_LOG_AT_EXACT)" "true"
b17 "the first Up next title is the new current pick" "$(val "$r" PROMOTED)" "next"
b17 "the promoted title is ACTIVE" "$(val "$r" NEXT_STATUS)" "ACTIVE"
b17 "one current pick in Steam Deck" "$(val "$r" DECK_ACTIVE)" "1"
b17 "Finish twice does nothing more" "$(val "$r" FINISH_AGAIN)" "nothing"
b17 "one recap for the completion" "$(val "$r" RECAPS_A)" "1"
b17 "the recap knows whether it was finished at bedtime" "$(val "$r" RECAP_BEDTIME_OK)" "$( [ "$(val "$r" RECAP_BEDTIME_OK)" = shown ] && echo shown || echo true)"
b17 "the boss reward is claimed once" "$(val "$r" KILL_CLAIMED)" "$( [ "$(val "$r" HERO)" = true ] && echo 1 || echo 0)"
b17 "the boss reward is kept for the recap" "$(val "$r" REWARD_FOR_RECAP)" "$( [ "$(val "$r" HERO)" = true ] && echo kept || echo 'no hero')"
b17 "no separate Boss defeated moment for it" "$(val "$r" SEPARATE_KILL_MOMENTS)" "0"
b17 "Bedtime: nothing promoted" "$(val "$r" BEDTIME_PROMOTED)" "none"
b17 "Bedtime: the next show waits in Up next" "$(val "$r" BEDTIME_NEXT_STATUS)" "UP_NEXT"
b17 "Bedtime: no current pick until the recap" "$(val "$r" BEDTIME_ACTIVE)" "0"
b17 "Bedtime: the recap waits for the next game day" "$(val "$r" BEDTIME_RECAP)" "true/false"
b17 "rating, note and quote are saved" "$(val "$r" RATED)" "4/B17 note/B17 quote"
b17 "rating never changes the completion, logs, gold or claims" "$(val "$r" RATING_KEEPS_COMPLETION)" "true"
b17 "clearing keeps an empty quote (so the removal syncs)" "$(val "$r" CLEARED)" "null/null/[]"
b17 "a linked app at the last chapter asks once" "$(val "$r" SYNC_ASK)" "asked"
b17 "a linked app never finishes a title by itself" "$(val "$r" SYNC_DID_NOT_FINISH)" "true"
b17 "Yes finishes it at the time the app reported" "$(val "$r" SYNC_FINISHED_AT_REPORT)" "true"
b17 "Not yet is remembered: not asked again" "$(val "$r" DECLINED_NOT_ASKED_AGAIN)" "true"
# Closeout F02/F03: the recap's life (opened before it shows, shown again quietly after a stop, rewards taken and the
# recap acknowledged only when it is closed), and the Bedtime promotion when its next-day recap closes (once).
r=$(hook --es test_b17 life); echo "$r"
if [ "$(val "$r" LIFE)" = tested ]; then
  b17 "recap: prepared without a timeout, full celebration (quiet when the screen showed it first: LIFE_SCREEN_FIRST=$(val "$r" LIFE_SCREEN_FIRST))" "$(val "$r" LIFE_PREPARED)" "true"
  b17 "recap: marked opened before it shows" "$(val "$r" LIFE_OPENED_SAVED)" "true"
  b17 "recap: shows the loot it earned (or there is no hero)" "$( [ "$(val "$r" LIFE_REWARD)" != missing ] && echo ok || echo missing)" "ok"
  b17 "recap: after a stop it comes back once, quietly" "$(val "$r" LIFE_REPLAY)" "true/QUIET"
  b17 "recap: with the same loot" "$(val "$r" LIFE_SAME_REWARD)" "true"
  b17 "recap: acknowledged only when closed" "$(val "$r" LIFE_ACKED)" "true"
  b17 "recap: its loot leaves the queue (never shown twice)" "$(val "$r" LIFE_REWARD_TAKEN)" "true"
  b17 "recap: the boss was paid once" "$(val "$r" LIFE_KILL_ONCE)" "true"
else echo "(the recap was already shown on screen: lifecycle checks covered by the unit tests)"; fi
if [ "$(val "$r" BED_LIFE)" = tested ]; then
  b17 "Bedtime: a stop before the recap closed promotes nothing" "$(val "$r" BED_BEFORE_CLOSE)" "UP_NEXT"
  b17 "Bedtime: closing the next-day recap promotes the next show" "$(val "$r" BED_PROMOTED)" "next"
  b17 "Bedtime: the next show is the current pick" "$(val "$r" BED_NEXT_STATUS)" "ACTIVE"
  b17 "Bedtime: promoting again does nothing" "$(val "$r" BED_PROMOTE_AGAIN)" "nothing"
  b17 "Bedtime: one current pick" "$(val "$r" BED_ACTIVE)" "1"
  b17 "Bedtime: the rating from the recap is saved" "$(val "$r" BED_RATED)" "5"
else echo "(the Bedtime recap was already shown on screen)"; fi
sleep 5
# Restart: the recap is neither lost nor queued twice (it may already have been shown on screen).
adb shell am force-stop $PKG
sleep 2
r=$(hook --es test_b17 state); echo "$r"
b17 "after a restart: still exactly one recap for the boss" "$(val "$r" BOSS_RECAP_TOTAL)" "1"
b17 "after a restart: the completion is known once" "$(val "$r" BOSS_SEEN)" "1"
b17 "after a restart: no question left" "$(val "$r" ASKS)" "0"
# Core check (D32): backup and restore round trip with the new completion data.
r=$(hook --es test_backup_now 1); echo "$r"
b17 "core: backup" "$(val "$r" BACKUP)" "ok"
newest=$(adb shell "run-as $PKG sh -c 'ls files/backups/'" | tr -d '\r' | grep '^hobbies-.*\.json$' | sort | tail -1)
b17 "the backup holds the quote" "$(adb shell "run-as $PKG cat files/backups/$newest" | grep -q 'Kept quote' && echo yes || echo no)" "yes"
adb shell "run-as $PKG sh -c 'cp files/backups/$newest files/b17.json'"
r=$(hook --es test_restore_file b17.json); echo "$r"
b17 "core: restore" "$(val "$r" RESTORE)" "Restored"
sleep 3
r=$(hook --es test_b17 quote); echo "$r"
b17 "rating, note and quote come back from the backup" "$(val "$r" BOSS)" "FINISHED/5/Loved it/Kept quote"
b17 "a restore celebrates nothing again" "$(val "$r" BOSS_RECAP_TOTAL)" "1"
b17 "a restore drops recaps waiting from before it" "$(val "$r" RECAPS)" "0"
gold_now=$(heroval gold)
b17 "gold did not go down" "$([ "${gold_now:-0}" -ge "${gold_b17:-0}" ] && echo yes || echo "no ($gold_b17 -> $gold_now)")" "yes"
r=$(hook --es test_plus_one 1); echo "$r"
b17 "core: +1 after the B17 checks" "$(val "$r" PLUS)" "ok"
timeout 60 adb shell am start -W -n $ACT --es open_route home > /dev/null
sleep 6
check b17
echo "B17 device checks failed: $b17_fail"
crashes=$((crashes + b17_fail))

fi
