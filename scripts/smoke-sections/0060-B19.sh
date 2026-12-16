# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "B19"; then
step "B19 quick add: shared links, duplicates, the + shortcut, cancel, offline, live look-ups"
# 8d. B19: Quick add through the real repository (Hobbies Test hook), then through the real screen with real Share
#     intents, and the link look-ups against the REAL services (no mocked answers; reported apart, see below).
b19_fail=0
gold_b19=$(heroval gold)

r=$(hook --es test_b19 run); echo "$r"
STAMP=$(val "$r" STAMP)
b19 "no error in the quick add scenario" "$(val "$r" ERROR)" ""
b19 "Up next: joins the end of the queue" "$(val "$r" UP_NEXT)" "UP_NEXT/last"
b19 "Up next: the confirmed title and the looked-up info are saved" "$(val "$r" UP_NEXT_KEEPS_TITLE)" "true"
b19 "Up next: the current pick stays" "$(val "$r" UP_NEXT_PICK_KEPT)" "true"
b19 "Now: the new title is the one current pick" "$(val "$r" NOW)" "NOW/1"
b19 "Now: the old pick is first in Up next" "$(val "$r" OLD_PICK)" "UP_NEXT/first"
b19 "Now: the old pick's progress and dates are untouched" "$(val "$r" OLD_PICK_PROGRESS_KEPT)" "true"
b19 "adding writes no progress log" "$(val "$r" NO_LOG_WRITTEN)" "true"
b19 "Someday: on the Someday shelf" "$(val "$r" SOMEDAY)" "SOMEDAY/ON_HOLD"
b19 "Someday: never becomes the current pick" "$(val "$r" SOMEDAY_NOT_PICK)" "true"
b19 "duplicates found in Up next, Now, Someday, Paused, Abandoned and Finished" "$(val "$r" DUP_PLACES)" "UP_NEXT/NOW/SOMEDAY/PAUSED/ABANDONED/FINISHED"
b19 "duplicates found across moments" "$(val "$r" DUP_OTHER_MOMENT)" "CAR"
b19 "the same source page is a duplicate under another name" "$(val "$r" DUP_SAME_SOURCE)" "true"
b19 "a duplicate is never added without Add anyway" "$(val "$r" DUP_REFUSED)" "refused"
b19 "Add anyway adds a separate title" "$(val "$r" DUP_ANYWAY)" "added"
b19 "the existing title is never merged or changed" "$(val "$r" DUP_ORIGINAL_UNCHANGED)" "true"
b19 "several titles: nothing saved when one is an unconfirmed duplicate" "$(val "$r" BATCH_ALL_OR_NOTHING)" "nothing saved"
b19 "several titles: all saved together" "$(val "$r" BATCH)" "3/3"
b19 "one current pick per moment" "$(val "$r" ONE_PICK_PER_MOMENT)" "true"
b19 "F02: a duplicate synced in after Add anyway stops the whole save" "$(val "$r" ACK_STALE_REFUSED)" "nothing saved"
b19 "F02: a repeat inside one save needs its own confirmation" "$(val "$r" REPEAT_UNCONFIRMED)" "nothing saved"
b19 "F02: with it, both are saved" "$(val "$r" REPEAT_CONFIRMED)" "2/2"
# ("javascript:alert(1)" has no "//", so it is plain words, never an entry; the address with a user name and password is broken.)
b19 "the share reader on the device (unsafe links refused)" "$(val "$r" PARSE)" "STEAM/ANILIST_ANIME/BROKEN"

# The real services (real network, no mocks). These depend on outside services, so they are reported in their own
# count (LIVE) and do not fail the gate by themselves; the report lists each result as it came back.
live_fail=0
r=$(hook --es test_b19 live); echo "$r"
for k in STEAM STEAM_SHORT ANILIST_ANIME ANILIST_MANGA MAL IMDB GOODREADS STORE_GOG STORE_KOBO; do
  v=$(val "$r" LIVE_$k)
  case "$v" in found*) echo "LIVE OK: $k -> $v" ;; *) echo "LIVE NOT FOUND: $k -> $v"; live_fail=$((live_fail + 1)) ;; esac
done
v=$(val "$r" LIVE_YOUTUBE); case "$v" in "no data|Rick Astley"*|found*) echo "LIVE OK: YOUTUBE -> $v" ;; *) echo "LIVE NOT FOUND: YOUTUBE -> $v"; live_fail=$((live_fail + 1)) ;; esac
v=$(val "$r" LIVE_YOUTUBE_SHORT); case "$v" in "no data|Rick Astley"*|found*) echo "LIVE OK: YOUTUBE_SHORT -> $v" ;; *) echo "LIVE NOT FOUND: YOUTUBE_SHORT -> $v"; live_fail=$((live_fail + 1)) ;; esac
v=$(val "$r" LIVE_ANILIST_MISSING); case "$v" in "no data"*) echo "LIVE OK: ANILIST_MISSING -> $v" ;; *) echo "LIVE UNEXPECTED: ANILIST_MISSING -> $v"; live_fail=$((live_fail + 1)) ;; esac
echo "B19 live look-ups not as expected: $live_fail"

# Share a Steam link: Quick add opens with the preview filled in from Steam (real network), nothing saved yet.
# Cancel (Back) leaves the library exactly as it was.
fp0=$(fp); n0=$(titles)
share "Check out ELDEN RING on Steam https://store.steampowered.com/app/1245620/ELDEN_RING/"
sleep 10
dump_ui b19-share-steam > /dev/null
b19 "Share a Steam link opens Quick add" "$(has b19-share-steam 'text="Quick add"')" "1"
b19 "the Steam link is recognised" "$(has b19-share-steam 'text="From Steam')" "1"
b19 "the title is filled in" "$(has b19-share-steam 'text="ELDEN RING"')" "1"
echo "B19 info: Steam preview state: $(grep -o 'text="From Steam[^"]*"' smoke/b19-share-steam-ui.xml | head -1)"
b19 "the Add button is there" "$(has b19-share-steam 'text="Add"')" "1"
adb exec-out screencap -p > smoke/b19-share-steam.png
# Closeout F01: changing the title after the info arrived removes the info that no longer matches (offered again under
# "Info from"; nothing used until tapped).
if tap_text "ELDEN RING"; then
  sleep 1; adb shell input keyevent KEYCODE_MOVE_END; adb shell input text "XQ"; sleep 2
  dump_ui b19-edit-title > /dev/null
  b19 "F01: an edited title drops the old info (tap a match)" "$(has b19-edit-title 'From Steam · tap a match')" "1"
  adb exec-out screencap -p > smoke/b19-edit-title.png
  adb shell input keyevent BACK; sleep 1 # closes the keyboard
else
  b19 "F01: an edited title drops the old info (tap a match)" "no title field" "1"
fi
adb shell input keyevent BACK; sleep 3
b19 "Cancel: no title added" "$(titles)" "$n0"
b19 "Cancel: the save is exactly as before" "$(fp)" "$fp0"

# Cancel right away, before the look-up answers: a late answer must not add or change anything.
share "https://anilist.co/anime/21/ONE-PIECE/"
adb shell input keyevent BACK
sleep 20
b19 "late look-up after Cancel: no title added" "$(titles)" "$n0"
b19 "late look-up after Cancel: the save is exactly as before" "$(fp)" "$fp0"

# Several links at once, one of them unsupported and one broken: one draft each, confirmed together.
share "https://anilist.co/manga/30013 https://www.gog.com/en/game/the_witcher_3_wild_hunt https://example.com/page https://exa"
sleep 10
dump_ui b19-share-many > /dev/null
b19 "several links: one draft each" "$(has b19-share-many 'text="Quick add · 4 links"')" "1"
adb exec-out screencap -p > smoke/b19-share-many.png
# The cards are a lazy list: a card below the fold is not in the screen dump, so scroll (slowly) until the
# unsupported link's card is on screen.
unsup=$(has b19-share-many 'know links from example.com')
WH=$(adb shell wm size | grep -o '[0-9]*x[0-9]*' | tail -1); W=${WH%x*}; H=${WH#*x}; [ -z "$W" ] && { W=320; H=640; }
for i in 1 2 3 4 5; do
  [ "$unsup" -ge 1 ] 2>/dev/null && break
  adb shell input swipe $((W/2)) $((H*3/4)) $((W/2)) $((H*2/5)) 600; sleep 2
  dump_ui b19-share-many-$i > /dev/null
  unsup=$(has b19-share-many-$i 'know links from example.com')
done
b19 "an unsupported link asks for the title" "$([ "${unsup:-0}" -ge 1 ] 2>/dev/null && echo 1 || echo 0)" "1"
adb shell input keyevent BACK; sleep 3
b19 "several links, Cancel: nothing added" "$(titles)" "$n0"

# A title that is already in the library (from the scenario above): the warning shows and Add waits for a choice.
share "B19 Paused $STAMP"
sleep 5
dump_ui b19-share-dup > /dev/null
b19 "a duplicate shows the warning" "$(has b19-share-dup 'text="Already in your library?"')" "1"
b19 "the duplicate is shown with its place" "$(has b19-share-dup "B19 Paused $STAMP · Paused")" "1"
b19 "the Add anyway choice is offered" "$(has b19-share-dup 'text="Add it anyway as a separate title"')" "1"
adb exec-out screencap -p > smoke/b19-share-dup.png
tap_text "Add" > /dev/null; sleep 3
b19 "Add does nothing until the duplicate is answered" "$(titles)" "$n0"
adb shell input keyevent BACK; sleep 3

# Offline: the title from the address stays, the look-up says so, and the title can still be added by hand (Add).
adb shell svc wifi disable; adb shell svc data disable; sleep 4
share "https://store.steampowered.com/app/504230/Celeste/"
sleep 12
dump_ui b19-offline > /dev/null
b19 "offline: Quick add still opens" "$(has b19-offline 'text="Quick add"')" "1"
b19 "offline: the name from the address is kept" "$(has b19-offline 'text="Celeste"')" "1"
echo "B19 info: offline state: $(grep -o 'text="From Steam[^"]*"' smoke/b19-offline-ui.xml | head -1) / $(grep -o "text=\"Couldn[^\"]*\"" smoke/b19-offline-ui.xml | head -1)"
adb exec-out screencap -p > smoke/b19-offline.png
tap_text "Add" > /dev/null; sleep 4
b19 "offline: added by hand with Add" "$(titles)" "$((n0 + 1))"
adb shell svc wifi enable; adb shell svc data enable; sleep 4

# The "+" launcher shortcut: published first, and it opens Quick add with an empty title.
adb shell dumpsys shortcut > smoke/b19-shortcuts.txt 2>/dev/null
b19 "the Quick add launcher shortcut is published" "$(grep -c 'id=quick_add' smoke/b19-shortcuts.txt | awk '{print ($1 > 0) ? "yes" : "no"}')" "yes"
timeout 60 adb shell am start -W -a com.hobbies.tracker.QUICK_ADD -n $ACT > /dev/null; sleep 5
dump_ui b19-plus > /dev/null
b19 "the + shortcut opens Quick add" "$(has b19-plus 'text="Quick add"')" "1"
b19 "with an empty title to type or paste" "$(has b19-plus 'Type a title or paste a link')" "1"
adb exec-out screencap -p > smoke/b19-plus.png
adb shell input keyevent BACK; sleep 2
b19 "+ then Cancel: nothing added" "$(titles)" "$((n0 + 1))"

# A shared list of plain lines (no links) still opens "Paste a list", as before B19.
share "Berserk
Vinland Saga"
sleep 5
dump_ui b19-list > /dev/null
b19 "a shared list of lines keeps the Paste a list screen" "$(has b19-list 'text="Paste a list"')" "1"
adb shell input keyevent BACK; sleep 2

# Core (D32): backup and restore round trip with the quick-added titles, then a +1.
r=$(hook --es test_backup_checked 1); echo "$r"
checked_backup b19 "$r"
fpfile=$(val "$r" BACKUP_FILE_FINGERPRINT); fpsrc=$(val "$r" SOURCE_FINGERPRINT)
newest=$(adb shell "run-as $PKG sh -c 'ls files/backups/'" | tr -d '\r' | grep '^hobbies-.*\.json$' | sort | tail -1)
b19 "the backup is the current format ($BACKUP_FORMAT_NOW, BackupFormat.CURRENT)" "$(adb shell "run-as $PKG head -c 200 files/backups/$newest" | tr -d ' \r' | grep -o '"version":[0-9]*' | head -1 | cut -d: -f2)" "$BACKUP_FORMAT_NOW"
adb shell "run-as $PKG sh -c 'cp files/backups/$newest files/b19.json'"
before=$(hook --es test_b19 state)
fpb=$(fp)
r=$(hook --es test_restore_file b19.json); echo "$r"
b19 "core: restore" "$(val "$r" RESTORE)" "Restored"
b19 "core: restore brings back exactly the same save (read inside the restore guard)" "$(val "$r" EXACT_FINGERPRINT)" "$fpfile"
exact_restore b19 "$r" "$fpfile" "$fpsrc"
sleep 3
after=$(hook --es test_b19 state); echo "$after"
b19 "after restore: the same B19 titles" "$(val "$after" B19_TITLES)" "$(val "$before" B19_TITLES)"
b19 "after restore: the Someday titles stay Someday" "$(val "$after" B19_SOMEDAY)" "$(val "$before" B19_SOMEDAY)"
b19 "after restore: one current pick per moment" "$(val "$after" ONE_PICK_PER_MOMENT)" "true"
gold_now=$(heroval gold)
b19 "gold did not go down" "$([ "${gold_now:-0}" -ge "${gold_b19:-0}" ] && echo yes || echo "no ($gold_b19 -> $gold_now)")" "yes"
r=$(hook --es test_plus_one 1); echo "$r"
b19 "core: +1 after the B19 checks" "$(val "$r" PLUS)" "ok"
timeout 60 adb shell am start -W -n $ACT --es open_route home > /dev/null; sleep 3
check b19
echo "B19 device checks failed: $b19_fail"
crashes=$((crashes + b19_fail))

fi
