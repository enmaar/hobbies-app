#!/usr/bin/env bash
# Installs the debug APK on the emulator, opens the Hero tab without and with a hero,
# adds the hero widget preview render, and prints any crash. Used by .github/workflows/smoke.yml.
set -u
# The debug build is the separate "Hobbies Test" app (B02a), with its own package.
PKG=com.hobbies.tracker.test
ACT=$PKG/com.hobbies.tracker.MainActivity
# Phase 6 end full run (2026-12-18): Hobbies Test's Hero screen drafts free mock media card lists for every started title
# (since media cards C2), and those titles then pay media cards in other sections' exact checks. The run switches that
# automatic pass off with a flag file (MediaListJobs.AUTO_OFF, read only by Hobbies Test); MEDIA-C runs its passes by hook.
media_auto_off() {
  local f; f=$(adb shell "run-as $PKG sh -c 'mkdir -p no_backup && touch no_backup/media-lists-auto-off && ls no_backup/media-lists-auto-off'" 2>&1 | tr -d '\r')
  echo "Media lists automatic pass off: $(echo "$f" | grep -q 'media-lists-auto-off$' && echo yes || echo "NO ($f)")"
  # D983 review: the "Still into it?" question stays off in every section but QUIET (the fixtures' picks are weeks old).
  adb shell "run-as $PKG sh -c 'mkdir -p no_backup && touch no_backup/quiet-titles-off'" > /dev/null 2>&1
}
APK=app/build/outputs/apk/debug/app-debug.apk
mkdir -p smoke
# Everything is also written to smoke/console.txt, so the log survives even if the job is stopped for taking too long.
exec > >(tee smoke/console.txt) 2>&1
step() { echo "===== [$(date -u +%H:%M:%S)] $*"; }
# D145: full run (default) or targeted run ("[smoke-only:<sections>]" in the commit message: core set + those sections).
# shellcheck source=scripts/smoke-select.sh
source "$(dirname "$0")/smoke-select.sh"
smoke_select "${HEAD_MSG:-}" || exit 2
if [ "$SMOKE_MODE" = targeted ]; then
  echo "SMOKE MODE: TARGETED (D145): core set + sections ${SMOKE_ONLY//,/ } (not a full regression run)$([ "$SMOKE_PART" != 0 ] && echo "; part $SMOKE_PART of $SMOKE_PARTS (D871)")"
elif [ "$SMOKE_SHARD" != 0 ]; then
  # D164 (D435: six shards): one shard of a FULL run on this commit; the full run is all shards green on the same commit.
  echo "SMOKE MODE: FULL (shard $SMOKE_SHARD/$SMOKE_SHARDS): core set + sections $(smoke_shard_sections)"
else
  echo "SMOKE MODE: FULL (every section)"
fi
# D872: this build's APK is first needed at the update step. In CI, smoke.yml starts smoke.sh while Gradle still builds
# it (SMOKE_APK_WAIT = the wait for that background build and the Room schema check), so the older build's part of the
# update test runs during the compile instead of after it. Waits once; a failed build or schema check stops the run.
apk_ready() {
  [ -n "${SMOKE_APK_WAIT:-}" ] || return 0
  [ -n "${apk_waited:-}" ] && return 0
  echo "[$(date -u +%H:%M:%S)] Waiting for this build's APK (D872)"
  bash -c "$SMOKE_APK_WAIT" || { echo "FAILED: this build's APK or its Room schema check (see above); stopping"; exit 1; }
  apk_waited=1
}
# Prints what every thread of Hobbies Test is doing (shows where it hangs).
traces() {
  local pid f
  pid=$(timeout 15 adb shell pidof $PKG | tr -d '\r')
  if [ -z "$pid" ]; then echo "App not running during: $1"; return; fi
  timeout 15 adb shell "kill -3 $pid"
  sleep 3
  f=$(timeout 15 adb shell "ls -t /data/anr/ 2>/dev/null | head -1" | tr -d '\r')
  [ -n "$f" ] && timeout 30 adb shell "cat /data/anr/$f" > "smoke/$1-traces.txt"
  echo "===== Threads of the app during: $1 ====="
  grep -A25 -E '^"(main|DefaultDispatcher|.*IO)' "smoke/$1-traces.txt" 2>/dev/null | head -200
}
# P4-17a (D164 full run): the backup format the app writes now, from the app's own constant, so the "current format"
# checks of older sections never go stale again (they said 13 after P4-12a/P4-14b made it 14/15). P4-14b still pins 15.
BACKUP_FORMAT_NOW=$(grep -o 'const val CURRENT = [0-9]*' app/src/main/java/com/hobbies/tracker/backup/BackupFormat.kt | grep -o '[0-9]*$')
[ -z "$BACKUP_FORMAT_NOW" ] && { echo "FAILED: BackupFormat.CURRENT not found"; exit 2; }
echo "Backup format the app writes now: $BACKUP_FORMAT_NOW"
# P6-04a save part: the story version the app stores now (StoryState.VERSION), so story sections don't go stale.
STORY_VERSION_NOW=$(grep -o 'const val VERSION = [0-9]*' app/src/main/java/com/hobbies/tracker/story/StoryModel.kt | grep -o '[0-9]*$')
[ -z "$STORY_VERSION_NOW" ] && { echo "FAILED: StoryState.VERSION not found"; exit 2; }
echo "Story version the app stores now: $STORY_VERSION_NOW"
adb root
sleep 3
adb wait-for-device
crashes=0

# Test hooks (Hobbies Test only, backup/TestHooks.kt); defined here so every step below can use them.
sys_anr_clear() {
  # 2026-12-17: the CI emulator sometimes shows "System UI isn't responding" / "Pixel Launcher isn't responding" over the app,
  # and every screen check then reads the dialog instead of the app. Tap "Wait" (first time) or "Close app" (when it
  # comes back) on such a dialog, for System UI / launcher only. Returns 0 when it tapped (caller dumps again).
  # Our own app's dialog is never dismissed: it fails the run (check() also catches its "ANR in" logcat line).
  local f=$1 who b
  who=$(grep -o 'text="[^"]* isn\(&apos;\|'"'"'\)t responding"' "$f" 2>/dev/null | head -1 | sed 's/^text="//; s/ isn.*//')
  [ -z "$who" ] && return 1
  case "$who" in
    *[Hh]obbies*) echo "FAILED: the app itself is not responding (\"$who\" dialog on screen)" >&2
      [ -z "${app_anr_counted:-}" ] && { app_anr_counted=1; crashes=$((crashes + 1)); }; return 1 ;;
    "System UI"|*Launcher*) ;;
    *) echo "NOTE: \"$who isn't responding\" dialog left alone (not System UI or launcher)" >&2; return 1 ;;
  esac
  sys_anr_seen=$((${sys_anr_seen:-0} + 1))
  local btn=Wait; [ "$sys_anr_seen" -gt 1 ] && btn="Close app"
  b=$(grep -o "text=\"$btn\"[^>]*bounds=\"[^\"]*\"" "$f" | head -1 | grep -o 'bounds="[^"]*"' | grep -o '[0-9]\+' | tr '\n' ' ')
  [ -z "$b" ] && return 1
  set -- $b
  adb shell input tap $(( ($1 + $3) / 2 )) $(( ($2 + $4) / 2 ))
  echo "NOTE: dismissed \"$who isn't responding\" with $btn (system dialog, not the app; seen $sys_anr_seen times)" >&2
  sleep 3
  return 0
}
hook() {
  adb shell "run-as $PKG rm -f files/test_hook_result.txt"
  # The app must be running; the hooks are a broadcast receiver that only adb shell (DUMP permission) may call.
  timeout 20 adb shell am start -n $ACT > /dev/null
  sleep 2
  timeout 20 adb shell am broadcast -n $PKG/com.hobbies.tracker.backup.TestHookReceiver "$@" > /dev/null || echo "broadcast did not return in time" >&2
  local r=""
  for i in $(seq 1 40); do
    r=$(adb shell "run-as $PKG cat files/test_hook_result.txt 2>/dev/null" | tr -d '\r')
    [ -n "$r" ] && break
    sleep 2
  done
  [ -z "$r" ] && { echo "No answer from the test hook ($*)" >&2; traces "hook-timeout" >&2; }
  echo "$r"
}
# hook_late <seconds>: the answer of a hook that timed out but is still running (the result file is written when it
# ends). For scenarios that must never run twice (P4-17a, run 49157903748: on Hobbies Test 228 the retry of test_b25 ran
# the release scenario a second time over the first, so the update check found the wrong titles).
hook_late() {
  local r="" i
  for i in $(seq 1 $(( $1 / 3 ))); do
    r=$(adb shell "run-as $PKG cat files/test_hook_result.txt 2>/dev/null" | tr -d '\r')
    [ -n "$r" ] && break
    sleep 3
  done
  echo "$r"
}

# 0. B02a: update test. Install the previous Hobbies Test build (from an earlier, separate CI run), put
#    data in it, then install this build over it. It only works if both have the same test signing key,
#    and the data must still be there afterwards.
mkdir -p smoke/prev
prev_tag=$(printf '%s' "${HEAD_MSG:-}" | grep -o 'smoke-from:hobbies-test-[0-9]*' | head -1 | cut -d: -f2)
[ -n "$prev_tag" ] && echo "Update test starts from the build named in the commit message: $prev_tag"
# D164: in a sharded full run, shard 1 always starts from the Phase 3 build (direct Phase 3 -> 4 update, C08).
baseline_run=no
if [ "$SMOKE_MODE" = full ] && [ "$SMOKE_SHARD" = "$SMOKE_BASELINE_SHARD" ]; then
  prev_tag=$SMOKE_BASELINE_TAG; baseline_run=yes
  echo "Update test starts from the Phase 3 build $prev_tag (D164, shard $SMOKE_SHARD)"
fi
# D540: the newest Hobbies Test release built on the app's own line. The paid-art lab branches split off at
# P4-10 (2026-12-11) and still carry that old app, without the P4-11+ test hooks; their releases used to be picked
# here (newest tag) and broke the core-set update step (the number gates below assume one app line). A candidate
# must contain the P4-11 commit that added the picture library and its hooks: GitHub's compare says "ahead" or
# "identical" for that. "behind"/"diverged" = lab line, skipped. If the API can't answer, keep the old behaviour.
# [smoke-from:…] skips this filter on purpose: it must name a build of the app's own line.
# D872: only releases whose Hobbies-Test.apk is already uploaded. A build still running has its release but no APK yet
# (CI run 51377838533: hobbies-test-1384 was picked 5 minutes before its APK arrived, so the update test said NOT RUN).
P411_COMMIT=33aabfe51fc277cd5f14fd51b67ce91563957e20
prev_lab_skipped=0
if [ -z "$prev_tag" ]; then
  prev_cands=$(gh api "repos/$GITHUB_REPOSITORY/releases?per_page=100" --jq ".[] | select(.tag_name | startswith(\"hobbies-test-\")) | select(.target_commitish != \"$GITHUB_SHA\") | select(any(.assets[]; .name == \"Hobbies-Test.apk\" and .state == \"uploaded\")) | \"\\(.tag_name) \\(.target_commitish)\"" 2>/dev/null)
  while read -r cand_tag cand_sha; do
    printf '%s' "$cand_tag" | grep -Eq '^hobbies-test-[0-9]+$' || continue
    if cand_rel=$(gh api "repos/$GITHUB_REPOSITORY/compare/$P411_COMMIT...$cand_sha?per_page=1" --jq .status 2>/dev/null < /dev/null); then
      case "$cand_rel" in
        ahead|identical) prev_tag=$cand_tag; break ;;
        *) echo "Update test skips $cand_tag: built from a lab branch (an older app line, D540)"; prev_lab_skipped=$((prev_lab_skipped + 1)) ;;
      esac
    else
      echo "Update test: could not check $cand_tag against P4-11 (GitHub API); using it as before (D540)"
      prev_tag=$cand_tag; break
    fi
  done <<< "$prev_cands"
  if [ -z "$prev_tag" ] && [ "$prev_lab_skipped" -gt 0 ]; then
    echo "FAILED: update test: all $prev_lab_skipped recent Hobbies Test releases are lab builds, none to update from (D540)"
    crashes=$((crashes + 1))
  fi
fi
if [ -n "$prev_tag" ] && gh release download "$prev_tag" --repo "$GITHUB_REPOSITORY" --pattern Hobbies-Test.apk --dir smoke/prev 2>/dev/null; then
  echo "Update test: from $prev_tag to this build"
  adb install smoke/prev/Hobbies-Test.apk
  timeout 60 adb shell am start -W -n $ACT > /dev/null
  sleep 15
  adb shell am force-stop $PKG
  adb shell "run-as $PKG sh -c 'mkdir -p files && echo upgrade-marker-$prev_tag > files/upgrade_marker.txt'"
  # B20 final closeout C01: a REAL sealed backup written by the previous build (with a hero, a title with a length and
  # its boss run), kept untouched in smoke/prev-backup.json; the B20 step restores it on this build without resealing.
  if [ "${prev_tag#hobbies-test-}" -ge 190 ] 2>/dev/null; then
    # The first hook right after a cold start can time out (run 47286633577): give the app time, and ask again once.
    sleep 10
    r=$(hook --es test_create_hero MONK); [ -z "$r" ] && { sleep 10; r=$(hook --es test_create_hero MONK); }; echo "$r" | head -5
    r=$(hook --es test_b20 run); echo "$r" | grep -E '^(ITEM|BOSS|RUN_SAVED|LENGTH_SAVED|ERROR)='
    # Let the scenario finish writing (its answer can be read while it is still being written) before the backup.
    sleep 20
    # P4-04 (run 48026477355): when the hook's answer timed out, the scenario was still running and the backup caught a
    # middle step (length 60 instead of the final 600). Wait until the final state is saved (at most about 60 s).
    for _ in 1 2 3 4 5 6; do
      st=$(hook --es test_b20 state); echo "$st" | grep -q "^LENGTH_SAVED=600/true" && break; sleep 10
    done
    echo "Scenario state before the backup on $prev_tag: $(echo "$st" | grep "^LENGTH_SAVED=")"
    r=$(hook --es test_backup_now 1); [ -z "$r" ] && { sleep 10; r=$(hook --es test_backup_now 1); }; echo "Backup hook on $prev_tag: $r"
    adb shell "run-as $PKG sh -c 'ls -l files/backups/'" | tr -d '\r' | tail -5
    pb=$(adb shell "run-as $PKG sh -c 'ls files/backups/'" | tr -d '\r' | grep '^hobbies-.*\.json$' | sort | tail -1)
    [ -n "$pb" ] && adb exec-out "run-as $PKG cat files/backups/$pb" > smoke/prev-backup.json
    echo "Backup made by $prev_tag: ${pb:-none} ($( [ -f smoke/prev-backup.json ] && wc -c < smoke/prev-backup.json || echo 0) bytes)"
    # P4-05 closeout: the previous build's own release scenario (B25, since build 228) leaves a populated release file
    # (switches, links, a snooze, announced ids, a queued release) that this build must migrate on the update below.
    if [ "${prev_tag#hobbies-test-}" -ge 228 ] 2>/dev/null; then
      r=$(hook --es test_b25 run); [ -z "$r" ] && { echo "B25 scenario still running on $prev_tag: waiting for its own answer"; r=$(hook_late 120); }
      echo "B25 scenario on $prev_tag: $(echo "$r" | grep -E '^(NOTIFIED|QUEUED_IDS|ERROR)=' | tr '\n' ' ')"
      # P4-07 (run 48338160164): when both hook answers time out, the scenario is still writing; keep the file only once
      # two reads 10 s apart agree (at most about a minute), so the update check compares the scenario's final state.
      adb exec-out "run-as $PKG cat files/releases.json" > smoke/prev-releases.json 2>/dev/null
      for _ in 1 2 3 4 5 6; do
        sleep 10; adb exec-out "run-as $PKG cat files/releases.json" > smoke/prev-releases.next 2>/dev/null
        cmp -s smoke/prev-releases.json smoke/prev-releases.next && break; mv smoke/prev-releases.next smoke/prev-releases.json
      done
      rm -f smoke/prev-releases.next
      echo "Release file left by $prev_tag: $(wc -c < smoke/prev-releases.json) bytes"
      # P4-06: the B25 -> version 3 migration checks apply to builds before P4-05 (256); a newer build's file is already
      # version 3 and must simply come through the update unchanged in what it remembers.
      if [ "${prev_tag#hobbies-test-}" -lt 256 ] 2>/dev/null; then prev_releases=1; else prev_releases_v3=1; fi
    fi
    timeout 60 adb shell am start -W -n $ACT > /dev/null; sleep 3
  fi
  adb shell am force-stop $PKG
  # P4-05 closeout (internal review A-F1): keep the older build's release file as it is, because the new build migrates
  # it at its first start (before any hook can read it).
  [ -n "${prev_releases:-}" ] && adb shell "run-as $PKG cp files/releases.json files/releases_prev.json"
  # P4-07: keep the hero exactly as the older build left it; the new build adds the ledger checkpoint at its first start.
  # Final verification 5: settled first. The older build is started once more and its hero file must read the same
  # twice 10 s apart (its own reward round has paid everything), so the update is compared with a settled hero.
  if [ "${prev_tag#hobbies-test-}" -ge 190 ] 2>/dev/null; then
    timeout 60 adb shell am start -W -n $ACT > /dev/null
    # Run 48393266207: the hero file read the same twice while the older build's start-up (and its reward round) was
    # still running, so it wasn't settled yet. A hook answers only after start-up has finished (startupDone, which ends
    # with the reward round); then the file must still read the same twice.
    r=$(hook --es test_fingerprint 1); [ -z "$r" ] && { sleep 10; r=$(hook --es test_fingerprint 1); }
    if echo "$r" | grep -q "STARTUP=still running"; then r=$(hook --es test_fingerprint 1); fi
    echo "Older build start-up before settling: $(echo "$r" | grep -q 'STARTUP=still running' && echo 'still running' || echo done)"
    adb exec-out "run-as $PKG cat files/rpg_state.json" > smoke/prev-hero.json 2>/dev/null
    hero_settled=no
    for _ in 1 2 3 4 5 6; do
      sleep 10; adb exec-out "run-as $PKG cat files/rpg_state.json" > smoke/prev-hero.next 2>/dev/null
      if cmp -s smoke/prev-hero.json smoke/prev-hero.next; then hero_settled=yes; break; fi; mv smoke/prev-hero.next smoke/prev-hero.json
    done
    rm -f smoke/prev-hero.next
    echo "$r" | grep -q "STARTUP=still running" && hero_settled=no
    if [ "$hero_settled" = yes ]; then echo "OK: P4-07 upgrade: the older build's hero settled before the update"
    else echo "FAILED: P4-07 upgrade: the older build's hero did not settle within a minute"; crashes=$((crashes + 1)); fi
    adb shell am force-stop $PKG
    if adb shell "run-as $PKG cp files/rpg_state.json files/rpg_state_prev.json && echo copied" | grep -q copied; then prev_hero=1
    else echo "FAILED: P4-07 upgrade: the older build's hero could not be kept for the check"; crashes=$((crashes + 1)); fi
  fi
  # P4-13a (D154): library.db v1 -> v2. An older build that has the picture library (Hobbies Test 333 and later) registers
  # the 36 lab pictures first; after the update this build must open the library at version 2 with every row kept.
  if [ "${prev_tag#hobbies-test-}" -ge 333 ] 2>/dev/null; then
    r=$(hook --es test_p411 register); [ -z "$r" ] && { sleep 10; r=$(hook --es test_p411 register); }
    prev_lib_rows=$(echo "$r" | grep "^ROWS=" | head -1 | cut -d= -f2-)
    echo "Picture library rows on $prev_tag before the update: ${prev_lib_rows:-none}"
    adb shell am force-stop $PKG
    # External review F08: a copy of the older build's library.db (with its WAL) for the before/after fingerprint.
    if ! adb shell "run-as $PKG sh -c 'rm -rf files/p413-libv1; mkdir files/p413-libv1 && cp databases/library.db* files/p413-libv1/ && echo copied'" | grep -q copied; then
      echo "FAILED: P4-13 update: the older build's library.db could not be copied for the fingerprint"; crashes=$((crashes + 1))
    fi
  fi
  apk_ready
  # Captured after the older build's last run (P4-07 final review B-F1), right before the update.
  before=$(adb shell "run-as $PKG sh -c 'cat files/upgrade_marker.txt; ls databases'" | tr -d '\r' | sort | tr '\n' ' ')
  echo "Before update: $before"
  out=$(adb install -r -d "$APK" 2>&1); echo "$out"
  media_auto_off
  after=$(adb shell "run-as $PKG sh -c 'cat files/upgrade_marker.txt; ls databases'" | tr -d '\r' | sort | tr '\n' ' ')
  echo "After update:  $after"
  if echo "$out" | grep -q Success && [ "$before" = "$after" ] && echo "$before" | grep -q upgrade-marker; then
    echo "OK: update-over-previous-test-build"
  else
    echo "FAILED: update-over-previous-test-build"; crashes=$((crashes + 1))
  fi
  if [ -z "${prev_lib_rows:-}" ]; then
    echo "NOT APPLICABLE: P4-13 update check (the previous build $prev_tag has no picture library v1, or none was registered)"
  fi
  if [ -n "${prev_lib_rows:-}" ]; then
    r=$(hook --es test_p413 libfp); [ -z "$r" ] && { sleep 10; r=$(hook --es test_p413 libfp); }
    echo "$r" | grep -E "^(LIB_DB_VERSION|LIB_ROWS|LIB_FP_)"
    lv=$(echo "$r" | grep "^LIB_DB_VERSION=" | head -1 | cut -d= -f2-); lr=$(echo "$r" | grep "^LIB_ROWS=" | head -1 | cut -d= -f2-)
    if [ "$lv" = 2 ] && [ "$lr" = "$prev_lib_rows" ] && [ "$lr" -ge 36 ] 2>/dev/null; then echo "OK: P4-13 update: library.db v1 -> v2 kept all $lr picture rows"
    else echo "FAILED: P4-13 update: library.db version '$lv', rows '$lr' (before the update: $prev_lib_rows)"; crashes=$((crashes + 1)); fi
    # External review F08: every row's metadata, SHA-256 and state, and every owner ref, identical before and after.
    fpb=$(echo "$r" | grep "^LIB_FP_BEFORE=" | head -1 | cut -d= -f2-); fpn=$(echo "$r" | grep "^LIB_FP_NOW=" | head -1 | cut -d= -f2-)
    fbr=$(echo "$r" | grep "^LIB_FP_BEFORE_ROWS=" | head -1 | cut -d= -f2-); fbf=$(echo "$r" | grep "^LIB_FP_BEFORE_REFS=" | head -1 | cut -d= -f2-)
    fnf=$(echo "$r" | grep "^LIB_FP_NOW_REFS=" | head -1 | cut -d= -f2-)
    if [ -n "$fpb" ] && [ "$fpb" != none ] && [ "$fpb" = "$fpn" ] && [ "$fbr" = "$prev_lib_rows" ] && [ "$fbf" = "$fnf" ] && [ "$fbf" -ge 36 ] 2>/dev/null; then
      echo "OK: P4-13 update: metadata, SHA-256, state and $fbf owner refs of all $fbr pictures identical before and after (fingerprint $fpb)"
    else echo "FAILED: P4-13 update: library fingerprint before '$fpb' ($fbr rows, $fbf refs), after '$fpn' ($fnf refs)"; crashes=$((crashes + 1)); fi
  fi
  if [ -n "${prev_releases:-}" ]; then
    # P4-05 closeout: the release file the previous build left behind, read and migrated by this build.
    upg_fail=0
    uval() { echo "$1" | grep "^$2=" | head -1 | cut -d= -f2-; }
    upg() { if [ "$2" = "$3" ]; then echo "OK: $1"; else echo "FAILED: $1 (got '$2', expected '$3')"; upg_fail=$((upg_fail + 1)); fi; }
    r=$(hook --es test_p405 upgrade); [ -z "$r" ] && { sleep 10; r=$(hook --es test_p405 upgrade); }; echo "$r"
    upg "upgrade: no error" "$(uval "$r" ERROR)" ""
    upg "upgrade: the old file is the B25 format" "$(uval "$r" OLD_VERSION)" "1"
    upg "upgrade: the old file had release memory" "$( [ "$(uval "$r" OLD_TITLES)" -gt 0 ] 2>/dev/null && echo yes || echo no)" "yes"
    upg "upgrade: migrated to version 3" "$(uval "$r" MIGRATED_VERSION)" "3"
    upg "upgrade: New releases switch kept" "$(uval "$r" ENABLED_KEPT)" "true"
    upg "upgrade: announced ids kept" "$(uval "$r" NOTIFIED_KEPT)" "true"
    upg "upgrade: queued releases kept" "$(uval "$r" PENDING_KEPT)" "true"
    upg "upgrade: per-title switches and snoozes kept" "$(uval "$r" SWITCHES_KEPT)" "true"
    upg "upgrade: every checked title keeps its baseline" "$(uval "$r" BASELINES_KEPT)" "true"
    upg "upgrade: high-water marks at least the last count" "$(uval "$r" HIGH_AT_LEAST_LAST)" "true"
    upg "upgrade: the series' newest episode is known" "$(uval "$r" SERIES_POSITION)" "1/4"
    upg "upgrade: the same answers announce nothing again" "$(uval "$r" REPEAT_QUEUED)" "0"
    upg "upgrade: nothing new queued by them" "$(uval "$r" PENDING_AFTER_REPEAT)" ""
    upg "upgrade: genuinely new releases still alert" "$(uval "$r" RISE_QUEUED)" "2"
    upg "upgrade: under stable ids (series = season + episode)" "$(uval "$r" RISE_IDS)" "anilist:9001:ep:8,tvmaze:9002:s1e5"
    upg "upgrade: B25 queue lines claim no number" "$(uval "$r" LEGACY_LINES_HONEST)" "true"
    upg "upgrade: that line had B25 entries to check" "$( [ "$(uval "$r" LEGACY_PENDING)" -ge 1 ] 2>/dev/null && echo yes || echo no)" "yes"
    upg "upgrade: saved as version 3" "$(uval "$r" FILE_VERSION_SAVED)" "true"
    echo "Upgrade release checks failed: $upg_fail"
    crashes=$((crashes + upg_fail))
  fi
  if [ -n "${prev_releases_v3:-}" ]; then
    # P4-06: updating over a P4-05+ build keeps the release file's memory (switches, announced ids, queue) as it was.
    adb exec-out "run-as $PKG cat files/releases.json" > smoke/after-releases.json 2>/dev/null
    rkeep() { jq -cS '{version, enabled, notified, pending: [.pending[]?.id], titles: (.titles // {} | with_entries(.value |= {follow, snoozeUntil}))}' "$1" 2>/dev/null; }
    if [ -n "$(rkeep smoke/prev-releases.json)" ] && [ "$(rkeep smoke/prev-releases.json)" = "$(rkeep smoke/after-releases.json)" ]; then
      echo "OK: update keeps the release file's memory (version 3)"
    else
      echo "FAILED: update keeps the release file's memory (before: $(rkeep smoke/prev-releases.json | head -c 300); after: $(rkeep smoke/after-releases.json | head -c 300))"; crashes=$((crashes + 1))
    fi
  fi
  if [ -n "${prev_hero:-}" ]; then
    # P4-07 (D139-D141): the older build's hero becomes the ledger's checkpoint exactly, with every claim kept.
    led_fail=0
    lval() { echo "$1" | grep "^$2=" | head -1 | cut -d= -f2-; }
    led() { if [ "$2" = "$3" ]; then echo "OK: $1"; else echo "FAILED: $1 (got '$2', expected '$3')"; led_fail=$((led_fail + 1)); fi; }
    timeout 60 adb shell am start -W -n $ACT > /dev/null; sleep 10
    r=$(hook --es test_p407 upgrade); [ -z "$r" ] && { sleep 10; r=$(hook --es test_p407 upgrade); }; echo "$r"
    led "P4-07 upgrade: the older hero was kept for the check" "$(lval "$r" PREV_FOUND)" "true"
    # D145 follow-up: the update test starts from the newest earlier Hobbies Test. Before 284 it had no ledger (the first-
    # ledger update makes the checkpoint: checked below); from 284 on it already has one, which must be kept exactly.
    if [ "$(lval "$r" PREV_LEDGER_VERSION)" = 0 ]; then
      led "P4-07 upgrade: the older build had no ledger" "$(lval "$r" PREV_LEDGER_VERSION)" "0"
      led "P4-07 upgrade: the checkpoint says update" "$(lval "$r" CP_WHY)" "update"
      led "P4-07 upgrade: checkpoint = the older hero's exact balances" "$(lval "$r" CP_EQUALS_PREV)" "true"
      led "P4-07 upgrade: checkpoint holds every older claim" "$(lval "$r" CP_CLAIMED_EQUALS_PREV)" "true"
      led "P4-07 upgrade: checkpoint balances = the older file's (independent)" "$(lval "$r" CP_BAL_INDEPENDENT)" "true"
      led "P4-07 upgrade: checkpoint claims and their hash = the older file's (independent)" "$(lval "$r" CP_CLAIMS_HASH_INDEPENDENT)" "true"
      led "P4-07 upgrade: checkpoint level and highest level = the older file's" "$(lval "$r" CP_LEVEL_INDEPENDENT)" "true"
      led "P4-07 upgrade: checkpoint XP book = the older file's" "$(lval "$r" CP_XP_INDEPENDENT)" "true"
      led "P4-07 upgrade: checkpoint made after the update" "$(lval "$r" CP_AT_AFTER_UPDATE)" "true"
    else
      echo "NOT APPLICABLE: P4-07 first-ledger checkpoint checks (the older build $prev_tag already had the ledger; that update is covered from Hobbies Test 272 and by the unit tests)"
      led "P4-07 upgrade: the older build had the ledger (version 1)" "$(lval "$r" PREV_LEDGER_VERSION)" "1"
      led "P4-07 upgrade: the older checkpoint is kept exactly" "$(lval "$r" CP_KEPT)" "true"
      led "P4-07 upgrade: every older ledger entry is kept, in order" "$(lval "$r" PREV_ENTRIES_KEPT)" "true"
    fi
    led "P4-07 upgrade: the ledger is on" "$(lval "$r" LEDGER_VERSION)" "1"
    led "P4-07 upgrade: no claim lost" "$(lval "$r" CLAIMS_KEPT)" "true"
    led "P4-07 upgrade: level kept" "$(lval "$r" LEVEL_KEPT)" "true"
    led "P4-07 upgrade: every reward paid since has an entry" "$(lval "$r" NEW_CLAIMS_HAVE_ENTRIES)" "true"
    led "P4-07 upgrade: the books balance" "$(lval "$r" BOOKS)" "true"
    led "P4-07 upgrade: no unexplained change" "$(lval "$r" DRIFT)" "0"
    led "P4-07 upgrade: same hero (class, name, seed, perks)" "$(lval "$r" IDENTITY_KEPT)" "true"
    led "P4-07 upgrade: audiobook speed rule starts now (D143)" "$(lval "$r" SPEED_FROM_SET)" "true"
    # P4-07 closeout (finding 7): independent of the ledger code (the older file's JSON), origin/time, no unexpected payout.
    led "P4-07 upgrade: no unexpected payout since the checkpoint" "$(lval "$r" UNEXPECTED_PAYOUTS)" "0"
    led "P4-07 upgrade: one entry per new claim" "$(lval "$r" NEW_REWARD_ENTRIES_EQUAL_NEW_CLAIMS)" "true"
    led "P4-07 upgrade: gold = older gold + the gold the new entries paid" "$(lval "$r" GOLD_EXPLAINED)" "true"
    # P4-07 final verification 5: the older hero was settled by its own build, so the update changes nothing at all
    # (exact claims, every balance, level, no new celebration or entry, nothing new delivered); a minted reward is caught.
    led "P4-07 upgrade (settled): claims, balances, level, celebrations, entries all unchanged" "$(lval "$r" SETTLED_UPGRADE_CHANGES)" "none"
    led "P4-07 upgrade (settled): no new celebration delivered" "$(lval "$r" SETTLED_UPGRADE_NEW_DELIVERIES)" "0"
    led "P4-07 upgrade (settled): negative control, a minted reward is caught" "$(lval "$r" SETTLED_UPGRADE_NEG_CONTROL)" "claims,balances,celebrations,entries"
    # D140 on the device: Undo of a +1 that gave a surprise books a linked correction (net 0, books balance).
    r=$(hook --es test_p407 undo); [ -z "$r" ] && { sleep 10; r=$(hook --es test_p407 state); }; echo "$r"
    case "$(lval "$r" UNDO_TESTED)" in
      true)
        led "P4-07 undo: the surprise was paid as an entry" "$(lval "$r" SURPRISE_PAID_ENTRY)" "true"
        led "P4-07 undo: the take-back is a linked correction" "$(lval "$r" UNDO_CORRECTION)" "true"
        led "P4-07 undo: the surprise is no longer claimed" "$(lval "$r" UNDO_UNCLAIMED)" "true"
        led "P4-07 undo: its net is 0" "$(lval "$r" UNDO_NET_ZERO)" "true"
        led "P4-07 undo: the books balance" "$(lval "$r" UNDO_BOOKS)" "true"
        led "P4-07 undo: no unexplained change" "$(lval "$r" UNDO_DRIFT)" "0" ;;
      no-surprise)
        # Only acceptable when the day's surprise cap was already used; otherwise pity must have given one.
        if [ "$(lval "$r" TODAY_SURPRISES)" -ge 3 ] 2>/dev/null && [ "$(lval "$r" UNDO_LOGGED_TAPS)" -ge 1 ] 2>/dev/null; then echo "NOT RUN: P4-07 undo on the device (today's 3 surprises were already given; unit test LedgerTest l06 covers it)"
        else led "P4-07 undo: a surprise came within the pity limit" "no-surprise" "true"; fi ;;
      *) led "P4-07 undo: the check ran" "$(lval "$r" UNDO_TESTED)" "true" ;;
    esac
    echo "P4-07 upgrade checks failed: $led_fail"
    crashes=$((crashes + led_fail))
    # P4-14b (D158): the update brings no favourite/look/Cozy marks and the class rule still decides the XP. Checked here,
    # while the older build's hero copy still exists (the app is uninstalled right after this block).
    if smoke_want "P4-14b"; then
      r=$(hook --es test_p414b upgrade); [ -z "$r" ] && { sleep 10; r=$(hook --es test_p414b upgrade); }; echo "$r" | grep -E "^(PREV_|UPGRADE_)"
      p14u=0; p14() { if [ "$2" = "$3" ]; then echo "P4-14b ok: $1"; else echo "P4-14b FAILED: $1 (got '$2', expected '$3')"; p14u=$((p14u + 1)); fi; }
      p14 "upgrade: the older build's hero was kept for the check" "$(lval "$r" PREV_FOUND)" "true"
      p14 "upgrade: the older build's hero had no marks" "$(lval "$r" PREV_HAS_MARKS)" "false"
      p14 "upgrade: the update adds no marks (state and file)" "$(lval "$r" UPGRADE_NO_MARKS)/$(lval "$r" UPGRADE_FILE_NO_MARK_KEYS)" "true/true"
      p14 "upgrade: without a favourite the class rule decides the XP" "$(lval "$r" UPGRADE_CLASS_RATE)" "true"
      p14 "upgrade: the class is kept" "$(lval "$r" UPGRADE_CLASS_KEPT)" "true"
      echo "P4-14b upgrade checks failed: $p14u"
      crashes=$((crashes + p14u))
    fi
  fi
  adb shell pm uninstall $PKG > /dev/null
elif [ "$baseline_run" = yes ]; then
  # Required evidence for the phase end: a missing Phase 3 build must never turn into a quiet "not run".
  echo "FAILED: update test from the Phase 3 build $prev_tag (D164): its Hobbies-Test.apk could not be downloaded"
  crashes=$((crashes + 1))
else
  echo "NOT RUN: update test (no earlier hobbies-test-* build from another commit yet)"
fi

apk_ready
adb install -r "$APK"
media_auto_off

check() {
  local name=$1
  adb logcat -d > "smoke/$name.log"
  if grep -E "Process: com.hobbies.tracker|ANR in com.hobbies.tracker" "smoke/$name.log" > /dev/null; then
    echo "===== CRASH during: $name ====="
    grep -B2 -A60 "Process: com.hobbies.tracker" "smoke/$name.log" | head -100
    grep -A12 "ANR in com.hobbies.tracker" "smoke/$name.log" | head -20
    crashes=$((crashes + 1))
  else
    echo "OK: $name"
  fi
  echo "--- app lines ($name) ---"
  grep -E "hobbies|Fatal signal|lowmemorykiller|lmkd|OutOfMemory|has died|Kill|ANR|AndroidRuntime|DEBUG   :|libc    :" "smoke/$name.log" | grep -v JobScheduler | tail -70
  adb logcat -c
}

open_hero() {
  adb shell am start -n $ACT --es open_route hero > /dev/null
  sleep 8
  traces "$1"
  adb exec-out screencap -p > "smoke/$1.png"
}

dump_ui() {
  # Remove the previous dump first: a dump that fails (busy or restarting system UI) must not leave the last screen's
  # text in place (the B12-B14 closeout run read a stale Hero screen as "the class picker is not shown").
  # Five tries, 5 s apart: right after boot uiautomator sometimes can't dump for ~15 s (B19 gate run 47135048090).
  # A dismissed system "isn't responding" dialog (at most 3) re-dumps without using up a try.
  local attempt=0 cleared=0
  while [ $attempt -lt 5 ]; do
    adb shell rm -f /sdcard/ui.xml
    timeout 30 adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1
    adb shell cat /sdcard/ui.xml > "smoke/$1-ui.xml" 2>/dev/null
    if grep -q '<hierarchy' "smoke/$1-ui.xml"; then
      [ $cleared -lt 3 ] && sys_anr_clear "smoke/$1-ui.xml" && { cleared=$((cleared + 1)); continue; }
      break
    fi
    attempt=$((attempt + 1))
    sleep 5
  done
  # Final closeout safeguard: if no attempt produced a valid screen dump, fail this run explicitly. The file is left
  # empty, so a missing dump can never satisfy a check (positive or negative) that reads it.
  if ! grep -q '<hierarchy' "smoke/$1-ui.xml" 2>/dev/null; then
    : > "smoke/$1-ui.xml"
    echo "FAILED: no valid screen dump for $1 after 5 attempts"
    crashes=$((crashes + 1))
    return 1
  fi
  echo "--- screen text ($1) ---"
  grep -o 'text="[^"]*"' "smoke/$1-ui.xml" | grep -v 'text=""' | head -40
}

adb shell pm grant $PKG android.permission.POST_NOTIFICATIONS 2>/dev/null
adb logcat -c

# ---- helpers used by the sections below (hoisted here so a targeted run can skip any section) ----
val() { echo "$1" | grep "^$2=" | head -1 | cut -d= -f2-; }
exact_restore() {
  local fn=$1 r=$2 want=$3 src=${4:-} s
  $fn "P4-02 exact: read inside the restore guard (fresh capture)" "$(val "$r" EXACT_CAPTURED)" "true"
  $fn "P4-02 exact: the restored save is exactly the file (moments queue included)" "$(val "$r" EXACT_MATCHES_FILE)" "true"
  [ -n "$want" ] && $fn "P4-02 exact: the restored save has the backup file's fingerprint" "$(val "$r" EXACT_FINGERPRINT)" "$want"
  [ -n "$src" ] && $fn "P4-02 exact: the restored save is exactly the source save" "$(val "$r" EXACT_FINGERPRINT)" "$src"
  s=$(hook --es test_restore_settled 1); echo "$s"; last_settled=$s
  $fn "P4-02 settled: after the screen's clean-up, exactly the expected settled save" "$(val "$s" SETTLED_OK)" "true"
  $fn "P4-03 F08-R settled: the settled look is exactly the captured restored look" "$(val "$s" SETTLED_UI_OK)" "true"
  $fn "P4-03 F08-R settled: the live switch is the captured restored switch" "$(val "$s" SETTLED_OFF_LIVE_SAME)" "true"
  # P4-07 (D141/D142): a restored hero keeps its ledger exactly, or (no ledger in the file) starts one with a restore
  # checkpoint of exactly its balances (the settled check above compares those), timed after the restore.
  local lg; lg=$(val "$s" SETTLED_LEDGER)
  case "$lg" in kept) ;; new:restore|new:recovery) $fn "P4-07 settled: the restore checkpoint is timed at the restore" "$(val "$s" SETTLED_CP_AT_OK)" "true"
      # P4-07 closeout (finding 7): checked against a checkpoint worked out independently from the restored hero's JSON.
      $fn "P4-07 settled: checkpoint balances = the restored hero's (independent)" "$(val "$s" SETTLED_CP_BAL_OK)" "true"
      $fn "P4-07 settled: checkpoint claims and their hash = the restored hero's (independent)" "$(val "$s" SETTLED_CP_CLAIMS_OK)" "true"
      $fn "P4-07 settled: checkpoint level and highest level = the restored hero's" "$(val "$s" SETTLED_CP_LEVEL_OK)" "true"
      $fn "P4-07 settled: checkpoint comes from the restore mark (reason and time)" "$(val "$s" SETTLED_CP_ORIGIN_OK)" "true"
      # P4-17a (DEFERRED P4-07 r2 A-N3 / B-N4): asserted, not only printed: the restore wrote its mark, and the checkpoint
      # carries exactly that mark's time and reason (captured inside the restore guard, before anything could use it).
      $fn "P4-07 settled: the restore wrote its mark and the checkpoint is exactly that mark" "$(val "$s" SETTLED_CP_FROM_RESTORE_MARK)" "true"
      $fn "P4-07 settled: nothing paid by settling" "$(val "$s" SETTLED_CP_ENTRIES)" "0" ;;
    none) [ "$(val "$s" SETTLED_READ_ONLY)" = "true" ] || lg="none (not read-only)" ;; esac
  $fn "P4-07 settled: the ledger is kept or starts with a restore checkpoint" "$(echo "$lg" | sed -E 's/^(kept|new:restore|new:recovery|none)$/ok/')" "ok"
  p402_exact=$((p402_exact + 1))
}
checked_backup() {
  local fn=$1 r=$2
  $fn "core: backup" "$(val "$r" BACKUP)" "ok"
  $fn "P4-02 source: the backup file holds exactly the settled source save (every part and field)" "$(val "$r" SOURCE_MATCHES_FILE)" "true"
  $fn "P4-02 source: making the backup changed nothing on the phone" "$(val "$r" SOURCE_STABLE)" "true"
  $fn "P4-03 F08-R source: the backup file holds exactly the source look (Kobo switch included)" "$(val "$r" SOURCE_UI_MATCHES_FILE)" "true"
  $fn "P4-03 F08-R source: the look is unchanged after the backup" "$(val "$r" SOURCE_UI_STABLE)" "true"
  p402_source=$((p402_source + 1))
}
tap_text() {
  for attempt in 1 2 3 4; do
    adb shell rm -f /sdcard/ui.xml  # never read a stale dump (a dismissed dialog must not be "seen" again)
    timeout 30 adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1
    adb shell cat /sdcard/ui.xml > smoke/tap.xml 2>/dev/null
    sys_anr_clear smoke/tap.xml && continue
    local b
    b=$(grep -o "text=\"${1//&/&amp;}\"[^>]*bounds=\"[^\"]*\"" smoke/tap.xml | head -1 | grep -o 'bounds="[^"]*"' | grep -o '[0-9]\+' | tr '\n' ' ')
    if [ -n "$b" ]; then
      set -- "$1" $b
      adb shell input tap $(( ($2 + $4) / 2 )) $(( ($3 + $5) / 2 ))
      echo "Tapped: $1"
      return 0
    fi
    adb shell input swipe 160 500 160 200 300
    sleep 2
  done
  echo "Could not find: $1"
  return 1
}
firstrun() { if [ "$2" = "$3" ]; then echo "OK: $1"; else echo "FAILED: $1 (got '$2', expected '$3')"; crashes=$((crashes + 1)); fi; }
expect() { if [ "$2" = "$3" ]; then echo "OK: $1"; else echo "FAILED: $1 (got '$2', expected '$3')"; b02b_fail=$((b02b_fail + 1)); fi; }
push_file() {
  adb push "$1" /data/local/tmp/b02b.json > /dev/null
  adb shell "run-as $PKG sh -c 'cp /data/local/tmp/b02b.json files/$2'"
}
b03a() { if [ "$2" = "$3" ]; then echo "OK: $1"; else echo "FAILED: $1 (got '$2', expected '$3')"; b03a_fail=$((b03a_fail + 1)); fi; }
heroval() { adb shell "run-as $PKG cat files/rpg_state.json" | tr -d '\r' | grep -o "\"$1\":[^,}]*" | head -1 | cut -d: -f2-; }
b03b() { if [ "$2" = "$3" ]; then echo "OK: $1"; else echo "FAILED: $1 (got '$2', expected '$3')"; b03b_fail=$((b03b_fail + 1)); fi; }
b04a() { if [ "$2" = "$3" ]; then echo "OK: $1"; else echo "FAILED: $1 (got '$2', expected '$3')"; b04a_fail=$((b04a_fail + 1)); fi; }
b17() { if [ "$2" = "$3" ]; then echo "OK: $1"; else echo "FAILED: $1 (got '$2', expected '$3')"; b17_fail=$((b17_fail + 1)); fi; }
b18() { if [ "$2" = "$3" ]; then echo "OK: $1"; else echo "FAILED: $1 (got '$2', expected '$3')"; b18_fail=$((b18_fail + 1)); fi; }
b19() { if [ "$2" = "$3" ]; then echo "OK: $1"; else echo "FAILED: $1 (got '$2', expected '$3')"; b19_fail=$((b19_fail + 1)); fi; }
share() {  # $1 = the shared text (one argument), $2 = optional subject
  if [ -n "${2:-}" ]; then
    timeout 60 adb shell "am start -W -a android.intent.action.SEND -t text/plain --es android.intent.extra.TEXT '$1' --es android.intent.extra.SUBJECT '$2' -n $ACT" > /dev/null
  else
    timeout 60 adb shell "am start -W -a android.intent.action.SEND -t text/plain --es android.intent.extra.TEXT '$1' -n $ACT" > /dev/null
  fi
}
has() { grep -c "$2" "smoke/$1-ui.xml" | tr -d ' '; }
titles() { val "$(hook --es test_b19 count)" TITLES; }
# One scroll down (content moves up) sized to the emulator screen: fixed coordinates like 540/1600 are off a 320x640
# screen and silently do nothing.
swipe_down_once() {
  local W H
  W=$(adb shell wm size | grep -o '[0-9]*x[0-9]*' | tail -1 | cut -dx -f1); H=$(adb shell wm size | grep -o '[0-9]*x[0-9]*' | tail -1 | cut -dx -f2)
  [ -z "$W" ] && { W=320; H=640; }
  # $2 = "edge": swipe in the list's side padding, so a card that takes drags itself (the hero scene) can't eat it.
  local X=$((W / 2)); [ "${2:-}" = edge ] && X=$((W * 97 / 100))
  adb shell input swipe $X $((H * 80 / 100)) $X $((H * 30 / 100)) "${1:-400}"
}
fp() { val "$(hook --es test_fingerprint 1)" FINGERPRINT; }
scroll_to() {
  # Screen size of the emulator (it can be small, e.g. 320x640), so swipes stay on the screen.
  local W H
  W=$(adb shell wm size | grep -o '[0-9]*x[0-9]*' | tail -1 | cut -dx -f1); H=$(adb shell wm size | grep -o '[0-9]*x[0-9]*' | tail -1 | cut -dx -f2)
  [ -z "$W" ] && { W=320; H=640; }
  for attempt in 1 2 3 4 5 6 7 8 9 10 11 12 13 14 15 16; do
    adb shell rm -f /sdcard/ui.xml  # never read a stale dump (a dismissed dialog must not be "seen" again)
    timeout 30 adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1
    adb shell cat /sdcard/ui.xml > smoke/scroll.xml 2>/dev/null
    sys_anr_clear smoke/scroll.xml && continue
    local b
    b=$(grep -o "text=\"${1//&/&amp;}\"[^>]*bounds=\"[^\"]*\"" smoke/scroll.xml | head -1 | grep -o 'bounds="[^"]*"' | grep -o '[0-9]\+' | tr '\n' ' ')
    if [ -n "$b" ]; then
      set -- "$1" $b
      # Bring it near the top of the screen (slow swipe, no fling).
      [ "$3" -gt $((H * 22 / 100)) ] && adb shell input swipe $((W / 2)) "$3" $((W / 2)) $((H * 14 / 100)) 1500
      sleep 2; echo "Scrolled to: $1"; return 0
    fi
    adb shell input swipe $((W / 2)) $((H * 75 / 100)) $((W / 2)) $((H * 30 / 100)) 1200
    sleep 1
  done
  echo "Could not find: $1"; return 1
}
b20() { if [ "$2" = "$3" ]; then echo "OK: $1"; else echo "FAILED: $1 (got '$2', expected '$3')"; b20_fail=$((b20_fail + 1)); fi; }
b21() { if [ "$2" = "$3" ]; then echo "OK: $1"; else echo "FAILED: $1 (got '$2', expected '$3')"; b21_fail=$((b21_fail + 1)); fi; }
hero_diff() { diff <(echo "$1" | tr ',' '\n' | sed 's/ pendingN.*//') <(echo "$2" | tr ',' '\n' | sed 's/ pendingN.*//') | grep '^>' | cut -c3- | cut -d: -f1 | tr '\n' ' '; }
b22() { if [ "$2" = "$3" ]; then echo "OK: $1"; else echo "FAILED: $1 (got '$2', expected '$3')"; b22_fail=$((b22_fail + 1)); fi; }
b23() { if [ "$2" = "$3" ]; then echo "OK: $1"; else echo "FAILED: $1 (got '$2', expected '$3')"; b23_fail=$((b23_fail + 1)); fi; }
b24() { if [ "$2" = "$3" ]; then echo "OK: $1"; else echo "FAILED: $1 (got '$2', expected '$3')"; b24_fail=$((b24_fail + 1)); fi; }
b25() { if [ "$2" = "$3" ]; then echo "OK: $1"; else echo "FAILED: $1 (got '$2', expected '$3')"; b25_fail=$((b25_fail + 1)); fi; }
p403() { if [ "$2" = "$3" ]; then echo "OK: $1"; else echo "FAILED: $1 (got '$2', expected '$3')"; p403_fail=$((p403_fail + 1)); fi; }
p404() { if [ "$2" = "$3" ]; then echo "OK: $1"; else echo "FAILED: $1 (got '$2', expected '$3')"; p404_fail=$((p404_fail + 1)); fi; }
p405() { if [ "$2" = "$3" ]; then echo "OK: $1"; else echo "FAILED: $1 (got '$2', expected '$3')"; p405_fail=$((p405_fail + 1)); fi; }
p407() { if [ "$2" = "$3" ]; then echo "OK: $1"; else echo "FAILED: $1 (got '$2', expected '$3')"; p407_fail=$((p407_fail + 1)); fi; }
p409b() { if [ "$2" = "$3" ]; then echo "OK: $1"; else echo "FAILED: $1 (got '$2', expected '$3')"; p409b_fail=$((p409b_fail + 1)); fi; }
b04b() { if [ "$2" = "$3" ]; then echo "OK: $1"; else echo "FAILED: $1 (got '$2', expected '$3')"; b04b_fail=$((b04b_fail + 1)); fi; }
srv() { curl -s -X "${2:-GET}" "http://127.0.0.1:54400/__control/$1"; }
sstate() { srv state | jq -r "$1"; }
b05a() { if [ "$2" = "$3" ]; then echo "PASS B05a: $1"; else echo "FAIL B05a: $1 (got '$2', expected '$3')"; b05a_fail=$((b05a_fail + 1)); fi; }
b12() { if [ "$2" = "$3" ]; then echo "PASS B12-B14: $1"; else echo "FAIL B12-B14: $1 (got '$2', expected '$3')"; b12_fail=$((b12_fail + 1)); fi; }
# P7-09a (A11Y-1) gave the +1 button a spoken name ("Add 1 chapter to <title>") and hid its inner "+1" text from
# accessibility, so a dump shows the button by that name; older builds show the "+1" text. Either counts (P5-15).
# D437 (P5-15 full run): open the app and wait until the hero stops changing (two equal reads through the given hook's
# HERO_FIELDS line: the saved hero), so a section that checks "the hero is untouched" doesn't see an earlier section's leftovers being taken.
hero_quiet() {
  local a b i
  timeout 60 adb shell am start -W -n $ACT > /dev/null; sleep 4
  a=$(val "$(hook --es "$1" get)" HERO_FIELDS)
  for i in $(seq 1 8); do sleep 2; b=$(val "$(hook --es "$1" get)" HERO_FIELDS); [ "$a" = "$b" ] && return 0; a=$b; done
  echo "info: the hero was still changing after 16 s ($1)"
}
plus_count() { grep -c -e 'text="+[0-9][^"]*"' -e 'content-desc="Add [0-9][^"]*"' "smoke/$1-ui.xml"; }
plus_on_home() {
  adb shell am force-stop $PKG; timeout 60 adb shell am start -W -n $ACT > /dev/null; sleep 7
  dump_ui "$1" > /dev/null
  local n
  n=$(plus_count "$1")
  if [ "${n:-0}" -lt 1 ]; then
    # Large cards on a small emulator screen: the first card's buttons can be just below the fold. Scroll once.
    local W H
    W=$(adb shell wm size | grep -o '[0-9]*x[0-9]*' | tail -1 | cut -dx -f1); H=$(adb shell wm size | grep -o '[0-9]*x[0-9]*' | tail -1 | cut -dx -f2)
    [ -z "$W" ] && { W=320; H=640; }
    adb shell input swipe $((W / 2)) $((H * 70 / 100)) $((W / 2)) $((H * 35 / 100)) 1200; sleep 2
    dump_ui "$1" > /dev/null
    n=$(plus_count "$1")
  fi
  echo "$n"
}
bar_on() {  # $1 = route, $2 = name: prints how many Continue bars are on screen
  timeout 60 adb shell am start -W -n $ACT --es open_route $1 > /dev/null; sleep 5
  dump_ui "$2" > /dev/null
  grep -c 'content-desc="Continue bar options"' "smoke/$2-ui.xml"
}
b15() { if [ "$2" = "$3" ]; then echo "PASS B15-B16: $1"; else echo "FAIL B15-B16: $1 (got '$2', expected '$3')"; b15_fail=$((b15_fail + 1)); fi; }
tiles_found() {  # $1 = dump name: how many of the six tiles are in the dump
  local n=0
  for t in "Overview" "Bosses" "Quests" "Sticker book" "Skills" "Shop"; do grep -q "content-desc=\"$t, " "smoke/$1-ui.xml" && n=$((n + 1)); done
  echo $n
}
tiles_inside() {  # $1 = dump name: "yes" when tiles were found and every one ends inside the screen width ("none" if no tile)
  local ok=none
  for b in $(grep -o 'content-desc="\(Overview\|Bosses\|Quests\|Sticker book\|Skills\|Shop\), [^"]*"[^>]*bounds="[^"]*"' "smoke/$1-ui.xml" | grep -o 'bounds="[^"]*"' | grep -o '\]\[[0-9]*' | tr -d '][' ); do
    [ "$ok" = none ] && ok=yes
    [ "$b" -gt "$W" ] && ok=no
  done
  echo $ok
}
p402() { if [ "$2" = "$3" ]; then echo "OK: $1"; else echo "FAILED: $1 (got '$2', expected '$3')"; p402_fail=$((p402_fail + 1)); fi; }
show_png() { echo "=====PNG $1"; base64 -w0 "smoke/$1.png"; echo; echo "=====END $1"; }

step "Hero tab"
# 1. With a hero already made: open the app straight on the Hero tab (cold start).
NOW=$(($(adb shell date +%s | tr -d '\r') * 1000))
# An old save with old stickers (monsters, summons, aeons and renamed ones) to test the sticker migration.
OLD_STICKERS='"FF9:zidane_tribal":2,"FF9:kuja":1,"FF9:bahamut":1,"FF9:goblin":3,"FF9:marilith":1,"SO3:peppita_rosetti":1,"SO3:iseria_queen":1,"SO3:ethereal_queen":1,"SO3:slime":1,"FFX:tidus":1,"FFX:penance":1,"FFX:valefor":1,"FFX:piranha":2'
echo "{\"heroClass\":\"MONK\",\"name\":\"Test\",\"startedAt\":$NOW,\"seed\":42,\"gold\":100,\"stickers\":{$OLD_STICKERS}}" > smoke/rpg_state.json
adb push smoke/rpg_state.json /data/local/tmp/rpg_state.json
adb shell "run-as $PKG sh -c 'mkdir -p files && cp /data/local/tmp/rpg_state.json files/rpg_state.json && ls -la files'"
timeout 60 adb shell am start -W -n $ACT --es open_route hero
sleep 30
check hero-cold
dump_ui hero-cold
echo "--- saved stickers and gold after the migration ---"
adb shell "run-as $PKG cat files/rpg_state.json" | grep -o '"gold":[0-9]*\|"stickers":{[^}]*}\|New sticker album[^"]*'
open_hero hero-again
check hero-again
dump_ui hero-again

step "No hero yet"
# 2. No hero yet: clear the app and open the Hero tab.
adb shell pm clear $PKG
adb shell pm grant $PKG android.permission.POST_NOTIFICATIONS 2>/dev/null
media_auto_off
adb logcat -c
timeout 60 adb shell am start -W -n $ACT --es open_route hero
sleep 25
check no-hero
dump_ui no-hero

# (hook() is defined at the top, before the update test, which also uses it.)
# P4-02 (DEF-44, D98): strict restore check in two separate parts, no comparison loosened.
#  1. EXACT_*: the save as committed, read by the hook INSIDE the restore guard (before the screen may tidy the hero's
#     not-yet-shown moments queue): it must equal the file exactly, the queue included.
#  2. Then the screen's own clean-up (test_restore_settled): the settled save must equal the EXPECTED settled save.
# exact_restore <check function> <restore hook output> <the backup file's own fingerprint, or "">
# exact_restore <check function> <restore hook output> <the backup file's own fingerprint, or ""> [<the source save's fingerprint>]
# Closeout F02: with a source fingerprint (from test_backup_checked), the chain is strict end to end:
# source save == backup file == restored save, every part and field, the moments queue included.
# Closeout F03: the settled check runs only on a fresh capture of this restore; a second settled check fails closed.
p402_exact=0; p402_source=0
# checked_backup <check function> <test_backup_checked output>: closeout F02, source -> backup completeness.

step "First adventure"
# 3. Pick a class and tap "Begin the adventure", like a real first time.
# The class picker must be on screen; the hero is then made with the same call as "Begin the adventure" (test hook).
# (B03b closeout: replaces tapping the Monk card, which was often off screen or still animating and never counted.)
dump_ui class-picker
firstrun "the class picker is shown" "$(grep -c 'Create your hero' smoke/class-picker-ui.xml | tr -d ' ')" "1"
r=$(hook --es test_create_hero MONK); echo "$r"
firstrun "a first hero is made (Begin the adventure)" "$(val "$r" CREATE)" "MONK"
sleep 10
check after-begin
dump_ui after-begin
pid=$(adb shell pidof $PKG | tr -d '\r')
[ -z "$pid" ] && { echo "App closed after Begin"; crashes=$((crashes + 1)); }
open_hero after-begin-again
check after-begin-again
dump_ui after-begin-again

# 4. The sticker album with the picture stickers (scroll through it).
# B15: the Hero parts are tiles now (no sideways row); the sticker book opens straight from its deep link.
timeout 60 adb shell am start -W -n $ACT --es open_route hero/stickers > /dev/null
sleep 6
adb exec-out screencap -p > smoke/stickers.png
for i in 1 2 3 4; do swipe_down_once 300; sleep 1; done
adb exec-out screencap -p > smoke/stickers-scrolled.png
check stickers
dump_ui stickers

# 5. B02b: backup, exact restore and recovery on the device, with synthetic saves only.
#    Uses the Hobbies Test-only hooks (backup/TestHooks.kt); results land in files/test_hook_result.txt.
step "B02b backup and restore"
b02b_fail=0
push_file test-fixtures/synthetic-save-v2.json fixture-v2.json
push_file test-fixtures/synthetic-save-v3.json fixture-v3.json
# These checks compare whole saves before and after a restart. They have always run without a hero (until the B03b
# closeout the Monk tap above never made one). The v2 fixture has no hero part, so a restore keeps the current hero, and
# its normal reward round at the next start would then pay for the restored history and change the save. Start them
# without a hero, as before. (The hero flows are checked in the B03a and B03b steps.)
adb shell am force-stop $PKG
adb shell "run-as $PKG rm -f files/rpg_state.json"

r=$(hook --es test_restore_file fixture-v2.json); echo "$r"
expect "restore the v2 fixture" "$(val "$r" RESTORE)" "Restored"
expect "P4-02 exact: the v2 file's titles and history exactly (it has no hero or settings)" "$(val "$r" EXACT_MATCHES_FILE)" "true"
fpA=$(val "$r" FINGERPRINT)
# Closeout F02: the v2 restore settles deterministically (strict settled check) before the source is read, so nothing
# can tidy the save between the source read and the backup.
s=$(hook --es test_restore_settled 1); echo "$s"
expect "P4-02 settled: the v2 restore settles exactly as expected" "$(val "$s" SETTLED_OK)" "true"
# P4-07 closeout (correction 6): the v2 fixture has no hero and the hero file was removed above, so nothing is imported:
# no restore mark is written and there is no hero, hence no ledger (277 wrongly marked a hero-less restore).
expect "P4-07: the hero-less v2 restore writes no restore mark" "$(val "$s" SETTLED_MARK_BEFORE)" "none"
expect "P4-07: the hero-less v2 restore creates no ledger (no hero)" "$(val "$s" SETTLED_LEDGER)" "none"
partsA=$(val "$(hook --es test_fingerprint 1)" PARTS)
r=$(hook --es test_backup_checked 1); echo "$r"
expect "create a checked backup" "$(val "$r" BACKUP)" "ok"
checked_backup expect "$r"; fpsK=$(val "$r" SOURCE_FINGERPRINT)
# The round trip must give back exactly what the backup holds (fpK). The save is also expected to be unchanged between
# the restore and the backup; if it is not, the part that changed is shown (a reward round or a time-zone mark).
fpK=$(val "$r" BACKUP_FILE_FINGERPRINT)
expect "the backup file holds the save as it was when it was made" "$fpK" "$(val "$r" BACKUP_FINGERPRINT)"
expect "nothing changed the restored save before the backup (was $partsA)" "$(val "$r" PARTS)" "$partsA"
daily=$(adb shell "run-as $PKG sh -c 'ls files/backups/'" | tr -d '\r' | grep '^hobbies-.*\.json$' | sort | tail -1)
echo "Daily backup on the device: $daily"
adb shell "run-as $PKG sh -c 'cp files/backups/$daily files/daily.json'"
adb shell "run-as $PKG head -c 400 files/daily.json"; echo

r=$(hook --es test_restore_file fixture-v3.json); echo "$r"
expect "restore the v3 fixture" "$(val "$r" RESTORE)" "Restored"
expect "P4-02 exact: the v3 fixture exactly" "$(val "$r" EXACT_MATCHES_FILE)" "true"
fpB=$(val "$r" EXACT_FINGERPRINT)
[ -n "$fpB" ] && [ "$fpB" != "$fpA" ] && echo "OK: the v3 save differs from the v2 save" || { echo "FAILED: v3 save should differ"; b02b_fail=$((b02b_fail + 1)); }

r=$(hook --es test_restore_file daily.json); echo "$r"
expect "restore the backup made on the device" "$(val "$r" RESTORE)" "Restored"
expect "the round trip gives exactly the same save" "$(val "$r" EXACT_FINGERPRINT)" "$fpK"
exact_restore expect "$r" "$fpK" "$fpsK"

# B04b closeout: a cover look-up that started before a restore must not land on the restored save (same ids, another save).
r=$(hook --es test_meta_race fixture-v3.json); echo "$r"
expect "closeout: restore during a cover look-up" "$(val "$r" RESTORE)" "Restored"
expect "closeout: the late look-up result is not written onto the restored save" "$(val "$r" META_RACE)" "refused"
expect "P4-02 exact: the meta-race restore was captured fresh inside the restore guard" "$(val "$r" EXACT_CAPTURED)" "true"
expect "P4-02 settled: the meta-race settled check used that fresh capture" "$(val "$r" SETTLED_FRESH)" "true"
# P4-02: the restored save is read inside the restore guard; after the refused look-up it may differ only as the
# screen's clean-up rules allow (strict settled check), never by the look-up.
expect "closeout: the restored save stays exactly as restored (settled check)" "$(val "$r" SETTLED_OK)" "true"
expect "closeout: it is exactly the v3 save" "$(val "$r" RESTORED_FINGERPRINT)" "$fpB"
expect "P4-02 exact: the v3 file exactly" "$(val "$r" EXACT_MATCHES_FILE)" "true"

# Interrupted restore: put the v3 save on the phone, then leave restore notes behind as if the app was killed
# halfway; on the next start the app must put the safety copy (the daily backup = save A) back by itself.
r=$(hook --es test_restore_file fixture-v3.json)
expect "back to the v3 save" "$(val "$r" EXACT_FINGERPRINT)" "$fpB"
adb shell am force-stop $PKG
adb shell "run-as $PKG sh -c 'cp files/daily.json files/backups/before-restore-1.json'"
echo '{"safetyCopy":"before-restore-1.json","startedAt":1}' > smoke/journal.json
push_file smoke/journal.json backups/restore-journal.json
adb shell "run-as $PKG sh -c 'ls files/backups'"
adb logcat -c
timeout 60 adb shell am start -W -n $ACT > /dev/null
for i in $(seq 1 30); do
  left=$(adb shell "run-as $PKG sh -c 'ls files/backups/restore-journal.json 2>/dev/null'" | tr -d '\r')
  [ -z "$left" ] && break
  sleep 2
done
expect "restore notes cleared after recovery" "$left" ""
r=$(hook --es test_fingerprint 1); echo "$r"
expect "recovery put the save from before back" "$(val "$r" FINGERPRINT)" "$fpK"
check b02b-recovery
adb exec-out screencap -p > smoke/b02b-after-recovery.png

# Hold for the online profile survives a restart after a restore.
adb shell am force-stop $PKG
r=$(hook --es test_fingerprint 1); echo "$r"
expect "online-profile hold still on after a restart" "$(val "$r" HOLD)" "true"
# Test hooks only accept plain file names inside Hobbies Test's own folder.
r=$(hook --es test_restore_file ../databases/hobbies.db); echo "$r"
expect "test hook refuses paths" "$(val "$r" RESTORE)" "Refused: not a plain file name"

# D145 core (4): a +1 through the same path as the +1 button, in every job that does not run B03b (which checks it in a
# full run): a targeted run, and the shards of a sharded full run without B03b (D164).
if ! smoke_runs B03b; then
  step "Core +1 ($SMOKE_MODE run$([ "$SMOKE_SHARD" != 0 ] && echo ", shard $SMOKE_SHARD"))"
  core_fail=0
  r0=$(hook --es test_plus_one 1); echo "$r0"
  r=$(hook --es test_plus_one 1); echo "$r"
  for pair in "PLUS|$(val "$r" PLUS)|ok" "ERROR|$(val "$r" ERROR)|" "LOGS|$(val "$r" LOGS)|$(( $(val "$r0" LOGS) + 1 ))"; do
    IFS='|' read -r what got want <<< "$pair"
    if [ "$got" = "$want" ]; then echo "OK: core +1 $what"; else echo "FAILED: core +1 $what (got '$got', expected '$want')"; core_fail=$((core_fail + 1)); fi
  done
  check core-plus-one
  crashes=$((crashes + core_fail))
fi

# Every batch section lives in its own file in scripts/smoke-sections/ (NNNN-<section>.sh), sourced here in file-name order;
# each file is one "if smoke_want "<section>"; then ... fi" block (scripts/smoke-sections/README.md says how to add one).
for smoke_section_file in "$(dirname "$0")"/smoke-sections/[0-9][0-9][0-9][0-9]-*.sh; do
  # shellcheck source=/dev/null
  source "$smoke_section_file"
done
echo "B02b device checks failed: $b02b_fail"
crashes=$((crashes + b02b_fail))

echo "--- errors the app wrote down ---"
adb shell "run-as $PKG sh -c 'cat files/last_crash.txt files/last_error.txt 2>/dev/null'" | head -60

echo "Crashes: $crashes"
# Clamp: a shell exit code wraps at 256, so a count of exactly 256 must never read as a pass.
[ "$crashes" -gt 255 ] && crashes=255
exit $crashes
