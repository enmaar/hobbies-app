# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "P7-03"; then
step "P7-03 Open in Mihon (D275 A): exact title or a pasted source link, with fallbacks; Hobbies Test hook"
# Mihon isn't on the emulator: the hook aims the real intents at this app's own package and records them with a fake
# starter (nothing starts, nothing is stored or sent). Checks: a clean link goes out as ACTION_SEARCH with the link as
# query, anything else (here an intent: link) becomes the title search, a pending library-helper request is cancelled
# first, a link that can't start falls back to the title search, then to the plain app, and a missing Mihon is reported
# (the Detail screen shows the install card). The fragment rule and every other paste case are unit tests (MihonTargetTest).
p703_fail=0
p703() { if [ "$2" = "$3" ]; then echo "P7-03 ok: $1"; else echo "P7-03 FAILED: $1 (got '$2', expected '$3')"; p703_fail=$((p703_fail + 1)); fi; }
link=https://example.org/manga/42
r=$(hook --es test_p703 target:$link); p703 "a clean link is used as a link" "$(val "$r" KIND):$(val "$r" QUERY)" "LINK:$link"
r=$(hook --es test_p703 target:intent://scan/x); p703 "an intent: link falls back to the title" "$(val "$r" KIND):$(val "$r" QUERY)" "TITLE:Test manga title"
r=$(hook --es test_p703 pendopen:ok:$link)
p703 "a library-helper request was pending" "$(val "$r" PENDING_BEFORE)" "true"
p703 "link: Android search with the link, aimed at Mihon's package, new task" "$(val "$r" RESULT):$(val "$r" TRIED):$(val "$r" QUERY):$(val "$r" PKG):$(val "$r" NEWTASK)" "LINK:android.intent.action.SEARCH:$link:target:true"
p703 "the pending helper request was cancelled first" "$(val "$r" PENDING)" "false"
r=$(hook --es test_p703 open:ok); p703 "no link: Mihon's title search" "$(val "$r" RESULT):$(val "$r" TRIED):$(val "$r" QUERY)" "TITLE:eu.kanade.tachiyomi.SEARCH:Test manga title"
r=$(hook --es test_p703 open:failfirst:$link); p703 "link can't start: title search next" "$(val "$r" RESULT):$(val "$r" TRIED)" "TITLE:android.intent.action.SEARCH|eu.kanade.tachiyomi.SEARCH"
r=$(hook --es test_p703 open:failall); p703 "nothing starts: the plain app was tried last" "$(val "$r" RESULT):$(val "$r" TRIED)" "FAILED:eu.kanade.tachiyomi.SEARCH|android.intent.action.MAIN"
r=$(hook --es test_p703 open:missing:$link); p703 "Mihon missing: reported, nothing started" "$(val "$r" RESULT):$(val "$r" TRIED)" "MISSING:"
check p703
echo "P7-03 device checks failed: $p703_fail"
crashes=$((crashes + p703_fail))
fi
