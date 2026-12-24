# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "START-FIRST"; then
step "START-FIRST D970-D973 (owner picks 1, 9, 10; 2026-12-24): Home's big button opens Mihon and asks \"How far?\" on the way back; a game's timer runs on the button"
# Uses the made-up manga of test_p8home as the Quick pick and a made-up Steam Deck game. Mihon isn't on the emulator, so
# test_startfirst notes the trip exactly as the button does (armed, as when Mihon opened); the checks bring the app back
# from the launcher (the same resume as coming back from Mihon) and read the screen and the hook's LAST way back.
sf_fail=0
sf() { if [ "$2" = "$3" ]; then echo "OK: $1"; else echo "FAILED: $1 (got '$2', expected '$3')"; sf_fail=$((sf_fail + 1)); fi; }
sf_bounds() { grep -o "$2[^>]*bounds=\"[^\"]*\"" "smoke/$1-ui.xml" | head -1 | grep -o 'bounds="[^"]*"' | grep -o '[0-9]\+' | tr '\n' ' '; }
sf_tap() { local b; b=$(sf_bounds "$1" "$2"); [ -z "$b" ] && return 1; set -- $b; adb shell input tap $(( ($1 + $3) / 2 )) $(( ($2 + $4) / 2 )); }
# Nodes, not lines: a uiautomator dump is often one line, so count matches with grep -o.
sf_n() { grep -oF -- "$2" "smoke/$1-ui.xml" | wc -l | tr -d ' '; }
sf_back() { adb shell input keyevent 3; sleep 2; timeout 60 adb shell am start -n $ACT > /dev/null; sleep 6; dump_ui "$1" > /dev/null; }
sf_home() { adb shell am force-stop $PKG; timeout 60 adb shell am start -W -n $ACT > /dev/null; sleep 7; dump_ui "$1" > /dev/null; }
sf_get() { echo "$1" | grep "^$2=" | cut -d= -f2; }
r=$(hook --es test_p8home wyrm); echo "$r" | head -2
T="P8 Sanctuary manga"
hook --es test_ui "'set:homeOrder=PINNED,momentOrder=QUICK|CAR|KOBO|DECK|BIG_SCREEN|BEDTIME'" > /dev/null
hook --es test_bar set: > /dev/null
hook --es test_startfirst clear > /dev/null
sf_home sf-home
# 1. The dock: the big button opens Mihon for the focus title, +1 sits in the box beside it, the panel keeps the timer;
#    the card's own Open goes the same way (no second, different Open).
sf "the big button opens Mihon for the focus title" "$(sf_n sf-home "content-desc=\"Open Mihon for $T.")" "1"
sf "the focus title's +1 once" "$(sf_n sf-home "content-desc=\"Add 1 chapter to $T\"")" "1"
sf "one timer start on screen (the panel's)" "$(sf_n sf-home 'content-desc="Start a session timer')" "1"
adb exec-out screencap -p > smoke/sf-home.png
# 1b. D974: the scroll catcher is off on the emulator, so the big button first says how to switch it on (Mihon could
#     only search all sources) and notes no trip; closing the note leaves everything as it was.
if sf_tap sf-home "content-desc=\"Open Mihon for $T."; then sleep 3; else echo "FAILED: no big Mihon button"; sf_fail=$((sf_fail + 1)); fi
dump_ui sf-help > /dev/null
adb exec-out screencap -p > smoke/sf-help.png
sf "helper off: the note asks to switch it on" "$(sf_n sf-help 'text="Open your exact manga?"')" "1"
sf "helper off: the note names App info" "$(sf_n sf-help 'text="App info"')" "1"
s=$(hook --es test_startfirst state)
sf "helper off: no trip noted" "$(sf_get "$s" PENDING)" "false"
sf "helper off: not yet marked as don't ask again" "$(sf_get "$s" HELP_DONE)" "false"
# "Don't ask again" opens the way it did before D974 (Mihon isn't on the emulator, so the store page) and is remembered.
if sf_tap sf-help 't ask again"'; then sleep 3; else echo "FAILED: no Don't ask again"; sf_fail=$((sf_fail + 1)); fi
sf "don't ask again: remembered" "$(sf_get "$(hook --es test_startfirst state)" HELP_DONE)" "true"
hook --es test_startfirst clear > /dev/null
sf "clear forgets don't ask again (reruns start clean)" "$(sf_get "$(hook --es test_startfirst state)" HELP_DONE)" "false"
sf_home sf-home2
# 2. Back after 5 minutes with nothing moved: "How far did you get?"; +1 chapter saves exactly one chapter.
c0=$(sf_get "$(hook --es test_startfirst state)" CHAPTER)
hook --es test_startfirst away > /dev/null
sf_back sf-ask
sf "coming back asks How far" "$(sf_n sf-ask 'text="How far did you get?"')" "1"
adb exec-out screencap -p > smoke/sf-ask.png
if sf_tap sf-ask 'text="+1 chapter"'; then sleep 3; else echo "FAILED: no +1 chapter in How far"; sf_fail=$((sf_fail + 1)); fi
s=$(hook --es test_startfirst state)
c1=$(sf_get "$s" CHAPTER)
sf "+1 chapter saved one chapter" "$([ -n "$c0" ] && [ -n "$c1" ] && [ "$c1" = "$((c0 + 1))" ] && echo yes || echo "no ($c0 -> $c1)")" "yes"
sf "the way back asked" "$(sf_get "$s" LAST)" "ASKED"
sf "the trip is forgotten after the question" "$(sf_get "$s" PENDING)" "false"
# 3. A tap that couldn't open Mihon (never armed): an unrelated return later asks nothing, and the note is dropped.
hook --es test_startfirst clear > /dev/null
hook --es test_startfirst unarmed > /dev/null
sf_back sf-unarmed
s=$(hook --es test_startfirst state)
sf "not armed: no question" "$(sf_n sf-unarmed 'text="How far did you get?"')" "0"
sf "not armed: the note is dropped on leaving" "$(sf_get "$s" PENDING)" "false"
sf "not armed: nothing added" "$(sf_get "$s" CHAPTER)" "$c1"
# 4. Moved meanwhile (as Trakt or AniList would): no question, nothing added, said as "Already counted".
hook --es test_startfirst clear > /dev/null
hook --es test_startfirst moved > /dev/null
sf_back sf-moved
s=$(hook --es test_startfirst state)
sf "already moved: no question" "$(sf_n sf-moved 'text="How far did you get?"')" "0"
sf "already moved: the way back said Already counted" "$(sf_get "$s" LAST)" "COUNTED"
sf "already moved: nothing added" "$(sf_get "$s" CHAPTER)" "$c1"
sf "already moved: the trip is forgotten" "$(sf_get "$s" PENDING)" "false"
# 4b. A late sync while "Other amount" is open: the chosen amount is checked again, so the chapter counts once.
hook --es test_startfirst clear > /dev/null
hook --es test_startfirst away > /dev/null
sf_back sf-late
if sf_tap sf-late 'text="Other amount"'; then sleep 3; else echo "FAILED: no Other amount"; sf_fail=$((sf_fail + 1)); fi
c2=$(sf_get "$(hook --es test_startfirst landed)" CHAPTER)
sf "late sync: the title moved one chapter" "$c2" "$((c1 + 1))"
dump_ui sf-late2 > /dev/null
sf "late sync: the amount sheet is open, not the question" "$(grep -qF "I'm on chapter" smoke/sf-late2-ui.xml && echo sheet)/$(sf_n sf-late2 'text="How far did you get?"')" "sheet/0"
if sf_tap sf-late2 'text="+1 chapter"'; then sleep 3; else echo "FAILED: no +1 chapter in the amount sheet"; sf_fail=$((sf_fail + 1)); fi
sf "late sync: the chosen amount adds nothing on top" "$(sf_get "$(hook --es test_startfirst state)" CHAPTER)" "$c2"
hook --es test_startfirst clear > /dev/null
# 5. D971: a Steam Deck game: the big button starts the timer and the time runs on it; tap again saves.
G="P8 Start-first game"
hook --es test_startfirst game > /dev/null
hook --es test_ui "'set:homeOrder=PINNED,momentOrder=DECK|QUICK|CAR|KOBO|BIG_SCREEN|BEDTIME'" > /dev/null
sf_home sf-game
sf "game: the big button starts the timer for the title" "$(sf_n sf-game "content-desc=\"Start a session timer for $G\"")" "1"
sf "game: one timer start on screen" "$(sf_n sf-game 'content-desc="Start a session timer')" "1"
sf "game: +1 hour once" "$(sf_n sf-game "content-desc=\"Add 1 hour to $G\"")" "1"
adb exec-out screencap -p > smoke/sf-game.png
if sf_tap sf-game "content-desc=\"Start a session timer for $G\""; then sleep 4; else echo "FAILED: no game button"; sf_fail=$((sf_fail + 1)); fi
dump_ui sf-game-run > /dev/null
adb exec-out screencap -p > smoke/sf-game-run.png
sf "game: the time runs on the button" "$(sf_n sf-game-run "content-desc=\"Session running: $G, ")" "1"
sf "game: the timer runs for the game" "$(sf_get "$(hook --es test_startfirst state)" TIMER)" "8800000040"
sf "game: no second Stop on the card" "$(sf_n sf-game-run 'content-desc="Stop the session timer"')" "0"
dump_ui sf-game-run2 > /dev/null
if sf_tap sf-game-run2 "content-desc=\"Session running: $G, "; then sleep 4; else echo "FAILED: no running game button"; sf_fail=$((sf_fail + 1)); fi
sf "game: a tap on the button stops the session (Save)" "$(sf_get "$(hook --es test_startfirst state)" TIMER)" "-1"
r=$(hook --es test_startfirst clean); echo "$r" | head -1
hook --es test_ui set: > /dev/null
r=$(hook --es test_p8home clean); echo "$r" | head -1
check sf-home
echo "START-FIRST device checks failed: $sf_fail"
crashes=$((crashes + sf_fail))
fi
