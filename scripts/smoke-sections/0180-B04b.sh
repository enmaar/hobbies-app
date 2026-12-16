# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "B04b"; then
step "B04b reliable sync"
# 9. B04b: the sync engine on the device against an ISOLATED test server (supabase/tests/test-server.mjs: a throwaway
#    database with the real migrations and one made-up user, on this test machine; never the live project). Hobbies Test
#    only syncs with it when the check asks (no automatic syncing), so every step is predictable.
b04b_fail=0
rm -f smoke/test-server-token.txt
node supabase/tests/test-server.mjs 54400 "$PWD/smoke/test-server-token.txt" > smoke/test-server.log 2>&1 &
SERVER_PID=$!
for i in $(seq 1 30); do [ -s smoke/test-server-token.txt ] && break; sleep 1; done
cat smoke/test-server.log
if [ ! -s smoke/test-server-token.txt ]; then
  echo "FAILED: the isolated test server did not start"; b04b_fail=$((b04b_fail + 1))
else
  echo "{\"url\":\"http://10.0.2.2:54400\",\"token\":\"$(cat smoke/test-server-token.txt)\"}" > smoke/test_cloud.json
  push_file smoke/test_cloud.json test_cloud.json
  adb shell am force-stop $PKG
  hero_seed() { adb shell "run-as $PKG cat files/rpg_state.json" | tr -d '\r' | grep -o '"seed":[0-9-]*' | head -1 | cut -d: -f2; }
  claims() { adb shell "run-as $PKG cat files/rpg_state.json" | tr -d '\r' | grep -o '"claimed":\[[^]]*\]' | grep -o '"[^"]*"' | grep -v '^"claimed"$' | sort; }
  seed0=$(hero_seed); claims0=$(claims); gold0=$(heroval gold)
  echo "Hero before: seed $seed0, $(echo "$claims0" | grep -c .) claimed reward ids, gold $gold0"

  # a. After the restore in the B04a step the phone is paused: nothing is sent or received until you choose.
  r=$(hook --es test_sync now); echo "$r"
  b04b "Hobbies Test uses the isolated test server" "$(val "$r" TEST_SERVER)" "true"
  b04b "paused after restore" "$(val "$r" STATUS)" "PAUSED_RESTORE"
  b04b "paused: nothing reached the online profile" "$(sstate '.rev')" "0"
  r=$(hook --es test_notif_plus "notif:held:1"); echo "$r"
  b04b "a +1 while paused is kept to send later" "$(val "$r" PENDING)" "1"
  # b. "Replace my online profile with this phone's save" (the empty test profile gets this phone's save).
  logs_here=$(val "$r" LOGS); titles_here=$(val "$r" TITLES)
  r=$(hook --es test_sync replace); echo "$r"
  b04b "replace online: done" "$(val "$r" CHOICE)" "Done"
  b04b "the pause ends after the choice" "$(val "$r" HOLD)" "false"
  srv state; echo
  b04b "online titles = this phone's" "$(sstate '.titles | length')" "$titles_here"
  b04b "the hero's 64-bit seed arrives digit for digit" "$(sstate '.heroSeed')" "$seed0"
  r=$(hook --es test_sync now); echo "$r"
  b04b "then up to date" "$(val "$r" STATUS)" "UP_TO_DATE"
  b04b "nothing waiting" "$(val "$r" PENDING)" "0"
  b04b "online sessions = this phone's" "$(sstate '[.kinds[] | select(.kind == "log")][0].n - [.kinds[] | select(.kind == "log")][0].del')" "$(val "$r" LOGS)"
  writer=$(sstate '.heroWriter'); echo "Hero writer: $writer"
  b04b "this phone is the hero's writer" "$(echo "$writer" | grep -c '^phone-')" "1"

  # c. Offline: progress is saved here and waits (notification +1, a drive's time, a session timer).
  srv "offline?on=1" POST; echo
  p0=$(val "$r" PROGRESS); l0=$(val "$r" LOGS)
  r=$(hook --es test_notif_plus "notif:b04b:1"); echo "$r"
  b04b "notification +1 offline" "$(val "$r" NOTIF_PLUS)" "ok"
  r=$(hook --es test_log_time "drive:b04b:1"); echo "$r"
  TSTART=$(( ($(adb shell date +%s | tr -d '\r') - 20 * 60) * 1000 ))
  r=$(hook --es test_timer_stop "$TSTART"); echo "$r"
  b04b "timer session saved offline" "$(val "$r" TIMER_SAVED)" "20"
  r=$(hook --es test_sync now); echo "$r"
  b04b "offline: changes saved on this phone" "$(val "$r" STATUS)" "OFFLINE"
  b04b "3 changes waiting" "$(val "$r" PENDING)" "3"
  b04b "the last good sync is kept apart from the error" "$(val "$r" LAST_GOOD)" "yes"
  p1=$(val "$r" PROGRESS); l1=$(val "$r" LOGS)
  b04b "3 sessions saved" "$l1" "$((l0 + 3))"

  # d. Restart (Android closes the app): the waiting changes survive, and the same buttons delivered again count once.
  adb shell am force-stop $PKG
  r=$(hook --es test_sync status); echo "$r"
  b04b "pending changes survive a restart" "$(val "$r" PENDING)" "3"
  r=$(hook --es test_notif_plus "notif:b04b:1"); echo "$r"
  b04b "the same notification +1 again adds nothing" "$(val "$r" NOTIF_PLUS)" "refused"
  r=$(hook --es test_log_time "drive:b04b:1"); echo "$r"
  r=$(hook --es test_timer_stop "$TSTART"); echo "$r"
  b04b "the same timer session again adds nothing" "$(val "$r" TIMER_SAVED)" "0"
  b04b "no duplicate sessions" "$(val "$r" LOGS)" "$l1"
  b04b "no duplicate progress" "$(val "$r" PROGRESS)" "$p1"
  b04b "still 3 waiting" "$(val "$r" PENDING)" "3"

  # e. Back online: everything is sent once.
  srv "offline?on=0" POST; echo
  ops0=$(sstate '.ops')
  r=$(hook --es test_sync now); echo "$r"
  b04b "back online: synced" "$(val "$r" SYNC)" "true"
  b04b "up to date" "$(val "$r" STATUS)" "UP_TO_DATE"
  b04b "nothing waiting" "$(val "$r" PENDING)" "0"
  b04b "3 operations arrived online, once each" "$(( $(sstate '.ops') - ops0 ))" "3"
  b04b "online sessions = this phone's" "$(sstate '[.kinds[] | select(.kind == "log")][0].n - [.kinds[] | select(.kind == "log")][0].del')" "$(val "$r" LOGS)"
  r=$(hook --es test_sync now); echo "$r"
  b04b "a second sync sends nothing again" "$(( $(sstate '.ops') - ops0 ))" "3"

  # f. The web version renames the title while the phone adds +1: both stay.
  item=$(val "$r" ITEM)
  srv "web_edit?id=$item" POST; echo
  r=$(hook --es test_notif_plus "notif:b04b:2"); echo "$r"
  p2=$(val "$r" PROGRESS)
  r=$(hook --es test_sync now); echo "$r"
  b04b "the web's rename arrives" "$(val "$r" TITLE)" "Renamed on the web"
  b04b "the phone's +1 stays" "$(val "$r" PROGRESS)" "$p2"
  b04b "up to date after the merge" "$(val "$r" STATUS)" "UP_TO_DATE"

  # g. The web version tries to change the hero: refused; the phone stays the only writer.
  w=$(srv web_hero POST); echo "$w"
  b04b "a hero written by the web is refused" "$(echo "$w" | jq -r '.status')" "not_writer"
  b04b "online hero unchanged" "$(sstate '.heroSeed')" "$seed0"
  hb=$(hero_seed)/$(heroval gold)
  r=$(hook --es test_sync now); echo "$r"
  b04b "the hero on this phone is unchanged" "$(hero_seed)/$(heroval gold)" "$hb"
  b04b "the hero stays the phone's after the web's try" "$(val "$r" HERO_READ_ONLY)" "false"

  # B19: a title added with Quick add reaches the online profile with the next sync (the normal library path).
  t0=$(sstate '.titles | length')
  r=$(hook --es test_b19 sync-add); echo "$r"
  qt=$(val "$r" SYNC_TITLE)
  b04b "B19: Quick add saved" "$(val "$r" SYNC_ADD)" "ok"
  r=$(hook --es test_sync now); echo "$r"
  b04b "B19: the quick-added title reaches the online profile" "$(srv state | jq -r --arg t "$qt" '[.titles[] | select(. == $t)] | length')" "1"
  b04b "B19: one more title online" "$(sstate '.titles | length')" "$((t0 + 1))"
  b04b "B19: up to date after the quick add" "$(val "$r" STATUS)" "UP_TO_DATE"

  # P4-06 (D126, D129): an old alias row "0N" online is set aside, never read as title N; a newer wire version stops syncing.
  r=$(hook --es test_sync now); echo "$r"
  item=$(val "$r" ITEM); title6=$(val "$r" TITLE); titles_now=$(val "$r" TITLES); un6=$(val "$r" UNREADABLE)
  a=$(srv "p406_alias?id=$item" POST); echo "$a"
  b04b "P4-06: old alias row written on the test server" "$(echo "$a" | jq -r '.status')" "ok"
  r=$(hook --es test_sync now); echo "$r"
  b04b "P4-06: syncing goes on with an alias row online" "$(val "$r" STATUS)" "UP_TO_DATE"
  b04b "P4-06: the alias row never renames the real title" "$(val "$r" TITLE)" "$title6"
  b04b "P4-06: the alias row is set aside (counted, not read)" "$(val "$r" UNREADABLE)" "$((un6 + 1))"
  b04b "P4-06: no title was made from the alias row" "$(val "$r" TITLES)" "$titles_now"
  w=$(srv "wire?min=3" POST); echo "$w"  # P7-04a: clients speak WIRE 2; 3 is newer
  r=$(hook --es test_notif_plus "notif:p406:1"); echo "$r"
  p7=$(val "$r" PROGRESS)
  ops6=$(sstate '.ops')
  r=$(hook --es test_sync now); echo "$r"
  b04b "P4-06: a newer online version stops syncing" "$(val "$r" STATUS)" "FAILED"
  b04b "P4-06: it asks to update the app" "$(val "$r" ERROR_TEXT | grep -c 'newer version of the app')" "1"
  b04b "P4-06: the +1 waits on this phone" "$(val "$r" PENDING)" "1"
  b04b "P4-06: nothing was sent" "$(sstate '.ops')" "$ops6"
  b04b "P4-06: the +1 stays on this phone" "$(val "$r" PROGRESS)" "$p7"
  srv "wire?min=1" POST; echo
  r=$(hook --es test_sync now); echo "$r"
  b04b "P4-06: back to version 1: up to date" "$(val "$r" STATUS)" "UP_TO_DATE"
  b04b "P4-06: the waiting +1 arrives once" "$(( $(sstate '.ops') - ops6 ))" "1"
  # P4-06 review round 1: after this phone holds rows with new web numbers (2^52 and up), a new title and a new session
  # made here still get phone numbers (below 10^14) on the real database (Room's AUTOINCREMENT would follow the web's).
  w=$(srv "web_rows?item=$item" POST); echo "$w"
  b04b "P4-06: the web adds a title and a session with new web numbers" "$(echo "$w" | jq -r '.status')" "applied"
  r=$(hook --es test_sync now); echo "$r"
  b04b "P4-06: the web's rows arrive" "$(val "$r" STATUS)" "UP_TO_DATE"
  r=$(hook --es test_p406 newids); echo "$r"
  b04b "P4-06: this phone holds rows with web numbers" "$( [ "$(val "$r" WEB_ROWS_HERE)" -ge 2 ] 2>/dev/null && echo yes || echo no)" "yes"
  b04b "P4-06: a new title here gets a phone number" "$(val "$r" NEW_ITEM_BAND)" "PHONE"
  b04b "P4-06: a new session here gets a phone number" "$(val "$r" NEW_LOG_BAND)" "PHONE"
  r=$(hook --es test_sync now); echo "$r"
  b04b "P4-06: they sync like any other" "$(val "$r" STATUS)" "UP_TO_DATE"
  # Round 2: a phone updated from an older build (sequence past 10^14, no floor yet) never reuses a deleted number.
  r=$(hook --es test_p406 upgrade_seed); echo "$r"
  b04b "P4-06: after the update a new title never reuses a deleted number" "$(val "$r" NEXT_ABOVE_DELETED)" "true"
  b04b "P4-06: and stays in the phone band" "$(val "$r" NEXT_BAND)" "PHONE"
  r=$(hook --es test_sync now); echo "$r"
  b04b "P4-06: up to date after the update case" "$(val "$r" STATUS)" "UP_TO_DATE"
  # Closeout (correction 2): a genuine cold start right after the update: high title sequence, no floors yet, the saved
  # sync state knows phone numbers online above the tables; the very first title and session set the floor up themselves.
  r=$(hook --es test_p406 cold_prep); echo "$r"
  b04b "P4-06 closeout: no number floors before the cold start" "$(val "$r" FLOORS_LEFT)" "none"
  adb shell am force-stop $PKG
  r=$(hook --es test_p406 cold_insert); echo "$r"
  b04b "P4-06 closeout: the first title after the cold start had no floor yet" "$(val "$r" ITEM_FLOOR_BEFORE)" "none"
  b04b "P4-06 closeout: the first session after the cold start had no floor yet" "$(val "$r" LOG_FLOOR_BEFORE)" "none"
  b04b "P4-06 closeout: the new title is above every title number known online" "$(val "$r" NEW_ITEM_ABOVE_SEEN)" "true"
  b04b "P4-06 closeout: the new title is in the phone band" "$(val "$r" NEW_ITEM_BAND)" "PHONE"
  b04b "P4-06 closeout: the new session is above every session number known online" "$(val "$r" NEW_LOG_ABOVE_SEEN)" "true"
  b04b "P4-06 closeout: the new session is in the phone band" "$(val "$r" NEW_LOG_BAND)" "PHONE"
  b04b "P4-06 closeout: the title floor now starts from the new title" "$(val "$r" ITEM_FLOOR_AFTER_IS_NEW)" "true"
  r=$(hook --es test_sync now); echo "$r"
  b04b "P4-06 closeout: up to date after the cold start" "$(val "$r" STATUS)" "UP_TO_DATE"

  # h. Another phone replaces the online profile (a restore there): this phone stops and waits for your choice.
  srv elsewhere POST; echo
  r=$(hook --es test_sync now); echo "$r"
  b04b "another profile online: recovery needed" "$(val "$r" STATUS)" "RECOVERY"
  b04b "recovery: nothing sent or received" "$(val "$r" SYNC)" "false"
  # "Use my online profile on this phone": a safety copy first, then this phone takes the online save.
  r=$(hook --es test_sync recover); echo "$r"
  b04b "use the online profile: done" "$(val "$r" CHOICE)" "Done"
  b04b "a safety copy was made first" "$(adb shell "run-as $PKG sh -c 'ls files/backups'" | tr -d '\r' | grep -c '^before-recover-')" "1"
  r=$(hook --es test_sync now); echo "$r"
  b04b "after recovery: up to date" "$(val "$r" STATUS)" "UP_TO_DATE"
  b04b "this phone writes the hero again" "$(val "$r" HERO_READ_ONLY)" "false"
  b04b "stable hero: same seed after recovery" "$(hero_seed)" "$seed0"
  b04b "stable rewards: every claimed reward id kept" "$(comm -23 <(echo "$claims0") <(claims) | grep -c .)" "0"
  b04b "gold did not go down" "$([ "$(heroval gold)" -ge "${gold0:-0}" ] && echo yes || echo no)" "yes"

  # i. Core: backup and restore round trip; the restore pauses syncing again (until you choose).
  fp0=$(val "$(hook --es test_fingerprint 1)" FINGERPRINT)
  r=$(hook --es test_backup_checked 1); echo "$r"
  checked_backup b04b "$r"
  fpfile=$(val "$r" BACKUP_FILE_FINGERPRINT); fpsrc=$(val "$r" SOURCE_FINGERPRINT)
  newest=$(adb shell "run-as $PKG sh -c 'ls files/backups/'" | tr -d '\r' | grep '^hobbies-.*\.json$' | sort | tail -1)
  b04b "the new backup is the current format ($BACKUP_FORMAT_NOW, BackupFormat.CURRENT)" "$(adb shell "run-as $PKG head -c 200 files/backups/$newest" | tr -d ' \r' | grep -o '"version":[0-9]*' | head -1 | cut -d: -f2)" "$BACKUP_FORMAT_NOW"
  adb shell "run-as $PKG sh -c 'cp files/backups/$newest files/b04b.json'"
  r=$(hook --es test_restore_file b04b.json); echo "$r"
  b04b "core: restore" "$(val "$r" RESTORE)" "Restored"
  b04b "core: restore brings back exactly the same save (read inside the restore guard)" "$(val "$r" EXACT_FINGERPRINT)" "$fpfile"
  exact_restore b04b "$r" "$fpfile" "$fpsrc"
  adb shell am force-stop $PKG
  r=$(hook --es test_sync now); echo "$r"
  b04b "after a restore and a restart: paused" "$(val "$r" STATUS)" "PAUSED_RESTORE"
  r=$(hook --es test_plus_one 1); echo "$r"
  b04b "core: +1 after the restore" "$(val "$r" PLUS)" "ok"
  # B11: Settings is split into pages; the online profile has its own page.
  timeout 60 adb shell am start -W -n $ACT --es open_route settings/profile > /dev/null
  sleep 6
  scroll_to "Hobbies Test · isolated test server"
  adb exec-out screencap -p > smoke/b04b-sync-paused.png
  dump_ui b04b-sync-paused
fi
check b04b
kill $SERVER_PID 2>/dev/null
echo "B04b device checks failed: $b04b_fail"
crashes=$((crashes + b04b_fail))

fi
