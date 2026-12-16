#!/usr/bin/env bash
# Installs the debug APK on the emulator, opens the Hero tab without and with a hero,
# adds the hero widget preview render, and prints any crash. Used by .github/workflows/smoke.yml.
set -u
# The debug build is the separate "Hobbies Test" app (B02a), with its own package.
PKG=com.hobbies.tracker.test
ACT=$PKG/com.hobbies.tracker.MainActivity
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
  echo "SMOKE MODE: TARGETED (D145): core set + sections ${SMOKE_ONLY//,/ } (not a full regression run)"
elif [ "$SMOKE_SHARD" != 0 ]; then
  # D164 (D435: six shards): one shard of a FULL run on this commit; the full run is all shards green on the same commit.
  echo "SMOKE MODE: FULL (shard $SMOKE_SHARD/$SMOKE_SHARDS): core set + sections $(smoke_shard_sections)"
else
  echo "SMOKE MODE: FULL (every section)"
fi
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
adb root
sleep 3
adb wait-for-device
crashes=0

# Test hooks (Hobbies Test only, backup/TestHooks.kt); defined here so every step below can use them.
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
[ -z "$prev_tag" ] && prev_tag=$(gh api "repos/$GITHUB_REPOSITORY/releases?per_page=30" --jq "[.[] | select(.tag_name | startswith(\"hobbies-test-\")) | select(.target_commitish != \"$GITHUB_SHA\")][0].tag_name" 2>/dev/null)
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
  # Captured after the older build's last run (P4-07 final review B-F1), right before the update.
  before=$(adb shell "run-as $PKG sh -c 'cat files/upgrade_marker.txt; ls databases'" | tr -d '\r' | sort | tr '\n' ' ')
  echo "Before update: $before"
  out=$(adb install -r -d "$APK" 2>&1); echo "$out"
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

adb install -r "$APK"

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
  for attempt in 1 2 3 4 5; do
    adb shell rm -f /sdcard/ui.xml
    timeout 30 adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1
    adb shell cat /sdcard/ui.xml > "smoke/$1-ui.xml" 2>/dev/null
    grep -q '<hierarchy' "smoke/$1-ui.xml" && break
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
    timeout 30 adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1
    adb shell cat /sdcard/ui.xml > smoke/tap.xml 2>/dev/null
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
    timeout 30 adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1
    adb shell cat /sdcard/ui.xml > smoke/scroll.xml 2>/dev/null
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
plus_on_home() {
  adb shell am force-stop $PKG; timeout 60 adb shell am start -W -n $ACT > /dev/null; sleep 7
  dump_ui "$1" > /dev/null
  local n
  n=$(grep -c 'text="+[0-9][^"]*"' "smoke/$1-ui.xml")
  if [ "${n:-0}" -lt 1 ]; then
    # Large cards on a small emulator screen: the first card's buttons can be just below the fold. Scroll once.
    local W H
    W=$(adb shell wm size | grep -o '[0-9]*x[0-9]*' | tail -1 | cut -dx -f1); H=$(adb shell wm size | grep -o '[0-9]*x[0-9]*' | tail -1 | cut -dx -f2)
    [ -z "$W" ] && { W=320; H=640; }
    adb shell input swipe $((W / 2)) $((H * 70 / 100)) $((W / 2)) $((H * 35 / 100)) 1200; sleep 2
    dump_ui "$1" > /dev/null
    n=$(grep -c 'text="+[0-9][^"]*"' "smoke/$1-ui.xml")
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

if smoke_want "B03a"; then
step "B03a stable rewards"
# 6. B03a: a hero saved by the pre-B03a app (build 101 format, no "stable" part) is migrated once on start,
#    keeps its gold and stickers, and a freeze bought now is not spent on its old missed days.
b03a_fail=0
push_file test-fixtures/b03a/synthetic-save-b03a-legacy-hero.json fixture-b03a.json
r=$(hook --es test_restore_file fixture-b03a.json); echo "$r"
b03a "restore the legacy-hero save" "$(val "$r" RESTORE)" "Restored"
# The app runs a reward round right after a restore, so the hero may already be migrated here; what matters is
# that nothing earned changed: the save's own gold (1840) and the old XP and level in the migration note.
gold0=$(heroval gold)
b03a "gold of the restored save kept" "$gold0" "1840"
# Restart: the reward round at start migrates the hero once.
adb shell am force-stop $PKG
timeout 60 adb shell am start -W -n $ACT --es open_route hero > /dev/null
sleep 12
adb shell "run-as $PKG cat files/rpg_state.json" > smoke/b03a-hero-1.json
grep -o '"stable":{"version":[0-9]*' smoke/b03a-hero-1.json
grep -o '"migration":{[^}]*}' smoke/b03a-hero-1.json
b03a "migrated to stable version 1" "$(grep -o '"stable":{"version":[0-9]*' smoke/b03a-hero-1.json | grep -o '[0-9]*$')" "1"
b03a "gold unchanged by the migration" "$(heroval gold)" "$gold0"
# Again: nothing changes (idempotent).
adb shell am force-stop $PKG
timeout 60 adb shell am start -W -n $ACT --es open_route hero > /dev/null
sleep 10
adb shell "run-as $PKG cat files/rpg_state.json" > smoke/b03a-hero-2.json
b03a "second start: same migration record" "$(grep -o '"migration":{[^}]*}' smoke/b03a-hero-2.json)" "$(grep -o '"migration":{[^}]*}' smoke/b03a-hero-1.json)"
# The old engine's XP for this fixed save depends on the run date: its last log is 2026-11-30, so from 2026-12-02 the
# old Flame Keeper streak bonus has ended (12721 -> 12168) and later missed days lower it further, never below the
# level-16 floor (12000). The exact before == after value is checked by StableRewardsTest; here: level 16 kept and
# the XP within the old rules' range for this save.
mig=$(grep -o '"migration":{[^}]*}' smoke/b03a-hero-2.json)
mxp=$(echo "$mig" | grep -o '"xp":[0-9]*' | grep -o '[0-9]*$'); mlv=$(echo "$mig" | grep -o '"level":[0-9]*' | grep -o '[0-9]*$')
b03a "migration kept the old level (16) and an old-rules XP (12000-12721)" "$([ "$mlv" = 16 ] && [ "${mxp:-0}" -ge 12000 ] && [ "${mxp:-0}" -le 12721 ] && echo ok || echo "xp=$mxp level=$mlv")" "ok"
# D29: every freeze the old engine spent on past days is given back once. Like the XP above, how many it spent for this
# fixed save depends on the run date (2 until 2026-12-02, 3 from the 2026-12-03 game day: one more missed day since the
# fixture's last log), so the check compares with the migration record's own count (at least 2) instead of a fixed 2.
# The exact count on a pinned date stays in StableRewardsTest.
spent=$(echo "$mig" | grep -o '"freezesSpentOnPastDays":[0-9]*' | grep -o '[0-9]*$')
b03a "D29: the freezes spent on old days are given back once (as many as the migration counted, at least 2)" "$(n=$(grep -o '"id":"comp:freeze:b03a[^"]*"' smoke/b03a-hero-2.json | wc -l | tr -d ' '); [ "$n" = "${spent:-x}" ] && [ "$n" -ge 2 ] && echo ok || echo "given back $n, counted ${spent:-none}")" "ok"
b03a "second start: same freezes" "$(grep -o '"tokens":\[[^]]*\]' smoke/b03a-hero-2.json)" "$(grep -o '"tokens":\[[^]]*\]' smoke/b03a-hero-1.json)"
check b03a-migrate
dump_ui b03a-hero
adb exec-out screencap -p > smoke/b03a-hero.png
# Buy a streak freeze (synthetic gold) the way the shop does it, through the test hook: it must be recorded with its time
# and stay unused. (B03b closeout: replaces the scroll-and-tap search for the shop row, which depended on the small
# emulator screen; the shop's wording is covered by unit tests.)
r=$(hook --es test_buy_freeze 1); echo "$r"
b03a "the shop sells the freeze" "$(val "$r" BUY)" "Ok"
adb shell "run-as $PKG cat files/rpg_state.json" > smoke/b03a-hero-3.json
b03a "a bought freeze is recorded with its time" "$(grep -o '"id":"buy:[0-9]*:[0-9]*"' smoke/b03a-hero-3.json | wc -l | tr -d ' ')" "1"
b03a "250 gold paid once" "$(heroval gold)" "$((gold0 - 250))"
check b03a-shop
echo "B03a device checks failed: $b03a_fail"
crashes=$((crashes + b03a_fail))

fi
if smoke_want "B03b"; then
step "B03b one day rule"
# 7. B03b: the hero switches to the 04:00 day rule once (a "dayRule" mark and the zone it saw), keeps everything it
#    had, a new backup is the current format and opens again, and a time-zone change is noticed and recorded (no internet needed).
b03b_fail=0
adb shell "run-as $PKG cat files/rpg_state.json" > smoke/b03b-hero-1.json
grep -o '"dayRule":[0-9]*,"dayRuleAt":[0-9]*' smoke/b03b-hero-1.json
grep -o '"zones":\[[^]]*\]' smoke/b03b-hero-1.json
b03b "the hero uses day rule 1" "$(grep -o '"dayRule":[0-9]*' smoke/b03b-hero-1.json | head -1 | cut -d: -f2)" "1"
b03b "the switch-over moment is saved" "$(grep -o '"dayRuleAt":[1-9][0-9]*' smoke/b03b-hero-1.json | wc -l | tr -d ' ')" "1"
b03b "the zone it started in is saved" "$(grep -o '"zones":\[{"from":0,' smoke/b03b-hero-1.json | wc -l | tr -d ' ')" "1"
b03b "gold unchanged by the switch-over" "$(heroval gold)" "$((gold0 - 250))"
b03b "still the same migration record" "$(grep -o '"migration":{[^}]*}' smoke/b03b-hero-1.json)" "$(grep -o '"migration":{[^}]*}' smoke/b03a-hero-2.json)"
r=$(hook --es test_backup_now 1); echo "$r"
b03b "backup after the switch-over" "$(val "$r" BACKUP)" "ok"
newest=$(adb shell "run-as $PKG sh -c 'ls files/backups/'" | tr -d '\r' | grep '^hobbies-.*\.json$' | sort | tail -1)
# The file is pretty-printed ("version": 8 since B18 (Someday shelf, favourites); 7 was B17, 6 was B04b).
b03b "the new backup is the current format ($BACKUP_FORMAT_NOW, BackupFormat.CURRENT)" "$(adb shell "run-as $PKG head -c 200 files/backups/$newest" | tr -d ' \r' | grep -o '"version":[0-9]*' | head -1 | cut -d: -f2)" "$BACKUP_FORMAT_NOW"
adb shell "run-as $PKG sh -c 'cp files/backups/$newest files/b03b.json'"
r=$(hook --es test_restore_file b03b.json); echo "$r"
b03b "the new backup restores" "$(val "$r" RESTORE)" "Restored"
adb shell "run-as $PKG cat files/rpg_state.json" > smoke/b03b-hero-2.json
b03b "restore keeps the day rule and zones exactly" "$(grep -o '"dayRule":[0-9]*,"dayRuleAt":[0-9]*' smoke/b03b-hero-2.json)" "$(grep -o '"dayRule":[0-9]*,"dayRuleAt":[0-9]*' smoke/b03b-hero-1.json)"
# Core check (D32): a +1, the same path as the +1 button, adds exactly one log and the reward round runs without error.
logs0=$(hook --es test_plus_one 1)
echo "$logs0"
n1=$(val "$logs0" LOGS)
r=$(hook --es test_plus_one 1); echo "$r"
b03b "core: +1 works" "$(val "$r" PLUS)" "ok"
b03b "core: +1 adds exactly one log" "$(val "$r" LOGS)" "$((n1 + 1))"
b03b "core: no error from the +1" "$(val "$r" ERROR)" ""
gold1=$(heroval gold)
# Travel: change the emulator's time zone. The app hears TIMEZONE_CHANGED and records the new zone (best effort: if the
# emulator refuses the change, this is reported, not counted).
oldtz=$(adb shell getprop persist.sys.timezone | tr -d '\r')
echo "Emulator zone: $oldtz"
newtz=Asia/Tokyo; [ "$oldtz" = "Asia/Tokyo" ] && newtz=Europe/Brussels
# A manual zone is only accepted with automatic time zone off.
adb shell settings put global auto_time_zone 0
adb shell cmd time_zone_detector suggest_manual_time_zone --zone_id $newtz; echo "zone change exit: $?"
sleep 3
[ "$(adb shell getprop persist.sys.timezone | tr -d '\r')" = "$newtz" ] || { adb shell setprop persist.sys.timezone $newtz; adb shell am broadcast -a android.intent.action.TIMEZONE_CHANGED --es time-zone $newtz > /dev/null 2>&1; }
sleep 8
if [ "$(adb shell getprop persist.sys.timezone | tr -d '\r')" = "$newtz" ]; then
  adb shell "run-as $PKG cat files/rpg_state.json" > smoke/b03b-hero-3.json
  grep -o '"zones":\[[^]]*\]' smoke/b03b-hero-3.json
  b03b "a time-zone change is recorded" "$(grep -o "\"zone\":\"$newtz\"" smoke/b03b-hero-3.json | wc -l | tr -d ' ')" "1"
  b03b "the change keeps gold" "$(heroval gold)" "$gold1"
  adb shell cmd time_zone_detector suggest_manual_time_zone --zone_id "$oldtz" > /dev/null 2>&1 || adb shell service call alarm 3 s16 "$oldtz" > /dev/null 2>&1
  sleep 4
else
  echo "NOTE: the emulator did not change its time zone; the travel check is covered by unit tests only"
fi
timeout 60 adb shell am start -W -n $ACT --es open_route hero > /dev/null
sleep 6
dump_ui b03b-hero
grep -o 'safe until [0-9:APM ]*\|resets then\|Next daily quests at [0-9:APM ]*' smoke/b03b-hero-ui.xml | head -3
adb exec-out screencap -p > smoke/b03b-hero.png
check b03b
echo "B03b device checks failed: $b03b_fail"
crashes=$((crashes + b03b_fail))

fi
if smoke_want "B04a"; then
step "B04a progress rules"
# 8. B04a: the progress contract on the device, through the same calls as the buttons (Hobbies Test hook): an e-book +5%
#    logs 5 units and 20 minutes, a double tap counts once, Undo works once, the same timer session arriving twice is
#    logged once, Finish twice finishes once and (B17) promotes the next title without opening it, and nothing
#    the hero already earned is lost. Then a backup and restore round trip brings back exactly the same save.
b04a_fail=0
adb shell "run-as $PKG cat files/rpg_state.json" | tr -d '\r' > smoke/b04a-hero-1.json
claims_before=$(grep -o '"claimed":\[[^]]*\]' smoke/b04a-hero-1.json | grep -o '"[^"]*"' | grep -v '^"claimed"$' | sort)
echo "Claimed reward ids before: $(echo "$claims_before" | grep -c .)"
gold_b04a=$(heroval gold)
r=$(hook --es test_progress 1); echo "$r"
b04a "no error in the progress scenario" "$(val "$r" ERROR)" ""
b04a "e-book +5% logs 5 units and 20 minutes" "$(val "$r" EBOOK_LOG)" "PLUS/5/20"
b04a "e-book is at 5%" "$(val "$r" EBOOK_PERCENT)" "5"
b04a "a double tap counts once" "$(val "$r" DOUBLE_TAP_LOGS)" "2"
b04a "after the double tap the book is at 10%" "$(val "$r" AFTER_DOUBLE_PERCENT)" "10"
b04a "Undo puts back the last +5% and its log" "$(val "$r" UNDO)" "5/1"
b04a "a second Undo does nothing" "$(val "$r" UNDO_AGAIN)" "nothing"
b04a "closeout: a +1 right after Undo counts" "$(val "$r" PLUS_AFTER_UNDO)" "10/2"
b04a "closeout: the timer stopped twice saves 15 minutes once and is then cleared" "$(val "$r" TIMER_STOPS)" "15/0/-1"
b04a "the same timer session twice is logged once" "$(val "$r" TIMER_LOGS)" "1/15"
b04a "Finish: finished with one FINISH log" "$(val "$r" FINISH)" "FINISHED/1"
b04a "Finish names the next title" "$(val "$r" SUGGESTED)" "next"
b04a "Finish twice does nothing more" "$(val "$r" FINISH_AGAIN)" "nothing"
# B17 (D34 revised): the next title becomes the current pick in the same save (nothing is opened or played).
b04a "B17: the next title is the new current pick" "$(val "$r" NEXT_STATUS)" "ACTIVE"
b04a "B17: exactly one current pick in Kobo reading after Finish" "$(val "$r" KOBO_ACTIVE)" "1"
sleep 4
adb shell "run-as $PKG cat files/rpg_state.json" | tr -d '\r' > smoke/b04a-hero-2.json
claims_after=$(grep -o '"claimed":\[[^]]*\]' smoke/b04a-hero-2.json | grep -o '"[^"]*"' | grep -v '^"claimed"$' | sort)
echo "Claimed reward ids after: $(echo "$claims_after" | grep -c .)"
b04a "every reward id earned before is still claimed" "$(comm -23 <(echo "$claims_before") <(echo "$claims_after") | grep -c .)" "0"
gold_now=$(heroval gold)
b04a "gold did not go down" "$([ "${gold_now:-0}" -ge "${gold_b04a:-0}" ] && echo yes || echo "no ($gold_b04a -> $gold_now)")" "yes"
b04a "still the same migration record" "$(grep -o '"migration":{[^}]*}' smoke/b04a-hero-2.json)" "$(grep -o '"migration":{[^}]*}' smoke/b04a-hero-1.json)"
b04a "still the same day rule" "$(grep -o '"dayRule":[0-9]*,"dayRuleAt":[0-9]*' smoke/b04a-hero-2.json)" "$(grep -o '"dayRule":[0-9]*,"dayRuleAt":[0-9]*' smoke/b04a-hero-1.json)"
# Core check (D32): backup and restore round trip on the final save.
r=$(hook --es test_backup_checked 1); echo "$r"
checked_backup b04a "$r"
fpfile=$(val "$r" BACKUP_FILE_FINGERPRINT); fpsrc=$(val "$r" SOURCE_FINGERPRINT)
newest=$(adb shell "run-as $PKG sh -c 'ls files/backups/'" | tr -d '\r' | grep '^hobbies-.*\.json$' | sort | tail -1)
# (The hero-less case, where the moment travels in the backup's extras, is covered by ProgressBackupTest.)
b04a "the backup keeps the day-rule moment" "$(adb shell "run-as $PKG cat files/backups/$newest" | grep -q 'dayRuleAt' && echo yes || echo no)" "yes"
adb shell "run-as $PKG sh -c 'cp files/backups/$newest files/b04a.json'"
adb shell "run-as $PKG cat files/rpg_state.json" | tr -d '\r' > smoke/b04a-hero-before-restore.json
r=$(hook --es test_restore_file b04a.json); echo "$r"
b04a "core: restore" "$(val "$r" RESTORE)" "Restored"
# P4-02 (DEF-44): strict. The restored save is read inside the restore guard and must equal the backup file exactly,
# the hero's not-yet-shown moments queue included (the old "queue aside" comparison is gone). The screen's clean-up of
# that queue is then checked separately against the expected settled save.
adb shell "run-as $PKG cat files/rpg_state.json" | tr -d '\r' > smoke/b04a-hero-after-restore.json
b04a "core: restore brings back exactly the same save (queue included)" "$(val "$r" EXACT_FINGERPRINT)" "$fpfile"
exact_restore b04a "$r" "$fpfile" "$fpsrc"
r=$(hook --es test_plus_one 1); echo "$r"
b04a "core: +1 after the restore" "$(val "$r" PLUS)" "ok"
timeout 60 adb shell am start -W -n $ACT --es open_route home > /dev/null
sleep 6
adb exec-out screencap -p > smoke/b04a-home.png
check b04a
echo "B04a device checks failed: $b04a_fail"
crashes=$((crashes + b04a_fail))

fi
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
if smoke_want "B18"; then
step "B18 library: Someday, paused vs abandoned, favourites, queue order, search"
# 8c. B18 through the real repository (Hobbies Test hook, the same calls as the Library and title screens). The Room
#     4 -> 5 migration already ran in the update step above (the app opened on the updated save).
b18_fail=0
gold_b18=$(heroval gold)
r=$(hook --es test_b18 run); echo "$r"
b18 "no error in the library scenario" "$(val "$r" ERROR)" ""
b18 "old On hold titles read as Paused (no data migrated)" "$(val "$r" OLD_ON_HOLD_PAUSED)" "true"
b18 "Add to Someday: on the Someday list, never the current pick" "$(val "$r" SOMEDAY_ADD)" "SOMEDAY/ON_HOLD"
b18 "one tap: Someday to the end of Up next, shelf cleared" "$(val "$r" TO_UP_NEXT)" "UP_NEXT/last/true"
b18 "the rest of the queue keeps its order" "$(val "$r" QUEUE_KEPT)" "true"
b18 "and back to Someday" "$(val "$r" BACK_TO_SOMEDAY)" "SOMEDAY"
b18 "closeout F04: no +1 on a Someday title" "$(val "$r" SOMEDAY_PLUS)" "refused"
b18 "closeout F04: no new timer on a Someday title" "$(val "$r" SOMEDAY_TIMER)" "refused"
b18 "closeout F01: a Someday title moved to another moment stays Someday" "$(val "$r" SOMEDAY_MOMENT)" "QUICK/SOMEDAY"
b18 "favourite on, off (stored false), on" "$(val "$r" FAVORITE)" "true/false/true"
b18 "abandoning keeps progress" "$(val "$r" ABANDONED)" "ABANDONED/7.5/30"
b18 "abandoning writes no log" "$(val "$r" ABANDON_NO_LOG)" "true"
b18 "abandoning the current pick leaves no pick" "$(val "$r" BIG_ACTIVE_AFTER_ABANDON)" "0"
b18 "Put on hold is Paused, not Abandoned" "$(val "$r" PAUSED)" "PAUSED"
b18 "closeout F04: no +1 on an Abandoned title" "$(val "$r" ABANDONED_PLUS)" "refused"
b18 "closeout F01: an Abandoned title moved to another moment stays Abandoned, progress kept" "$(val "$r" ABANDONED_MOMENT)" "DECK/ABANDONED/7.5"
b18 "closeout F01: a Paused title moved to another moment stays Paused" "$(val "$r" PAUSED_MOMENT)" "DECK/PAUSED"
b18 "closeout F04: a Paused title still takes a +1" "$(val "$r" PAUSED_PLUS)" "added"
b18 "give it another go: current pick again, one pick" "$(val "$r" ANOTHER_GO)" "NOW/1"
b18 "a dragged queue order is saved" "$(val "$r" REORDERED)" "true"
b18 "one current pick per moment" "$(val "$r" ONE_PICK_PER_MOMENT)" "true"
b18 "search finds the test titles in all moments (Car, Big screen, Kobo)" "$(val "$r" SEARCH)" "6/3"
# Core check (D32): backup and restore round trip with the new fields.
r=$(hook --es test_backup_now 1); echo "$r"
b18 "core: backup" "$(val "$r" BACKUP)" "ok"
newest=$(adb shell "run-as $PKG sh -c 'ls files/backups/'" | tr -d '\r' | grep '^hobbies-.*\.json$' | sort | tail -1)
b18 "the backup is the current format ($BACKUP_FORMAT_NOW, BackupFormat.CURRENT)" "$(adb shell "run-as $PKG head -c 200 files/backups/$newest" | tr -d ' \r' | grep -o '"version":[0-9]*' | head -1 | cut -d: -f2)" "$BACKUP_FORMAT_NOW"
b18 "the backup holds the Someday shelf" "$(adb shell "run-as $PKG cat files/backups/$newest" | grep -q '"shelf": "SOMEDAY"' && echo yes || echo no)" "yes"
adb shell "run-as $PKG sh -c 'cp files/backups/$newest files/b18.json'"
r=$(hook --es test_restore_file b18.json); echo "$r"
b18 "core: restore" "$(val "$r" RESTORE)" "Restored"
sleep 3
r=$(hook --es test_b18 state); echo "$r"
b18 "after restore: the Someday title is still on Someday" "$(val "$r" SOMEDAY)" "1"
b18 "after restore: still a favourite" "$(val "$r" SOMEDAY_FAV)" "true"
b18 "after restore: the paused title is still Paused" "$(val "$r" PAUSED)" "1"
b18 "after restore: one current pick per moment" "$(val "$r" ONE_PICK_PER_MOMENT)" "true"
gold_now=$(heroval gold)
b18 "gold did not go down" "$([ "${gold_now:-0}" -ge "${gold_b18:-0}" ] && echo yes || echo "no ($gold_b18 -> $gold_now)")" "yes"
r=$(hook --es test_plus_one 1); echo "$r"
b18 "core: +1 after the B18 checks" "$(val "$r" PLUS)" "ok"
# The Library screen opens with the new controls (search, Someday chip).
timeout 60 adb shell am start -W -n $ACT --es open_route library > /dev/null
sleep 6
dump_ui b18-library
# A Boss defeated recap from an earlier section's finish can still be on top of the screen: close it (Back) and look again.
if grep -q 'Boss defeated' smoke/b18-library-ui.xml; then
  echo "(a recap covered the Library: closing it)"
  adb shell input keyevent KEYCODE_BACK; sleep 3
  timeout 60 adb shell am start -W -n $ACT --es open_route library > /dev/null
  sleep 5
  dump_ui b18-library
fi
b18 "the Library shows global search" "$(grep -q 'Search all moments' smoke/b18-library-ui.xml && echo yes || echo no)" "yes"
b18 "the Library shows the Someday list" "$(grep -q 'Someday' smoke/b18-library-ui.xml && echo yes || echo no)" "yes"
timeout 60 adb shell am start -W -n $ACT --es open_route home > /dev/null
sleep 4
check b18
echo "B18 device checks failed: $b18_fail"
crashes=$((crashes + b18_fail))

fi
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
if smoke_want "B20"; then
step "B20 length, pace and stable boss HP"
# 8e. B20 (D63-D65): a game boss through the real repository and reward round (Hobbies Test hook): a longer, a shorter and
#     a cleared length never give HP back, never change the max HP and never pay a drop twice; a title without a length
#     stays usable. Then the length card on the title page, and a backup (format 9) and restore round trip.
#     The Room 5 -> 6 migration itself is covered by the update over the previous build at the start of this run.
b20_fail=0
gold_b20=$(heroval gold)
r=$(hook --es test_b20 run); echo "$r"
b20 "no error in the length scenario" "$(val "$r" ERROR)" ""
b20 "the game is a boss" "$(val "$r" BOSS)" "yes"
b20 "its boss run is saved in the hero" "$(val "$r" RUN_SAVED)" "true"
b20 "your own length is saved" "$(val "$r" LENGTH_SAVED)" "600/true"
b20 "a longer length gives no HP back" "$(val "$r" LONGER_HP_KEPT)" "true"
b20 "the max HP never changes" "$(val "$r" MAX_HP_FIXED)" "true"
b20 "a shorter length does not jump the HP forward" "$(val "$r" SHORTER_NO_JUMP)" "true"
b20 "a second, even shorter length does not jump the HP either (C02)" "$(val "$r" SHORTER_AGAIN_NO_JUMP)" "true"
b20 "real progress still hits the boss" "$(val "$r" PROGRESS_HITS)" "true"
b20 "the next hour is an ordinary hit, no burst of loot (C02)" "$(val "$r" NO_BURST)" "true"
b20 "clearing the length gives no HP back" "$(val "$r" CLEARED_NO_HEAL)" "true"
b20 "a cleared length is stored as unknown" "$(val "$r" CLEARED_SAVED)" "true"
b20 "earned drops are kept" "$(val "$r" DROPS_KEPT)" "true"
b20 "no reward id is paid twice" "$(val "$r" DROPS_ONCE)" "true"
b20 "a title without a length: unknown, not zero" "$(val "$r" UNKNOWN)" "none"
b20 "zero sessions: no finish date" "$(val "$r" NO_SESSIONS_DATE)" "none"
b20 "zero sessions: not enough history" "$(val "$r" NO_SESSIONS_PACE)" "NOT_ENOUGH_HISTORY"
b20 "one current pick per moment" "$(val "$r" ONE_PICK_PER_MOMENT)" "true"
b20_item=$(val "$r" ITEM)
# The title page shows the length card with your own length.
timeout 60 adb shell am start -W -n $ACT --el open_item "${b20_item:--1}" > /dev/null; sleep 5
if scroll_to "LENGTH & PACE" > /dev/null; then
  dump_ui b20-detail > /dev/null
  b20 "the title page shows Length & pace" "$(has b20-detail 'LENGTH &amp; PACE')" "1"
  b20 "with your own length" "$(has b20-detail 'text="About 10 h"')" "1"
  b20 "and where it comes from" "$(has b20-detail 'your own estimate')" "1"
  b20 "Find length is offered" "$(has b20-detail 'text="Find length"')" "1"
  b20 "Clear mine is offered" "$(has b20-detail 'text="Clear mine"')" "1"
  adb exec-out screencap -p > smoke/b20-detail.png
else
  b20 "the title page shows Length & pace" "not found" "1"
fi
adb shell input keyevent BACK; sleep 2
# Core (D32): backup (the current format, BackupFormat.CURRENT, with the length) and restore round trip, then a +1.
r=$(hook --es test_backup_checked 1); echo "$r"
checked_backup b20 "$r"
fpfile=$(val "$r" BACKUP_FILE_FINGERPRINT); fpsrc=$(val "$r" SOURCE_FINGERPRINT)
newest=$(adb shell "run-as $PKG sh -c 'ls files/backups/'" | tr -d '\r' | grep '^hobbies-.*\.json$' | sort | tail -1)
b20 "the backup is the current format ($BACKUP_FORMAT_NOW, BackupFormat.CURRENT)" "$(adb shell "run-as $PKG head -c 200 files/backups/$newest" | tr -d ' \r' | grep -o '"version":[0-9]*' | head -1 | cut -d: -f2)" "$BACKUP_FORMAT_NOW"
b20 "the backup holds the length" "$(adb shell "run-as $PKG cat files/backups/$newest" | grep -q 'manual' && echo yes || echo no)" "yes"
adb shell "run-as $PKG sh -c 'cp files/backups/$newest files/b20.json'"
before=$(hook --es test_b20 state); echo "$before"
fpb=$(fp)
r=$(hook --es test_restore_file b20.json); echo "$r"
b20 "core: restore" "$(val "$r" RESTORE)" "Restored"
b20 "core: restore brings back exactly the same save (read inside the restore guard)" "$(val "$r" EXACT_FINGERPRINT)" "$fpfile"
exact_restore b20 "$r" "$fpfile" "$fpsrc"
sleep 3
after=$(hook --es test_b20 state); echo "$after"
b20 "after restore: the length is back" "$(val "$after" LENGTH_SAVED)" "600/true"
b20 "after restore: the boss run is back" "$(val "$after" RUN_SAVED)" "true"
b20 "after restore: the boss HP is the same" "$(val "$after" HP)" "$(val "$before" HP)"
gold_now=$(heroval gold)
b20 "gold did not go down" "$([ "${gold_now:-0}" -ge "${gold_b20:-0}" ] && echo yes || echo "no ($gold_b20 -> $gold_now)")" "yes"
# Final closeout C01: the previous build's own sealed backup (format 9 with a length and a boss run), restored exactly as
# it was written (never resealed): its seal must still match. Then this run's own backup again, so later steps continue.
if [ -s smoke/prev-backup.json ]; then
  # Builds 190-203 (B20) write format 9; from build 204 (B21) format 10; from build 213 (B22) format 11; from build 238
  # (P4-03 closeout F07) format 12.
  prev_fmt=9; [ "${prev_tag#hobbies-test-}" -ge 204 ] 2>/dev/null && prev_fmt=10
  [ "${prev_tag#hobbies-test-}" -ge 213 ] 2>/dev/null && prev_fmt=11
  [ "${prev_tag#hobbies-test-}" -ge 238 ] 2>/dev/null && prev_fmt=12
  b20 "the previous build's backup is format $prev_fmt" "$(head -c 300 smoke/prev-backup.json | tr -d ' \r\n' | grep -o '"version":[0-9]*' | head -1 | cut -d: -f2)" "$prev_fmt"
  b20 "the previous build's backup holds a length and a boss run" "$(grep -q '"manual"' smoke/prev-backup.json && grep -q '"bosses"' smoke/prev-backup.json && echo yes || echo no)" "yes"
  sum_before=$(sha256sum smoke/prev-backup.json | cut -c1-64)
  push_file smoke/prev-backup.json prev.json
  r=$(hook --es test_restore_file prev.json); echo "$r"
  b20 "C01: the previous build's sealed backup restores (seal still matches)" "$(val "$r" RESTORE)" "Restored"
  # P4-02 (AM-06 check 3): the previous Hobbies Test's own backup restores exactly in this build, then settles strictly.
  exact_restore b20 "$r" ""
  # P4-07 (D141): the older build's backup (format 12, no ledger) starts the ledger with a restore checkpoint whose
  # balances, claims and level are exactly the file's (compared by the strict settled check above).
  b20 "P4-07: the format-$prev_fmt backup starts the ledger with a restore checkpoint" "$(val "$last_settled" SETTLED_LEDGER)" "new:restore"
  p402_prev_backup=$(val "$r" EXACT_MATCHES_FILE)
  sleep 3
  st=$(hook --es test_b20 state); echo "$st"
  b20 "C01: its length is back" "$(val "$st" LENGTH_SAVED)" "600/true"
  b20 "C01: its boss run is back" "$(val "$st" RUN_SAVED)" "true"
  b20 "C01: the file itself was not changed" "$(sha256sum smoke/prev-backup.json | cut -c1-64)" "$sum_before"
  r=$(hook --es test_restore_file b20.json); echo "$r"
  b20 "back to this run's own save" "$(val "$r" RESTORE)" "Restored"
  sleep 3
else
  echo "NOT RUN: restore of the previous build's backup (the update test did not start from build 190 or later)"
fi
r=$(hook --es test_plus_one 1); echo "$r"
b20 "core: +1 after the B20 checks" "$(val "$r" PLUS)" "ok"
timeout 60 adb shell am start -W -n $ACT --es open_route home > /dev/null; sleep 3
check b20
echo "B20 device checks failed: $b20_fail"
crashes=$((crashes + b20_fail))

fi
if smoke_want "B21"; then
step "B21 caught up, replay and history"
# 8f. B21 (D66-D70): through the real repository and reward round (Hobbies Test hook): an ongoing manga reaching the newest
#     chapter is "Caught up" (no finish, no kill), more chapters out show a badge without changing the pick; a manga is
#     finished, rated and reread (run 2): the first run's record (date, stars, note, loot) is kept, its kill is not paid
#     again, XP is not lower, typed progress pays no replay loot, logged progress pays the run's own kill once; a double or
#     same-day replay is refused; a correction withdraws a finish; a deleted title keeps its history. Then the title page,
#     and a backup (format 10) and restore round trip. The previous build's format 9 backup was restored in the B20 step.
b21_fail=0
gold_b21=$(heroval gold)
r=$(hook --es test_b21 run); echo "$r"
b21 "no error in the B21 scenario" "$(val "$r" ERROR)" ""
b21 "the newest chapter asks Caught up?" "$(val "$r" CAUGHT_PROMPT)" "true"
b21 "not Did you finish it?" "$(val "$r" NOT_LOOKS_DONE)" "true"
b21 "no finish is logged" "$(val "$r" NO_FINISH_LOG)" "true"
b21 "no kill reward" "$(val "$r" NO_KILL)" "true"
b21 "it is on the Caught up shelf" "$(val "$r" CAUGHT_PLACE)" "CAUGHT_UP"
b21 "nothing is promoted by itself" "$(val "$r" NO_AUTO_PROMOTE)" "UP_NEXT"
b21 "more chapters out: 2 new" "$(val "$r" NEW_OUT)" "2"
b21 "the current pick did not change" "$(val "$r" PICK_UNCHANGED)" "true"
b21 "it stays caught up until you resume" "$(val "$r" STILL_CAUGHT_UP)" "CAUGHT_UP"
b21 "closeout F04: no +1 while caught up" "$(val "$r" CU_NO_PLUS)" "true"
b21 "closeout F04: a linked app at the newest chapter asks Caught up?" "$(val "$r" LINKED_CAUGHT_ASK)" "true"
b21 "closeout F04: and not Did you finish it?" "$(val "$r" LINKED_NO_FINISH_ASK)" "true"
b21 "closeout F04: the linked report is saved, nothing moved by itself" "$(val "$r" LINKED_UNCHANGED)" "UP_NEXT/10"
b21 "the first run paid its kill" "$(val "$r" FIRST_KILL)" "true"
b21 "reread started" "$(val "$r" REPLAY)" "started"
b21 "the same request again opens nothing" "$(val "$r" SAME_OP)" "DONE"
b21 "now on run 2" "$(val "$r" RUN)" "2"
b21 "the first run's record is kept with its stars and note" "$(val "$r" FIRST_RECORD)" "1/true/5/B21 note"
b21 "the first run's loot is listed in its record" "$(val "$r" FIRST_LOOT_LISTED)" "true"
b21 "the title starts again from the beginning" "$(val "$r" RESET)" "ACTIVE/0/true/null"
b21 "XP is not lower after the reread" "$(val "$r" XP_NOT_LOWER)" "true"
b21 "a fresh boss at full HP for run 2" "$(val "$r" FRESH_BOSS)" "true"
b21 "typed progress pays no replay loot" "$(val "$r" TYPED_NO_LOOT)" "true"
b21 "logged progress pays the run's own kill" "$(val "$r" REPLAY_KILL)" "true"
b21 "the first kill is paid once" "$(val "$r" FIRST_KILL_ONCE)" "1"
b21 "two finished runs in the history" "$(val "$r" RECORDS)" "2"
b21 "a second reread the same day is refused" "$(val "$r" SAME_DAY)" "TODAY"
b21 "a correction is no new run and withdraws the finish" "$(val "$r" CORRECTION)" "1/true"
b21 "a deleted title keeps its history" "$(val "$r" DELETED_HISTORY)" "true"
b21 "one current pick per moment" "$(val "$r" ONE_PICK_PER_MOMENT)" "true"
# Core (D32): backup (the current format, BackupFormat.CURRENT, with the runs) and restore round trip, then a +1.
r=$(hook --es test_backup_checked 1); echo "$r"; b21_bk="$r"
checked_backup b21 "$r"
fpfile=$(val "$r" BACKUP_FILE_FINGERPRINT); fpsrc=$(val "$r" SOURCE_FINGERPRINT)
newest=$(adb shell "run-as $PKG sh -c 'ls files/backups/'" | tr -d '\r' | grep '^hobbies-.*\.json$' | sort | tail -1)
b21 "the backup is the current format ($BACKUP_FORMAT_NOW, BackupFormat.CURRENT)" "$(adb shell "run-as $PKG head -c 200 files/backups/$newest" | tr -d ' \r' | grep -o '"version":[0-9]*' | head -1 | cut -d: -f2)" "$BACKUP_FORMAT_NOW"
b21 "the backup holds the history" "$(adb shell "run-as $PKG cat files/backups/$newest" | grep -q 'B21 note' && echo yes || echo no)" "yes"
adb shell "run-as $PKG sh -c 'cp files/backups/$newest files/b21.json'"
before=$(hook --es test_b21 state); echo "$before"
fpb=$(fp)
r=$(hook --es test_restore_file b21.json); echo "$r"
b21 "core: restore" "$(val "$r" RESTORE)" "Restored"
b21 "core: restore brings back exactly the same save (read inside the restore guard)" "$(val "$r" EXACT_FINGERPRINT)" "$fpfile"
exact_restore b21 "$r" "$fpfile" "$fpsrc"
sleep 3
after=$(hook --es test_b21 state); echo "$after"
# B21 acceptance (diagnostics only, no check): which hero fields differ between the backup, the save read right after the
# restore (the restore itself verified it against the backup) and the save a few seconds later.
echo "B21 HERO FIELDS backup:  $(val "$b21_bk" HERO_FIELDS)"
echo "B21 HERO FIELDS restore: $(val "$r" HERO_FIELDS)"
echo "B21 HERO FIELDS later:   $(val "$after" HERO_FIELDS)"
echo "B21 HERO FIELDS CHANGED backup->restore: [$(hero_diff "$(val "$b21_bk" HERO_FIELDS)" "$(val "$r" HERO_FIELDS)")]"
echo "B21 HERO FIELDS CHANGED backup->later: [$(hero_diff "$(val "$b21_bk" HERO_FIELDS)" "$(val "$after" HERO_FIELDS)")]"
echo "B21 RECAPS WAITING before backup-restore: $(val "$before" RECAPS_WAITING), after: $(val "$after" RECAPS_WAITING)"
# The screen's own clean-up of the not-yet-shown big moments (the recap they were kept for is gone after the restore),
# done once by the hook: it may change only that display queue, never progress, rewards, gold, claims or history.
settled=$(hook --es test_b21 settle); echo "$settled"
settle_diff=$(hero_diff "$(val "$b21_bk" HERO_FIELDS)" "$(val "$settled" HERO_FIELDS)" | tr -d ' ')
echo "B21 HERO FIELDS CHANGED backup->after the screen's clean-up: [$settle_diff] (moments taken: $(val "$settled" SETTLE_SHOWN))"
b21 "after restore: the screen's clean-up changes only the not-yet-shown moments" "$(case "$settle_diff" in ""|pending) echo only-pending;; *) echo "$settle_diff";; esac)" "only-pending"
for k in CAUGHT_PLACE RUN RECORDS FIRST_NOTE DELETED_HISTORY REPLAY_KILL; do
  b21 "after restore: $k unchanged" "$(val "$after" $k)" "$(val "$before" $k)"
done
b21 "after restore: the run is still 2" "$(val "$after" RUN)" "2"
gold_now=$(heroval gold)
b21 "gold did not go down" "$([ "${gold_now:-0}" -ge "${gold_b21:-0}" ] && echo yes || echo "no ($gold_b21 -> $gold_now)")" "yes"
r=$(hook --es test_plus_one 1); echo "$r"
b21 "core: +1 after the B21 checks" "$(val "$r" PLUS)" "ok"
timeout 60 adb shell am start -W -n $ACT --es open_route home > /dev/null; sleep 3
check b21
echo "B21 device checks failed: $b21_fail"
crashes=$((crashes + b21_fail))

fi
if smoke_want "B22"; then
step "B22 tags, mood and adaptive What now"
# 8g. B22 (D74-D77): the database update from the previous build (v6 -> v7) is the core update step above. Through the
#     real repository and settings (Hobbies Test hook): tags saved on a title (own tag, a removed tag), the mood and time
#     ranking, the night window, the car, the Library tag filter and the opt-out; then a backup (the current format, BackupFormat.CURRENT, with the tags)
#     and restore round trip, and a +1.
b22_fail=0
r=$(hook --es test_b22 run); echo "$r"
b22 "no error in the B22 scenario" "$(val "$r" ERROR)" ""
b22 "tags saved (starter + own, a removed tag is gone)" "$(val "$r" TAGS)" "cozy,my own tag"
b22 "the cozy title tops What now for Cozy" "$(val "$r" COZY_TOP)" "true"
b22 "and says why" "$(val "$r" COZY_REASON)" "true"
b22 "5 minutes: the manga" "$(val "$r" TIME5_TOP)" "QUICK"
b22 "the car is never suggested" "$(val "$r" NO_CAR)" "true"
b22 "at night only Bedtime and Kobo" "$(val "$r" NIGHT_CALM)" "true"
b22 "the Library filters by tag" "$(val "$r" LIB_FILTER)" "true"
b22 "switched off: exactly the old suggestion" "$(val "$r" OFF_IS_OLD)" "true"
b22 "the switch is synced as its own field" "$(val "$r" OFF_SYNCED)" "false"
b22 "switched back on" "$(val "$r" SMART_BACK_ON)" "true"
b22 "one current pick per moment" "$(val "$r" ONE_PICK_PER_MOMENT)" "true"
# Core (D32): backup (the current format, BackupFormat.CURRENT, with the tags) and restore round trip, then a +1.
r=$(hook --es test_backup_now 1); echo "$r"
b22 "core: backup" "$(val "$r" BACKUP)" "ok"
newest=$(adb shell "run-as $PKG sh -c 'ls files/backups/'" | tr -d '\r' | grep '^hobbies-.*\.json$' | sort | tail -1)
b22 "the backup is the current format ($BACKUP_FORMAT_NOW, BackupFormat.CURRENT)" "$(adb shell "run-as $PKG head -c 200 files/backups/$newest" | tr -d ' \r' | grep -o '"version":[0-9]*' | head -1 | cut -d: -f2)" "$BACKUP_FORMAT_NOW"
b22 "the backup holds the tags" "$(adb shell "run-as $PKG cat files/backups/$newest" | grep -q 'cozy,my own tag' && echo yes || echo no)" "yes"
adb shell "run-as $PKG sh -c 'cp files/backups/$newest files/b22.json'"
before=$(hook --es test_b22 state); echo "$before"
r=$(hook --es test_restore_file b22.json); echo "$r"
b22 "core: restore" "$(val "$r" RESTORE)" "Restored"
after=$(hook --es test_b22 state); echo "$after"
for k in TAGS PLACE SMART; do
  b22 "after restore: $k unchanged" "$(val "$after" $k)" "$(val "$before" $k)"
done
b22 "after restore: the tags are back" "$(val "$after" TAGS)" "cozy,my own tag"
r=$(hook --es test_plus_one 1); echo "$r"
b22 "core: +1 after the B22 checks" "$(val "$r" PLUS)" "ok"
timeout 60 adb shell am start -W -n $ACT > /dev/null; sleep 3
check b22
echo "B22 device checks failed: $b22_fail"
crashes=$((crashes + b22_fail))

fi
if smoke_want "B23"; then
step "B23 scroll catcher outcome learning"
# 8h. B23 (D78-D80): through the real phone-only store and the card's own plan (Hobbies Test hook): the plan by day or
#     night (never the car), a pop-up recorded once, the first answer kept, a +1 right after it counted as "followed by
#     the suggestion", overlapping pop-ups, waiting pop-ups left out of the rate, the insufficient-data line, driving and
#     learning off record nothing, delete; then the history must NOT be in a backup and must survive a restore untouched
#     (phone-only), and a +1.
b23_fail=0
r=$(hook --es test_b23 run); echo "$r"
b23 "no error in the B23 scenario" "$(val "$r" ERROR)" ""
b23 "the card's plan fits the time of day, never the car" "$(val "$r" PLAN_OK)" "true"
b23 "a pop-up is recorded once" "$(val "$r" RECORDED)" "1"
b23 "the first answer is kept" "$(val "$r" ANSWER)" "HOBBY"
b23 "a +1 right after the pop-up: followed by the suggestion" "$(val "$r" OUTCOME)" "WAITING>SUGGESTED"
b23 "overlapping pop-ups: the later +1 counts for the later pop-up" "$(val "$r" OVERLAP)" "SUGGESTED/OTHER_HOBBY"
b23 "a pop-up with nothing after it yet is waiting" "$(val "$r" WAITING)" "1"
b23 "waiting pop-ups stay out of the rate" "$(val "$r" RATE_TOTAL)" "2"
b23 "too few pop-ups: says so instead of a rate" "$(val "$r" NOT_ENOUGH)" "true"
b23 "while driving nothing is recorded" "$(val "$r" DRIVING_NOT_RECORDED)" "true"
b23 "learning off: nothing new recorded" "$(val "$r" OFF_NOT_RECORDED)" "true"
b23 "learning off keeps the history until deleted" "$(val "$r" OFF_KEEPS)" "3"
b23 "delete: history gone, switch kept" "$(val "$r" DELETED)" "0/true"
b23 "one current pick per moment" "$(val "$r" ONE_PICK_PER_MOMENT)" "true"
cid=$(val "$r" CATCH_ID)
b23 "the history file is on the phone" "$(adb shell "run-as $PKG cat files/scroll_catches.json" | grep -q "$cid" && echo yes || echo no)" "yes"
# Core (D32): backup and restore round trip, then a +1. The history must stay out of the backup and untouched by the restore.
r=$(hook --es test_backup_now 1); echo "$r"
b23 "core: backup" "$(val "$r" BACKUP)" "ok"
newest=$(adb shell "run-as $PKG sh -c 'ls files/backups/'" | tr -d '\r' | grep '^hobbies-.*\.json$' | sort | tail -1)
b23 "the backup is the current format ($BACKUP_FORMAT_NOW, BackupFormat.CURRENT)" "$(adb shell "run-as $PKG head -c 200 files/backups/$newest" | tr -d ' \r' | grep -o '"version":[0-9]*' | head -1 | cut -d: -f2)" "$BACKUP_FORMAT_NOW"
b23 "the pop-up history is NOT in the backup" "$(adb shell "run-as $PKG cat files/backups/$newest" | grep -q "$cid" && echo yes || echo no)" "no"
adb shell "run-as $PKG sh -c 'cp files/backups/$newest files/b23.json'"
before=$(hook --es test_b23 state); echo "$before"
r=$(hook --es test_restore_file b23.json); echo "$r"
b23 "core: restore" "$(val "$r" RESTORE)" "Restored"
after=$(hook --es test_b23 state); echo "$after"
for k in COUNT LEARN IDS; do
  b23 "after restore: pop-up history $k unchanged" "$(val "$after" $k)" "$(val "$before" $k)"
done
r=$(hook --es test_plus_one 1); echo "$r"
b23 "core: +1 after the B23 checks" "$(val "$r" PLUS)" "ok"
timeout 60 adb shell am start -W -n $ACT > /dev/null; sleep 3
check b23
echo "B23 device checks failed: $b23_fail"
crashes=$((crashes + b23_fail))

fi
if smoke_want "B24"; then
step "B24 statistics, recaps and measured wellbeing"
# 8i. B24 (D81-D84): through the real repository and the phone-only goal store (Hobbies Test hook): the week's total
#     equals its logs (timed part = timer sessions), a +1 shows up in the breakdown, the Sunday recap text has no
#     "saved" / "instead of" claims, scrolling is "not measured" without usage access (the emulator never grants it), the
#     next recap is Sunday 19:00, and the optional goal is kept / cleared; then the goal file must NOT be in a backup and
#     must survive a restore untouched (phone-only), and a +1.
b24_fail=0
r=$(hook --es test_b24 run); echo "$r"
b24 "no error in the B24 scenario" "$(val "$r" ERROR)" ""
b24 "the week's total and timed part equal its logs" "$(val "$r" TOTAL_MATCHES_LOGS)" "true"
b24 "a +1 adds to the week" "$(val "$r" TOTAL_GREW)" "true"
b24 "the +1 shows in the per-moment breakdown" "$(val "$r" QUICK_IN_BREAKDOWN)" "true"
b24 "the recap text makes no 'saved' claims" "$(val "$r" RECAP_HONEST)" "true"
b24 "the recap names a best moment" "$(val "$r" BEST_MOMENT)" "true"
b24 "no usage access: scrolling not measured (never estimated)" "$(val "$r" SCROLL_NOT_MEASURED)" "true"
b24 "the next recap is Sunday 19:00" "$(val "$r" NEXT_RECAP)" "SUNDAY@19:00"
b24 "the goal is kept" "$(val "$r" GOAL_KEPT)" "true"
b24 "the goal can be cleared" "$(val "$r" GOAL_CLEARED)" "true"
b24 "one current pick per moment" "$(val "$r" ONE_PICK_PER_MOMENT)" "true"
gw=$(val "$r" GOAL_WEEK)
b24 "the goal file is on the phone" "$(adb shell "run-as $PKG cat files/week_goal.json" | grep -q "$gw" && echo yes || echo no)" "yes"
r=$(hook --es test_backup_now 1); echo "$r"
b24 "core: backup" "$(val "$r" BACKUP)" "ok"
newest=$(adb shell "run-as $PKG sh -c 'ls files/backups/'" | tr -d '\r' | grep '^hobbies-.*\.json$' | sort | tail -1)
b24 "the backup is the current format ($BACKUP_FORMAT_NOW, BackupFormat.CURRENT)" "$(adb shell "run-as $PKG head -c 200 files/backups/$newest" | tr -d ' \r' | grep -o '"version":[0-9]*' | head -1 | cut -d: -f2)" "$BACKUP_FORMAT_NOW"
b24 "the weekly goal is NOT in the backup" "$(adb shell "run-as $PKG cat files/backups/$newest" | grep -q '"setAt"' && echo yes || echo no)" "no"
adb shell "run-as $PKG sh -c 'cp files/backups/$newest files/b24.json'"
before=$(hook --es test_b24 state); echo "$before"
r=$(hook --es test_restore_file b24.json); echo "$r"
b24 "core: restore" "$(val "$r" RESTORE)" "Restored"
after=$(hook --es test_b24 state); echo "$after"
b24 "after restore: the weekly goal is unchanged" "$(val "$after" GOALS)" "$(val "$before" GOALS)"
b24 "the kept goal is there" "$(val "$after" GOALS | grep -q "$gw:DAYS:3" && echo yes || echo no)" "yes"
r=$(hook --es test_plus_one 1); echo "$r"
b24 "core: +1 after the B24 checks" "$(val "$r" PLUS)" "ok"
timeout 60 adb shell am start -W -n $ACT > /dev/null; sleep 3
check b24
echo "B24 device checks failed: $b24_fail"
crashes=$((crashes + b24_fail))

fi
if smoke_want "B25"; then
step "B25 release tracking and gentle notifications"
# 8j. B25 (D86-D90): through the real release checker and the phone-only releases.json (Hobbies Test hook, fake
#     provider answers, no real network): the first answer is a silent baseline; simulated releases (anime episodes,
#     a series episode, a wishlist game's release day, reported manga chapters) are queued once with stable ids; the same
#     answer again, a moved air date, offline and a refused key queue nothing; the digest waits for its time, never comes
#     in quiet hours or while driving, leaves out snoozed and switched-off titles, and comes once a day; the caught-up
#     title is not moved or progressed. Then releases.json must NOT be in a backup and must survive a restore, and a +1.
b25_fail=0
r=$(hook --es test_b25 run); echo "$r"
b25 "no error in the B25 scenario" "$(val "$r" ERROR)" ""
b25 "the five test titles are followed" "$(val "$r" FOLLOWED)" "5"
b25 "first answer: silent baseline (nothing queued)" "$(val "$r" BASELINE_QUEUED)" "0"
b25 "first answer recorded for every linked title" "$(val "$r" BASELINE_INFO)" "true"
b25 "a vague Steam date is labelled estimated" "$(val "$r" STEAM_ESTIMATED)" "true"
b25 "simulated releases: 4 queued" "$(val "$r" RELEASES_QUEUED)" "4"
b25 "stable release ids" "$(val "$r" QUEUED_IDS)" "anilist:9001:ep:7,mu:9004:ch:102,steam:9003:out,tvmaze:9002:s1e4"
b25 "duplicate answer: nothing new" "$(val "$r" DUPLICATE_QUEUED)" "0"
b25 "moved air date: nothing queued" "$(val "$r" MOVED_QUEUED)" "0"
b25 "moved air date: noted in the app" "$(val "$r" MOVED_NOTE)" "true"
b25 "offline: nothing queued" "$(val "$r" OFFLINE_QUEUED)" "0"
b25 "offline: shown as offline" "$(val "$r" OFFLINE_PROBLEM)" "OFFLINE"
b25 "offline: the last answer is kept" "$(val "$r" OFFLINE_KEEPS_INFO)" "true"
b25 "missing / refused key: shown as a key problem" "$(val "$r" KEY_PROBLEM)" "KEY"
b25 "key problem explained on the title" "$(val "$r" KEY_LINE)" "true"
b25 "digest at 18:30 lists the 4 releases" "$(val "$r" DIGEST_LINES)" "4"
b25 "no digest before its time" "$(val "$r" DIGEST_BEFORE_TIME)" "true"
b25 "no digest in quiet hours" "$(val "$r" DIGEST_QUIET)" "true"
b25 "no digest while driving" "$(val "$r" DIGEST_DRIVING)" "true"
b25 "snoozed title left out" "$(val "$r" SNOOZE_LINES)" "3"
b25 "switched-off title left out" "$(val "$r" OPTOUT_LINES)" "2"
b25 "switched back on: its old queue is cleared (P4-05 D120)" "$(val "$r" REFOLLOW_QUEUE_CLEARED)" "true"
b25 "digest ids remembered once (anime + game; the show re-based on switch-on, P4-05 D120)" "$(val "$r" NOTIFIED)" "2"
b25 "one digest a day" "$(val "$r" SECOND_DIGEST_TODAY)" "true"
b25 "after the digest the same answer queues nothing" "$(val "$r" AFTER_NOTIFY_QUEUED)" "0"
b25 "caught-up title not moved or progressed" "$(val "$r" CAUGHT_UP_UNCHANGED)" "true"
b25 "caught-up badge shows what is out" "$(val "$r" CAUGHT_UP_BADGE)" "2 new episodes out"
b25 "no log was written for a release" "$(val "$r" NO_LOGS)" "true"
b25 "one current pick per moment" "$(val "$r" ONE_PICK_PER_MOMENT)" "true"
echo "INFO: digest notification: $(val "$r" NOTIF)"
b25 "the digest notification did not fail" "$(val "$r" NOTIF | grep -q missing && echo missing || echo ok)" "ok"
b25 "releases.json is on the phone" "$(adb shell "run-as $PKG cat files/releases.json" | grep -q 'anilist:9001:ep:7' && echo yes || echo no)" "yes"
r=$(hook --es test_backup_now 1); echo "$r"
b25 "core: backup" "$(val "$r" BACKUP)" "ok"
newest=$(adb shell "run-as $PKG sh -c 'ls files/backups/'" | tr -d '\r' | grep '^hobbies-.*\.json$' | sort | tail -1)
b25 "the backup is the current format ($BACKUP_FORMAT_NOW, BackupFormat.CURRENT)" "$(adb shell "run-as $PKG head -c 200 files/backups/$newest" | tr -d ' \r' | grep -o '"version":[0-9]*' | head -1 | cut -d: -f2)" "$BACKUP_FORMAT_NOW"
b25 "release state is NOT in the backup" "$(adb shell "run-as $PKG cat files/backups/$newest" | grep -q 'anilist:9001' && echo yes || echo no)" "no"
adb shell "run-as $PKG sh -c 'cp files/backups/$newest files/b25.json'"
before=$(hook --es test_b25 state); echo "$before"
r=$(hook --es test_restore_file b25.json); echo "$r"
b25 "core: restore" "$(val "$r" RESTORE)" "Restored"
after=$(hook --es test_b25 state); echo "$after"
for k in ENABLED NOTIFIED PENDING; do
  b25 "after restore: release state $k unchanged" "$(val "$after" $k)" "$(val "$before" $k)"
done
r=$(hook --es test_plus_one 1); echo "$r"
b25 "core: +1 after the B25 checks" "$(val "$r" PLUS)" "ok"
for route in releases settings/notifications; do timeout 60 adb shell am start -W -n $ACT --es open_route $route > /dev/null; sleep 3; done
check b25
echo "B25 device checks failed: $b25_fail"
crashes=$((crashes + b25_fail))

fi
if smoke_want "P4-03"; then
step "P4-03 Kobo switch-off and one eligibility rule"
# 8k. P4-03 (D100-D104): Kobo reading on -> off -> on through the real repository and settings (Hobbies Test hook): off by
#     default, archived (never deleted), never a pick / Up next / Home card / suggestion, refusals, the switch wins, an
#     exact restore, and no log, gold or claimed reward changes. Then the core backup / restore round trip with it off.
p403_fail=0
r=$(hook --es test_p403 run); echo "$r"
p403 "no error in the P4-03 scenario" "$(val "$r" ERROR)" ""
p403 "Kobo is off by default" "$(val "$r" DEFAULT_OFF)" "true"
p403 "switched on: the book is the current pick" "$(val "$r" ON_PICK)" "ACTIVE"
p403 "the switch is synced as its own field" "$(val "$r" OFF_SYNCED)" "false"
p403 "off: the pick and Up next are archived" "$(val "$r" ARCHIVED)" "true"
p403 "off: the pick is remembered as the archived pick" "$(val "$r" PICK_SHELF)" "ARCHIVED_PICK"
p403 "off: no Kobo title deleted" "$(val "$r" KEPT_ALL)" "true"
p403 "off: no Kobo current pick" "$(val "$r" NO_PICK)" "true"
p403 "off: no Kobo Up next" "$(val "$r" NO_QUEUE)" "true"
p403 "off: no Kobo card on Home" "$(val "$r" HOME_NO_KOBO)" "true"
p403 "off: five moments on Home" "$(val "$r" HOME_FIVE)" "5"
p403 "off: What now (smart and plain) never suggests Kobo" "$(val "$r" SUGGEST_NO_KOBO)" "true"
p403 "off: the Continue bar never offers Kobo" "$(val "$r" CONTINUE_NO_KOBO)" "true"
p403 "off: pick / Up next refused" "$(val "$r" MOVE_REFUSED)" "true"
p403 "off: +1 on an archived book refused" "$(val "$r" PLUS_REFUSED)" "true"
p403 "off: a new Kobo title waits in Someday" "$(val "$r" ADD_SOMEDAY)" "SOMEDAY"
p403 "the switch wins: a synced Up next is archived again" "$(val "$r" SWITCH_WINS)" "true"
p403 "off: no log, gold or claimed reward changed" "$(val "$r" OFF_NO_REWARD_CHANGE)" "true"
p403 "on: everything back exactly (status, order, progress)" "$(val "$r" RESTORED_EXACT)" "true"
p403 "on: the re-archived title is back in Up next" "$(val "$r" D_UP_NEXT)" "UP_NEXT"
p403 "one current pick per moment" "$(val "$r" ONE_PICK_PER_MOMENT)" "true"
p403 "on: no log, gold or claimed reward changed" "$(val "$r" ON_NO_REWARD_CHANGE)" "true"
r=$(hook --es test_backup_now 1); echo "$r"
p403 "core: backup with Kobo off" "$(val "$r" BACKUP)" "ok"
newest=$(adb shell "run-as $PKG sh -c 'ls files/backups/'" | tr -d '\r' | grep '^hobbies-.*\.json$' | sort | tail -1)
p403 "the backup is the current format ($BACKUP_FORMAT_NOW, BackupFormat.CURRENT)" "$(adb shell "run-as $PKG head -c 200 files/backups/$newest" | tr -d ' \r' | grep -o '"version":[0-9]*' | head -1 | cut -d: -f2)" "$BACKUP_FORMAT_NOW"
adb shell "run-as $PKG sh -c 'cp files/backups/$newest files/p403.json'"
before=$(hook --es test_p403 state); echo "$before"
r=$(hook --es test_restore_file p403.json); echo "$r"
p403 "core: restore" "$(val "$r" RESTORE)" "Restored"
after=$(hook --es test_p403 state); echo "$after"
for k in KOBO_ON ARCHIVED_NOW KOBO_LIVE; do
  p403 "after restore: $k unchanged" "$(val "$after" $k)" "$(val "$before" $k)"
done
p403 "after restore: still nothing Kobo live" "$(val "$after" KOBO_LIVE)" "0"
r=$(hook --es test_plus_one 1); echo "$r"
p403 "core: +1 after the P4-03 checks" "$(val "$r" PLUS)" "ok"
# Closeout F08: the P4-02 strict source -> backup -> exact restore -> settled checks with Kobo OFF (non-empty archive) and
# Kobo ON (the same titles back), each file restored onto a phone in the OTHER state, so the expected switch behaviour can
# only come from the captured restored settings. Ends with Kobo off again (the default) for the later steps.
r=$(hook --es test_backup_checked 1); echo "$r"
checked_backup p403 "$r"; fpsOff=$(val "$r" SOURCE_FINGERPRINT); fpOff=$(val "$r" BACKUP_FILE_FINGERPRINT)
newest=$(adb shell "run-as $PKG sh -c 'ls files/backups/'" | tr -d '\r' | grep '^hobbies-.*\.json$' | sort | tail -1)
adb shell "run-as $PKG sh -c 'cp files/backups/$newest files/p403-off.json'"
r=$(hook --es test_p403 on); echo "$r"
p403 "F08: switched on for the second file" "$(val "$r" KOBO_ON)" "true"
p403 "F08: on: nothing left archived" "$(val "$r" ARCHIVED_NOW)" "0"
r=$(hook --es test_backup_checked 1); echo "$r"
checked_backup p403 "$r"; fpsOn=$(val "$r" SOURCE_FINGERPRINT); fpOn=$(val "$r" BACKUP_FILE_FINGERPRINT)
newest=$(adb shell "run-as $PKG sh -c 'ls files/backups/'" | tr -d '\r' | grep '^hobbies-.*\.json$' | sort | tail -1)
adb shell "run-as $PKG sh -c 'cp files/backups/$newest files/p403-on.json'"
[ "$fpOn" != "$fpOff" ] && echo "OK: F08 the on and off saves differ" || { echo "FAILED: F08 the on and off saves should differ"; p403_fail=$((p403_fail + 1)); }
# The Kobo-off file onto the phone with Kobo on.
r=$(hook --es test_restore_file p403-off.json); echo "$r"
p403 "F08: restore the Kobo-off file (phone was on)" "$(val "$r" RESTORE)" "Restored"
p403 "F08: the restored settings say Kobo off" "$(val "$r" EXACT_KOBO)" "false"
p403 "F08: the archive came back non-empty" "$( [ "$(val "$r" EXACT_ARCHIVED)" -gt 0 ] 2>/dev/null && echo yes)" "yes"
exact_restore p403 "$r" "$fpOff" "$fpsOff"
s=$last_settled
p403 "F08: the settled check used the captured switch (off)" "$(val "$s" SETTLED_OFF)" "KOBO"
p403 "F08: a settled Kobo-off file needs no switching" "$(val "$s" SETTLED_SWITCH)" "0"
# The Kobo-on file onto the phone with Kobo off.
r=$(hook --es test_restore_file p403-on.json); echo "$r"
p403 "F08: restore the Kobo-on file (phone was off)" "$(val "$r" RESTORE)" "Restored"
p403 "F08: the restored settings say Kobo on" "$(val "$r" EXACT_KOBO)" "true"
p403 "F08: nothing archived in the Kobo-on file" "$(val "$r" EXACT_ARCHIVED)" "0"
exact_restore p403 "$r" "$fpOn" "$fpsOn"
s=$last_settled
p403 "F08: the settled check used the captured switch (on)" "$(val "$s" SETTLED_OFF)" ""
p403 "F08: a settled Kobo-on file needs no switching" "$(val "$s" SETTLED_SWITCH)" "0"
r=$(hook --es test_p403 state); echo "$r"
p403 "F08: after the Kobo-on restore, Kobo is on" "$(val "$r" KOBO_ON)" "true"
# Back to the default (off) for the later steps.
r=$(hook --es test_restore_file p403-off.json); echo "$r"
p403 "F08: back to the Kobo-off save" "$(val "$r" EXACT_FINGERPRINT)" "$fpOff"
r=$(hook --es test_p403 state); echo "$r"
p403 "F08: Kobo off again" "$(val "$r" KOBO_ON)" "false"
timeout 60 adb shell am start -W -n $ACT --es open_route settings/home > /dev/null; sleep 4
# The switch's state is checked through the hook above (KOBO_ON, ARCHIVED_NOW, KOBO_LIVE). The screen itself is only
# opened for the crash check: earlier steps can leave a completion recap on top of it (seen in the P4-03 run), so a text
# check on this screen would be flaky (D32: replaced by the reliable hook check). The owner checks it on the phone.
adb shell input keyevent KEYCODE_BACK; sleep 1
timeout 60 adb shell am start -W -n $ACT --es open_route settings/home > /dev/null; sleep 4
dump_ui p403-settings > /dev/null
timeout 60 adb shell am start -W -n $ACT --es open_route library > /dev/null; sleep 3
check p403
echo "P4-03 device checks failed: $p403_fail"
crashes=$((crashes + p403_fail))

fi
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
timeout 60 adb shell am start -W -n $ACT --es open_route settings/apps > /dev/null; sleep 4
dump_ui p404-apps > /dev/null
p404 "D111: Connected apps shows the overview" "$(grep -c 'text="Overview"' smoke/p404-apps-ui.xml)" "1"
r=$(hook --es test_plus_one 1); echo "$r"
p404 "core: +1 after the P4-04 checks" "$(val "$r" PLUS)" "ok"
check p404
echo "P4-04 device checks failed: $p404_fail"
crashes=$((crashes + p404_fail))

fi
if smoke_want "P4-05"; then
step "P4-05 release tracking reliability"
# 8m. P4-05 (D118-D123): synthetic provider sequences through the real release checker and the phone-only releases.json
#     (Hobbies Test hook, fake answers, no network): high-water marks, a game announced once, queued releases you already
#     watched dropped before the digest, off -> on starts clean, game date scope, a different save restored through the
#     real restore (its release memory dropped) and the real save restored again. Then the core +1 and the Releases screen.
p405_fail=0
r=$(hook --es test_p405 run); echo "$r"
p405 "no error in the P4-05 scenario" "$(val "$r" ERROR)" ""
p405 "releases.json is version 3 (P4-05 closeout)" "$(val "$r" FILE_VERSION)" "3"
p405 "D118: first answer is a silent baseline" "$(val "$r" HW_BASELINE_QUEUED)" "0"
p405 "D118: a lower count queues nothing" "$(val "$r" HW_LOWER_QUEUED)" "0"
p405 "D118: the high-water mark stays at 10" "$(val "$r" HW_HIGH_KEPT)" "10"
p405 "D118: back to 10 queues nothing" "$(val "$r" HW_BACK_QUEUED)" "0"
p405 "D118: a real rise to 11 queues one" "$(val "$r" HW_RISE_QUEUED)" "1"
p405 "D118: only episode 11" "$(val "$r" HW_IDS)" "anilist:9101:ep:11"
p405 "D118: game out queues one" "$(val "$r" GAME_OUT_QUEUED)" "1"
p405 "digest lists anime and game" "$(val "$r" DIGEST_LINES)" "2"
p405 "D118: game not out again queues nothing" "$(val "$r" GAME_NOT_OUT_QUEUED)" "0"
p405 "D118: game out again is never announced twice" "$(val "$r" GAME_AGAIN_QUEUED)" "0"
p405 "D118: no repeat even without the announced-ids list" "$(val "$r" HW_NO_LIST_REPEAT_QUEUED)" "0"
p405 "D119: two new episodes queued" "$(val "$r" CONSUME_QUEUED)" "1"
p405 "D119: one watched: the line names only what's left" "$(val "$r" CONSUME_PARTIAL_LINE)" "Episode 13 is out"
p405 "D119: all watched: dropped before the digest" "$(val "$r" CONSUMED_DROPPED)" "true"
p405 "D119: dropped release is remembered" "$(val "$r" CONSUMED_REMEMBERED)" "true"
p405 "D119: no digest for it" "$(val "$r" CONSUMED_NO_DIGEST)" "true"
p405 "D119: the next check doesn't bring it back" "$(val "$r" CONSUMED_RECHECK_QUEUED)" "0"
p405 "D120: something was queued before switching off" "$(val "$r" OFF_BEFORE_PENDING)" "1"
p405 "D120: nothing checked while off" "$(val "$r" OFF_CHECKED)" "0"
p405 "D120: while off the queue waits (nothing is posted)" "$(val "$r" OFF_QUEUE_KEPT)" "1"
p405 "D120: switching on clears the old queue" "$(val "$r" REENABLE_QUEUE_EMPTY)" "true"
p405 "D120: every title rebaselines" "$(val "$r" REENABLE_REBASE)" "true"
p405 "D120 (review B-F1): an answer without a count first queues nothing" "$(val "$r" REENABLE_INCOMPLETE_QUEUED)" "0"
p405 "D120 (review B-F1): and keeps the fresh start" "$(val "$r" REENABLE_STILL_REBASE)" "true"
p405 "D120: what came out while off is not announced" "$(val "$r" REENABLE_QUEUED)" "0"
p405 "D120: the next real release is announced" "$(val "$r" REENABLE_NEXT_QUEUED)" "1"
p405 "D121: Steam date scope" "$(val "$r" SCOPE_STEAM)" "Date from the Steam store (US store)"
p405 "D121: RAWG date scope (region unknown)" "$(val "$r" SCOPE_RAWG)" "Date from RAWG: earliest date on any platform, region unknown"
p405 "D123: a release was queued before the restore" "$(val "$r" BEFORE_RESTORE_PENDING_ANIME)" "1"
p405 "core: backup" "$(val "$r" BACKUP)" "ok"
p405 "D123: different save restored" "$(val "$r" OTHER_SAVE_RESTORE)" "Restored"
p405 "D123: its title's release memory dropped" "$(val "$r" OTHER_SAVE_MEMORY_DROPPED)" "true"
p405 "D123: its queued release dropped" "$(val "$r" OTHER_SAVE_QUEUE_DROPPED)" "true"
p405 "D123: the matching title keeps its memory" "$(val "$r" SAME_TITLE_KEPT)" "true"
p405 "D123: the other save's title starts with a silent baseline" "$(val "$r" OTHER_SAVE_BASELINE_QUEUED)" "0"
p405 "core: the real save restored again" "$(val "$r" BACK_RESTORE)" "Restored"
p405 "core: the real title is back" "$(val "$r" BACK_TITLE)" "true"
p405 "review N1: nothing changes or posts while a restore holds the guard" "$(val "$r" GUARD_NO_POST)" "true"
p405 "caught-up title never moved or finished" "$(val "$r" CAUGHT_UP_UNCHANGED)" "true"
p405 "no log was written for a release" "$(val "$r" NO_LOGS)" "true"
p405 "one current pick per moment" "$(val "$r" ONE_PICK_PER_MOMENT)" "true"
p405 "queued ids are unique" "$(val "$r" PENDING_IDS_STABLE)" "true"
p405 "releases.json saved as version 3" "$(val "$r" FILE_VERSION_SAVED)" "true"
# P4-05 closeout (external review 8.2): the corrections on the device, through the real checker, store and restore.
r=$(hook --es test_p405 closeout); echo "$r"
p405 "closeout: no error" "$(val "$r" ERROR)" ""
p405 "closeout 3: TVmaze recounts season 1: S2 E2 and S2 E3 each once" "$(val "$r" TV_QUEUED)" "0,1,0,1"
p405 "closeout 3: series releases are season + episode" "$(val "$r" TV_IDS)" "tvmaze:9102:s2e2,tvmaze:9102:s2e3"
p405 "closeout 4: Steam release_date {} queues nothing" "$(val "$r" STEAM_EMPTY_QUEUED)" "0"
p405 "closeout 4: and is unknown, not out (baseline kept)" "$(val "$r" STEAM_EMPTY_UNKNOWN)" "true"
p405 "closeout 4: the real release then alerts once" "$(val "$r" STEAM_OUT_QUEUED)" "1"
p405 "closeout 5: leaving the list rebaselines at once (library observer)" "$(val "$r" AWAY_REBASE)" "true"
p405 "closeout 5: back on the list: what came out meanwhile is silent" "$(val "$r" AWAY_RETURN_QUEUED)" "0"
p405 "closeout 5: the next new episode alerts" "$(val "$r" AWAY_NEXT_QUEUED)" "1"
p405 "closeout 5: only episode 13" "$(val "$r" AWAY_IDS)" "anilist:9105:ep:13"
p405 "closeout 1: core backup" "$(val "$r" BACKUP)" "ok"
p405 "closeout 1: a check was waiting for its provider answer" "$(val "$r" CHECK_HELD)" "true"
p405 "closeout 1: another save restored meanwhile" "$(val "$r" OTHER_SAVE_RESTORE)" "Restored"
p405 "closeout 1: the held check finished" "$(val "$r" HELD_CHECK_FINISHED)" "true"
p405 "closeout 1: the restored save's link survived" "$(val "$r" B_LINK_KEPT)" "true"
p405 "closeout 1: the restored save's switch survived" "$(val "$r" B_SWITCH_KEPT)" "true"
p405 "closeout 1: the restored save's queue survived" "$(val "$r" B_QUEUE_KEPT)" "true"
p405 "closeout 1: the stale check changed nothing" "$(val "$r" B_UNCHANGED_BY_STALE_CHECK)" "true"
p405 "closeout 1: the digest still announces the game" "$(val "$r" B_DIGEST_GAME)" "true"
p405 "round 2: unlink for save A's title is refused" "$(val "$r" A_UNLINK_REFUSED)" "true"
p405 "round 2: switch for save A's title is refused" "$(val "$r" A_SWITCH_REFUSED)" "true"
p405 "round 2: snooze for save A's title is refused" "$(val "$r" A_SNOOZE_REFUSED)" "true"
p405 "round 2: save A's notification Snooze is refused" "$(val "$r" A_NOTIFICATION_SNOOZE_REFUSED)" "true"
p405 "round 2: save B's link, snooze, switch and queue kept" "$(val "$r" B_KEPT_AFTER_A_ACTIONS)" "true"
p405 "round 2: save B's own snooze works" "$(val "$r" B_OWN_SNOOZE_WORKS)" "true"
p405 "closeout: the real save restored again" "$(val "$r" BACK_RESTORE)" "Restored"
p405 "closeout: the real title is back" "$(val "$r" BACK_TITLE)" "true"
p405 "round 2: the series' first answer is a silent baseline" "$(val "$r" FAST_BASELINE_QUEUED)" "0"
p405 "round 2: a leave and return read at once is already marked away (hook or observer; unit tests prove the hook)" "$(val "$r" FAST_AWAY_REBASE)" "true"
p405 "round 2: the episode out while it was away stays silent" "$(val "$r" FAST_AWAY_SILENT)" "0"
p405 "round 2: the next new episode alerts" "$(val "$r" FAST_AWAY_NEXT_QUEUED)" "1"
p405 "closeout: no log was written for a release" "$(val "$r" NO_LOGS)" "true"
p405 "closeout: one current pick per moment" "$(val "$r" ONE_PICK_PER_MOMENT)" "true"
p405 "closeout: releases.json saved as version 3" "$(val "$r" FILE_VERSION_SAVED)" "true"
r=$(hook --es test_plus_one 1); echo "$r"
p405 "core: +1 after the P4-05 checks" "$(val "$r" PLUS)" "ok"
timeout 60 adb shell am start -W -n $ACT --es open_route releases > /dev/null; sleep 4
dump_ui p405-releases > /dev/null
p405 "D121: the Releases screen shows the game's date scope" "$(grep -c 'Date from the Steam store' smoke/p405-releases-ui.xml | awk '{print ($1>0)?"yes":"no"}')" "yes"
check p405
echo "P4-05 device checks failed: $p405_fail"
crashes=$((crashes + p405_fail))

fi
if smoke_want "P4-07"; then
step "P4-07 reward ledger"
# P4-07 (D139-D143): every reward and spend is an entry, the books balance after a +1, shop spends, a backup (current format)
# and its exact restore; the ledger never goes to the cloud; Settings > Backup shows the one-line summary.
p407_fail=0
r=$(hook --es test_p407 run); [ -z "$r" ] && { sleep 10; r=$(hook --es test_p407 state); }; echo "$r"
p407 "ledger on at start" "$(val "$r" START_VERSION)" "1"
p407 "books balance at start" "$(val "$r" START_BOOKS)" "true"
p407 "a +1 was logged" "$(val "$r" PLUS_DONE)" "true"
p407 "the +1s paid at least one reward" "$( [ "$(val "$r" PLUS_NEW_CLAIMS)" -ge 1 ] 2>/dev/null && echo yes || echo no)" "yes"
p407 "every reward of the +1s has an entry" "$(val "$r" PLUS_NEW_CLAIMS_HAVE_ENTRIES)" "true"
p407 "books balance after the +1s" "$(val "$r" PLUS_BOOKS)" "true"
p407 "test gold is a booked entry" "$(val "$r" TEST_GOLD_BOOKS)" "true"
p407 "a freeze was bought" "$(val "$r" FREEZE)" "true"
p407 "the bought freeze is a spend entry" "$(val "$r" FREEZE_ENTRY)" "true"
p407 "a pack was opened" "$(val "$r" PACK)" "true"
p407 "the opened pack is a spend entry" "$(val "$r" PACK_ENTRY)" "true"
p407 "books balance after the shop" "$(val "$r" SHOP_BOOKS)" "true"
p407 "backup made" "$(val "$r" BACKUP)" "true"
p407 "backup is the current format ($BACKUP_FORMAT_NOW, BackupFormat.CURRENT)" "$(val "$r" BACKUP_FORMAT)" "$BACKUP_FORMAT_NOW"
p407 "backup carries the same ledger" "$(val "$r" BACKUP_LEDGER_EQUAL)" "true"
p407 "restore done" "$(val "$r" RESTORE)" "Restored"
p407 "restore brings the ledger back exactly" "$(val "$r" RESTORE_LEDGER_EQUAL)" "true"
p407 "the checkpoint survives the restore" "$(val "$r" AFTER_RESTORE_CP_KEPT)" "true"
p407 "books balance after the restore" "$(val "$r" AFTER_RESTORE_BOOKS)" "true"
p407 "D142 (DEF-20): no old celebration left after the restore" "$(val "$r" AFTER_RESTORE_OLD_CELEBRATIONS)" "0"
p407 "D142 (DEF-20): an old celebration in a restored hero is not handed out" "$(val "$r" D142_OLD_SHOWN)" "false"
p407 "D142 (DEF-20): it is dropped from the queue" "$(val "$r" D142_OLD_LEFT)" "false"
p407 "D142: the restore mark is used up" "$(val "$r" D142_MARK_LEFT)" "false"
# P4-07 closeout (finding 7): every hand-over observed (the screen's too); a celebration earned after it plays once.
p407 "D142 (DEF-20): the old celebration is never handed out (any caller)" "$(val "$r" D142_OLD_DELIVERIES)" "0"
p407 "D142: a celebration earned after the restore is handed out exactly once" "$(val "$r" D142_NEW_DELIVERIES)" "1"
p407 "D142: books balance after it" "$(val "$r" D142_BOOKS)" "true"
p407 "no unexplained change" "$(val "$r" DRIFT)" "0"
p407 "the ledger never goes to the cloud" "$(val "$r" CLOUD_HAS_NO_LEDGER)" "true"
timeout 60 adb shell am start -W -n $ACT --es open_route settings/backup > /dev/null; sleep 4
dump_ui p407-settings > /dev/null
if ! grep -q 'Reward records' smoke/p407-settings-ui.xml; then swipe_down_once 400; sleep 2; dump_ui p407-settings > /dev/null; fi
p407 "Settings > Backup shows the reward records line" "$(grep -c 'Reward records' smoke/p407-settings-ui.xml | awk '{print ($1>0)?"yes":"no"}')" "yes"
check p407
echo "P4-07 device checks failed: $p407_fail"
crashes=$((crashes + p407_fail))

fi
if smoke_want "P4-09b"; then
step "P4-09b the money journal stays off the phone"
# P4-09b (D136-D138): the financial journal lives only in its own database; the app holds no journal code, no
# connection details and no provider key, and no backup ever carries journal records (apr_/fint_/fatt_/frec_ ids).
p409b_fail=0
r=$(hook --es test_backup_now 1); [ -z "$r" ] && { sleep 10; r=$(hook --es test_backup_now 1); }
nb=$(adb shell "run-as $PKG sh -c 'ls files/backups/'" | tr -d '\r' | grep '^hobbies-.*\.json$' | sort | tail -1)
[ -n "$nb" ] && adb exec-out "run-as $PKG cat files/backups/$nb" > smoke/p409b-backup.json
p409b "a fresh backup was made" "$( [ -s smoke/p409b-backup.json ] && echo yes || echo no)" "yes"
p409b "the backup holds no journal ids" "$(grep -cE '"(apr|fint|fatt|frec)_[0-9a-f]{32}"' smoke/p409b-backup.json 2>/dev/null || true)" "0"
p409b "the backup holds no journal or provider fields" "$(grep -ciE 'fin_gateway|neon\.tech|ledger_seq|journal_hash|provider_key' smoke/p409b-backup.json 2>/dev/null || true)" "0"
apk=$(adb shell pm path $PKG | tr -d '\r' | head -1 | cut -d: -f2)
[ -n "$apk" ] && adb pull "$apk" smoke/p409b-installed.apk > /dev/null 2>&1
p409b "the installed app could be read" "$( [ -s smoke/p409b-installed.apk ] && echo yes || echo no)" "yes"
p409b "the app contains no journal functions or connection details" "$(unzip -p smoke/p409b-installed.apk 'classes*.dex' 2>/dev/null | grep -caE 'fin\.reserve|fin\.mark_sending|neon\.tech|FIN_GATEWAY_PASSWORD' || true)" "0"
rm -f smoke/p409b-installed.apk
check p409b
echo "P4-09b device checks failed: $p409b_fail"
crashes=$((crashes + p409b_fail))

fi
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
  w=$(srv "wire?min=2" POST); echo "$w"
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
if smoke_want "B05a"; then
step "B05a secrets and logs"
# 9. B05a (made-up secrets only): a RAWG key saved the old way (in the settings that Google's device backup copies)
#    moves into the secrets store on the next start; error texts, the phone status that is sent online and a new
#    backup never hold a key or token.
b05a_fail=0
r=$(hook --es test_security plant); echo "$r"
b05a "an old-style RAWG key and an error with secrets were planted" "$(val "$r" SECURITY)" "planted"
b05a "the error file on disk holds no key or token" "$(adb shell "run-as $PKG cat files/last_error.txt" | grep -a -c 'KEY123\|TOKEN123')" "0"
adb shell am force-stop $PKG
timeout 60 adb shell am start -W -n $ACT > /dev/null
sleep 8
r=$(hook --es test_security check); echo "$r"
b05a "the RAWG key left the backed-up settings" "$(val "$r" LEGACY_RAWG)" "gone"
b05a "the RAWG key is kept in the secrets store" "$(val "$r" SECRET_RAWG)" "kept"
b05a "the settings file on disk holds no RAWG key" "$(adb shell "run-as $PKG cat files/datastore/settings.preferences_pb" | grep -a -c 'KEY123')" "0"
b05a "error text shown and sent: keys and tokens hidden" "$(val "$r" LAST_ERROR)" "clean"
b05a "phone status sent online: no secrets" "$(val "$r" STATUS)" "clean"
b05a "a new backup: no secrets" "$(val "$r" BACKUP)" "clean"
check b05a
echo "B05a device checks failed: $b05a_fail"
crashes=$((crashes + b05a_fail))

fi
if smoke_want "B12-B14"; then
step "B12-B14 look, Home and Continue bar"
# 10. B12–B14 (synthetic save): the look is saved, kept after a restart, sent to the online profile (prefs.ui), travels in
#     a backup and restores exactly; the chosen start tab opens first; every card density keeps the +1 button.
b12_fail=0
r=$(hook --es test_ui get); echo "$r"
b12 "the default look is stored as {}" "$(val "$r" UI)" "{}"
LOOK='{"density":"COMPACT","textSize":"LARGER","covers":false,"motion":"REDUCED","holo":"SOFT","accent":"ROSE","startTab":"HERO"}'
r=$(hook --es test_ui set:density=COMPACT,textSize=LARGER,covers=false,motion=REDUCED,holo=SOFT,accent=ROSE,startTab=HERO); echo "$r"
b12 "the look is saved" "$(val "$r" UI)" "$LOOK"
b12 "the look goes to the online profile (read back from its ui.* fields)" "$(val "$r" UI_SYNC)" "$LOOK"
b12 "closeout: one settings field per choice (17 since P4-03), no nested ui object" "$(val "$r" UI_SYNC_FIELDS)" "17"
adb shell am force-stop $PKG
timeout 60 adb shell am start -W -n $ACT > /dev/null
sleep 8
r=$(hook --es test_ui get)
b12 "the look is kept after a restart" "$(val "$r" UI)" "$LOOK"
dump_ui b12-start-tab
# The Hero tab's node(s), printed for the log (Compose may put the label and the selected state on different nodes).
grep -o '<node[^>]*"Hero"[^>]*>' smoke/b12-start-tab-ui.xml | head -3
# Opened on Hero = Home's "What now?" button is not on screen while the tab bar is.
started_on_hero=no
grep -q 'What now?' smoke/b12-start-tab-ui.xml || { grep -q '"Library' smoke/b12-start-tab-ui.xml && started_on_hero=yes; }
b12 "the app opens on the chosen start tab (Hero)" "$started_on_hero" "yes"
adb exec-out screencap -p > smoke/b12-start-hero.png
r=$(hook --es test_backup_now 1); echo "$r"
b12 "a backup with the look" "$(val "$r" BACKUP)" "ok"
daily=$(adb shell "run-as $PKG sh -c 'ls files/backups/'" | tr -d '\r' | grep '^hobbies-.*\.json$' | sort | tail -1)
adb shell "run-as $PKG sh -c 'cp files/backups/$daily files/b12.json'"
b12 "the backup file holds extras.ui" "$(adb shell "run-as $PKG cat files/b12.json" | grep -c '"density": "COMPACT"')" "1"
r=$(hook --es test_ui set:); echo "$r"
b12 "back to the default look" "$(val "$r" UI)" "{}"
r=$(hook --es test_restore_file b12.json); echo "$r"
b12 "restore the backup" "$(val "$r" RESTORE)" "Restored"
r=$(hook --es test_ui get)
b12 "the restore brings the look back exactly" "$(val "$r" UI)" "$LOOK"
r=$(hook --es test_plus_one 1); echo "$r"
b12 "core: +1 after the restore" "$(val "$r" PLUS)" "ok"
for d in COMPACT NORMAL LARGE; do
  hook --es test_ui set:density=$d > /dev/null
  n=$(plus_on_home b12-home-$d)
  [ "${n:-0}" -ge 1 ] && b12 "$d cards keep the +1 button on Home" "yes" "yes" || b12 "$d cards keep the +1 button on Home" "none found" "yes"
  adb exec-out screencap -p > smoke/b12-home-$d.png
done
hook --es test_ui set:density=COMPACT,textSize=LARGEST > /dev/null
n=$(plus_on_home b12-home-largest)
[ "${n:-0}" -ge 1 ] && b12 "largest text: +1 still on Home" "yes" "yes" || b12 "largest text: +1 still on Home" "none found" "yes"
timeout 60 adb shell am start -W -n $ACT --es open_route settings/appearance > /dev/null
sleep 5
dump_ui b12-appearance > /dev/null
b12 "Settings › Appearance opens with its live preview" "$(grep -c 'text="Live preview"' smoke/b12-appearance-ui.xml)" "1"
# B13: your own Home order and a hidden moment are saved, synced, kept in a backup and restored exactly; Home shows
#      the "hidden" line (titles stay in Library); Settings › Home & moments opens.
ORDER='{"homeOrder":"PINNED","momentOrder":["BEDTIME","CAR","QUICK","KOBO","DECK","BIG_SCREEN"],"hidden":["DECK"]}'
# (Single quotes inside, so the phone's shell passes the | through instead of reading it as a pipe.)
r=$(hook --es test_ui "'set:homeOrder=PINNED,momentOrder=BEDTIME|CAR|QUICK|KOBO|DECK|BIG_SCREEN,hidden=DECK'"); echo "$r"
b12 "B13: your order and a hidden moment are saved" "$(val "$r" UI)" "$ORDER"
b12 "B13: they go to the online profile (ui.* fields)" "$(val "$r" UI_SYNC)" "$ORDER"
n=$(plus_on_home b13-home-hidden)
# The "hidden" line is at the end of Home: scroll to its "Change" link first.
scroll_to "Change" > /dev/null
dump_ui b13-home-hidden-end > /dev/null
b12 "B13: Home says one moment is hidden" "$(grep -c '1 hidden: [^"]*Their titles stay in Library.' smoke/b13-home-hidden-end-ui.xml)" "1"
[ "${n:-0}" -ge 1 ] && b12 "B13: +1 still on Home with your order" "yes" "yes" || b12 "B13: +1 still on Home with your order" "none found" "yes"
adb exec-out screencap -p > smoke/b13-home-order.png
r=$(hook --es test_backup_now 1); echo "$r"
b12 "B13: a backup with the order" "$(val "$r" BACKUP)" "ok"
daily=$(adb shell "run-as $PKG sh -c 'ls files/backups/'" | tr -d '\r' | grep '^hobbies-.*\.json$' | sort | tail -1)
adb shell "run-as $PKG sh -c 'cp files/backups/$daily files/b13.json'"
hook --es test_ui set: > /dev/null
r=$(hook --es test_restore_file b13.json); echo "$r"
b12 "B13: restore the backup" "$(val "$r" RESTORE)" "Restored"
r=$(hook --es test_ui get)
b12 "B13: the restore brings the order and hidden moment back" "$(val "$r" UI)" "$ORDER"
timeout 60 adb shell am start -W -n $ACT --es open_route settings/home > /dev/null
sleep 5
dump_ui b13-home-settings > /dev/null
b12 "B13: Settings › Home & moments opens" "$(grep -c 'text="Order on Home"' smoke/b13-home-settings-ui.xml)" "1"
# B14: the Continue bar has its own space above the tabs; per-screen switches, Hide for today and one line work; on
#      Home it steps aside while the top card is the same moment; its choices never reach sync or a backup.
hook --es test_ui set: > /dev/null
r=$(hook --es test_bar get); echo "$r"
b12 "B14: default bar choices are stored as {}" "$(val "$r" BAR)" "{}"
b12 "B14: bar choices are not sent to the online profile" "$(val "$r" BAR_SYNCED)" "false"
b12 "B14: the bar shows on Hero" "$(bar_on hero b14-hero)" "1"
adb exec-out screencap -p > smoke/b14-hero-bar.png
# At the top of Home the bar steps aside only when the top card is mostly on screen (depends on the emulator's screen
# size), so that rule is covered by ContinueBarRulesTest; here it is printed for the report.
echo "B14 info: Continue bars at the top of Home: $(bar_on home b14-home-top)"
W=$(adb shell wm size | grep -o '[0-9]*x[0-9]*' | tail -1 | cut -dx -f1); H=$(adb shell wm size | grep -o '[0-9]*x[0-9]*' | tail -1 | cut -dx -f2)
[ -z "$W" ] && { W=320; H=640; }
for i in 1 2 3 4 5 6; do adb shell input swipe $((W / 2)) $((H * 3 / 4)) $((W / 2)) $((H / 4)) 300; sleep 1; done; sleep 2
dump_ui b14-home-scrolled > /dev/null
b12 "B14: after scrolling down Home, the bar comes back" "$(grep -c 'content-desc="Continue bar options"' smoke/b14-home-scrolled-ui.xml)" "1"
adb exec-out screencap -p > smoke/b14-home-scrolled.png
hook --es test_bar set:onHero=false > /dev/null
b12 "B14: switched off on Hero" "$(bar_on hero b14-hero-off)" "0"
r=$(hook --es test_bar set:hiddenOn=today); echo "$r"
b12 "B14: Hide for today hides it" "$(bar_on hero b14-hero-hidden)" "0"
b12 "B14: Hide for today is not sent to the online profile" "$(val "$r" BAR_SYNCED)" "false"
hook --es test_bar set:small=true > /dev/null
b12 "B14: one-line bar on Hero" "$(bar_on hero b14-hero-small)" "1"
adb exec-out screencap -p > smoke/b14-hero-small.png
hook --es test_ui set:textSize=LARGEST > /dev/null
hook --es test_bar set: > /dev/null
b12 "B14: largest text still shows the bar (one line)" "$(bar_on hero b14-hero-largest)" "1"
hook --es test_ui set: > /dev/null
timeout 60 adb shell am start -W -n $ACT --es open_route settings/home > /dev/null; sleep 5
scroll_to "Continue bar" > /dev/null 2>&1
dump_ui b14-settings > /dev/null
b12 "B14: Settings › Home & moments has the Continue bar switches" "$(grep -c 'text="On Hero"' smoke/b14-settings-ui.xml)" "1"
hook --es test_ui set: > /dev/null
check b12
echo "B12-B14 device checks failed: $b12_fail"
crashes=$((crashes + b12_fail))

fi
if smoke_want "B15-B16"; then
step "B15-B16 Hero navigation and motion"
# 11. B15: the Hero parts are tiles with their counts (no clipped sideways row), deep links open a part, Back returns
#     to the overview first, the break is one tap away, and at the largest text every tile stays inside the screen.
#     B16: screens change with Motion Full (animations switched on for this part), Motion Off and Remove animations
#     without a crash, and the core +1 still works. (Sound, buzz, weapon flight and house crossfade: owner phone test.)
b15_fail=0
W=$(adb shell wm size | grep -o '[0-9]*x[0-9]*' | tail -1 | cut -dx -f1); H=$(adb shell wm size | grep -o '[0-9]*x[0-9]*' | tail -1 | cut -dx -f2)
[ -z "$W" ] && { W=320; H=640; }
hook --es test_ui set: > /dev/null
r=$(hook --es test_ui get); PAUSED_BEFORE=$(val "$r" PAUSED); echo "B15 info: break state before: $PAUSED_BEFORE"
timeout 60 adb shell am start -W -n $ACT --es open_route hero > /dev/null; sleep 6
# The painted hero card fills a small emulator screen: one slow swipe brings the tiles into view.
adb shell input swipe $((W / 2)) $((H * 70 / 100)) $((W / 2)) $((H * 30 / 100)) 1200; sleep 2
dump_ui b15-hero > /dev/null
b15 "B15: all six Hero parts are tiles on screen" "$(tiles_found b15-hero)" "6"
b15 "B15: the tiles stay inside the screen" "$(tiles_inside b15-hero)" "yes"
b15 "B15: the sticker book tile shows its count" "$(grep -c 'content-desc="Sticker book, [0-9]* of [0-9]*' smoke/b15-hero-ui.xml)" "1"
b15 "B15: the overview is open first" "$(grep -c 'content-desc="Overview, Stats &amp; titles, showing"' smoke/b15-hero-ui.xml)" "1"
adb exec-out screencap -p > smoke/b15-hero.png
timeout 60 adb shell am start -W -n $ACT --es open_route hero/stickers > /dev/null; sleep 6
dump_ui b15-stickers > /dev/null
# The deep link scrolls to the part, so the sticker book's own heading is on screen.
b15 "B15: hero/stickers opens the card book (P5-12)" "$(grep -c 'text="Card book: [0-9]* of [0-9]*"' smoke/b15-stickers-ui.xml)" "1"
adb shell input keyevent BACK; sleep 3
dump_ui b15-back > /dev/null
b15 "B15: Back returns to the Hero overview first (still on Hero)" "$(grep -c 'content-desc="Overview, Stats &amp; titles, showing"' smoke/b15-back-ui.xml)" "1"
timeout 60 adb shell am start -W -n $ACT --es open_route hero > /dev/null; sleep 5
# The break link sits right under the tiles: swipe slowly until it is on screen (no fling past it).
link=""
for attempt in 1 2 3 4; do
  [ $attempt -gt 1 ] && { adb shell input swipe $((W / 2)) $((H * 65 / 100)) $((W / 2)) $((H * 40 / 100)) 1500; sleep 2; }
  dump_ui b15-break-link > /dev/null
  link=$(grep -o 'text="[^"]*Break &amp; streak freezes"[^>]*bounds="[^"]*"' smoke/b15-break-link-ui.xml | head -1 | grep -o 'bounds="[^"]*"' | grep -o '[0-9]\+' | tr '\n' ' ')
  [ -n "$link" ] && break
done
echo "B15 info: break link bounds: ${link:-not found}"
if [ -n "$link" ]; then set -- $link; adb shell input tap $(( ($1 + $3) / 2 )) $(( ($2 + $4) / 2 )); sleep 3; fi
dump_ui b15-break-dialog > /dev/null
b15 "B15: the break is one tap away (its dialog opens)" "$(grep -c 'text="Take a break"' smoke/b15-break-dialog-ui.xml)" "1"
adb exec-out screencap -p > smoke/b15-break-dialog.png
adb shell input keyevent BACK; sleep 2
r=$(hook --es test_ui get)
b15 "B15: closing the dialog changes no look" "$(val "$r" UI)" "{}"
b15 "B15: closing the dialog leaves the break (pause) state unchanged" "$(val "$r" PAUSED)" "$PAUSED_BEFORE"
b15 "B15: the break state was read" "$( [ -n "$PAUSED_BEFORE" ] && echo yes || echo no)" "yes"
hook --es test_ui set:textSize=LARGEST > /dev/null
adb shell am force-stop $PKG
timeout 60 adb shell am start -W -n $ACT --es open_route hero > /dev/null; sleep 7
# Review fix: all six tiles must be found (one tile per row at this size, so they may need a few slow swipes; each
# dump adds the tiles it sees) and every tile must end inside the screen width. Zero tiles can never pass.
seen=""; inside=yes
for attempt in 1 2 3 4 5; do
  adb shell input swipe $((W / 2)) $((H * 70 / 100)) $((W / 2)) $((H * 40 / 100)) 1500; sleep 2
  dump_ui b15-hero-largest > /dev/null
  for t in "Overview" "Bosses" "Quests" "Sticker book" "Skills" "Shop"; do
    grep -q "content-desc=\"$t, " smoke/b15-hero-largest-ui.xml && case "|$seen|" in *"|$t|"*) ;; *) seen="$seen|$t";; esac
  done
  [ "$(tiles_inside b15-hero-largest)" = no ] && inside=no
  [ "$(echo "$seen" | tr '|' '\n' | grep -c .)" -ge 6 ] && break
done
n_seen=$(echo "$seen" | tr '|' '\n' | grep -c .)
echo "B15 info: tiles seen at the largest text: $seen"
b15 "B15: largest text: all six tiles reachable" "$n_seen" "6"
b15 "B15: largest text: every tile stays inside the screen" "$inside" "yes"
adb exec-out screencap -p > smoke/b15-hero-largest.png
hook --es test_ui set: > /dev/null
# B16: Motion Full needs Android's animations on (the emulator starts with them off).
for k in animator_duration_scale transition_animation_scale window_animation_scale; do adb shell settings put global $k 1; done
adb shell am force-stop $PKG
# Tab and detail screen changes (hero, a Hero part, Week, a Settings page) and Back, with full motion.
for route in hero hero/stickers week settings/appearance hero; do
  timeout 60 adb shell am start -W -n $ACT --es open_route $route > /dev/null; sleep 3
done
adb shell input keyevent BACK; sleep 1; adb shell input keyevent BACK; sleep 1
check b16-full
timeout 60 adb shell am start -W -n $ACT --es open_route settings/appearance > /dev/null; sleep 4
scroll_to "Celebration sound" > /dev/null 2>&1
dump_ui b16-sound > /dev/null
b15 "B16: Settings › Appearance has the Celebration sound switch" "$(grep -c 'text="Celebration sound"' smoke/b16-sound-ui.xml)" "1"
scroll_to "Celebration buzz" > /dev/null 2>&1
dump_ui b16-buzz > /dev/null
b15 "B16: Settings › Appearance has the Celebration buzz switch" "$(grep -c 'text="Celebration buzz"' smoke/b16-buzz-ui.xml)" "1"
r=$(hook --es test_plus_one 1)
b15 "B16 core: +1 with animations on" "$(val "$r" PLUS)" "ok"
hook --es test_ui set:motion=OFF > /dev/null
for route in hero hero/stickers week settings/appearance; do timeout 60 adb shell am start -W -n $ACT --es open_route $route > /dev/null; sleep 3; done
check b16-motion-off
for k in animator_duration_scale transition_animation_scale window_animation_scale; do adb shell settings put global $k 0; done
hook --es test_ui set: > /dev/null
for route in hero hero/stickers week; do timeout 60 adb shell am start -W -n $ACT --es open_route $route > /dev/null; sleep 3; done
r=$(hook --es test_plus_one 1)
b15 "B16 core: +1 with Remove animations" "$(val "$r" PLUS)" "ok"
check b16-remove-animations
check b15
echo "B15-B16 device checks failed: $b15_fail"
crashes=$((crashes + b15_fail))

fi
if smoke_want "P4-02"; then
step "P4-02 direct legacy migration and harness summary"
# P4-02 (AM-06 check 1, AM-07): a SYNTHETIC Room v2 database (the production schema 1.0.77, built from the exported
# app/schemas/.../2.json) is opened by Room with the app's real migrations 2->3->...->7 in a separate file; every row and
# column is compared, the new columns are empty, every log keeps its title id, Room's own v7 schema check passes, a
# second open changes nothing, and the app's own save is untouched.
p402_fail=0
push_file test-fixtures/p4-02/room-v2-legacy.json room-v2-legacy.json
r=$(hook --es test_legacy_room room-v2-legacy.json); echo "$r"
p402 "Room v2 database built from the exported production schema" "$(val "$r" LEGACY_V2_BUILT)" "true"
p402 "Room migrated it directly to version 7" "$(val "$r" LEGACY_VERSION)" "7"
p402 "Room's own v7 schema check passed" "$(val "$r" LEGACY_SCHEMA_VALID)" "true"
p402 "every title and log, every column, exactly (new columns empty)" "$(val "$r" LEGACY_ROWS_EXACT)" "true"
p402 "rows compared (12 titles + 40 logs)" "$(val "$r" LEGACY_ROWS_CHECKED)" "52"
p402 "every log keeps its title id (also the orphan log)" "$(val "$r" LEGACY_LINKS_KEPT)" "true"
p402 "new tables (operations, outbox) start empty" "$(val "$r" LEGACY_NEW_TABLES_EMPTY)" "true"
p402 "the app's own DAOs read every title" "$(val "$r" LEGACY_DAO_ITEMS)" "12"
p402 "the app's own DAOs read every log" "$(val "$r" LEGACY_DAO_LOGS)" "40"
p402 "a second open changes nothing" "$(val "$r" LEGACY_REOPEN_SAME)" "true"
p402 "the test database file is removed" "$(val "$r" LEGACY_CLEANED)" "true"
p402 "the app's own save is untouched" "$(val "$r" APP_SAVE_UNTOUCHED)" "true"
r=$(hook --es test_legacy_room ../databases/hobbies.db); echo "$r"
p402 "the legacy hook refuses paths" "$(val "$r" LEGACY)" "Refused: not a plain file name"
if [ "$SMOKE_MODE" = full ]; then
  p402 "strict exact + settled restore checks ran (B02b, B04a, B19, B20, B20 previous build, B21, B04b)" "$([ "$p402_exact" -ge 7 ] && echo yes || echo "only $p402_exact")" "yes"
else
  echo "NOT CHECKED (targeted run): p402_exact count is $p402_exact; this total is checked only in a full run"
fi
if [ "$SMOKE_MODE" = full ]; then
  p402 "source == backup file checks ran (B02b, B04a, B19, B20, B21, B04b)" "$([ "$p402_source" -ge 6 ] && echo yes || echo "only $p402_source")" "yes"
else
  echo "NOT CHECKED (targeted run): p402_source count is $p402_source; this total is checked only in a full run"
fi
# Closeout F03: a settled check without a fresh capture of the latest restore must fail closed. The first call uses up
# any capture still waiting (a later step may have restored without a settled check); the second has none left.
hook --es test_restore_settled 1 > /dev/null
r=$(hook --es test_restore_settled 1); echo "$r"
p402 "a settled check without a fresh capture fails closed" "$(val "$r" SETTLED_OK | cut -d: -f1)" "false"
if [ -n "${p402_prev_backup:-}" ]; then
  p402 "the previous Hobbies Test's own backup restored exactly" "$p402_prev_backup" "true"
else
  echo "NOT RUN: the previous Hobbies Test's own backup (no backup from the previous build)"; p402_fail=$((p402_fail + 1))
fi
r=$(hook --es test_plus_one 1)
p402 "core: +1 after the legacy check" "$(val "$r" PLUS)" "ok"
echo "P4-02 SUMMARY: exact restore checks $p402_exact, source==backup checks $p402_source, legacy Room v2->v7 $( [ "$(val "$r" PLUS)" = ok ] && echo run), failed $p402_fail"
echo "P4-02 device checks failed: $p402_fail"
crashes=$((crashes + p402_fail))

fi
if smoke_want "P4-10m"; then
step "P4-10m free motion test: the living Hero scene (D146)"
# D146: the Hero screen's painted scene, alive (breathing hero, camera drift, light, fireflies or dust), Hobbies Test only,
# in memory only. Checks: it draws new frames while shown, the looks and skies can be picked, Motion Off gives one still
# frame, +1 still works, no crash. Short screen recordings are kept for the owner's demo (smoke/p410m-*.mp4).
p410m_fail=0
p410m() { if [ "$2" = "$3" ]; then echo "P4-10m ok: $1"; else echo "P4-10m FAILED: $1 (got '$2', expected '$3')"; p410m_fail=$((p410m_fail + 1)); fi; }
hero_route() { timeout 60 adb shell am start -W -n $ACT --es open_route hero > /dev/null; sleep "${1:-5}"; }
# "<build>:<frames>": frames are counted per picture, so both readings must come from the same build of the picture.
frames_now() { local x; x=$(hook --es test_scene get); echo "$(val "$x" BUILD):$(val "$x" FRAMES)"; }
frames_moved() { # $1 $2 = two readings; "yes" when the same picture drew more than $3 new frames
  [ "${1%%:*}" = "${2%%:*}" ] && [ "${1%%:*}" != 0 ] && [ "${2##*:}" -gt $(( ${1##*:} + $3 )) ] && echo yes || echo "first=$1 second=$2"; }
# The emulator starts with Android's animations off (= a still frame); switch them on and start fresh so the app sees it.
for k in animator_duration_scale transition_animation_scale window_animation_scale; do adb shell settings put global $k 1; done
hook --es test_ui set: > /dev/null
# A targeted run reaches this point without a hero (the restore checks before it leave none): make the Monk, who has
# the painted art, the same way "Begin the adventure" does.
r=$(hook --es test_create_hero MONK); echo "$r" | head -3
adb shell am force-stop $PKG
hero_route 6
r=$(hook --es test_scene get)
p410m "the Hobbies Test opens with the owner's pick (Cinematic, D146)" "$(val "$r" STYLE)" "CINEMATIC"
sleep 3
p410m "at start the Cinematic scene is the one drawn" "$(val "$(hook --es test_scene get)" SHOWN | cut -d: -f2)" "CINEMATIC"
f1=$(frames_now); sleep 4; f2=$(frames_now)
echo "P4-10m info: Cinematic frames $f1 -> $f2"
p410m "the Cinematic picture draws new frames while it is on screen" "$(frames_moved "$f1" "$f2" 10)" "yes"
r=$(hook --es test_scene set:style=GENTLE,sky=dusk); echo "$r"
p410m "the Hobbies Test may show the living scene" "$(val "$r" ALLOWED)" "true"
p410m "the Gentle look is picked" "$(val "$r" STYLE)" "GENTLE"
hero_route 6
# (Frames are counted per picture; staying on the screen keeps the same picture, so no new route in between.)
f1=$(frames_now); sleep 4; f2=$(frames_now)
echo "P4-10m info: frames $f1 -> $f2"
p410m "the same picture draws new frames while it is on screen (Gentle, dusk)" "$(frames_moved "$f1" "$f2" 10)" "yes"
r=$(hook --es test_scene get)
p410m "the dusk scene is the one shown" "$(val "$r" SHOWN | cut -d: -f2-)" "GENTLE:dusk"
echo "$r" | grep -E "^(COMPOSED|BUILD)="
p410m "the scene was built without an error" "$(val "$r" ERROR)" "none"
adb exec-out screencap -p > smoke/p410m-a.png; sleep 1; adb exec-out screencap -p > smoke/p410m-b.png
show_png p410m-a
# (Information only: whole-screen pictures can differ for other reasons; the frame count above is the real check.)
echo "P4-10m info: two screenshots a second apart differ: $([ "$(md5sum < smoke/p410m-a.png)" != "$(md5sum < smoke/p410m-b.png)" ] && echo yes || echo no)"
check p410m-gentle
# Demo recordings: each look at a few skies (8 s each).
# Recorded on a bigger, sharper screen than the small test screen (reset afterwards).
adb shell wm size 720x1440; adb shell wm density 300; sleep 3
# The recordings are also printed into the log (base64, "=====MP4 <name>" … "=====END"), like the PNGs above.
for combo in GENTLE:dusk LIVELY:dusk CINEMATIC:dusk LIVELY:night CINEMATIC:night LIVELY:day CINEMATIC:day LIVELY:dawn CINEMATIC:dawn; do
  name="p410m-$(echo "$combo" | tr 'A-Z:' 'a-z-')"
  hook --es test_scene "set:style=${combo%%:*},sky=${combo##*:}" > /dev/null
  hero_route 5
  r=$(hook --es test_scene get)
  p410m "$combo: this look and sky are built and shown" "$(val "$r" SHOWN | cut -d: -f2-)" "$combo"
  p410m "$combo: built without an error" "$(val "$r" ERROR)" "none"
  adb shell screenrecord --time-limit 7 --bit-rate 2000000 /sdcard/p410m.mp4 > /dev/null 2>&1
  if adb pull /sdcard/p410m.mp4 "smoke/$name.mp4" > /dev/null 2>&1; then
    echo "=====MP4 $name"; base64 -w 4000 "smoke/$name.mp4"; echo "=====END $name"
  else echo "P4-10m info: no recording for $combo"; fi
done
adb shell wm size reset; adb shell wm density reset; sleep 3
check p410m-looks
# Motion Off (Settings) = one still frame with the same light: no new frames while it stays on screen.
hook --es test_ui set:motion=OFF > /dev/null
hero_route 6
f1=$(frames_now); sleep 4; f2=$(frames_now)
echo "P4-10m info: Motion Off frames $f1 -> $f2"
r=$(hook --es test_scene get)
p410m "Motion Off: the picture is still shown" "$(val "$r" SHOWN | cut -d: -f2-)" "CINEMATIC:dawn"
p410m "Motion Off: it was drawn at least once" "$([ "${f1##*:}" -ge 1 ] && echo yes || echo "$f1")" "yes"
p410m "Motion Off: the same picture stays still (no new frames beyond a redraw or two)" "$([ "${f1%%:*}" = "${f2%%:*}" ] && [ "${f2##*:}" -le $(( ${f1##*:} + 3 )) ] && echo yes || echo "first=$f1 second=$f2")" "yes"
hook --es test_ui set: > /dev/null
# Still picture = the old Hero picture, unchanged.
# +1 while the living scene (the chosen Cinematic look) is on screen.
hook --es test_scene set:style=CINEMATIC,sky=now > /dev/null
hero_route 4
r=$(hook --es test_plus_one 1)
p410m "core: +1 with the living scene on screen" "$(val "$r" PLUS)" "ok"
r=$(hook --es test_scene get)
p410m "after the +1 the living scene is still shown" "$(val "$r" SHOWN | cut -d: -f2)" "CINEMATIC"
r=$(hook --es test_scene set:style=STILL,sky=now)
p410m "the Still look is picked" "$(val "$r" STYLE)" "STILL"
hero_route 4
r=$(hook --es test_scene get)
p410m "Still: the living scene is gone (the old picture is shown instead)" "$(val "$r" SHOWN)" "none"
hook --es test_scene set:style=CINEMATIC,sky=now > /dev/null
for k in animator_duration_scale transition_animation_scale window_animation_scale; do adb shell settings put global $k 0; done
check p410m
echo "P4-10m device checks failed: $p410m_fail"
crashes=$((crashes + p410m_fail))

fi
if smoke_want "P5-08p"; then
step "P5-08p companion rig proof: two puppet companions beside the hero (D217), Hobbies Test only"
# Code-drawn pieces on two rig templates (four-legged, bird), moved in code; in memory only (nothing saved, paid or sent).
# Checks: they are drawn while the Hero scene is on screen, every action moves pieces, forms and the evolution clip work,
# Motion Off gives a still pose, +1 still works, no crash. Recordings for the owner's taste card (D222) go into the log.
p508p_fail=0
p508p() { if [ "$2" = "$3" ]; then echo "P5-08p ok: $1"; else echo "P5-08p FAILED: $1 (got '$2', expected '$3')"; p508p_fail=$((p508p_fail + 1)); fi; }
hero_route() { timeout 60 adb shell am start -W -n $ACT --es open_route hero > /dev/null; sleep "${1:-5}"; }
for k in animator_duration_scale transition_animation_scale window_animation_scale; do adb shell settings put global $k 1; done
hook --es test_ui set: > /dev/null
r=$(hook --es test_create_hero MONK); echo "$r" | head -3
hook --es test_scene set:style=CINEMATIC,sky=dusk > /dev/null
r=$(hook --es test_p508p set:on=1,painted=1,action=IDLE,forms=4,form=0)
p508p "the Hobbies Test may show the companions" "$(val "$r" ALLOWED)" "true"
p508p "four forms are set (D222 recommended option)" "$(val "$r" FORMS)" "4"
adb shell am force-stop $PKG
hero_route 7
# P5-08a: the proof is off by default (in memory), so the restart above cleared it; switch it on again.
hook --es test_p508p set:on=1,painted=1,action=IDLE,forms=4,form=0 > /dev/null; sleep 2
a=$(hook --es test_p508p get); sleep 3; b=$(hook --es test_p508p get)
p508p "companions are painted while the Hero scene is shown" "$([ "$(val "$b" FRAMES)" -gt $(( $(val "$a" FRAMES) + 10 )) ] && echo yes || echo "first=$(val "$a" FRAMES) second=$(val "$b" FRAMES)")" "yes"
p508p "the scene itself is built without an error" "$(val "$(hook --es test_scene get)" ERROR)" "none"
reach=$(val "$b" REACH)
p508p "both companions, walk range and final size included, stay inside the picture ($reach)" "$(echo "$reach" | awk -F, '{print (NF == 2 && $1 + 0 >= 0 && $2 + 0 <= 1) ? "yes" : "no"}')" "yes"
# D313 lab part: the painted pieces (Hobbies Test assets) are loaded and drawn; the Code chip switches back.
p508p "the painted pieces are loaded (D313)" "$(val "$b" ART_READY)" "true"
p508p "the companions are drawn with the painted pieces" "$(val "$b" PAINTED_SHOWN)" "true"
hook --es test_p508p set:painted=0 > /dev/null; sleep 1
p508p "Code: back to the code-drawn pieces" "$(val "$(hook --es test_p508p get)" PAINTED_SHOWN)" "false"
hook --es test_p508p set:painted=1 > /dev/null; sleep 1
p508p "Painted again" "$(val "$(hook --es test_p508p get)" PAINTED_SHOWN)" "true"
for act in WALK SIGNATURE JUMP; do
  hook --es test_p508p set:action=$act > /dev/null; sleep 1
  a=$(hook --es test_p508p get); sleep 1; b=$(hook --es test_p508p get)
  p508p "$act: the pieces are in a new pose a second later" "$([ "$(val "$a" POSE)" != "$(val "$b" POSE)" ] && echo yes || echo "same $(val "$a" POSE)")" "yes"
done
r=$(hook --es test_p508p set:action=SLEEP); p508p "sleep can be picked" "$(val "$r" ACTION)" "SLEEP"
# Evolution: the local clip plays (glow and cross-fade), then the next form stays.
hook --es test_p508p set:action=IDLE,form=0 > /dev/null; sleep 1
# (Read inside the app 1 s after Evolve: a hook round trip can take about as long as the 3 s clip.)
r=$(hook --es test_p508p probe)
p508p "evolve moves to form 2" "$(val "$r" FORM)" "1"
p508p "the evolution clip is playing a second later ($(val "$r" MID_CLIP))" "$([ "$(val "$r" MID_CLIP)" != none ] && echo yes || echo no)" "yes"
sleep 4; r=$(hook --es test_p508p get)
p508p "the clip ends by itself after about 3 s" "$(val "$r" CLIP)" "none"
p508p "the new form stays" "$(val "$r" FORM)" "1"
# Skippable (D217): Evolve again while the clip plays ends it at once and keeps the new form.
d0=$(val "$(hook --es test_p508p get)" CLIPS_DONE)
r=$(hook --es test_p508p skip)
p508p "the clip was playing before the skip ($(val "$r" MID_CLIP))" "$([ "$(val "$r" MID_CLIP)" != none ] && echo yes || echo no)" "yes"
p508p "a second Evolve while it plays skips the clip and keeps form 3" "$(val "$r" CLIP_RUNNING):$(val "$r" FORM):$(( $(val "$r" CLIPS_DONE) - d0 ))" "false:2:1"
for n in 3 5 4; do r=$(hook --es test_p508p set:forms=$n); p508p "$n forms can be picked" "$(val "$r" FORMS)" "$n"; done
# Demo recordings (bigger, sharper screen; reset afterwards), printed into the log as base64 ("=====MP4 <name>" … "=====END").
adb shell wm size 720x1440; adb shell wm density 300; sleep 3
rec_started=$(val "$(hook --es test_p508p get)" CLIPS_STARTED)
for combo in IDLE:0 WALK:1 SIGNATURE:3 JUMP:2 SLEEP:0 EVOLVE:0; do
  act=${combo%%:*}; fm=${combo##*:}; name="p508p-$(echo "$act-$fm" | tr 'A-Z' 'a-z')"
  if [ "$act" = EVOLVE ]; then hook --es test_p508p set:action=IDLE,form=0 > /dev/null; else hook --es test_p508p set:action=$act,form=$fm > /dev/null; fi
  hero_route 4
  evo_pid=""
  [ "$act" = EVOLVE ] && { (sleep 1; hook --es test_p508p evolve > /dev/null; sleep 3.6; hook --es test_p508p evolve > /dev/null; sleep 3.6; hook --es test_p508p evolve > /dev/null) & evo_pid=$!; }
  adb shell screenrecord --time-limit $([ "$act" = EVOLVE ] && echo 12 || echo 6) --bit-rate 2500000 /sdcard/p508p.mp4 > /dev/null 2>&1
  # Wait only for this helper: a bare `wait` would also wait for the log readers that run for the whole job.
  [ -n "$evo_pid" ] && wait "$evo_pid"
  if adb pull /sdcard/p508p.mp4 "smoke/$name.mp4" > /dev/null 2>&1; then
    echo "=====MP4 $name"; base64 -w 4000 "smoke/$name.mp4"; echo "=====END $name"
  else echo "P5-08p info: no recording for $combo"; fi
done
adb shell wm size reset; adb shell wm density reset; sleep 3
sleep 4; r=$(hook --es test_p508p get)
p508p "the recording started new evolve clips" "$([ "$(val "$r" CLIPS_STARTED)" -gt "${rec_started:-0}" ] && echo yes || echo "$rec_started -> $(val "$r" CLIPS_STARTED)")" "yes"
p508p "every evolve clip finished (none left running)" "$(val "$r" CLIPS_DONE):$(val "$r" CLIP_RUNNING)" "$(val "$r" CLIPS_STARTED):false"
check p508p-looks
# Motion Off: a still pose (no new frames beyond a redraw or two).
hook --es test_ui set:motion=OFF > /dev/null
hook --es test_p508p set:action=WALK,form=0 > /dev/null
z=$(val "$(hook --es test_p508p get)" FRAMES)
hero_route 6
a=$(hook --es test_p508p get); sleep 4; b=$(hook --es test_p508p get)
p508p "Motion Off: drawn after the screen opened" "$([ "$(val "$a" FRAMES)" -gt "$z" ] && echo yes || echo "before=$z after=$(val "$a" FRAMES)")" "yes"
p508p "Motion Off: the pose stays still" "$([ "$(val "$b" FRAMES)" -le $(( $(val "$a" FRAMES) + 3 )) ] && [ "$(val "$a" POSE)" = "$(val "$b" POSE)" ] && echo yes || echo "first=$a second=$b")" "yes"
hook --es test_ui set: > /dev/null
# Hidden: nothing is painted; then +1 with the companions on screen.
hook --es test_p508p set:on=0 > /dev/null; hero_route 4
a=$(val "$(hook --es test_p508p get)" FRAMES); s1=$(val "$(hook --es test_scene get)" FRAMES); sleep 3
b=$(val "$(hook --es test_p508p get)" FRAMES); s2=$(val "$(hook --es test_scene get)" FRAMES)
p508p "Hidden: the scene keeps drawing (control)" "$([ "${s2:-0}" -gt "${s1:-0}" ] && echo yes || echo "$s1 -> $s2")" "yes"
p508p "Hidden: no companion frames" "$b" "$a"
hook --es test_p508p set:on=1,action=IDLE > /dev/null; hero_route 4
# Off screen (another screen open): no companion frames (the scene's frame loop stops, D146).
timeout 60 adb shell am start -W -n $ACT --es open_route settings > /dev/null; sleep 4
a=$(val "$(hook --es test_p508p get)" FRAMES); sleep 3; b=$(val "$(hook --es test_p508p get)" FRAMES)
p508p "off screen: no companion frames" "$([ "$b" -le $(( a + 1 )) ] && echo yes || echo "$a -> $b")" "yes"
hero_route 4
r=$(hook --es test_plus_one 1)
p508p "core: +1 with the companions on screen" "$(val "$r" PLUS)" "ok"
hook --es test_scene set:style=CINEMATIC,sky=now > /dev/null
for k in animator_duration_scale transition_animation_scale window_animation_scale; do adb shell settings put global $k 0; done
check p508p
echo "P5-08p device checks failed: $p508p_fail"
crashes=$((crashes + p508p_fail))

fi
if smoke_want "P6-10"; then
step "P6-10 year in review proof: twelve lanterns, yearly goals, tales and a share preview, read only (Hobbies Test only)"
# Debug-only proof page (route yearproof, open from Stats). It only reads the history: these checks prove the numbers
# equal the underlying records (B42-T02), measured and estimated stay apart, tales and the share preview hold no ids or
# notes, the save is unchanged after viewing (same fingerprint), Motion Off is still, and +1 still works. Screenshots and
# a recording use the made-up demo year only (no owner data in a public log).
p610_fail=0
p610() { if [ "$2" = "$3" ]; then echo "P6-10 ok: $1"; else echo "P6-10 FAILED: $1 (got '$2', expected '$3')"; p610_fail=$((p610_fail + 1)); fi; }
year_route() { timeout 60 adb shell am start -W -n $ACT --es open_route yearproof > /dev/null; sleep "${1:-5}"; }
for k in animator_duration_scale transition_animation_scale window_animation_scale; do adb shell settings put global $k 1; done
# The motion level is worked out once a minute: restart the app so it sees the animations switched on again at once.
adb shell am force-stop $PKG
hook --es test_ui set: > /dev/null
fp0=$(fp)
# The real (emulator) history first: whatever it holds, the year's totals equal its records.
r=$(hook --es test_p610 set:demo=0,year=0,month=0)
p610 "the Hobbies Test may show the page" "$(val "$r" ALLOWED)" "true"
p610 "my history: the year total equals the months and the records ($(val "$r" TOTAL))" "$(val "$r" MONTH_SUM):$(val "$r" LOG_SUM)" "$(val "$r" TOTAL):$(val "$r" TOTAL)"
p610 "my history: measured minutes equal the timer and linked-app records" "$(val "$r" MEASURED)" "$(val "$r" MEASURED_LOGS)"
p610 "my history: tales and share hold no titles, ids or notes" "$(val "$r" TALE_CLEAN):$(val "$r" SHARE_CLEAN):$(val "$r" SHARE_NOTES_OFF)" "true:true:true"
year_route 5
r=$(hook --es test_p610 get)
p610 "my history: the page shows the same total" "$(val "$r" SHOWN_TOTAL)" "$(val "$r" TOTAL)"
# The made-up demo year (last calendar year: a whole year, so every kind is in it).
last=$(( $(adb shell date +%Y | tr -d '\r') - 1 ))
r=$(hook --es test_p610 "set:demo=1,year=$last,month=0,parts=TOTALS+MOMENTS+FINISHED+FAVOURITES")
p610 "demo: year $last" "$(val "$r" YEAR):$(val "$r" DAYS | cut -d/ -f1)" "$last:$(val "$r" DAYS | cut -d/ -f2)"
p610 "demo: the year total equals the months and the records ($(val "$r" TOTAL))" "$(val "$r" MONTH_SUM):$(val "$r" LOG_SUM)" "$(val "$r" TOTAL):$(val "$r" TOTAL)"
p610 "demo: measured and estimated both there and apart" "$([ "$(val "$r" MEASURED)" -gt 0 ] && [ "$(val "$r" ESTIMATED)" -gt 0 ] && echo yes || echo "$(val "$r" MEASURED)/$(val "$r" ESTIMATED)")" "yes"
p610 "demo: 5 first finishes, 1 replay, 1 typed in" "$(val "$r" FIRSTS):$(val "$r" REPLAYS):$(val "$r" IMPORTED)" "5:1:1"
p610 "demo: the monthly tales hold no title or id" "$(val "$r" TALE_CLEAN)" "true"
p610 "demo: measured minutes equal the timer and linked-app records" "$(val "$r" MEASURED)" "$(val "$r" MEASURED_LOGS)"
p610 "demo: share preview without ids or notes (notes off by default)" "$(val "$r" SHARE_CLEAN):$(val "$r" SHARE_NOTES_OFF):$(val "$r" NOTES_IN_SHARE)" "true:true:0"
year_route 5
a=$(hook --es test_p610 get); sleep 3; b=$(hook --es test_p610 get)
p610 "the year path is painted while the page is open" "$([ "$(val "$b" FRAMES)" -gt $(( $(val "$a" FRAMES) + 10 )) ] && echo yes || echo "first=$(val "$a" FRAMES) second=$(val "$b" FRAMES)")" "yes"
p610 "all twelve lanterns of the demo year are lit" "$(val "$b" LIT)" "12"
p610 "the page shows the demo total" "$(val "$b" SHOWN_TOTAL)" "$(val "$b" TOTAL)"
r=$(hook --es test_p610 set:parts=TOTALS+MOMENTS+FINISHED+FAVOURITES+NOTES)
p610 "the demo note appears only once My notes is switched on, still without ids" "$(val "$r" NOTES_IN_SHARE):$(val "$r" SHARE_CLEAN)" "1:true"
hook --es test_p610 set:parts=TOTALS+MOMENTS+FINISHED+FAVOURITES > /dev/null
check p610-page
# Screenshots and a short recording for the owner (demo year only), printed into the log as base64.
# Default screen size: resizing the screen with this page open stopped the emulator in four runs.
year_route 5
adb exec-out screencap -p > smoke/p610-top.png; show_png p610-top
adb shell screenrecord --time-limit 6 --bit-rate 2500000 /sdcard/p610.mp4 > /dev/null 2>&1
if adb pull /sdcard/p610.mp4 smoke/p610-path.mp4 > /dev/null 2>&1; then echo "=====MP4 p610-path"; base64 -w 4000 smoke/p610-path.mp4; echo "=====END p610-path"; fi
# Scrolled by the hook (no swipe gestures): goals/titles, the month's tale, the share preview.
for n in 3 6 7; do
  hook --es test_p610 set:scroll=$n > /dev/null; sleep 2
  adb exec-out screencap -p > smoke/p610-card$n.png; show_png p610-card$n
done
hook --es test_p610 set:scroll=0 > /dev/null
# Read only: viewing the page (both sources) left the save exactly as it was.
p610 "the save is unchanged after viewing (same fingerprint)" "$(fp)" "$fp0"
# Motion Off: one still frame (no endless redraw).
hook --es test_ui set:motion=OFF > /dev/null
year_route 6
a=$(hook --es test_p610 get); sleep 4; b=$(hook --es test_p610 get)
p610 "Motion Off: the year path stays still" "$([ "$(val "$b" FRAMES)" -le $(( $(val "$a" FRAMES) + 3 )) ] && echo yes || echo "first=$(val "$a" FRAMES) second=$(val "$b" FRAMES)")" "yes"
hook --es test_ui set: > /dev/null
hook --es test_p610 set:demo=0,year=0,month=0 > /dev/null
timeout 60 adb shell am start -W -n $ACT --es open_route stats > /dev/null; sleep 3
r=$(hook --es test_plus_one 1)
p610 "core: +1 after the year page" "$(val "$r" PLUS)" "ok"
for k in animator_duration_scale transition_animation_scale window_animation_scale; do adb shell settings put global $k 0; done
check p610
echo "P6-10 device checks failed: $p610_fail"
crashes=$((crashes + p610_fail))

fi
if smoke_want "P6-02p"; then
step "P6-02/03 proof: cinematic scene, vault reveal and readers (Settings > About > Cinematic proof), Hobbies Test only"
# A made-up scene over the P4-10 lab pictures, in memory only (nothing saved, synced, paid or sent). Checks: the page and
# its pictures load, car and bedtime never present, the scene plays to its end, Skip and Back end it, still panels when
# motion is off (no frame loop), the step-up reveal is revealed only when Full shows (D254), Later keeps it ready, a
# revoked line never opens, locked chapters are only counted, the manga reader shows the missing-art frame, +1 still
# works. Button presses go through the hooks (tap:...), not screen taps. Recordings for the owner go into the log.
p602p_fail=0
p602p() { if [ "$2" = "$3" ]; then echo "P6-02p ok: $1"; else echo "P6-02p FAILED: $1 (got '$2', expected '$3')"; p602p_fail=$((p602p_fail + 1)); fi; }
cinema_route() { timeout 60 adb shell am start -W -n $ACT --es open_route settings/cinema > /dev/null; sleep "${1:-5}"; }
p602p_rec() { # name seconds: records in the background into /sdcard/<name>.mp4; the caller waits on $rec_pid
  adb shell screenrecord --time-limit "$2" --bit-rate 1800000 "/sdcard/$1.mp4" > /dev/null 2>&1 & rec_pid=$!; }
p602p_dump() { if adb pull "/sdcard/$1.mp4" "smoke/$1.mp4" > /dev/null 2>&1; then echo "=====MP4 $1"; base64 -w 4000 "smoke/$1.mp4"; echo "=====END $1"; else echo "P6-02p info: no recording for $1"; fi; }
for k in animator_duration_scale transition_animation_scale window_animation_scale; do adb shell settings put global $k 1; done
hook --es test_ui set: > /dev/null
cinema_route 6
r=$(hook --es test_p602p set:situation=DAY,still=0,start=2); echo "$r" | grep -E "^(SHOW|PICTURES|LIST)="
p602p "the Hobbies Test may show the proof" "$(val "$r" ALLOWED)" "true"
p602p "daytime, moving: a scene plays in full" "$(val "$r" SHOW)" "FULL"
p602p "the scene has 8 shots" "$(val "$r" SHOTS)" "8"
p602p "every proof picture is loaded (sharp)" "$([ "$(val "$r" PICTURES)" -ge 9 ] && echo yes || echo "$(val "$r" PICTURES)")" "yes"
p602p "no proof picture is missing" "$(val "$r" PICTURES_MISSING)" "0"
p602p "locked chapters are only counted" "$(val "$r" LIST)" "Chapter 1 · The valley at dawn|Chapter 2 · Rain on the training yard|Chapter 3 · The Lantern Road|2 more chapters to unlock"
p602p "no locked title anywhere (list, picture text)" "$(val "$r" LEAK)" "false"
# Car and bedtime: nothing presents (D187/D188); the line stays ready.
w0=$(val "$r" WAITS)
r=$(hook --es test_p602p set:situation=CAR); p602p "car: shows nothing" "$(val "$r" SHOW)" "WAIT"
r=$(hook --es test_p602p play:scene); p602p "car: the scene does not open" "$(val "$r" PLAYED):$(val "$r" OPEN)" "false:none"
r=$(hook --es test_p602p set:situation=BEDTIME); r=$(hook --es test_p602p play:reveal)
p602p "bedtime: the reveal does not open, the line stays ready" "$(val "$r" PLAYED):$(val "$r" OPEN):$(val "$r" STATE)" "false:none:ready"
p602p "both waits were counted" "$(val "$r" WAITS)" "$((w0 + 2))"
# The scene, recorded in full at a bigger, sharper screen size.
hook --es test_p602p set:situation=DAY > /dev/null
adb shell wm size 720x1440; adb shell wm density 300; sleep 3; cinema_route 5
r=$(hook --es test_p602p get); e0=$(val "$r" ENDS)
# Emulator finding (first run): the size change recreated the page and the old page wiped the new one's pictures.
p602p "after the screen-size change the pictures are still loaded" "$([ "$(val "$r" PICTURES)" -ge 9 ] && echo yes || echo "$(val "$r" PICTURES)")" "yes"
p602p_rec p602p-scene 36; sleep 1
r=$(hook --es test_p602p play:scene); play_at=$(date +%s); p602p "daytime: the scene opens" "$(val "$r" PLAYED):$(val "$r" OPEN)" "true:scene"
a=$(hook --es test_p602p get); sleep 3; b=$(hook --es test_p602p get)
p602p "the scene is drawn frame by frame" "$([ "$(val "$b" FRAMES)" -gt $(( $(val "$a" FRAMES) + 30 )) ] && echo yes || echo "$(val "$a" FRAMES) -> $(val "$b" FRAMES)")" "yes"
p602p "it is moving, not still" "$(val "$b" LAST_STILL)" "false"
wait "$rec_pid"
# Review F7: wait for the scene's own length too (not only the recording), plus a margin.
left=$(( play_at + $(val "$r" TOTAL_MS) / 1000 + 3 - $(date +%s) )); [ "$left" -gt 0 ] && sleep "$left"
r=$(hook --es test_p602p get)
p602p "the scene ran to its end by itself (last shot, end card)" "$(val "$r" ENDS):$(val "$r" SHOT):$(val "$r" OPEN)" "$((e0 + 1)):7:scene"
p602p "the last shot's picture text is the plain description" "$(val "$r" ALT)" "The hero in shining robes."
p602p_dump p602p-scene
# Skip (button) and Back both end it at once.
s0=$(val "$r" SKIPS)
hook --es test_p602p tap:again > /dev/null; sleep 2
r=$(hook --es test_p602p tap:skip); sleep 1; r=$(hook --es test_p602p get)
p602p "Skip ends the scene at once" "$(val "$r" ENDS):$(val "$r" SKIPS)" "$((e0 + 2)):$((s0 + 1))"
hook --es test_p602p tap:again > /dev/null; sleep 2
adb shell input keyevent 4; sleep 2; r=$(hook --es test_p602p get)
p602p "Back ends it too" "$(val "$r" ENDS):$(val "$r" SKIPS)" "$((e0 + 3)):$((s0 + 2))"
hook --es test_p602p close > /dev/null
# Still (as with Remove animations): panels, no frame loop, the next panel on a press.
hook --es test_p602p set:still=1 > /dev/null
p602p_rec p602p-still 9; sleep 1
r=$(hook --es test_p602p play:scene); sleep 2
a=$(hook --es test_p602p get); sleep 3; b=$(hook --es test_p602p get)
p602p "still: drawn as a still panel" "$(val "$b" LAST_STILL):$(val "$b" SHOT)" "true:0"
p602p "still: no frame loop" "$([ "$(val "$b" FRAMES)" -le $(( $(val "$a" FRAMES) + 3 )) ] && echo yes || echo "$(val "$a" FRAMES) -> $(val "$b" FRAMES)")" "yes"
r=$(hook --es test_p602p tap:next); sleep 1; p602p "still: next panel on a press" "$(val "$(hook --es test_p602p get)" SHOT)" "1"
wait "$rec_pid"; p602p_dump p602p-still
hook --es test_p602p close > /dev/null; hook --es test_p602p set:still=0 > /dev/null
# Android's Remove animations wins even over the proof's daytime choice.
for k in animator_duration_scale transition_animation_scale window_animation_scale; do adb shell settings put global $k 0; done
p602p "Remove animations: still" "$(val "$(hook --es test_p602p get)" SHOW)" "STILL"
for k in animator_duration_scale transition_animation_scale window_animation_scale; do adb shell settings put global $k 1; done
# The vault reveal (D254): starts at Hint, Later keeps it ready, Full reveals it, a revealed line opens at Full.
hook --es test_p602p reset > /dev/null
r=$(hook --es test_p602p play:reveal); sleep 4; r=$(hook --es test_p602p get)
p602p "the reveal opens at its own level (Hint)" "$(val "$r" OPEN):$(val "$r" LEVEL_SHOWN):$(val "$r" STATE)" "reveal:2:ready"
l0=$(val "$r" LATERS); r=$(hook --es test_p602p tap:later); sleep 1; r=$(hook --es test_p602p get)
p602p "Later before Full: closed, still ready, shows again" "$(val "$r" OPEN):$(val "$r" STATE):$(val "$r" LATERS)" "none:ready:$((l0 + 1))"
f0=$(val "$r" FULL_SHOWN)
p602p_rec p602p-reveal 16; sleep 1
hook --es test_p602p play:reveal > /dev/null; sleep 4
hook --es test_p602p tap:next > /dev/null; sleep 2
r=$(hook --es test_p602p get); p602p "one level more: Preview, not revealed yet" "$(val "$r" LEVEL_SHOWN):$(val "$r" STATE)" "3:ready"
hook --es test_p602p tap:next > /dev/null; sleep 2
r=$(hook --es test_p602p get); p602p "Full: revealed once" "$(val "$r" LEVEL_SHOWN):$(val "$r" STATE):$(val "$r" FULL_SHOWN)" "4:revealed:$((f0 + 1))"
wait "$rec_pid"; p602p_dump p602p-reveal
hook --es test_p602p close > /dev/null
r=$(hook --es test_p602p play:reveal); p602p "a revealed line opens again" "$(val "$r" PLAYED)" "true"
sleep 2; r=$(hook --es test_p602p get)
p602p "a revealed line opens straight at Full and stays revealed" "$(val "$r" OPEN):$(val "$r" LEVEL_SHOWN):$(val "$r" STATE)" "reveal:4:revealed"
hook --es test_p602p close > /dev/null
# Reveal all (the skip) reveals at once; a revoked line never opens.
hook --es test_p602p set:start=1 > /dev/null
hook --es test_p602p play:reveal > /dev/null; sleep 4
r=$(hook --es test_p602p get); p602p "a Secret line opens at Secret" "$(val "$r" OPEN):$(val "$r" LEVEL_SHOWN):$(val "$r" STATE)" "reveal:1:ready"
hook --es test_p602p tap:all > /dev/null; sleep 2
r=$(hook --es test_p602p get); p602p "Reveal all from Secret: revealed" "$(val "$r" LEVEL_SHOWN):$(val "$r" STATE)" "4:revealed"
hook --es test_p602p close > /dev/null; hook --es test_p602p reset > /dev/null; hook --es test_p602p revoke > /dev/null
r=$(hook --es test_p602p play:reveal); p602p "a revoked line never opens" "$(val "$r" PLAYED):$(val "$r" OPEN):$(val "$r" STATE)" "false:none:revoked"
hook --es test_p602p reset > /dev/null
r=$(hook --es test_p602p tap:next); p602p "a press with no view open is dropped" "$(val "$r" TAPPED)" "false"
# Review F1: the real buttons work after scrolling the page (found by text in a UI dump, then tapped).
cinema_route 4
for i in 1 2 3; do adb shell input swipe 360 1200 360 300 600; sleep 1; done
timeout 30 adb shell uiautomator dump /sdcard/p602p.xml > /dev/null 2>&1
xy=$(adb shell cat /sdcard/p602p.xml | tr '>' '\n' | grep 'text="Read as novel"' | grep -o 'bounds="[^"]*"' | head -1 | tr -c '0-9' ' ' | awk '{print int(($1+$3)/2), int(($2+$4)/2)}')
if [ -n "$xy" ]; then adb shell input tap $xy; sleep 2; else echo "P6-02p info: Read as novel not found in the UI dump"; fi
r=$(hook --es test_p602p get); p602p "after scrolling, Read as novel opens the reader (real tap)" "$(val "$r" OPEN)" "novel"
hook --es test_p602p close > /dev/null
# The readers: vertical manga with the missing-art frame, and the novel page.
r=$(hook --es test_p602p play:manga); sleep 3
p602p "the manga reader opens" "$(val "$(hook --es test_p602p get)" OPEN)" "manga"
p602p_rec p602p-manga 14; sleep 1
for i in 1 2 3 4 5 6 7; do adb shell input swipe 360 1150 360 350 900; sleep 0.8; done
wait "$rec_pid"; r=$(hook --es test_p602p get)
p602p "only the one late picture shows the waiting frame" "$(val "$r" MISSING_SHOWN)" "1"
p602p "the reader scrolled through the panels" "$([ "$(val "$r" MANGA_PANELS)" -ge 7 ] && echo yes || echo "$(val "$r" MANGA_PANELS)")" "yes"
p602p "the picture that hasn't arrived shows its calm frame" "$([ "$(val "$r" MISSING_SHOWN)" -ge 1 ] && echo yes || echo no)" "yes"
p602p_dump p602p-manga
hook --es test_p602p close > /dev/null
p602p_rec p602p-novel 7; sleep 1
r=$(hook --es test_p602p play:novel); sleep 3; adb shell input swipe 360 1150 360 500 900; sleep 2
wait "$rec_pid"
p602p "the novel page opens" "$(val "$(hook --es test_p602p get)" OPEN):$([ "$(val "$(hook --es test_p602p get)" NOVEL_SHOWN)" -ge 1 ] && echo yes)" "novel:yes"
p602p_dump p602p-novel
hook --es test_p602p close > /dev/null; hook --es test_p602p set:situation=AUTO > /dev/null
adb shell wm size reset; adb shell wm density reset; sleep 3
# The real situation (AUTO) with Motion Off in Settings: never the full show.
hook --es test_ui set:motion=OFF > /dev/null
p602p "real situation + Motion Off: not the full show" "$([ "$(val "$(hook --es test_p602p get)" SHOW)" != FULL ] && echo yes || echo no)" "yes"
hook --es test_ui set: > /dev/null
r=$(hook --es test_plus_one 1)
p602p "core: +1 after the proof" "$(val "$r" PLUS)" "ok"
for k in animator_duration_scale transition_animation_scale window_animation_scale; do adb shell settings put global $k 0; done
check p602p
echo "P6-02p device checks failed: $p602p_fail"
crashes=$((crashes + p602p_fail))

fi
if smoke_want "P6-01p"; then
step "P6-01 proof: story engine (Settings > About > Story engine proof), Hobbies Test only"
# A made-up realm in memory (nothing saved, synced, paid or sent). Checks: the page opens, the planner plans every arc,
# bad mock drafts are refused and nothing refused is kept, a finished title unlocks its chapter, a main beat waits for
# its side fact, big-achievement scenes unlock (level, 7-day streak), the canon stays valid and nothing locked leaks.
p601p_fail=0
p601p() { if [ "$2" = "$3" ]; then echo "P6-01p ok: $1"; else echo "P6-01p FAILED: $1 (got '$2', expected '$3')"; p601p_fail=$((p601p_fail + 1)); fi; }
timeout 60 adb shell am start -W -n $ACT --es open_route settings/storyengine > /dev/null; sleep 5
r=$(hook --es test_p601p reset); p601p "the Hobbies Test may show the proof" "$(val "$r" ALLOWED)" "true"
r=$(hook --es test_p601p plan); p601p "plan: 3 beats per arc (3 side tales + main)" "$(val "$r" PLANNED)" "12"
r=$(hook --es test_p601p write)
p601p "write: every planned beat is written" "$(val "$r" PLANNED):$(val "$r" PREPARED)" "0:12"
p601p "write: the bad drafts were refused (reward field, locked name, past frontier, unknown speaker, malformed)" "$(val "$r" REFUSED)" "5"
p601p "nothing is readable before a trigger" "$(val "$r" READ):$(val "$r" LEAK)" "0:false"
r=$(hook --es test_p601p stage); p601p "a boss stage before any side tale is read: owed, not fake" "$(val "$r" READ):$(val "$r" OWED)" "0:1"
r=$(hook --es test_p601p finish)
p601p "finishing side tale 1 unlocks its chapter and then the main beat that cites it" "$(val "$r" READ):$(val "$r" OWED)" "2:0"
p601p "the first readable text is the main beat from the sample (the ford)" "$(val "$r" FIRST)" "The ford was wider than it had any right"
r=$(hook --es test_p601p level); p601p "level up: one scene" "$(val "$r" SCENES)" "1"
r=$(hook --es test_p601p week); p601p "a 7-day streak: a second scene" "$(val "$r" SCENES)" "2"
p601p "the canon is valid and nothing locked leaked" "$(val "$r" VALID):$(val "$r" LEAK)" "ok:false"
r=$(hook --es test_p601p plan); p601p "plan again: the read side tale gets its next beat" "$(val "$r" VALID):$(val "$r" PLANNED)" "ok:1"
adb shell input keyevent 4; sleep 2
check p601p
echo "P6-01p device checks failed: $p601p_fail"
crashes=$((crashes + p601p_fail))

fi
if smoke_want "P6-04p"; then
step "P6-04 proof: characters talk, questions and memories (Settings > About > Characters proof), Hobbies Test only"
# Local lines only, over the Story engine proof's made-up story in memory (nothing saved, synced, paid or sent; no live
# call). Checks: the page opens, hero and companion greet, silent while driving, quiet lines after a car/bedtime event, a
# question about a locked thing or the future deflects without the name, bubbles answer from what was read, memories:
# event remembered once, bookmark, delete, restoring an older copy keeps it deleted, a new phone brings it back.
p604p_fail=0
p604p() { if [ "$2" = "$3" ]; then echo "P6-04p ok: $1"; else echo "P6-04p FAILED: $1 (got '$2', expected '$3')"; p604p_fail=$((p604p_fail + 1)); fi; }
hook --es test_p601p reset > /dev/null; hook --es test_p601p plan > /dev/null; hook --es test_p601p write > /dev/null
hook --es test_p601p stage > /dev/null; hook --es test_p601p finish > /dev/null
timeout 60 adb shell am start -W -n $ACT --es open_route settings/characters > /dev/null; sleep 5
hook --es test_p604p reset > /dev/null
r=$(hook --es test_p604p set:temp=3,role=1,form=2,moment=0); p604p "the Hobbies Test may show the proof" "$(val "$r" ALLOWED)" "true"
r=$(hook --es test_p604p react:open.day); p604p "open: hero and companion greet" "$(val "$r" LINES)" "2"
p604p "companion form 2 speaks a form-2 line" "$(val "$r" KEYS | cut -d'|' -f2 | cut -d. -f1-3)" "cmp.f2.open"
hook --es test_p604p set:moment=2 > /dev/null; r=$(hook --es test_p604p react:finish)
p604p "driving now: silent, but the finish is still remembered" "$(val "$r" LINES):$(val "$r" MEMORIES)" "0:1"
hook --es test_p604p set:moment=1 > /dev/null; r=$(hook --es test_p604p react:progress)
p604p "after a car/bedtime event: quiet lines only" "$(val "$r" KEYS | grep -o 'quiet' | wc -l | tr -d ' ')" "2"
hook --es test_p604p set:moment=0 > /dev/null
r=$(hook --es test_p604p inject); p604p "a question about a locked thing deflects" "$(val "$r" KEYS):$(val "$r" LEAK)" "talk.future:false"
r=$(hook --es test_p604p ask:ask.recap); p604p "what happened last: answered from what was read" "$(val "$r" KEYS):$(val "$r" LEAK)" "ask.recap:false"
r=$(hook --es test_p604p react:finish); p604p "the same finish is remembered once" "$(val "$r" MEMORIES)" "1"
r=$(hook --es test_p604p bookmark); p604p "a bookmarked line becomes a memory" "$(val "$r" MEMORIES)" "2"
hook --es test_p604p copy > /dev/null
r=$(hook --es test_p604p delete); p604p "delete: gone at once, tombstones for its id and its event ref" "$(val "$r" MEMORIES):$(val "$r" TOMBSTONES)" "1:2"
r=$(hook --es test_p604p restore); p604p "restoring the older copy on this phone keeps it deleted" "$(val "$r" MEMORIES)" "1"
r=$(hook --es test_p604p restorenew); p604p "on a new phone the copy brings it back (stated on the G21 card)" "$(val "$r" MEMORIES)" "2"
p604p "a remembered moment is recalled" "$(val "$r" RECALL)" "true"
adb shell input keyevent 4; sleep 2
check p604p
echo "P6-04p device checks failed: $p604p_fail"
crashes=$((crashes + p604p_fail))

fi
if smoke_want "P5-PAID"; then
step "P5-PAID preview (D375): a checked paid picture pack shown read only (Settings > About > Paid pictures preview), Hobbies Test only"
# The built-in made-up sample pack (scripts/paid-pack.py --fixture: synthetic shapes, no lab picture) goes through the
# app's own pack check: 2 bosses x 2 stages, 1 companion (look + 4 piece sheets with 5 pieces each), every picture a
# cut-out. A changed byte and an opaque (boxed) picture are refused and show nothing. The preview never writes into the
# picture library or hero packs (nothing kept); only a cache copy, deleted on Clear. Button presses go through the hook.
p5paid_fail=0
p5paid() { if [ "$2" = "$3" ]; then echo "P5-PAID ok: $1"; else echo "P5-PAID FAILED: $1 (got '$2', expected '$3')"; p5paid_fail=$((p5paid_fail + 1)); fi; }
r=$(hook --es test_p5paid clear); kept0=$(val "$r" KEPT_FILES)
r=$(hook --es test_p5paid sample)
p5paid "the sample pack is accepted" "$(val "$r" ERROR)" "none"
p5paid "nine pictures: 2 bosses x 2 stages, 1 companion look + 4 sheets" "$(val "$r" PICTURES)/$(val "$r" BOSSES)/$(val "$r" BOSS_STAGES)/$(val "$r" COMPANIONS)" "9/2/2/1"
p5paid "four piece sheets with five pieces each" "$(val "$r" PIECE_SHEETS)/$(val "$r" PIECES)" "4/20"
p5paid "every picture decodes on the phone with see-through corners (D318)" "$(val "$r" CUTOUT)" "true"
p5paid "only a cache copy is made" "$(val "$r" CACHED)" "true"
timeout 60 adb shell am start -W -n $ACT --es open_route settings/paidpreview > /dev/null; sleep 5
r=$(hook --es test_p5paid get)
p5paid "the page draws the pack's pictures" "$([ "$(val "$r" DRAWN)" -ge 2 ] 2>/dev/null && echo yes || echo "drawn=$(val "$r" DRAWN)")" "yes"
adb exec-out screencap -p > smoke/p5paid-preview.png; show_png p5paid-preview
r=$(hook --es test_p5paid tampered)
p5paid "a changed picture byte is refused" "$(val "$r" ERROR | grep -c "doesn't match")/$(val "$r" PICTURES)/$(val "$r" CACHED)" "1/0/false"
r=$(hook --es test_p5paid boxed)
p5paid "an opaque (boxed) picture is refused (D318)" "$(val "$r" ERROR | grep -c "cut out")/$(val "$r" PICTURES)" "1/0"
r=$(hook --es test_p5paid sample); r=$(hook --es test_p5paid clear)
p5paid "Clear forgets the pack and deletes the cache copy" "$(val "$r" PICTURES)/$(val "$r" CACHED)" "0/false"
p5paid "nothing was kept: picture library and hero packs unchanged, no paid file" "$(val "$r" KEPT_FILES)/$(val "$r" PAID_FILES)" "$kept0/0"
check p5paid
echo "P5-PAID device checks failed: $p5paid_fail"
crashes=$((crashes + p5paid_fail))

fi
if smoke_want "P6-06p"; then
step "P6-06 proof: world map regions (Settings > About > Regions proof), Hobbies Test only"
# Made-up facts in memory (nothing saved, synced, paid or rewarded). The page is opened (a crash fails `check`); the hook
# reads the page's own state and walks at once (the animated walk is the owner's look check). Checks: only the village is open at
# first, locked places show no name, a finished title opens its family's region, the hero walks to an open place and
# its NPC card shows, a locked place can't be entered, a switched-off moment hides its region and switching it on brings
# it back open (derived, not stored), a validated story unlock opens the story place, every place is also a list row.
p606p_fail=0
p606p() { if [ "$2" = "$3" ]; then echo "P6-06p ok: $1"; else echo "P6-06p FAILED: $1 (got '$2', expected '$3')"; p606p_fail=$((p606p_fail + 1)); fi; }
timeout 60 adb shell am start -W -n $ACT --es open_route settings/regions > /dev/null; sleep 5
r=$(hook --es test_p606p reset); p606p "the Hobbies Test may show the proof" "$(val "$r" ALLOWED)" "true"
p606p "start: 7 places (Kobo off), only the village open, locked places unnamed" "$(val "$r" VISIBLE):$(val "$r" OPEN):$(val "$r" LOCKED):$(val "$r" LOCKED_NAMED)" "7:rgn:village:6:0"
p606p "every place and the 5 shortcuts are list rows" "$(val "$r" ROWS):$(val "$r" SHORTCUTS)" "12:5"
r=$(hook --es test_p606p tap:rgn:road); p606p "a locked place can't be entered (no walk, no card)" "$(val "$r" AT):$(val "$r" CARD)" "rgn:village:"
r=$(hook --es test_p606p finish:CAR); p606p "a finished audiobook opens the road" "$(val "$r" OPEN)" "rgn:village|rgn:road"
r=$(hook --es test_p606p tap:rgn:road); p606p "the hero walks to the road and its NPC speaks" "$(val "$r" AT):$(val "$r" CARD | grep -c carter)" "rgn:road:1"
hook --es test_p606p kobo:on > /dev/null; r=$(hook --es test_p606p finish:KOBO); p606p "Kobo on + a finished book opens the stacks" "$(val "$r" VISIBLE):$(val "$r" OPEN)" "8:rgn:village|rgn:road|rgn:stacks"
r=$(hook --es test_p606p kobo:off); p606p "Kobo off hides the stacks" "$(val "$r" VISIBLE):$(val "$r" OPEN)" "7:rgn:village|rgn:road"
r=$(hook --es test_p606p kobo:on); p606p "Kobo on again: the stacks are back open (derived, nothing lost)" "$(val "$r" OPEN)" "rgn:village|rgn:road|rgn:stacks"
r=$(hook --es test_p606p story:on); p606p "a read story chapter opens the ford" "$(val "$r" OPEN):$(val "$r" LOCKED_NAMED)" "rgn:village|rgn:road|rgn:stacks|rgn:ford:0"
r=$(hook --es test_p606p tap:rgn:ford); p606p "the ford's hermit speaks" "$(val "$r" AT):$(val "$r" CARD | grep -c hermit)" "rgn:ford:1"
adb shell input keyevent 4; sleep 2
check p606p
echo "P6-06p device checks failed: $p606p_fail"
crashes=$((crashes + p606p_fail))

fi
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
if smoke_want "P4-10"; then
step "P4-10 Art lab: the AI art test pictures (D148-D151), Hobbies Test only"
# The page opens from its Hobbies Test-only route, decodes the bundled pictures of both runs, the boss stage follows the
# health slider's value, the model switch works, and +1 still works afterwards. Nothing is paid or sent (no network).
p410_fail=0
p410() { if [ "$2" = "$3" ]; then echo "P4-10 ok: $1"; else echo "P4-10 FAILED: $1 (got '$2', expected '$3')"; p410_fail=$((p410_fail + 1)); fi; }
artlab_route() { timeout 60 adb shell am start -W -n $ACT --es open_route settings/artlab > /dev/null; sleep "${1:-6}"; }
r=$(hook --es test_artlab decode)
echo "$r" | grep -E "^(SLOWEST_MS|BIGGEST|HEAP_MB)="
p410 "all 36 bundled pictures decode" "$(val "$r" OK)/$(val "$r" COUNT)" "36/36"
p410 "the Art lab is allowed in Hobbies Test" "$(val "$r" ALLOWED)" "true"
artlab_route 6
r=$(hook --es test_artlab get)
p410 "the Art lab page is shown" "$(val "$r" SHOWN)" "true"
p410 "the page loaded pictures" "$([ "$(val "$r" LOADED)" -ge 3 ] && echo yes || echo "$(val "$r" LOADED)")" "yes"
p410 "no picture failed" "$(val "$r" FAILED)" "0"
p410 "default model is the chosen cheap run (D151)" "$(val "$r" SET)" "cheap"
f1=$(val "$r" SPRITE_FRAMES); sleep 3; r=$(hook --es test_artlab get); f2=$(val "$r" SPRITE_FRAMES)
p410 "the sprite strips play (new frames while shown)" "$([ "${f2:-0}" -gt $(( ${f1:-0} + 10 )) ] && echo yes || echo "first=$f1 second=$f2")" "yes"
echo "P4-10 info: frame gap avg $(val "$r" FRAME_GAP_AVG_MS) ms, max $(val "$r" FRAME_GAP_MAX_MS) ms; heap now $(hook --es test_artlab decode | grep ^HEAP_MB=)"
loaded_before=$(val "$r" LOADED)
adb exec-out screencap -p > smoke/p410-artlab.png; show_png p410-artlab
r=$(hook --es test_artlab set:set=1,hp=20)
p410 "the expensive run can be picked" "$(val "$r" SET)" "rich"
p410 "20% health shows the critical boss" "$(val "$r" BOSS_STAGE)" "3"
artlab_route 5
r=$(hook --es test_artlab get)
p410 "still no failed picture after switching" "$(val "$r" FAILED)" "0"
p410 "the expensive run's pictures were loaded" "$([ "$(val "$r" LOADED)" -gt "${loaded_before:-0}" ] && echo yes || echo "before=$loaded_before after=$(val "$r" LOADED)")" "yes"
echo "P4-10 info: page decode slowest $(val "$r" SLOWEST_PAGE_MS) ms, loaded $(val "$r" LOADED)"
hook --es test_artlab set:set=0,hp=100 > /dev/null
r=$(hook --es test_plus_one 1)
p410 "core: +1 after the Art lab" "$(val "$r" PLUS)" "ok"
check p410
echo "P4-10 device checks failed: $p410_fail"
crashes=$((crashes + p410_fail))

fi
if smoke_want "P4-11"; then
step "P4-11 picture library: checked, permanent, offline (D152), Hobbies Test only"
# The 36 P4-10 lab pictures go through the library's real download path (local "lab:" source). Proves: corrupt checksum,
# interrupted download, a late result after a restore, process death mid-download, full disk (reserve), duplicate bytes,
# a damaged file found by the check and healed, every picture opening with the network off, and an update install
# (adb install -r) keeping the library. Nothing is deleted by the library; nothing is paid or sent.
p411_fail=0
p411() { if [ "$2" = "$3" ]; then echo "P4-11 ok: $1"; else echo "P4-11 FAILED: $1 (got '$2', expected '$3')"; p411_fail=$((p411_fail + 1)); fi; }
ID=lab.p4-10.cheap-id-card
r=$(hook --es test_p411 register); echo "$r" | grep -E "^(REGISTERED_NEW|ROWS|BLOBS|LIBRARY_DB)="
p411 "36 lab pictures registered" "$(val "$r" ROWS)" "36"
p411 "no manifest problems" "$(val "$r" REGISTER_PROBLEMS)" "0"
r=$(hook --es test_p411 "fault:corrupt,fetch:$ID")
p411 "a corrupt download is refused" "$(val "$r" FETCH)/$(val "$r" REASON)" "FAILED/checksum mismatch"
p411 "nothing attached after the corrupt download; the wrong bytes are set aside" "$(val "$r" BLOBS)/$(val "$r" STAGING)/$(val "$r" QUARANTINE)" "0/0/1"
r=$(hook --es test_p411 "fault:cut,fetch:$ID")
p411 "an interrupted download fails cleanly" "$(val "$r" FETCH)" "FAILED"
p411 "no file and no staging left after the interruption" "$(val "$r" BLOBS)/$(val "$r" STAGING)" "0/0"
r=$(hook --es test_p411 "fault:stale,fetch:$ID")
p411 "a result that arrives after a restore started is not attached" "$(val "$r" FETCH)" "STALE"
p411 "the late bytes (and the earlier corrupt bytes) are set aside in quarantine" "$(val "$r" QUARANTINE)/$(val "$r" BLOBS)" "2/0"
r=$(hook --es test_p411 "die:$ID")
p411 "a download is running (staging file written)" "$(val "$r" DIE_STAGING_SEEN)/$(val "$r" DIE_STATE)" "true/DOWNLOADING"
adb shell am force-stop $PKG; sleep 2
timeout 60 adb shell am start -W -n $ACT > /dev/null; sleep 8
r=$(hook --es test_p411 get)
p411 "after the app was killed mid-download: staging cleaned" "$(val "$r" STAGING)" "0"
p411 "the interrupted picture is queued again, still owned" "$(val "$r" DOWNLOADING)/$(val "$r" REFS_MISSING)/$(val "$r" BLOBS)" "0/0/0"
echo "P4-11 info: id card after the kill: $(val "$r" ID_CARD)"
r=$(hook --es test_p411 "free:1000,drain")
p411 "full disk: the download waits" "$(val "$r" LAST)/$(val "$r" WAITING_SPACE)" "WAITINGSPACE/1"
p411 "full disk: nothing written, nothing deleted" "$(val "$r" BLOBS)/$(val "$r" ROWS)" "0/36"
r=$(hook --es test_p411 "free:off,import")
echo "$r" | grep -E "^(IMPORT_|READY|FAILED|BLOBS|BLOB_BYTES)="
p411 "space back: all 36 pictures ready" "$(val "$r" READY)" "36"
p411 "36 checked files" "$(val "$r" BLOBS)" "36"
p411 "provenance stored for every picture (provider, model, prompt version, job)" "$(val "$r" PROVENANCE)" "36"
r=$(hook --es test_p411 dup)
p411 "duplicate bytes: one file, two owned pictures" "$(val "$r" DUP_FETCH)/$(val "$r" DUP_DEDUP)/$(val "$r" BLOBS)/$(val "$r" READY)" "READY/true/36/37"
adb shell svc wifi disable; adb shell svc data disable; sleep 4
r=$(hook --es test_p411 open_all)
p411 "network off: every owned picture opens" "$(val "$r" OPENED)/$(val "$r" OPEN_FAILED)" "37/0"
adb shell svc wifi enable; adb shell svc data enable; sleep 2
r=$(hook --es test_p411 "damage:$ID,verify")
p411 "the check finds the damaged file (shared by 2 pictures)" "$(val "$r" VERIFY_BROKEN)/$(val "$r" BROKEN)" "2/2"
p411 "damaged file set aside, not deleted; ownership kept" "$(val "$r" QUARANTINE)/$(val "$r" ROWS)/$(val "$r" REFS_MISSING)" "3/37/0"
r=$(hook --es test_p411 "drain,verify")
p411 "a new download heals both" "$(val "$r" READY)/$(val "$r" VERIFY_BROKEN)" "37/0"
timeout 60 adb shell am start -W -n $ACT --es open_route settings/pictures > /dev/null; sleep 7
r=$(hook --es test_p411 get)
p411 "the Picture library page is shown" "$(val "$r" PAGE_SHOWN)" "true"
p411 "the page shows thumbnails" "$([ "$(val "$r" THUMBS)" -ge 3 ] && echo yes || echo "$(val "$r" THUMBS)")" "yes"
adb exec-out screencap -p > smoke/p411-pictures.png; show_png p411-pictures
adb install -r "$APK" > /dev/null
timeout 60 adb shell am start -W -n $ACT > /dev/null; sleep 8
r=$(hook --es test_p411 verify)
p411 "after an update install the library is intact and verifies" "$(val "$r" READY)/$(val "$r" VERIFY_OK)/$(val "$r" BLOBS)" "37/37/36"
p411 "nothing unreferenced, nothing missing an owner" "$(val "$r" UNREFERENCED)/$(val "$r" REFS_MISSING)" "0/0"
r=$(hook --es test_p411 "dupbad,verify")
p411 "same bytes, wrong declared size: never ready" "$(val "$r" DUPBAD_FETCH)/$(val "$r" DUPBAD_STATE)" "FAILED/FAILED"
p411 "the shared file and its owners are kept" "$(val "$r" READY)/$(val "$r" BLOBS)/$(val "$r" QUARANTINE)/$(val "$r" REFS_MISSING)" "37/36/3/0"
p411 "check all: 37 fine, nothing mismatched left ready" "$(val "$r" VERIFY_OK)/$(val "$r" VERIFY_MISMATCHED)" "37/0"
r=$(hook --es test_plus_one 1)
p411 "core: +1 after the picture library" "$(val "$r" PLUS)" "ok"
check p411
echo "P4-11 device checks failed: $p411_fail"
crashes=$((crashes + p411_fail))

fi
if smoke_want "P4-12"; then
step "P4-12a pictures in backups and exact restore (D153), Hobbies Test only"
# The lab pictures (P4-11 path) are backed up into a stand-in backup folder on the phone through the real FolderBackup /
# picture-copy code; "a new phone" moves the library's files aside (never deleted) and empties its rows; the restore must
# bring every picture back from the folder only (network off), exactly, or change nothing. Faults: missing, damaged and
# cut picture copies, full disk; the app killed mid-restore before and after the commit point. Nothing is paid or sent.
p412_fail=0
p412() { if [ "$2" = "$3" ]; then echo "P4-12 ok: $1"; else echo "P4-12 FAILED: $1 (got '$2', expected '$3')"; p412_fail=$((p412_fail + 1)); fi; }
p412_kill() {
  # Starts a restore that halts the app at step $1 (Runtime.halt, like a power cut) and waits until the process is gone.
  adb shell "run-as $PKG rm -f files/test_hook_result.txt"
  timeout 20 adb shell am start -n $ACT > /dev/null; sleep 3
  timeout 30 adb shell am broadcast -n $PKG/com.hobbies.tracker.backup.TestHookReceiver --es test_p412 "crash_at:$1,restore_folder" > /dev/null
  local gone=no
  for i in $(seq 1 30); do sleep 2; if [ -z "$(adb shell pidof $PKG | tr -d '\r')" ]; then gone=yes; break; fi; done
  p412 "the app was killed during the restore at '$1'" "$gone" "yes"
}
r=$(hook --es test_p412 "free:off,import,folder_backup")
echo "$r" | grep -E "^(IMPORT_|FOLDER_|ROWS|READY|BLOBS)="
ROWS0=$(val "$r" ROWS); READY0=$(val "$r" READY); BLOBS0=$(val "$r" BLOBS); FP0=$(val "$r" FINGERPRINT); M0=$(val "$r" MANIFEST)
p412 "pictures to back up (at least the 36 lab pictures ready)" "$([ "${READY0:-0}" -ge 36 ] && echo yes || echo "$READY0")" "yes"
p412 "the backup with pictures was made" "$(val "$r" FOLDER_BACKUP)" "ok"
p412 "one checked copy per picture file in the folder" "$(val "$r" FOLDER_PICTURES)" "$BLOBS0"
r=$(hook --es test_p412 folder_backup)
p412 "a second backup reuses every copy" "$(val "$r" FOLDER_BACKUP)/$(val "$r" FOLDER_PICTURES)/$(val "$r" FOLDER_JSON)" "ok/$BLOBS0/2"
r=$(hook --es test_p412 newphone)
p412 "a new phone: no picture rows, no picture files, no library folder" "$(val "$r" ROWS)/$(val "$r" BLOBS)/$(val "$r" LIBRARY_DIR)" "0/0/no"
adb shell svc wifi disable; adb shell svc data disable; sleep 4
for fault in missing damage cut; do
  r=$(hook --es test_p412 "fault:$fault,restore_folder")
  p412 "restore with a $fault picture copy is refused" "$(val "$r" RESTORE)" "NotStarted"
  p412 "after the refused restore ($fault): nothing changed" "$(val "$r" ROWS)/$(val "$r" FINGERPRINT)/$(val "$r" RESTORE_PENDING)/$(val "$r" STAGING)" "0/$FP0/false/0"
  echo "P4-12 info: why ($fault): $(val "$r" RESTORE_WHY)"
  hook --es test_p412 "fault:none" > /dev/null
done
r=$(hook --es test_p412 "free:1000,restore_folder,free:off")
p412 "restore with a full disk is refused, nothing changed" "$(val "$r" RESTORE)/$(val "$r" ROWS)/$(val "$r" FINGERPRINT)" "NotStarted/0/$FP0"
# Closeout F07: the phone's save is made different from the backup's first (a +1), so "old" and "new" can't look alike.
hook --es test_plus_one 1 > /dev/null
r=$(hook --es test_p412 get); FPX=$(val "$r" FINGERPRINT)
p412 "the phone's save now differs from the backup's" "$([ -n "$FPX" ] && [ "$FPX" != "$FP0" ] && echo yes || echo "$FPX")" "yes"
p412_kill stores-written
r=$(hook --es test_p412 get)
p412 "killed before the commit: the phone's own (different) save is put back at start, no pictures" "$(val "$r" RESTORE_PENDING)/$(val "$r" ROWS)/$(val "$r" FINGERPRINT)/$(val "$r" GUARD)" "false/0/$FPX/false"
p412_kill committed
r=$(hook --es test_p412 save_is_backup)
p412 "killed after the commit: the restored save is kept at start (every picture back, the backup's save)" "$(val "$r" RESTORE_PENDING)/$(val "$r" ROWS)/$(val "$r" READY)/$(val "$r" MANIFEST)/$([ "$(val "$r" FINGERPRINT)" != "$FPX" ] && echo not-old || echo old)" "false/$ROWS0/$READY0/$M0/not-old"
p412 "killed after the commit: the phone's titles and history are exactly the backup's (DEFERRED B-5)" "$(val "$r" SAVE_IS_BACKUP)" "true"
r=$(hook --es test_p412 "newphone,restore_folder,compare")
echo "$r" | grep -E "^(RESTORE|PREVIEW_|MANIFEST_|SAVE_|COMPARE_|ROWS|READY|BLOBS)"
p412 "network off, new phone: the restore succeeds" "$(val "$r" RESTORE)" "Restored"
p412 "the pictures are exactly the backup's (manifest) and the save is the file's" "$(val "$r" MANIFEST_IS_FILE)/$(val "$r" SAVE_IS_FILE)/$(val "$r" MANIFEST)" "true/true/$M0"
p412 "every picture back, checksum compared one by one" "$(val "$r" ROWS)/$(val "$r" READY)/$(val "$r" COMPARE_OK)/$(val "$r" COMPARE_BAD)/$(val "$r" BLOBS)" "$ROWS0/$READY0/$READY0/0/$BLOBS0"
r=$(hook --es test_p411 open_all)
p412 "network off: every restored picture opens" "$(val "$r" OPENED)/$(val "$r" OPEN_FAILED)" "$READY0/0"
adb shell svc wifi enable; adb shell svc data enable; sleep 2
r=$(hook --es test_p412 restore_old13)
p412 "an older (format 13) backup restores and leaves the pictures exactly as they are" "$(val "$r" RESTORE)/$(val "$r" MANIFEST_IS_FILE)/$(val "$r" ROWS)/$(val "$r" MANIFEST)" "Restored/old/$ROWS0/$M0"
r=$(hook --es test_plus_one 1)
p412 "core: +1 after the picture restore" "$(val "$r" PLUS)" "ok"
check p412
echo "P4-12 device checks failed: $p412_fail"
crashes=$((crashes + p412_fail))

fi
if smoke_want "P4-13"; then
step "P4-13a generation queue on the free mock (D154), Hobbies Test only"
# Picture jobs (hero, boss victory, companion evolution) go through the real queue, its library.db table and the real
# picture library, against the FREE in-app mock gateway. Proves: PRIVATE refused, idempotent planning, priority order,
# delivery into the library (checked, owned), asking again never re-sends, a damaged try retried once under its own key,
# record-before-send surviving a killed app, a full month deferring (never dropping), a held try kept on cancel and the
# owner's re-queue, a provider outage with fallback, A-L6 (a taken version -> the next one), and a restart keeping it all.
p413_fail=0
p413() { if [ "$2" = "$3" ]; then echo "P4-13 ok: $1"; else echo "P4-13 FAILED: $1 (got '$2', expected '$3')"; p413_fail=$((p413_fail + 1)); fi; }
# Jobs belong to a save history (the hero's start + seed). Earlier steps may leave a hero-less save (a restored v2
# fixture), so make sure a hero exists, like "Begin the adventure" does.
r=$(hook --es test_p413 get)
if [ "$(val "$r" HISTORY_SET)" != "true" ]; then hook --es test_create_hero MONK | head -3; fi
r=$(hook --es test_p413 plan_private); echo "$r" | grep -E "^(PRIVATE|PRIVATE_WRITTEN|HISTORY_SET|LIB_DB_VERSION)="
p413 "the save has a history (hero), so jobs can be planned" "$(val "$r" HISTORY_SET)" "true"
p413 "a private picture is refused and nothing is written" "$(val "$r" PRIVATE)/$(val "$r" PRIVATE_WRITTEN)" "REFUSED/0"
p413 "library.db is at version 2" "$(val "$r" LIB_DB_VERSION)" "2"
# A backup of this save BEFORE any picture is generated: restoring it later removes every generated picture row.
rb=$(hook --es test_backup_now 1); echo "$rb" | head -3
p413newest=$(adb shell "run-as $PKG sh -c 'ls files/backups/'" | tr -d '\r' | grep '^hobbies-.*\.json$' | sort | tail -1)
adb shell "run-as $PKG sh -c 'cp files/backups/$p413newest files/p413-before.json'"
r=$(hook --es test_p413 plan)
p413 "three sample jobs planned" "$(val "$r" PLAN_ADDED)/$(val "$r" STATE_PLANNED)" "3/3"
r=$(hook --es test_p413 plan)
p413 "planning again adds nothing" "$(val "$r" PLAN_ADDED)/$(val "$r" PLAN_EXISTING)/$(val "$r" JOBS)" "0/3/3"
r=$(hook --es test_p413 run); echo "$r" | grep -E "^(RUN_|SEND_ORDER|SENDS|LIB_GEN)"
p413 "all three delivered, checked and ready in the library" "$(val "$r" RUN_READY)/$(val "$r" LIB_GEN_READY)/$(val "$r" LIB_GEN_FILES_OK)" "3/3/3"
p413 "hero first, then the boss victory, then the companion" "$(val "$r" SEND_ORDER)" "hero>boss>companion"
p413 "each picture owned by its entitlement and its job" "$(val "$r" LIB_GEN_OWNED)" "3"
r=$(hook --es test_p413 run)
p413 "asking again sends nothing" "$(val "$r" SENDS)/$(val "$r" STATE_READY)" "3/3"
r=$(hook --es test_p413 "plan:hero:2,script:bad_output,run")
p413 "a damaged picture: billed, retried once under its own key" "$(val "$r" RUN_RETRY)/$(val "$r" STATE_RETRYABLE_FAILURE)" "1/1"
r=$(hook --es test_p413 run)
p413 "the second try delivers" "$(val "$r" RUN_READY)/$(val "$r" SENDS)" "1/5"
# External review F08: the exact booking of both tries (mock route: 4 cents billed per picture, worst case 5).
r=$(hook --es test_p413 cost:lab.p4-13.hero-2); echo "$r" | grep -E "^COST_"
p413 "the damaged try booked exactly 4 cents (billed, nothing held)" "$(val "$r" COST_T1)" "4/0/failed_charged"
p413 "the second try booked exactly 4 cents for its picture" "$(val "$r" COST_T2)" "4/0/settled"
r=$(hook --es test_p413 "plan:boss:2,offline:on,run")
p413 "gateway unreachable: the job stays asked (recorded before sending)" "$(val "$r" RUN_UNREACHABLE)/$(val "$r" STATE_DISPATCHED)" "true/1"
adb shell am force-stop $PKG; sleep 2
timeout 60 adb shell am start -W -n $ACT > /dev/null; sleep 8
r=$(hook --es test_p413 "offline:off,run")
p413 "after the app was killed: asked again, delivered once" "$(val "$r" RUN_READY)/$(val "$r" SENDS)" "1/6"
r=$(hook --es test_p413 "ceiling:100,plan:companion:2,run")
p413 "a full month: the job waits, nothing sent" "$(val "$r" RUN_DEFERRED)/$(val "$r" STATE_DEFERRED_BUDGET)/$(val "$r" SENDS)" "1/1/6"
r=$(hook --es test_p413 "ceiling:1000,run")
p413 "budget back: the waiting job is delivered" "$(val "$r" RUN_READY)/$(val "$r" STATE_DEFERRED_BUDGET)" "1/0"
r=$(hook --es test_p413 "plan:hero:3,script:timeout,run,run")
p413 "no answer: held, asked again without resending" "$(val "$r" STATE_NEEDS_REVIEW)/$(val "$r" SENDS)" "1/8"
r=$(hook --es test_p413 "cancel:lab.p4-13.hero-3,requeue:lab.p4-13.hero-3,run")
p413 "cancel keeps the held try; the owner's re-queue (#2) delivers" "$(val "$r" CANCEL)/$(val "$r" REQUEUE)/$(val "$r" RUN_READY)/$(val "$r" STATE_CANCELLED_UNRELEASED)" "CANCELLED_SENT/2/1/1"
r=$(hook --es test_p413 "down:mock-provider,plan:hero:4,plan:boss:4,run")
p413 "provider outage: the hero uses the approved fallback, the boss waits" "$(val "$r" RUN_READY)/$(val "$r" RUN_OFFLINE)" "1/1"
r=$(hook --es test_p413 "up:mock-provider,run")
p413 "provider back: the waiting boss is delivered" "$(val "$r" RUN_READY)/$(val "$r" STATE_OFFLINE_WAIT)" "1/0"
r=$(hook --es test_p413 "conflict:lab.p4-13.conflict,run")
p413 "A-L6: a taken version gets the next one, both owned" "$(val "$r" CONFLICT_FETCH)/$(echo "$(val "$r" READY_TARGETS)" | grep -c 'lab.p4-13.conflict@2')" "READY/1"
before13=$(val "$r" STATE_READY)/$(val "$r" LIB_GEN_FILES_OK)/$(val "$r" SENDS)
adb shell am force-stop $PKG; sleep 2
timeout 60 adb shell am start -W -n $ACT > /dev/null; sleep 8
r=$(hook --es test_p413 get)
p413 "after a restart: every job, picture and send count kept" "$(val "$r" STATE_READY)/$(val "$r" LIB_GEN_FILES_OK)/$(val "$r" SENDS)" "$before13"
p413 "ten pictures ready in the end" "$(val "$r" STATE_READY)" "10"
# Review B-F1: an exact restore of the SAME save from before the pictures: the library rows are replaced, the queue's jobs
# stay (same history); the next run stores every picture again from the job's own record. Nothing is sent or paid.
sends13=$(val "$r" SENDS)
r=$(hook --es test_restore_file p413-before.json); echo "$r" | head -3
p413 "the exact restore of the earlier backup ran" "$(val "$r" RESTORE)" "Restored"
r=$(hook --es test_p413 get)
p413 "after the restore the generated rows are gone, the jobs stay" "$(val "$r" LIB_GEN)/$(val "$r" STATE_READY)/$(val "$r" HISTORY_SET)" "0/10/true"
r=$(hook --es test_p413 run); echo "$r" | grep -E "^(RUN_REATTACHED|LIB_GEN|SENDS)"
p413 "every picture is stored again, owned and checked; nothing sent" "$(val "$r" RUN_REATTACHED)/$(val "$r" LIB_GEN_READY)/$(val "$r" LIB_GEN_OWNED)/$(val "$r" SENDS)" "10/10/10/$sends13"
echo "P4-13 checks failed: $p413_fail"
crashes=$((crashes + p413_fail))
fi
if smoke_want "P4-12b"; then
step "P4-12b private box and its recovery code (D159), Hobbies Test only"
# Synthetic records only. Through the real box, backup and restore code: copies on the phone and in the stand-in folder,
# nothing private in any backed-up or shared place, a "new phone" recovers only with the right code, a game-only restore
# leaves the box alone, a combined restore with a wrong code changes nothing, crashes at restore steps leave one consistent
# box, rotation, no space, a cut-off copy.
p412b_fail=0
p412b() { if [ "$2" = "$3" ]; then echo "P4-12b ok: $1"; else echo "P4-12b FAILED: $1 (got '$2', expected '$3')"; p412b_fail=$((p412b_fail + 1)); fi; }
r=$(hook --es test_p412b "reset,on,add:5,claim:e1"); echo "$r" | grep -E "^(RESET|ON_|ADD|CLAIM|BOX_ON|RECORDS)"
p412b "box switched on with 5 fake records and a claim" "$(val "$r" ON_RESULT)/$(val "$r" BOX_ON)/$(val "$r" RECORDS)/$(val "$r" CLAIMS)" "OK/true/5/1"
r=$(hook --es test_p412b backup); echo "$r" | grep -E "^(BACKUP|DAILY|FOLDER|PHONE|COPY)"
p412b "a backup carries a pointer; checked copies on the phone and in the folder" "$(val "$r" BACKUP)/$(val "$r" DAILY_HAS_POINTER)/$(val "$r" PHONE_HAS_COPY)/$(val "$r" FOLDER_HAS_COPY)/$(val "$r" COPY_ERROR)" "ok/true/true/true/none"
r=$(hook --es test_p412b leakcheck); echo "$r" | grep -E "^(LEAK|BOX_UNDER|NO_BOX)"
p412b "nothing private in backups, settings, crash files, hero or databases" "$(val "$r" LEAKS)" "0"
p412b "the box lives under no_backup, not in databases/" "$(val "$r" BOX_UNDER_NO_BACKUP)/$(val "$r" NO_BOX_IN_DATABASES)" "true/true"
r=$(hook --es test_p412b checkcode:right); p412b "Check my code: the right code" "$(val "$r" CHECK_CODE)" "OK"
h1=$(val "$r" BOX_HASH)
r=$(hook --es test_p412b "newphone"); p412b "a new phone has no box" "$(val "$r" BOX_ON)" "false"
r=$(hook --es test_p412b "restore:none,restore:wrong,restore:mistyped"); echo "$r" | grep -E "^RESTORE_CODE"
p412b "no code / wrong code / mistyped code are refused" "$(echo "$r" | grep '^RESTORE_CODE=' | cut -d= -f2 | tr '\n' '/')" "BOX-E34/BOX-E36/BOX-E35/"
p412b "nothing was restored by a refused code" "$(val "$r" BOX_ON)" "false"
r=$(hook --es test_p412b "restore:right"); echo "$r" | grep -E "^(RESTORE|BOX_ON|RECORDS|KEY)"
p412b "the right code restores the box exactly" "$(val "$r" RESTORE_CODE)/$(val "$r" BOX_HASH)" "OK/$h1"
p412b "the new phone opens its box without the code afterwards" "$(val "$r" KEY_READABLE)" "true"
adb shell am force-stop $PKG; sleep 2
timeout 60 adb shell am start -W -n $ACT > /dev/null; sleep 8
r=$(hook --es test_p412b get); [ -z "$r" ] && { sleep 10; r=$(hook --es test_p412b get); }
p412b "the box survives a restart" "$(val "$r" BOX_ON)/$(val "$r" BOX_HASH)" "true/$h1"
r=$(hook --es test_p412b gamerestore); echo "$r" | grep -E "^(GAME|BOX_UN)"
p412b "a game-only restore leaves the box exactly as it was" "$(val "$r" GAME_RESTORE)/$(val "$r" BOX_UNCHANGED)" "Restored/true"
# A phone that still knows the box key never needs the code, so the wrong-code case runs on a "new phone".
r=$(hook --es test_p412b get); rec_before=$(val "$r" RECORDS)
r=$(hook --es test_p412b "newphone,combined:wrong"); echo "$r" | grep -E "^(COMBINED|GAME_UN|BOX_ON)"
p412b "game + box with a wrong code on a new phone: refused before anything changes" "$(val "$r" COMBINED)/$(val "$r" GAME_UNCHANGED)/$(val "$r" BOX_ON)" "box-refused:BOX-E36/true/false"
r=$(hook --es test_p412b "combined:right"); echo "$r" | grep -E "^(COMBINED|BOX_ON|RECORDS)"
p412b "game + box with the right code on a new phone: both restored" "$(val "$r" COMBINED_GAME)/$(val "$r" COMBINED)/$(val "$r" BOX_ON)/$(val "$r" RECORDS)" "Restored/OK/true/$rec_before"
r=$(hook --es test_p412b "add:2"); h2=$(val "$r" BOX_HASH)
# Crash at a box restore step: the app is killed there; on the next start the box is settled (before or after, never mixed).
p412b_crash() {
  timeout 30 adb shell am broadcast -n $PKG/com.hobbies.tracker.backup.TestHookReceiver --es test_p412b "crash_at:$1,restore:right" > /dev/null
  sleep 3; adb shell am force-stop $PKG; sleep 2
  timeout 60 adb shell am start -W -n $ACT > /dev/null; sleep 8
  r=$(hook --es test_p412b get); [ -z "$r" ] && { sleep 10; r=$(hook --es test_p412b get); }
  p412b "crash at $1: one consistent box after the restart" "$(val "$r" BOX_HASH)" "$2"
  p412b "crash at $1: no restore marker left" "$(adb shell "run-as $PKG sh -c 'ls no_backup/private/restore.intent 2>/dev/null'" | tr -d '\r' | wc -l | tr -d ' ')" "0"
}
p412b_crash restore-intent "$h2"
p412b_crash restore-committed "$h1"
# Closeout F03: a new recovery code cut off before it became current. After the restart the previous code still opens the
# box, the half-made key is gone and no rotation marker is left.
timeout 30 adb shell am broadcast -n $PKG/com.hobbies.tracker.backup.TestHookReceiver --es test_p412b "crash_at:rotate-copy-written,rotate" > /dev/null
sleep 3; adb shell am force-stop $PKG; sleep 2
timeout 60 adb shell am start -W -n $ACT > /dev/null; sleep 8
r=$(hook --es test_p412b "checkcode:right"); [ -z "$r" ] && { sleep 10; r=$(hook --es test_p412b "checkcode:right"); }
p412b "a new code cut off before it became current: the previous code still works" "$(val "$r" CHECK_CODE)/$(val "$r" OLD_KEYS)/$(val "$r" BOX_HASH)/$(val "$r" BLOCKED)" "OK/0/$h1/false"
p412b "a new code cut off: no rotation marker left" "$(adb shell "run-as $PKG sh -c 'ls no_backup/private/rotation.intent 2>/dev/null'" | tr -d '\r' | wc -l | tr -d ' ')" "0"
r=$(hook --es test_p412b "rotate,checkcode:right"); echo "$r" | grep -E "^(ROTATE|CHECK|OLD)"
p412b "a new recovery code: the new code opens the box" "$(val "$r" ROTATE_RESULT)/$(val "$r" CHECK_CODE)" "OK/OK"
# P4-17c (D168): setup was generation 1; the cut-off code above used generation 2 up, so the new code is generation 3.
p412b "key age: the new code is generation 3 (the cut-off code's 2 is never reused)" "$(val "$r" KEY_GEN)/$(val "$r" MAX_KEY_GEN)" "3/3"
r=$(hook --es test_p412b "checkcode:old"); p412b "the old code no longer opens the current key" "$(val "$r" CHECK_CODE)" "BOX-E36"
p412b "the old key is kept for older copies" "$(val "$r" OLD_KEYS)" "1"
r=$(hook --es test_p412b "backup,free:1000,restore:right,free:off"); echo "$r" | grep -E "^(BACKUP|RESTORE|FREE)"
p412b "no space: the restore changes nothing" "$(val "$r" RESTORE_CODE)/$(val "$r" BOX_HASH)" "BOX-E38/$h1"
# A Keystore reset (the box files stay): copies stop with BOX-E20 until the code is typed in "Check my code"; then they work again.
r=$(hook --es test_p412b "forgetkey,backup"); echo "$r" | grep -E "^(FORGOT|COPY|KEY)"
p412b "a lost phone key stops the copies" "$(val "$r" COPY_ERROR)/$(val "$r" KEY_READABLE)" "BOX-E20/false"
r=$(hook --es test_p412b "checkcode:right,backup"); echo "$r" | grep -E "^(CHECK|COPY|KEY)"
p412b "the code renews the phone key and copies work again" "$(val "$r" CHECK_CODE)/$(val "$r" KEY_READABLE)/$(val "$r" COPY_ERROR)/$(val "$r" BOX_HASH)" "OK/true/none/$h1"
# The newest folder copy is cut off: on a new phone the next valid copy (same key, older run) is restored instead.
r=$(hook --es test_p412b "foldercut,newphone,restore:right"); echo "$r" | grep -E "^(FOLDER_CUT|RESTORE|BOX_ON)"
p412b "a cut-off newest copy is skipped on a new phone" "$(val "$r" RESTORE_CODE)/$(val "$r" BOX_ON)/$(val "$r" BOX_HASH)" "OK/true/$h1"
# P4-17c (D168) key age: the new phone learnt generation 3 from the copy. Then a "phone" on the OLD code (generation 1)
# makes newer backups; a phone on the new code that restores them gets the newest data and keeps the new code.
p412b "key age: a new phone learns the copy's generation" "$(val "$r" KEY_GEN)/$(val "$r" MAX_KEY_GEN)" "3/3"
r=$(hook --es test_p412b "newphone,restoreolder:old"); echo "$r" | grep -E "^(RESTORE|KEY_GEN|MAX_KEY)"
p412b "key age: a phone given only the old code restores an older copy, generation 1 (unopened newer labels don't count)" "$(val "$r" RESTORE_CODE)/$(val "$r" KEY_GEN)/$(val "$r" MAX_KEY_GEN)" "OK/1/1"
r=$(hook --es test_p412b "add:1,backup"); echo "$r" | grep -E "^(BACKUP|FOLDER_KEY|COPY)"; h3=$(val "$r" BOX_HASH)
p412b "key age: its newer backup carries generation 1" "$(val "$r" BACKUP)/$(val "$r" FOLDER_KEY_GEN)/$(val "$r" COPY_ERROR)" "ok/1/none"
r=$(hook --es test_p412b "newphone,restore:right"); echo "$r" | grep -E "^(RESTORE|BOX_ON)"
p412b "key age: the newest copy needs the old code, so the new code alone still gets BOX-E44" "$(val "$r" RESTORE_CODE)/$(val "$r" BOX_ON)" "BOX-E44/false"
r=$(hook --es test_p412b "restoreolder:right"); echo "$r" | grep -E "^(RESTORE|KEY_GEN)"
p412b "key age: the new code restores its copy (generation 3)" "$(val "$r" RESTORE_CODE)/$(val "$r" KEY_GEN)" "OK/3"
r=$(hook --es test_p412b "restore:old,checkcode:right"); echo "$r" | grep -E "^(RESTORE|KEY_GEN|CHECK)"
p412b "key age: the old code's newer copy restores the newest data and the new code stays in use" "$(val "$r" RESTORE_CODE)/$(val "$r" BOX_HASH)/$(val "$r" KEY_GEN)/$(val "$r" CHECK_CODE)/$(val "$r" RESTORE_KEEPS_CODE)" "OK/$h3/3/OK/true"
hook --es test_p412b reset > /dev/null
check p412b
echo "P4-12b device checks failed: $p412b_fail"
crashes=$((crashes + p412b_fail))
fi
if smoke_want "P4-15"; then
step "P4-15 private prayer habit (D161), Hobbies Test only"
# A public sample place only; the hook never prints settings, places, times or dates. Marks go through the real habit
# store on the real private box: paid once, undo stops counting, the saved hero never moves, nothing private lands in a
# backed-up or shared place, a new phone gets the marks back with the recovery code, and the E44 "older copy" path.
p415_fail=0
p415() { if [ "$2" = "$3" ]; then echo "P4-15 ok: $1"; else echo "P4-15 FAILED: $1 (got '$2', expected '$3')"; p415_fail=$((p415_fail + 1)); fi; }
r=$(hook --es test_p412b "reset,on"); p415 "the private box is on" "$(val "$r" BOX_ON)" "true"
r=$(hook --es test_p415 "setup,mark:0:dhuhr,mark:0:asr,mark:1:isha"); echo "$r" | grep -E "^(SETUP|MARK|PRIVATE_XP|LIVE|MARK_CLAIMS|PRAYER_ON)"
p415 "three marks: 3 x 8 private XP, one claim each" "$(val "$r" PRAYER_ON)/$(val "$r" PRIVATE_XP)/$(val "$r" LIVE_MARKS)/$(val "$r" MARK_CLAIMS)" "true/24/3/3"
p415 "marking prayer never changes the saved hero" "$(val "$r" HERO_HASH)" "$(val "$r" HERO_HASH_BEFORE)"
r=$(hook --es test_p415 "mark:0:dhuhr,mark:0:dhuhr"); p415 "a double tap pays once" "$(val "$r" PRIVATE_XP)/$(val "$r" MARK_CLAIMS)" "24/3"
r=$(hook --es test_p415 "unmark:0:asr"); p415 "unmark: the XP stops counting, the claim stays" "$(val "$r" PRIVATE_XP)/$(val "$r" LIVE_MARKS)/$(val "$r" MARK_CLAIMS)" "16/2/3"
r=$(hook --es test_p415 "mark:0:asr"); p415 "mark again: the same claim counts again" "$(val "$r" PRIVATE_XP)/$(val "$r" MARK_CLAIMS)" "24/3"
p415 "unmark and mark again never change the saved hero" "$(val "$r" HERO_HASH)" "$(val "$r" HERO_HASH_BEFORE)"
# A real game backup first (review B-F12), so the leak check also reads a fresh backup file that carries the box pointer.
r=$(hook --es test_p412b backup); p415 "a game backup with the box pointer is written" "$(val "$r" BACKUP)/$(val "$r" DAILY_HAS_POINTER)" "ok/true"
r=$(hook --es test_p415 leakcheck); echo "$r" | grep -E "^LEAK"
p415 "no prayer event id, record kind or setting in any backed-up or shared place" "$(val "$r" LEAKS)" "0"
r=$(hook --es test_p412b "backup,newphone,restore:right"); p415 "a new phone restores the box with the code" "$(val "$r" RESTORE_CODE)" "OK"
r=$(hook --es test_p415 get); p415 "the marks and private XP came back exactly" "$(val "$r" PRAYER_ON)/$(val "$r" PRIVATE_XP)/$(val "$r" LIVE_MARKS)/$(val "$r" MARK_CLAIMS)" "true/24/3/3"
adb shell am force-stop $PKG; sleep 2
timeout 60 adb shell am start -W -n $ACT > /dev/null; sleep 8
r=$(hook --es test_p415 get); [ -z "$r" ] && { sleep 10; r=$(hook --es test_p415 get); }
p415 "private XP survives a restart" "$(val "$r" PRIVATE_XP)" "24"
# ChatGPT closeout F01: an action decided on screen (generation captured), delayed past a box restore, is refused.
r=$(hook --es test_p415 capture); p415 "an action captures the box generation" "$(val "$r" CAPTURED)" "true"
r=$(hook --es test_p412b "restore:right"); p415 "a box restore lands in between" "$(val "$r" RESTORE_CODE)" "OK"
r=$(hook --es test_p415 "markcaptured:0:fajr,deletecaptured"); p415 "the delayed mark and delete are refused, nothing changed" "$(val "$r" MARK_CAPTURED)/$(val "$r" DELETE_CAPTURED)/$(val "$r" PRIVATE_XP)/$(val "$r" LIVE_MARKS)" "BOX-E46/BOX-E46/24/3"
# The real Settings > Habits page renders (route), no crash.
timeout 60 adb shell am start -W -n $ACT --es open_route settings/habits > /dev/null; sleep 6
check p415-settings
# P4-12b closeout (E44 smoke step + key rule L4): after a new code, a new phone with only the OLD code is told the newest
# copy needs the other code (nothing changes); "Restore the older copy" works; then the NEW code restores the newest copy
# and becomes the code in use. No game backup after the rotation: a second same-day backup replaces the day's backup
# file, so the old-key copy is no longer named by any kept backup and is pruned (by design, P4-12b prune rule).
r=$(hook --es test_p412b "rotate,newphone,restore:old"); echo "$r" | grep -E "^(ROTATE|RESTORE)"
p415 "old code on a new phone: E44, nothing restored" "$(val "$r" ROTATE_RESULT)/$(val "$r" RESTORE_CODE)/$(val "$r" BOX_ON)" "OK/BOX-E44/false"
r=$(hook --es test_p412b "restoreolder:old"); p415 "Restore the older copy (the owner's choice)" "$(val "$r" RESTORE_CODE)/$(val "$r" BOX_ON)" "OK/true"
r=$(hook --es test_p412b "restore:right,checkcode:right"); p415 "the newest copy with the new code on a box that is on (L4): its code is now the one in use" "$(val "$r" RESTORE_CODE)/$(val "$r" CHECK_CODE)/$(val "$r" BOX_ON)" "OK/OK/true"
r=$(hook --es test_p412b "backup,newphone,restore:right"); p415 "after the next backup, another new phone opens it with the new code (no E44)" "$(val "$r" BACKUP)/$(val "$r" RESTORE_CODE)" "ok/OK"
r=$(hook --es test_p415 "delete"); p415 "Delete prayer data: marks gone, claims kept" "$(val "$r" DELETE)/$(val "$r" PRIVATE_XP)/$(val "$r" LIVE_MARKS)/$(val "$r" MARK_CLAIMS)/$(val "$r" PRAYER_ON)" "OK/0/0/3/false"
hook --es test_p412b reset > /dev/null
check p415
echo "P4-15 device checks failed: $p415_fail"
crashes=$((crashes + p415_fail))
fi
if smoke_want "P4-16"; then
step "P4-16 gym visits and fitness rules (D162), Hobbies Test only"
# A SYNTHETIC public sample spot and injected readings only; the hook never prints spots, readings, times or dates. Visits
# go through the real fitness store on the real private box: one visit per game day whatever the route, undo stops
# counting, automatic stays count only after a confirmed 30-minute stay, the saved hero never moves, nothing private lands
# in a backed-up or shared place, a new phone gets visits back with the recovery code, and the 14-day test window cleans up.
p416_fail=0
p416() { if [ "$2" = "$3" ]; then echo "P4-16 ok: $1"; else echo "P4-16 FAILED: $1 (got '$2', expected '$3')"; p416_fail=$((p416_fail + 1)); fi; }
adb shell pm grant $PKG android.permission.ACCESS_FINE_LOCATION 2>/dev/null
adb shell pm grant $PKG android.permission.ACCESS_COARSE_LOCATION 2>/dev/null
adb shell pm grant $PKG android.permission.ACCESS_BACKGROUND_LOCATION 2>/dev/null
r=$(hook --es test_p412b "reset,on"); p416 "the private box is on" "$(val "$r" BOX_ON)" "true"
r=$(hook --es test_p416 "clock:0,on"); echo "$r" | grep -E "^(ON|SPOT|FITNESS_ON|SPOTS)="
p416 "fitness on with one (synthetic) gym spot" "$(val "$r" FITNESS_ON)/$(val "$r" SPOTS)" "true/1"
r=$(hook --es test_p416 "fix:far,checkin"); p416 "too far: Couldn't confirm the place" "$(val "$r" CHECKIN)/$(val "$r" LIVE_VISITS)" "FIT-E04/0"
r=$(hook --es test_p416 "fix:mock,checkin"); p416 "a mock location never checks" "$(val "$r" CHECKIN)/$(val "$r" LIVE_VISITS)" "FIT-E04/0"
r=$(hook --es test_p416 "fix:in,checkin"); p416 "inside the circle: one checked visit, 40 XP" "$(val "$r" CHECKIN)/$(val "$r" LIVE_VISITS)/$(val "$r" GYM_XP)" "OK/1/40"
r=$(hook --es test_p416 "checkin,visit:0:tap,visit:0:auto"); p416 "one visit per game day, whatever the route" "$(val "$r" LIVE_VISITS)/$(val "$r" VISIT_CLAIMS)/$(val "$r" GYM_XP)" "1/1/40"
p416 "gym visits never change the saved hero" "$(val "$r" HERO_HASH)" "$(val "$r" HERO_HASH_BEFORE)"
r=$(hook --es test_p416 "unvisit:0"); p416 "Undo: the XP stops counting, the claim stays" "$(val "$r" GYM_XP)/$(val "$r" VISIT_CLAIMS)" "0/1"
r=$(hook --es test_p416 "visit:0:tap"); p416 "marked again: the same claim counts again (paid once)" "$(val "$r" VISIT)/$(val "$r" GYM_XP)/$(val "$r" VISIT_CLAIMS)" "OK/40/1"
r=$(hook --es test_p416 "visit:3:tap"); p416 "3 days ago can't be changed" "$(val "$r" VISIT)/$(val "$r" LIVE_VISITS)" "FIT-E01/1"
# Automatic stay (the test switch, 14-day window): enter, a confirmed reading after 31 minutes = one automatic visit.
r=$(hook --es test_p416 "clock:1440,auto:on,fix:in,event:enter"); p416 "automatic check on; enter opens a stay" "$(val "$r" AUTO)/$(val "$r" AUTO_ACTIVE)/$(val "$r" PRESENCE)" "OK/true/1"
r=$(hook --es test_p416 "clock:1471,event:alarm"); p416 "a confirmed 30-minute stay counts one automatic visit" "$(val "$r" EVENT)/$(val "$r" LIVE_VISITS)/$(val "$r" AUTO_METHODS)/$(val "$r" PRESENCE)" "count:OK/2/1/0"
hook --es test_p416 "clock:2880,event:enter" > /dev/null
r=$(hook --es test_p416 "fix:far,clock:2911,event:alarm"); p416 "a pass-by (outside at the check) never counts" "$(val "$r" EVENT)/$(val "$r" LIVE_VISITS)/$(val "$r" PRESENCE)" "close/2/0"
hook --es test_p416 "fix:in,clock:2920,event:enter" > /dev/null
r=$(hook --es test_p416 "clock:2930,event:alarm"); p416 "too short a stay waits, counts nothing yet" "$(val "$r" EVENT)/$(val "$r" LIVE_VISITS)/$(val "$r" PRESENCE)" "wait/2/1"
r=$(hook --es test_p416 "clock:3200,event:alarm"); p416 "a stale stay (over 4 hours) closes without a visit" "$(val "$r" EVENT)/$(val "$r" LIVE_VISITS)/$(val "$r" PRESENCE)" "close/2/0"
p416 "automatic visits never change the saved hero" "$(val "$r" HERO_HASH)" "$(val "$r" HERO_HASH_BEFORE)"
# Backup, then a leak check over every backed-up or shared place, then a new phone restores the box with the code.
r=$(hook --es test_p412b backup); p416 "a game backup with the box pointer is written" "$(val "$r" BACKUP)/$(val "$r" DAILY_HAS_POINTER)" "ok/true"
r=$(hook --es test_p416 leakcheck); echo "$r" | grep -E "^LEAK"
p416 "no gym id, record kind, spot or setting in any backed-up or shared place" "$(val "$r" LEAKS)" "0"
r=$(hook --es test_p412b "backup,newphone,restore:right"); p416 "a new phone restores the box with the code" "$(val "$r" RESTORE_CODE)" "OK"
r=$(hook --es test_p416 "clock:2880,reconcile"); p416 "visits and gym XP came back exactly" "$(val "$r" FITNESS_ON)/$(val "$r" LIVE_VISITS)/$(val "$r" VISIT_CLAIMS)" "true/2/2"
# The Settings > Habits page (with the Fitness card) renders, no crash.
hook --es test_p416 "clock:0" > /dev/null
timeout 60 adb shell am start -W -n $ACT --es open_route settings/habits > /dev/null; sleep 6
check p416-settings
# 14 days later the Hobbies Test window ends by itself: detection off, the saved spot deleted (C09 cleanup).
r=$(hook --es test_p416 "clock:22000,daychange"); p416 "after 14 days the day change alone switches the test off and removes the spot" "$(val "$r" AUTO_ACTIVE)/$(val "$r" SPOTS)/$(val "$r" PRESENCE)" "false/0/0"
r=$(hook --es test_p416 "clock:0,delete"); p416 "Delete fitness data: visits gone, claims kept" "$(val "$r" DELETE)/$(val "$r" GYM_XP)/$(val "$r" LIVE_VISITS)/$(val "$r" VISIT_CLAIMS)/$(val "$r" FITNESS_ON)" "OK/0/0/2/false"
hook --es test_p412b reset > /dev/null
check p416
echo "P4-16 device checks failed: $p416_fail"
crashes=$((crashes + p416_fail))
fi
if smoke_want "P4-15b"; then
step "P4-15b prayer reminders (D166), Hobbies Test only"
# A public sample place and a VIRTUAL clock (no waiting); the hook never prints settings, places, times or dates. Reminders
# go through the real alarm code, notification and private box: off by default and nothing scheduled in Hobbies Test
# without the 14-day test switch, one discreet reminder at the start of a switched-on prayer's time, none once marked,
# silent while driving, re-armed after a box restore, nothing after the test window ends, the kill switch cancels the real
# system alarm.
p415b_fail=0
p415b() { if [ "$2" = "$3" ]; then echo "P4-15b ok: $1"; else echo "P4-15b FAILED: $1 (got '$2', expected '$3')"; p415b_fail=$((p415b_fail + 1)); fi; }
adb shell pm grant $PKG android.permission.POST_NOTIFICATIONS 2>/dev/null
r=$(hook --es test_p412b "reset,on"); p415b "the private box is on" "$(val "$r" BOX_ON)" "true"
r=$(hook --es test_p415 "setup"); p415b "prayer tracking on (sample place)" "$(val "$r" PRAYER_ON)" "true"
r=$(hook --es test_p415b "realclock,rearm"); p415b "off by default: no reminder, nothing scheduled" "$(val "$r" REM_ON)/$(val "$r" ARMED)/$(val "$r" ALARM_REGISTERED)/$(val "$r" SHOWN)" "false/false/false/false"
r=$(hook --es test_p415b "clock:dhuhr:-60,driving:off,remind:dhuhr-maghrib,expect:dhuhr"); echo "$r" | grep -E "^(REMIND|CLOCK|REM_ON|TEST_WINDOW|ARMED)"
p415b "two reminders on: the 14-day test window opens, saving sets the alarm for the first one" "$(val "$r" REMIND)/$(val "$r" REM_ON)/$(val "$r" TEST_WINDOW)/$(val "$r" ARMED_MATCH)" "OK/true/true/true"
r=$(hook --es test_p415b "clock:dhuhr:1,fire,expect:maghrib"); echo "$r" | grep -E "^(FIRED|SHOWN|NEUTRAL|SECRET|LOCAL_ONLY|SILENT|ARMED)"
p415b "at the start of the time: one discreet reminder, then the next alarm" "$(val "$r" FIRED)/$(val "$r" SHOWN)/$(val "$r" NEUTRAL)/$(val "$r" ARMED_MATCH)" "true/true/true/true"
p415b "hidden on the lock screen and never mirrored to a watch" "$(val "$r" SECRET)/$(val "$r" LOCAL_ONLY)" "true/true"
p415b "daytime, not driving: with its normal sound" "$(val "$r" SILENT)" "false"
r=$(hook --es test_p415b "mark:dhuhr"); p415b "marking the prayer removes the shown reminder" "$(val "$r" MARK)/$(val "$r" SHOWN)" "OK/false"
r=$(hook --es test_p415b "clock:dhuhr:2,fire"); p415b "a marked prayer is never reminded again" "$(val "$r" FIRED)/$(val "$r" SHOWN)" "false/false"
r=$(hook --es test_p415b "clock:maghrib:0,mark:maghrib,fire"); p415b "already marked when its time starts: no reminder" "$(val "$r" FIRED)/$(val "$r" SHOWN)" "false/false"
r=$(hook --es test_p415b "remind:asr,clock:asr:1,driving:on,fire"); p415b "while driving: shown silently" "$(val "$r" FIRED)/$(val "$r" SHOWN)/$(val "$r" SILENT)" "true/true/true"
hook --es test_p415b "driving:off" > /dev/null
r=$(hook --es test_p412b "backup,newphone"); p415b "a new phone without the box" "$(val "$r" NEWPHONE)" "true"
r=$(hook --es test_p415b "clock:asr:-30,afterchange"); p415b "no box: the alarm is cancelled and the reminder removed" "$(val "$r" ARMED)/$(val "$r" SHOWN)" "false/false"
r=$(hook --es test_p412b "restore:right"); p415b "the box is restored with the code" "$(val "$r" RESTORE_CODE)" "OK"
r=$(hook --es test_p415b "clock:asr:-30,afterchange,expect:maghrib"); p415b "after the restore the reminders come back and the alarm is set again (the reminder already shown is not repeated)" "$(val "$r" REM_ON)/$(val "$r" ARMED_MATCH)" "true/true"
r=$(hook --es test_p415b "clockexpired,rearm"); p415b "after 14 days Hobbies Test schedules nothing" "$(val "$r" TEST_WINDOW)/$(val "$r" REM_ON)/$(val "$r" ARMED)" "false/false/false"
r=$(hook --es test_p415b "fire"); p415b "and shows nothing" "$(val "$r" FIRED)/$(val "$r" SHOWN)" "false/false"
r=$(hook --es test_p415b "realclock,remind:isha"); p415b "real clock: saving registers a real system alarm" "$(val "$r" ARMED)/$(val "$r" ALARM_REGISTERED)" "true/true"
# Notification permission taken away (Android restarts the app): nothing shows, the reminders keep going.
adb shell pm revoke $PKG android.permission.POST_NOTIFICATIONS 2>/dev/null; sleep 2
r=$(hook --es test_p415b "clock:isha:1,fire"); p415b "no notification permission: nothing shown, the next alarm still set" "$(val "$r" FIRED)/$(val "$r" SHOWN)/$(val "$r" ARMED)" "false/false/true"
adb shell pm grant $PKG android.permission.POST_NOTIFICATIONS 2>/dev/null
r=$(hook --es test_p415b "realclock,testin,off"); p415b "the kill switch cancels the system alarm and a pending test reminder" "$(val "$r" REM_ON)/$(val "$r" TEST_WINDOW)/$(val "$r" ARMED)/$(val "$r" ALARM_REGISTERED)/$(val "$r" TEST_ALARM_REGISTERED)" "false/false/false/false/false"
r=$(hook --es test_p415b "testreminder"); p415b "the Hobbies Test sample reminder shows the same discreet note" "$(val "$r" TEST_REMINDER)/$(val "$r" NEUTRAL)" "true/true"
r=$(hook --es test_p415 leakcheck); echo "$r" | grep -E "^LEAK"
p415b "no prayer id, record kind or setting in any backed-up or shared place" "$(val "$r" LEAKS)" "0"
# The settings page with the reminder switches and the notification's target (the Habits screen) render, no crash.
timeout 60 adb shell am start -W -n $ACT --es open_route settings/habits > /dev/null; sleep 6
check p415b-settings
timeout 60 adb shell am start -W -n $ACT --es open_route habits > /dev/null; sleep 6
check p415b-habits
hook --es test_p415b "clear,realclock" > /dev/null
hook --es test_p412b reset > /dev/null
check p415b
echo "P4-15b device checks failed: $p415b_fail"
crashes=$((crashes + p415b_fail))
fi
if smoke_want "P4-13b"; then
step "P4-13b AI Workshop (D160), Hobbies Test only, on the free mock"
# The owner's "Do this first" puts a companion ahead of a hero and a boss victory without changing any key; the Workshop
# page's texts come only from its fixed tables (nothing from a target, entitlement, job ID or key; CI logs are public).
p413b_fail=0
p413b() { if [ "$2" = "$3" ]; then echo "P4-13b ok: $1"; else echo "P4-13b FAILED: $1 (got '$2', expected '$3')"; p413b_fail=$((p413b_fail + 1)); fi; }
r=$(hook --es test_p413 get)
if [ "$(val "$r" HISTORY_SET)" != "true" ]; then hook --es test_create_hero MONK | head -3; fi
# Room for exactly two mock pictures this month (as in the P4-13 section): the order decides who waits.
r=$(hook --es test_p413 "ceiling:2000,run,get"); sends0=$(val "$r" SENDS); committed0=$(val "$r" COMMITTED)
r=$(hook --es test_p413 "ceiling:$((committed0 + 110)),plan:companion:b1,plan:boss:b1,plan:hero:b1")
r=$(hook --es test_p413 "first:lab.p4-13.companion-b1"); echo "$r" | grep -E "^PRIORITY"
p413b "Do this first on the companion: done, same job and keys" "$(val "$r" PRIORITY)/$(val "$r" PRIORITY_KEYS_SAME)" "DONE/true"
r=$(hook --es test_p413 workshop); echo "$r" | grep -E "^WS_"
p413b "the Workshop shows the companion first, fixed texts only" "$(val "$r" WS_LINES | cut -d'|' -f1)" "Companion evolution/Your art is on its way/first"
p413b "no target, entitlement, job ID or key in any Workshop text" "$(val "$r" WS_LEAK)" "false"
# The real page renders on the device (reviews A-3 / B-4): opened by its route, composed, its lines listed, no crash.
timeout 60 adb shell am start -W -n $ACT --es open_route settings/workshop > /dev/null; sleep 7
check p413b-workshop
r=$(hook --es test_p413 workshop)
p413b "the AI Workshop page is shown and lists its lines" "$(val "$r" WS_PAGE_SHOWN)/$([ "$(val "$r" WS_PAGE_LINES)" -ge 3 ] 2>/dev/null && echo 3+ || val "$r" WS_PAGE_LINES)" "true/3+"
r=$(hook --es test_p413 run); echo "$r" | grep -E "^(RUN_|SENDS|SEND_ORDER)"
p413b "two sends this month: the marked companion, then the hero" "$(( $(val "$r" SENDS) - sends0 ))/$(val "$r" SEND_ORDER | awk -F'>' '{print $(NF-1)">"$NF}')" "2/companion>hero"
p413b "the boss victory waits for budget (never dropped)" "$(val "$r" RUN_DEFERRED)" "1"
r=$(hook --es test_p413 "normal:lab.p4-13.companion-b1"); p413b "a finished picture can't be re-ordered" "$(val "$r" PRIORITY)" "REFUSED"
r=$(hook --es test_p413 "ceiling:2000,run")
echo "P4-13b checks failed: $p413b_fail"
crashes=$((crashes + p413b_fail))
fi
if smoke_want "P4-17"; then
step "P4-17a Phase 4 vertical slice (D164, C06): +1 -> entitlement -> picture -> offline -> backup/restore -> reveal"
# One synthetic title goes the whole way on the FREE in-app mock (Hobbies Test only, nothing paid or sent outside the
# phone): a real +1 earns a stable loot reward booked once in the ledger; that earned reward plans one picture; a full
# month makes it wait; a held try (no answer) reserves its worst case; a late answer that arrives while ANOTHER save is
# on the phone is never stored there; back in its own save the picture is stored once, verified and owned; it opens with
# the network off; it survives an exact backup and restore onto "a new phone"; the reveal is interrupted, then shown
# once and pays nothing; a restore from before the +1 never rewinds what was spent.
p417_fail=0
p417() { if [ "$2" = "$3" ]; then echo "P4-17 ok: $1"; else echo "P4-17 FAILED: $1 (got '$2', expected '$3')"; p417_fail=$((p417_fail + 1)); fi; }
p417_newest() { adb shell "run-as $PKG sh -c 'ls files/backups/'" | tr -d '\r' | grep '^hobbies-.*\.json$' | sort | tail -1; }
r=$(hook --es test_p413 get)
if [ "$(val "$r" HISTORY_SET)" != "true" ]; then hook --es test_create_hero MONK | head -3; fi
hook --es test_backup_now 1 | head -2
b=$(p417_newest); adb shell "run-as $PKG sh -c 'cp files/backups/$b files/p417-before.json'"
# 1. +1 -> a stable entitlement, booked once.
r=$(hook --es test_p417 earn); echo "$r" | grep -E "^(SLICE_ITEM|PLUSES|ENT|ENT_)"
p417 "a real +1 earned a stable loot reward (claimed)" "$(val "$r" ENT_CLAIMED)/$(val "$r" ENT | cut -d: -f1)" "true/drop"
p417 "the reward is booked once in the ledger, as loot" "$(val "$r" ENT_ENTRIES)/$(val "$r" ENT_CLS)" "1/encounter-loot"
c0=$(val "$r" COMMITTED); s0=$(val "$r" SENDS)
# 2. job from the earned entitlement; a full month makes it wait (budget recovery next).
r=$(hook --es test_p417 "budget_full,plan,run"); echo "$r" | grep -E "^(PLAN|JOB_|TRY|RUN_|BUDGET_ROOM|OTHER_ASKABLE|SCRIPT_LEFT)"
p417 "the slice's sends are its own (no other waiting job, no leftover mock step) and the month has room to come back" "$(val "$r" OTHER_ASKABLE)/$(val "$r" SCRIPT_LEFT)/$(val "$r" BUDGET_ROOM)" "0/0/true"
p417 "the picture is planned from the earned reward" "$(val "$r" PLAN)" "ADDED"
p417 "a full month: the picture waits, nothing sent" "$(val "$r" JOB_STATE)/$(val "$r" SLICE_TRIES)/$(val "$r" SENDS)" "DEFERRED_BUDGET/0/$s0"
r=$(hook --es test_p417 plan)
p417 "planning again adds nothing" "$(val "$r" PLAN)/$(val "$r" JOB_COUNT)" "EXISTING/1"
# 3. budget back; the try gets no answer: held at its worst case (the reservation).
r=$(hook --es test_p417 "budget_back,script:timeout,run"); echo "$r" | grep -E "^(JOB_|TRY|COMMITTED|SENDS)"
p417 "budget back: sent once, no answer, held at its worst case" "$(val "$r" JOB_STATE)/$(val "$r" TRY)/$(val "$r" SLICE_TRIES)" "NEEDS_REVIEW/held/0/5/1"
p417 "the reservation is booked (5 cents held)" "$(( $(val "$r" COMMITTED) - c0 ))" "5"
# 4. a backup of the save with the earned reward and the held try; the same file as ANOTHER save (another history).
hook --es test_backup_now 1 | head -2
b=$(p417_newest); adb shell "run-as $PKG sh -c 'cp files/backups/$b files/p417-mid.json'"
r=$(hook --es test_p417 "other_save:p417-mid.json")
p417 "another save prepared (only the hero's start time differs)" "$(val "$r" OTHER)" "written"
r=$(hook --es test_restore_file p417-other.json); echo "$r" | head -3
p417 "another save restored" "$(val "$r" RESTORE)" "Restored"
# 5. stale callback: the late answer (with its picture) arrives now; it is never stored into this other save.
r=$(hook --es test_p417 "late,run"); echo "$r" | grep -E "^(LATE|JOB_|TRY|ROWS|COMMITTED|SENDS)"
p417 "the late answer arrived at the journal" "$(val "$r" LATE)" "true"
p417 "another save: the job is set aside, nothing stored here, nothing sent" "$(val "$r" JOB_STATE)/$(val "$r" ROWS)/$(val "$r" SLICE_TRIES)/$(val "$r" SENDS)" "STALE_DEPENDENCY/0/1/$((s0 + 1))"
p417 "the late answer settled the held try: spending not rewound, nothing added" "$(val "$r" TRY)/$(( $(val "$r" COMMITTED) - c0 ))" "settled/5/0/5"
# 6. the own save comes back: planned again (same key) -> the journal's answer -> validated, stored, verified, owned.
r=$(hook --es test_restore_file p417-mid.json); p417 "the own save restored" "$(val "$r" RESTORE)" "Restored"
r=$(hook --es test_p417 "plan,run"); echo "$r" | grep -E "^(PLAN|JOB_|ROW|FILE_OK|SLICE_TRIES|COMMITTED|SENDS)"
p417 "planned again in its own save: revived with the same key" "$(val "$r" PLAN)/$(val "$r" JOB_COUNT)/$(val "$r" JOB_ATTEMPT)" "REVIVED/1/1"
p417 "the picture is stored: ready, verified file, owned by the reward and the job" "$(val "$r" JOB_STATE)/$(val "$r" ROW_STATE)/$(val "$r" FILE_OK)/$(val "$r" ROW_OWNED)" "READY/READY/true/true"
p417 "paid once: one try, no second send, 5 cents in all" "$(val "$r" SLICE_TRIES)/$(val "$r" SENDS)/$(( $(val "$r" COMMITTED) - c0 ))" "1/$((s0 + 1))/5"
p417 "the reward is still booked once" "$(val "$r" ENT_CLAIMED)/$(val "$r" ENT_ENTRIES)" "true/1"
# 7. offline display, then an exact backup and restore onto "a new phone" with the network off.
adb shell svc wifi disable; adb shell svc data disable; sleep 4
r=$(hook --es test_p417 get)
p417 "network off: the picture opens from the phone's own file" "$(val "$r" OPENS)" "64x64"
p417 "it waits to be revealed (not revealed yet)" "$(val "$r" PENDING_REVEAL)/$(val "$r" ROW_REVEALED)" "1/false"
r=$(hook --es test_p412 folder_backup); p417 "backup with pictures made" "$(val "$r" FOLDER_BACKUP)" "ok"
r=$(hook --es test_p412 "newphone,restore_folder"); echo "$r" | grep -E "^(RESTORE|MANIFEST_IS_FILE|SAVE_IS_FILE)"
p417 "new phone, network off: exact restore (pictures and save are the file's)" "$(val "$r" RESTORE)/$(val "$r" MANIFEST_IS_FILE)/$(val "$r" SAVE_IS_FILE)" "Restored/true/true"
r=$(hook --es test_p417 "run,get")
p417 "after the restore: verified, opens offline, still waiting for its reveal, nothing sent" "$(val "$r" ROW_STATE)/$(val "$r" FILE_OK)/$(val "$r" OPENS)/$(val "$r" PENDING_REVEAL)/$(val "$r" SENDS)" "READY/true/64x64/1/$((s0 + 1))"
p417 "after the restore: still owned, the reward still booked once" "$(val "$r" ROW_OWNED)/$(val "$r" ENT_ENTRIES)" "true/1"
adb shell svc wifi enable; adb shell svc data enable; sleep 2
# 8. the reveal: interrupted first (the app dies before the marker is written), then once; it pays nothing.
rp0=$(val "$r" REWARD_PRINT)
adb shell "run-as $PKG rm -f files/test_hook_result.txt files/p417-shown.txt"
timeout 20 adb shell am start -n $ACT > /dev/null; sleep 3
timeout 30 adb shell am broadcast -n $PKG/com.hobbies.tracker.backup.TestHookReceiver --es test_p417 kill_reveal > /dev/null
gone=no; for i in $(seq 1 30); do sleep 2; if [ -z "$(adb shell pidof $PKG | tr -d '\r')" ]; then gone=yes; break; fi; done
p417 "the app was killed during the reveal" "$gone" "yes"
r=$(hook --es test_p417 get)
p417 "interrupted reveal: shown, not marked, still waiting after the restart" "$(val "$r" SHOWN_BEFORE)/$(val "$r" ROW_REVEALED)/$(val "$r" PENDING_REVEAL)" "true/false/1"
# Review A 2 / B 4: the check above holds by construction (the marker is the only record); the real one is next: the
# marker is written and the app dies at once; after a cold start it must still be there.
adb shell "run-as $PKG rm -f files/test_hook_result.txt"
timeout 20 adb shell am start -n $ACT > /dev/null; sleep 3
timeout 30 adb shell am broadcast -n $PKG/com.hobbies.tracker.backup.TestHookReceiver --es test_p417 reveal_kill > /dev/null
gone=no; for i in $(seq 1 30); do sleep 2; if [ -z "$(adb shell pidof $PKG | tr -d '\r')" ]; then gone=yes; break; fi; done
p417 "the app was killed right after the reveal was marked" "$gone" "yes"
r=$(hook --es test_p417 get)
p417 "the reveal: marked once, kept after a cold start, nothing left waiting" "$(val "$r" ROW_REVEALED)/$(val "$r" PENDING_REVEAL)" "true/0"
p417 "revealing paid nothing (claims, ledger, balances unchanged)" "$(val "$r" REWARD_PRINT)" "$rp0"
r=$(hook --es test_p417 reveal)
p417 "revealing again does nothing" "$(val "$r" REVEALED)/$(val "$r" REWARD_PRINT)" "0/$rp0"
# 9. the reveal survives an exact backup and restore.
hook --es test_p412 folder_backup > /dev/null
r=$(hook --es test_p412 "newphone,restore_folder"); p417 "restore after the reveal" "$(val "$r" RESTORE)" "Restored"
r=$(hook --es test_p417 get)
p417 "after the restore: still revealed, not shown again, nothing paid" "$(val "$r" ROW_REVEALED)/$(val "$r" PENDING_REVEAL)/$(val "$r" REWARD_PRINT)" "true/0/$rp0"
# 10. a game restore from before the +1: the reward goes, the money stays spent, nothing is sent again or revealed.
r=$(hook --es test_restore_file p417-before.json); p417 "restore from before the +1" "$(val "$r" RESTORE)" "Restored"
r=$(hook --es test_p417 "run,get"); echo "$r" | grep -E "^(ENT_|JOB_|ROW|PENDING|COMMITTED|SENDS|RUN_REATTACHED)"
p417 "before the +1: the reward is not earned; the paid picture is stored again from its job, owned, not revealed for this save" "$(val "$r" ENT_CLAIMED)/$([ "$(val "$r" RUN_REATTACHED)" -ge 1 ] 2>/dev/null && echo 1+ || val "$r" RUN_REATTACHED)/$(val "$r" ROW_STATE)/$(val "$r" ROW_OWNED)/$(val "$r" PENDING_REVEAL)" "false/1+/READY/true/0"
p417 "a game restore never rewinds spending; nothing sent again" "$(( $(val "$r" COMMITTED) - c0 ))/$(val "$r" SENDS)" "5/$((s0 + 1))"
r=$(hook --es test_p417 plan)
p417 "no picture is planned for a reward this save has not earned" "$(val "$r" PLAN)" "REFUSED_NOT_EARNED"
r=$(hook --es test_plus_one 1); p417 "core: +1 after the slice" "$(val "$r" PLUS)" "ok"
check p417
echo "P4-17 checks failed: $p417_fail"
crashes=$((crashes + p417_fail))
fi
if smoke_want "P4-14b"; then
step "P4-14b favourite hobby and Cozy (D157, D158), Hobbies Test only"
# Through the real store: the update brings no marks; a favourite pick and the Cozy switch each go through one reward
# round (safety copy first, once); both survive a restart; a backup is the current format (15 or later) with the marks and an older app refuses it.
p414b_fail=0
p414b() { if [ "$2" = "$3" ]; then echo "P4-14b ok: $1"; else echo "P4-14b FAILED: $1 (got '$2', expected '$3')"; p414b_fail=$((p414b_fail + 1)); fi; }
# (The update checks run in the update block above, before the older build's hero copy is removed.)
r=$(hook --es test_p414b get)
if [ "$(val "$r" CAN_MARK)" != "true" ]; then hook --es test_create_hero MONK | head -3; sleep 3; r=$(hook --es test_p414b get); fi
p414b "a set-up hero can take marks" "$(val "$r" CAN_MARK)" "true"
p414b "no marks yet" "$(val "$r" FAVS)/$(val "$r" MODES)/$(val "$r" SAFETY_COPIES)" "0/0/0"
# Fail closed: when the safety copy can't be written, nothing changes. A read-only hero refuses the pick too.
r=$(hook --es test_p414b "fault:copy,fav:DECK"); echo "$r" | grep -E "^(FAULT|FAV|FAVS|SAFETY)"
p414b "safety copy fails: the pick is refused, nothing written" "$(val "$r" FAV_RESULT)/$(val "$r" FAVS)/$(val "$r" SAFETY_COPIES)" "NO_BACKUP/0/0"
r=$(hook --es test_p414b "readonly:on,fav:DECK,cozy:on,readonly:off"); echo "$r" | grep -E "^(READONLY|FAV|COZY|FAVS|MODES)"
p414b "a read-only hero refuses a pick and the Cozy switch" "$(val "$r" FAV_RESULT)/$(val "$r" COZY_RESULT)/$(val "$r" FAVS)/$(val "$r" MODES)" "BLOCKED/BLOCKED/0/0"
r=$(hook --es test_p414b fav:DECK); echo "$r"
p414b "favourite picked through the real store" "$(val "$r" FAV_RESULT)/$(val "$r" FAV)" "DONE/DECK"
p414b "the safety copy was written first (once)" "$(val "$r" SAFETY_COPIES)" "1"
p414b "favourite earns x1.2, the old class moment x1.0" "$(val "$r" RATE_DECK)/$(val "$r" RATE_QUICK)" "1.2/1.0"
p414b "the pick records the class it came from" "$( [ -n "$(val "$r" FAV_CLASS)" ] && [ "$(val "$r" FAV_CLASS)" != "null" ] && echo yes || echo no)" "yes"
p414b "books balance after the pick" "$(val "$r" BOOKS)" "true"
r=$(hook --es test_p414b copycheck); echo "$r" | grep -E "^COPY_"
p414b "the safety copy holds the hero from before the first mark" "$(val "$r" COPY_FOUND)/$(val "$r" COPY_HAS_HERO)/$(val "$r" COPY_HAS_NO_MARKS)" "true/true/true"
r=$(hook --es test_p414b cozy:on); echo "$r" | grep -E "^(COZY|MODES|SAFETY|BOOKS|MISSED)"
p414b "Cozy switched on" "$(val "$r" COZY_RESULT)/$(val "$r" COZY)/$(val "$r" MODES)" "DONE/true/1"
p414b "no second safety copy" "$(val "$r" SAFETY_COPIES)" "1"
adb shell am force-stop $PKG; sleep 2
timeout 60 adb shell am start -W -n $ACT > /dev/null; sleep 8
r=$(hook --es test_p414b get); [ -z "$r" ] && { sleep 10; r=$(hook --es test_p414b get); }
p414b "favourite and Cozy survive a restart" "$(val "$r" FAV)/$(val "$r" COZY)" "DECK/true"
r=$(hook --es test_p414b look:next); echo "$r" | grep -E "^(LOOK|LOOKS)"
p414b "a class change is a look mark" "$(val "$r" LOOK_RESULT)/$(val "$r" LOOKS)" "DONE/1"
rb=$(hook --es test_backup_now 1); echo "$rb" | head -3
p414bnewest=$(adb shell "run-as $PKG sh -c 'ls files/backups/'" | tr -d '\r' | grep '^hobbies-.*\.json$' | sort | tail -1)
r=$(hook --es test_p414b "backupfile:$p414bnewest"); echo "$r" | grep -E "^(BACKUP_|OLDER_)"
p414b "the backup is the current format ($BACKUP_FORMAT_NOW, 15 or later)" "$(val "$r" BACKUP_FORMAT)" "$BACKUP_FORMAT_NOW"
p414b "the backup carries the marks exactly" "$(val "$r" BACKUP_HAS_MARKS)/$(val "$r" BACKUP_MARKS_EQUAL)" "true/true"
p414b "an older app (format 14) refuses it" "$(val "$r" OLDER_APP_REFUSES)" "true"
r=$(hook --es test_p414b cozy:off)
p414b "Cozy switched off again" "$(val "$r" COZY_RESULT)/$(val "$r" COZY)/$(val "$r" MODES)" "DONE/false/2"
# ChatGPT closeout F05: the current-format backup (all three mark lists) restored through the real restore, compared exactly.
r=$(hook --es test_p414b "restorefile:$p414bnewest"); echo "$r" | grep -E "^(RESTORE|RESTORED|FAVS|LOOKS|MODES|COZY|BOOKS)"
p414b "the restored file is the current format with favourite, look and Cozy marks" "$(val "$r" RESTORE_FILE_FORMAT)/$(val "$r" RESTORE_FILE_MARKS)" "$BACKUP_FORMAT_NOW/1/1/1"
p414b "current-format restore through the real restore" "$(val "$r" RESTORE_RESULT)" "Restored"
p414b "the restored hero has exactly the file's marks and class" "$(val "$r" RESTORED_MARKS_EXACT)/$(val "$r" RESTORED_CLASS_EXACT)" "true/true"
p414b "the restored hero is exactly the file's hero" "$(val "$r" RESTORED_HERO_EXACT)" "true"
p414b "after the restore: Cozy on again, one favourite, one look" "$(val "$r" COZY)/$(val "$r" FAVS)/$(val "$r" LOOKS)/$(val "$r" MODES)" "true/1/1/1"
p414b "books balance at the end" "$(val "$r" BOOKS)" "true"
timeout 60 adb shell am start -W -n $ACT --es open_route settings/goals > /dev/null; sleep 4
dump_ui p414b-goals > /dev/null
p414b "Settings > Goals shows the Cozy switch" "$(grep -c 'Cozy mode' smoke/p414b-goals-ui.xml | awk '{print ($1>0)?"yes":"no"}')" "yes"
check p414b
echo "P4-14b device checks failed: $p414b_fail"
crashes=$((crashes + p414b_fail))

fi
if smoke_want "P5-01"; then
step "P5-01 story rails (D170), Hobbies Test only"
# Off by default (no story.db). Switched on by the test hook only: the synthetic world, a real finish through the
# repository and the reward round, then the reconcile: exactly one owed-or-unlocked chapter for one finish, repeated
# reconciles change nothing, the canon survives a restart, goes into the backup (format 16) and comes back exactly through
# the real restore engine; nothing locked passes the spoiler wall or reaches the crash/error texts.
p501_fail=0
p501() { if [ "$2" = "$3" ]; then echo "P5-01 ok: $1"; else echo "P5-01 FAILED: $1 (got '$2', expected '$3')"; p501_fail=$((p501_fail + 1)); fi; }
r=$(hook --es test_p501 get); echo "$r" | grep -E "^(DB|ACTIVE|FP)="
p501 "the story is off by default (no story.db, nothing in the canon)" "$(val "$r" DB)/$(val "$r" ACTIVE)/$(val "$r" FP)" "false/false/empty"
if [ "$(hook --es test_p502a get | grep '^SHOWN=' | cut -d= -f2)" = "nohero" ]; then hook --es test_create_hero MONK | head -2; fi
r=$(hook --es test_p501 "on,seed"); echo "$r" | grep -E "^(SEEDED|DB|ACTIVE|ENTS|VISIBLE|LEAK)="
p501 "switched on and seeded: nothing shown before anything is earned" "$(val "$r" SEEDED)/$(val "$r" DB)/$(val "$r" ACTIVE)/$(val "$r" ENTS)/$(val "$r" VISIBLE)/$(val "$r" LEAK)" "true/true/true/0/0/0"
r=$(hook --es test_p501 finish); echo "$r" | grep -E "^(FINISHED|ENTS|OWED|UNLOCKED|VISIBLE|FP|LEAK)="
p501 "one real finish = exactly one chapter, owed or unlocked" "$(val "$r" FINISHED)/$(val "$r" ENTS)/$(val "$r" OWED)+$(val "$r" UNLOCKED)" "ok/1/$([ "$(val "$r" UNLOCKED)" = 1 ] && echo 0+1 || echo 1+0)"
p501 "nothing locked passes the wall" "$(val "$r" LEAK)" "0"
fp1=$(val "$r" FP)
r=$(hook --es test_p501 "reconcile,reconcile")
p501 "repeated reconciles change nothing" "$(val "$r" FP)/$(val "$r" ENTS)" "$fp1/1"
adb shell am force-stop $PKG; sleep 2; timeout 60 adb shell am start -W -n $ACT > /dev/null; sleep 6
r=$(hook --es test_p501 get)
p501 "the canon survives a restart" "$(val "$r" FP)" "$fp1"
r=$(hook --es test_p501 backup); echo "$r" | grep -E "^(BACKUP|FILE_VERSION|FILE_STORY)="
p501 "the backup is the current format (16+) and carries the story exactly" "$(val "$r" BACKUP)/$(val "$r" FILE_VERSION)/$(val "$r" FILE_STORY)" "ok/$BACKUP_FORMAT_NOW/$fp1"
r=$(hook --es test_p501 touch)
p501 "the canon changed after the backup (so the restore check means something)" "$([ -n "$(val "$r" FP)" ] && [ "$(val "$r" FP)" != "$fp1" ] && echo yes || echo no)" "yes"
r=$(hook --es test_p501 restore); echo "$r" | grep -E "^(RESTORE|FP|ENTS|LEAK)="
p501 "the real restore engine brings it back exactly" "$(val "$r" RESTORE)/$(val "$r" FP)/$(val "$r" ENTS)/$(val "$r" LEAK)" "Restored/$fp1/1/0"
check p501
echo "P5-01 device checks failed: $p501_fail"
crashes=$((crashes + p501_fail))
fi
if smoke_want "P5-02a"; then
step "P5-02a next reward bar (D178), Hobbies Test only"
# The bar on the real hero: on Hero by default, on Home only after the Settings switch; every number has a unit, unknown
# lengths show no number, calm wording, the pin wins; computing and showing it never changes the saved hero or its claims;
# its choices stay on this phone (never in a game backup).
p502a_fail=0
p502a() { if [ "$2" = "$3" ]; then echo "P5-02a ok: $1"; else echo "P5-02a FAILED: $1 (got '$2', expected '$3')"; p502a_fail=$((p502a_fail + 1)); fi; }
r=$(hook --es test_p502a get)
if [ "$(val "$r" SHOWN)" = "nohero" ]; then hook --es test_create_hero MONK | head -2; r=$(hook --es test_p502a get); fi
echo "$r" | grep -E "^(HOME_ON|PIN|COUNT|SHOWN|KINDS|UNITS_OK|UNKNOWN_NUMBERS|CALM_WORDS)="
p502a "Home switch off by default, nothing pinned" "$(val "$r" HOME_ON)/$(val "$r" PIN)" "false/none"
p502a "the bar has a next reward (level always qualifies)" "$([ "$(val "$r" SHOWN)" != none ] && [ -n "$(val "$r" SHOWN)" ] && echo yes || echo no)" "yes"
p502a "every number has a unit; unknown shows no number; calm words" "$(val "$r" UNITS_OK)/$(val "$r" UNKNOWN_NUMBERS)/$(val "$r" CALM_WORDS)" "true/0/0"
p502a "computing the bar never changes the saved hero or claims" "$(val "$r" HERO_HASH)/$(val "$r" CLAIMS)" "$(val "$r" HERO_HASH_BEFORE)/$(val "$r" CLAIMS_BEFORE)"
timeout 60 adb shell am start -W -n $ACT --es open_route hero > /dev/null; sleep 6
dump_ui p502a-hero > /dev/null
# The bar is the item right below the hero card in a lazy list: since the hero card grew (P5-04a..P5-08a) it can sit
# below the first screen and is then not in the dump. Scroll down (at most 4 times), as the P4-07 settings check does.
if ! grep -q 'Next reward' smoke/p502a-hero-ui.xml; then
  echo "P5-02a: bar not on the first Hero screen ($(grep -o 'text="[^"]\{1,40\}"' smoke/p502a-hero-ui.xml | head -6 | tr '\n' ' ')); scrolling"
  # The Hobbies Test hero card carries the motion and companion test pickers, so it can take more than one screen.
  for i in 1 2 3 4; do
    swipe_down_once 600 edge; sleep 2; dump_ui p502a-hero > /dev/null
    grep -q 'Next reward' smoke/p502a-hero-ui.xml && break
    echo "P5-02a: scroll $i: $(grep -o 'text="[^"]\{1,40\}"' smoke/p502a-hero-ui.xml | head -4 | tr '\n' ' ')"
  done
fi
p502a "Hero shows the bar" "$(grep -c 'Next reward' smoke/p502a-hero-ui.xml | awk '{print ($1>0)?"yes":"no"}')" "yes"
adb shell am force-stop $PKG; sleep 2; timeout 60 adb shell am start -W -n $ACT > /dev/null; sleep 8
dump_ui p502a-home-off > /dev/null
p502a "a fresh start opens on Home (What now is there, the Hero tiles are not)" "$(grep -c 'What now' smoke/p502a-home-off-ui.xml | awk '{print ($1>0)?"yes":"no"}')/$(grep -c 'content-desc="Sticker book, ' smoke/p502a-home-off-ui.xml)" "yes/0"
p502a "Home has no bar while the switch is off" "$(grep -c 'Next reward' smoke/p502a-home-off-ui.xml)" "0"
r=$(hook --es test_p502a "home:on,pin:level")
p502a "switch on and pin the level: the bar shows it" "$(val "$r" HOME_ON)/$(val "$r" PIN)/$(val "$r" SHOWN)" "true/level/level"
p502a "pinning never changes the saved hero" "$(val "$r" HERO_HASH)" "$(val "$r" HERO_HASH_BEFORE)"
adb shell am force-stop $PKG; sleep 2; timeout 60 adb shell am start -W -n $ACT > /dev/null; sleep 8
dump_ui p502a-home-on > /dev/null
p502a "again on Home" "$(grep -c 'What now' smoke/p502a-home-on-ui.xml | awk '{print ($1>0)?"yes":"no"}')/$(grep -c 'content-desc="Sticker book, ' smoke/p502a-home-on-ui.xml)" "yes/0"
p502a "Home shows the bar after the switch" "$(grep -c 'Next reward' smoke/p502a-home-on-ui.xml | awk '{print ($1>0)?"yes":"no"}')" "yes"
rb=$(hook --es test_backup_now 1); echo "$rb" | head -2
p502anewest=$(adb shell "run-as $PKG sh -c 'ls files/backups/'" | tr -d '\r' | grep '^hobbies-.*\.json$' | sort | tail -1)
# The choices would show up as "onHome" (the switch) if they ever leaked into the backed-up settings or UI extra.
p502a "the bar's choices are not in the game backup" "$(adb shell "run-as $PKG grep -c -e onHome -e reward_bar files/backups/$p502anewest" | tr -d '\r')" "0"
r=$(hook --es test_p502a "home:off,pin:")
p502a "switched off and unpinned again" "$(val "$r" HOME_ON)/$(val "$r" PIN)" "false/none"
check p502a
echo "P5-02a device checks failed: $p502a_fail"
crashes=$((crashes + p502a_fail))
fi
if smoke_want "P5-02b"; then
step "P5-02b saved quests, raid and goals (D182, D183), Hobbies Test only"
# The switch-over to saved quests and raids makes one checked safety copy first and fails closed without it; it starts
# the NEXT game day (the hook "pull" moves it to today, test only, because an emulator run can't wait for 04:00). A saved
# day has at most one quest per hobby going; swap and skip change no gold; goals are added through the real store; the
# saved quests, raids and goals go into the backup (format 17, a format-16 app refuses it) and come back exactly through
# the real restore engine; the ledger audit stays clean.
p502b_fail=0
p502b() { if [ "$2" = "$3" ]; then echo "P5-02b ok: $1"; else echo "P5-02b FAILED: $1 (got '$2', expected '$3')"; p502b_fail=$((p502b_fail + 1)); fi; }
if [ "$(hook --es test_p502a get | grep '^SHOWN=' | cut -d= -f2)" = "nohero" ]; then hook --es test_create_hero MONK | head -2; fi
r=$(hook --es test_p502b "unswitch,fault:copy,round"); echo "$r" | grep -E "^(ROUND|SWITCHED|SAFETY)="
p502b "no safety copy = no switch-over (fail closed)" "$(val "$r" SWITCHED)" "false"
r=$(hook --es test_p502b "round"); echo "$r" | grep -E "^(ROUND|SWITCHED|QFROM_OK|SAFETY|ASSIGNED_TODAY)="
p502b "with the safety copy: switched, from the next game day, today not on the new rules yet" "$(val "$r" SWITCHED)/$(val "$r" SAFETY)/$(val "$r" QFROM_OK)/$(val "$r" ASSIGNED_TODAY)" "true/true/true/none"
r=$(hook --es test_p502b "pull"); echo "$r" | grep -E "^(ASSIGNED_TODAY|CLOSED|HOBBIES|QUESTS|GOLD|AUDIT)="
a=$(val "$r" ASSIGNED_TODAY); n=$(val "$r" HOBBIES)
p502b "a saved, open day: one quest per hobby going, at most 3" "$(val "$r" CLOSED)/$a" "false/$([ "$n" -gt 3 ] && echo 3 || echo "$n")"
g0=$(val "$r" GOLD)
r=$(hook --es test_p502b "swap,skip"); echo "$r" | grep -E "^(CAN_SWAP|CAN_SKIP|SWAP|SKIP|SKIPPED|SWAPPED|GOLD|AUDIT)="
p502b "swap/skip change no gold; the ledger stays clean" "$(val "$r" GOLD)/$(val "$r" AUDIT)" "$g0/true"
p502b "a swap is saved whenever one is offered" "$(val "$r" CAN_SWAP)/$(val "$r" SWAP)/$(val "$r" SWAPPED)" "$([ "$(val "$r" CAN_SWAP)" = true ] && echo true/true/1 || echo false/none/0)"
p502b "a skip hides an open quest whenever one is open" "$(val "$r" CAN_SKIP)/$(val "$r" SKIP)/$(val "$r" SKIPPED)" "$([ "$(val "$r" CAN_SKIP)" = true ] && echo true/true/1 || echo false/none/0)"
p502b "the device run had a quest to skip (proves the skip path)" "$(val "$r" CAN_SKIP)" "true"
a=$(val "$r" ASSIGNED_TODAY)   # after the swap: the replaced slot stays in the record, plus its replacement
r=$(hook --es test_p502b "goal"); echo "$r" | grep -E "^(GOAL|GOALS)="
p502b "two goals added through the store" "$(val "$r" GOAL)/$(val "$r" GOALS)" "true/2"
adb shell am force-stop $PKG; sleep 2; timeout 60 adb shell am start -W -n $ACT > /dev/null; sleep 6
r2=$(hook --es test_p502b get)
p502b "the saved day and goals survive a restart" "$(val "$r2" ASSIGNED_TODAY)/$(val "$r2" GOALS)/$(val "$r2" SKIPPED)" "$a/2/$(val "$r" SKIPPED)"
r=$(hook --es test_p502b "backup"); echo "$r" | grep -E "^(BACKUP|FILE_VERSION|FILE_SAME|OLDER_APP_REFUSES)="
# (P5-03a raised the current format to 18; a format-16 app still refuses it.)
p502b "backup format 17+ holds the saved quests, raids and goals; a format-16 app refuses it" "$(val "$r" BACKUP)/$(val "$r" FILE_VERSION)/$(val "$r" FILE_SAME)/$(val "$r" OLDER_APP_REFUSES)" "ok/$BACKUP_FORMAT_NOW/true/true"
r=$(hook --es test_p502b "touch,restore"); echo "$r" | grep -E "^(RESTORE|RESTORED_SAME|GOALS|AUDIT)="
p502b "restore brings them back exactly" "$(val "$r" RESTORE)/$(val "$r" RESTORED_SAME)/$(val "$r" GOALS)/$(val "$r" AUDIT)" "Restored/true/2/true"
# Closeout F04: an older (unswitched) backup restored in the same app run needs its OWN checked safety copy to switch.
r=$(hook --es test_p502b "unswitch-hero,backup,restore,fault:copy,round"); echo "$r" | grep -E "^(RESTORE|ROUND|SWITCHED)="
p502b "a restored unswitched hero never switches without its own copy" "$(val "$r" RESTORE)/$(val "$r" SWITCHED)" "Restored/false"
r=$(hook --es test_p502b "round"); echo "$r" | grep -E "^(ROUND|SWITCHED|AUDIT)="
p502b "with its own copy it switches; the ledger stays clean" "$(val "$r" SWITCHED)/$(val "$r" AUDIT)" "true/true"
check p502b
echo "P5-02b device checks failed: $p502b_fail"
crashes=$((crashes + p502b_fail))
fi
if smoke_want "P5-02n"; then
step "P5-02b numbers (D291 Balanced): sized quests and busy day, Hobbies Test only"
# Today becomes a sized day (normal / easy / hard from the owner's history; hook "pull-sized", test only); each quest
# shows its pay by size (30 / 25 / 45); "Busy day" turns the open quests easy through the real store, changes no gold,
# turns the all-quests bonus off and can't be used twice; the day survives a restart; the ledger audit stays clean.
p502n_fail=0
p502n() { if [ "$2" = "$3" ]; then echo "P5-02n ok: $1"; else echo "P5-02n FAILED: $1 (got '$2', expected '$3')"; p502n_fail=$((p502n_fail + 1)); fi; }
if [ "$(hook --es test_p502a get | grep '^SHOWN=' | cut -d= -f2)" = "nohero" ]; then hook --es test_create_hero MONK | head -2; fi
r=$(hook --es test_p502b "round"); echo "$r" | grep -E "^(ROUND|SWITCHED|SAFETY)="
p502n "switched with its safety copy" "$(val "$r" SWITCHED)" "true"
r=$(hook --es test_p502b "pull-sized"); echo "$r" | grep -E "^(RULE|TIERS|QUEST_GOLD|BUSY_OPEN|BONUS_OPEN|HOBBIES|GOLD|AUDIT)="
n=$(val "$r" HOBBIES); [ "${n:-0}" -gt 3 ] && n=3
p502n "the device run has at least one hobby going" "$([ "${n:-0}" -ge 1 ] && echo yes || echo no)" "yes"; [ "${n:-0}" -ge 1 ] || n=1
want_t=$(echo "adventure+easy+epic" | cut -d+ -f1-"$n"); want_g=$(echo "30+25+45" | cut -d+ -f1-"$n")
p502n "today is sized: normal, easy, hard in order, paying 30 / 25 / 45" "$(val "$r" RULE)/$(val "$r" TIERS)/$(val "$r" QUEST_GOLD)" "2/$want_t/$want_g"
g0=$(val "$r" GOLD)
p502n "the device run has an open quest to make easy (proves the busy path)" "$(val "$r" BUSY_OPEN)" "true"
r=$(hook --es test_p502b "busy"); echo "$r" | grep -E "^(BUSY|TIERS|BUSY_OPEN|BONUS_OPEN|GOLD|AUDIT)="
p502n "busy day saved: no gold change, bonus off, nothing left to turn easy, ledger clean" "$(val "$r" BUSY)/$(val "$r" GOLD)/$(val "$r" BONUS_OPEN)/$(val "$r" BUSY_OPEN)/$(val "$r" AUDIT)" "true/$g0/false/false/true"
p502n "at least one quest is now a busy-day easy one" "$(val "$r" TIERS | grep -c busy)" "1"
t=$(val "$r" TIERS)
r=$(hook --es test_p502b "busy"); echo "$r" | grep -E "^(BUSY|BUSY_OPEN)="
p502n "a second busy tap changes nothing" "$(val "$r" BUSY)/$(val "$r" BUSY_OPEN)" "false/false"
adb shell am force-stop $PKG; sleep 2; timeout 60 adb shell am start -W -n $ACT > /dev/null; sleep 6
r=$(hook --es test_p502b get)
p502n "the busy day survives a restart" "$(val "$r" RULE)/$(val "$r" TIERS)/$(val "$r" AUDIT)" "2/$t/true"
check p502n
echo "P5-02n device checks failed: $p502n_fail"
crashes=$((crashes + p502n_fail))
fi
if smoke_want "P5-02c"; then
step "P5-02c local game master (D181), Hobbies Test only"
# The game master on the real hero: on by default (owner card 2026-12-14), words only; a calm input shows nothing;
# tampered proposals (a key that isn't today's open quest, a locked fact or choice, reward words) are rejected; computing
# it never changes the saved hero or its claims; its switch stays on this phone (never in a game backup); Hero shows the
# line under "Daily quests" (Hobbies Test runs at any hour, so the screen check is skipped in quiet hours).
p502c_fail=0
p502c() { if [ "$2" = "$3" ]; then echo "P5-02c ok: $1"; else echo "P5-02c FAILED: $1 (got '$2', expected '$3')"; p502c_fail=$((p502c_fail + 1)); fi; }
r=$(hook --es test_p502c get)
if [ "$(val "$r" SHOWN)" = "nohero" ]; then hook --es test_create_hero MONK | head -2; r=$(hook --es test_p502c get); fi
echo "$r" | grep -E "^(GM_ON|CALM_NOW|SHOWN|CALM_SILENT|FOCUS_OK|REWARD_WORDS|BAD_KEY|BAD_FACT|BAD_CHOICE|BAD_WORDS)="
p502c "on by default" "$(val "$r" GM_ON)" "true"
p502c "the game master has a line on the real hero" "$(val "$r" SHOWN)" "yes"
p502ccalm=$(val "$r" CALM_NOW)
p502c "silent in a calm moment; focus is an open quest; no reward words" "$(val "$r" CALM_SILENT)/$(val "$r" FOCUS_OK)/$(val "$r" REWARD_WORDS)" "true/true/0"
p502c "tampered proposals rejected" "$(val "$r" BAD_KEY)/$(val "$r" BAD_FACT)/$(val "$r" BAD_CHOICE)/$(val "$r" BAD_WORDS)" "rejected/rejected/rejected/rejected"
p502c "computing it never changes the saved hero or claims" "$(val "$r" HERO_HASH)/$(val "$r" CLAIMS)" "$(val "$r" HERO_HASH_BEFORE)/$(val "$r" CLAIMS_BEFORE)"
timeout 60 adb shell am start -W -n $ACT --es open_route hero/quests > /dev/null; sleep 6
scroll_to "Daily quests" > /dev/null 2>&1
dump_ui p502c-hero > /dev/null
# Quiet hours (21:00-04:00 device time) or driving: the line must be absent; otherwise it must be there.
if [ "$p502ccalm" = true ]; then p502c "calm right now: Hero has no game master line" "$(grep -c 'Game master: ' smoke/p502c-hero-ui.xml)" "0"
else p502c "Hero shows the game master line" "$(grep -c 'Game master: ' smoke/p502c-hero-ui.xml | awk '{print ($1>0)?"yes":"no"}')" "yes"; fi
r=$(hook --es test_p502c "gm:off")
p502c "switched off" "$(val "$r" GM_ON)" "false"
rb=$(hook --es test_backup_now 1); echo "$rb" | head -2
p502cnewest=$(adb shell "run-as $PKG sh -c 'ls files/backups/'" | tr -d '\r' | grep '^hobbies-.*\.json$' | sort | tail -1)
p502c "the switch is not in the game backup" "$(adb shell "run-as $PKG grep -c -e game_master -e gameMaster files/backups/$p502cnewest" | tr -d '\r')" "0"
r=$(hook --es test_p502c "gm:on")
p502c "switched on again" "$(val "$r" GM_ON)" "true"
check p502c
echo "P5-02c device checks failed: $p502c_fail"
crashes=$((crashes + p502c_fail))
fi
if smoke_want "P5-03a"; then
step "P5-03a first win, combo and streak tier (D184-D186), Hobbies Test only"
# Activation (D291): the app stamps first wins and combos from 04:00 of the NEXT game day after its safety copy, so a +1
# today pays neither. The hook "on" pulls the stamp to now (test only; an emulator run can't wait for 04:00). Then the day's first win is paid once (a second +1 adds none), a
# +1 in another moment pays the quiet combo, the ledger stays clean, and the backup (format 18, a format-17 app refuses
# it) brings the stamp, the day record and the claims back exactly through the real restore engine without paying again.
p503a_fail=0
p503a() { if [ "$2" = "$3" ]; then echo "P5-03a ok: $1"; else echo "P5-03a FAILED: $1 (got '$2', expected '$3')"; p503a_fail=$((p503a_fail + 1)); fi; }
if [ "$(hook --es test_p502a get | grep '^SHOWN=' | cut -d= -f2)" = "nohero" ]; then hook --es test_create_hero MONK | head -2; fi
r=$(hook --es test_p503a "off,plus"); echo "$r" | grep -E "^(PLUS|WINS_FROM_SET|ACTIVE_NOW|WINS_FROM_NEXT_DAY|FIRST_TODAY|TIER|TIER_VERSION|AUDIT)="
p503a "not active yet: a +1 pays no first win; the app's activation stamps 04:00 of the NEXT game day" "$(val "$r" PLUS)/$(val "$r" ACTIVE_NOW)/$(val "$r" WINS_FROM_NEXT_DAY)/$(val "$r" FIRST_TODAY)" "ok/false/true/false"
p503a "the streak tier is produced (version 1)" "$(val "$r" TIER_VERSION)" "1"
# "freshday" (test only) gives today's surprise record room again and clears owed pity, so earlier sections' +1s can't
# have filled the 3-a-day cap before the first win is checked (a full day correctly pays none).
r=$(hook --es test_p503a "freshday,on,plus"); echo "$r" | grep -E "^(PLUS|ROOM|FIRST_TODAY|FIRSTS_TODAY|GOLD|AUDIT)="
p503a "on: the first +1 of the day pays the first win once" "$(val "$r" PLUS)/$(val "$r" FIRST_TODAY)/$(val "$r" FIRSTS_TODAY)/$(val "$r" AUDIT)" "ok/true/1/true"
r=$(hook --es test_p503a "plus"); echo "$r" | grep -E "^(PLUS|FIRSTS_TODAY|AUDIT)="
p503a "a second +1 the same day pays no second first win" "$(val "$r" FIRSTS_TODAY)/$(val "$r" AUDIT)" "1/true"
r=$(hook --es test_p503a "plus2"); echo "$r" | grep -E "^(PLUS2|COMBO2_TODAY|MOMENTS|AUDIT)="
if [ "$(val "$r" MOMENTS)" -ge 2 ] 2>/dev/null; then
  p503a "a +1 in another moment pays the quiet combo" "$(val "$r" PLUS2)/$(val "$r" COMBO2_TODAY)/$(val "$r" AUDIT)" "ok/true/true"
else
  echo "P5-03a note: only $(val "$r" MOMENTS) moment(s) with a current pick on this device: combo covered by the unit tests only"
  p503a "no second moment: no combo, ledger clean" "$(val "$r" COMBO2_TODAY)/$(val "$r" AUDIT)" "false/true"
fi
c0=$(val "$r" CLAIMS)
adb shell am force-stop $PKG; sleep 2; timeout 60 adb shell am start -W -n $ACT > /dev/null; sleep 6
r=$(hook --es test_p503a "round"); echo "$r" | grep -E "^(ROUND|FIRSTS_TODAY|CLAIMS|AUDIT)="
p503a "after a restart nothing is paid again" "$(val "$r" FIRSTS_TODAY)/$(val "$r" CLAIMS)/$(val "$r" AUDIT)" "1/$c0/true"
r=$(hook --es test_p503a "backup"); echo "$r" | grep -E "^(BACKUP|FILE_VERSION|FILE_SAME|OLDER_APP_REFUSES)="
p503a "backup (format 18 or later, the current one) holds the stamp, the day record and the claims; a format-17 app refuses it" "$(val "$r" BACKUP)/$(val "$r" FILE_VERSION)/$(val "$r" FILE_SAME)/$(val "$r" OLDER_APP_REFUSES)" "ok/$BACKUP_FORMAT_NOW/true/true"
r=$(hook --es test_p503a "touch,restore,round"); echo "$r" | grep -E "^(RESTORE|RESTORED_SAME|WINS_FROM_SET|FIRSTS_TODAY|CLAIMS|AUDIT)="
p503a "restore brings the stamp, day record and win claims back exactly and pays nothing again" "$(val "$r" RESTORE)/$(val "$r" RESTORED_SAME)/$(val "$r" WINS_FROM_SET)/$(val "$r" FIRSTS_TODAY)/$(val "$r" AUDIT)" "Restored/true/true/1/true"
hook --es test_p503a "off" > /dev/null
echo "P5-03a device checks failed: $p503a_fail"
crashes=$((crashes + p503a_fail))
fi
if smoke_want "P5-03b"; then
step "P5-03b reward vault (D184, D187-D189), Hobbies Test only"
# The one-time move of an older hero's night stash and big-moment queue into the vault needs its own checked safety copy
# (a refused copy moves nothing; the old lines stay); with it every old line becomes a ready legacy line, once. A waiting
# night/car line is handed over once at the next lively moment; "Reveal all" with the card's token reveals, and a token
# from before a restore changes nothing. Nothing here pays: gold and claims stay. The vault never goes online; backup
# format 19 (a format-18 app refuses it) brings it back exactly through the real restore engine; it survives a restart.
# The screen's own hand-over (MainActivity) is paused for the section (test only), so it can't race the hooks' hand-over.
p503b_fail=0
p503b() { if [ "$2" = "$3" ]; then echo "P5-03b ok: $1"; else echo "P5-03b FAILED: $1 (got '$2', expected '$3')"; p503b_fail=$((p503b_fail + 1)); fi; }
if [ "$(hook --es test_p502a get | grep '^SHOWN=' | cut -d= -f2)" = "nohero" ]; then hook --es test_create_hero MONK | head -2; fi
r=$(hook --es test_p503b "pause,round,quiet,big"); l0=$(val "$r" LEGACY); k0=$(val "$r" SAFETY_N)
r=$(hook --es test_p503b "legacy,fault:copy,round"); echo "$r" | grep -E "^(ROUND|VAULT_VERSION|STASH|PENDING_PLAIN|LEGACY|GOLD|CLAIMS|AUDIT)="
p503b "a refused safety copy moves nothing; the old lines stay; no copy written" "$(val "$r" VAULT_VERSION)/$(val "$r" STASH)/$(val "$r" PENDING_PLAIN)/$(val "$r" LEGACY)/$(val "$r" SAFETY_N)" "0/2/1/$l0/$k0"
g0=$(val "$r" GOLD); c0=$(val "$r" CLAIMS)
r=$(hook --es test_p503b "round"); echo "$r" | grep -E "^(ROUND|VAULT_VERSION|STASH|PENDING_PLAIN|LEGACY|SAFETY_N|GOLD|CLAIMS|AUDIT)="
p503b "with its own new checked copy the old lines move in once, as legacy lines" "$([ "$(val "$r" SAFETY_N)" != "$k0" ] && echo new || echo old)/$(val "$r" VAULT_VERSION)/$(val "$r" STASH)/$(val "$r" PENDING_PLAIN)/$(val "$r" LEGACY)" "new/1/0/0/$((l0 + 3))"
p503b "the move pays and takes nothing; ledger clean" "$(val "$r" GOLD)/$(val "$r" CLAIMS)/$(val "$r" AUDIT)" "$g0/$c0/true"
r=$(hook --es test_p503b "round"); echo "$r" | grep -E "^(LEGACY)="
p503b "a second round moves nothing again" "$(val "$r" LEGACY)" "$((l0 + 3))"
# ChatGPT F02: reading what to show uses nothing up (the screen marks a line only once it was really on screen).
r=$(hook --es test_p503b "peek"); echo "$r" | grep -E "^(PEEK_BIG|PEEK_QUIET|UNSEEN)="
p503b "reading what to show uses nothing up" "$(val "$r" PEEK_BIG)/$(val "$r" PEEK_QUIET)/$(val "$r" UNSEEN)" "1/2/3"
r=$(hook --es test_p503b "big,waitline,quiet"); echo "$r" | grep -E "^(BIG_SHOWN|QUIET_SHOWN|WAITING|UNSEEN)="
p503b "the old big moment plays once; the waiting and old stash lines are handed over once" "$(val "$r" BIG_SHOWN)/$(val "$r" QUIET_SHOWN)/$(val "$r" WAITING)/$(val "$r" UNSEEN)" "1/3/0/0"
r=$(hook --es test_p503b "quiet,big"); echo "$r" | grep -E "^(BIG_SHOWN|QUIET_SHOWN)="
p503b "nothing is shown twice" "$(val "$r" BIG_SHOWN)/$(val "$r" QUIET_SHOWN)" "0/0"
# A real reward round (the +1 button's path) writes the vault line of today's first win itself (producer, not a hook).
hook --es test_p503a "freshday,on,plus" > /dev/null
r=$(hook --es test_p503b "token"); echo "$r" | grep -E "^(FIRST_LINE)="
# (That +1 may pay a first win, a chest or a quest step: the reveal check below compares with what it left.)
g0=$(val "$r" GOLD); c0=$(val "$r" CLAIMS)
p503b "the real round wrote today's first-win line (shown now or waiting)" "$(val "$r" FIRST_LINE | sed -e 's/^revealed:/shown:/' -e 's/^waiting:/shown:/')" "shown:first-win"
hook --es test_p503a "off" > /dev/null
r=$(hook --es test_p503b "waitline,token,reveal"); echo "$r" | grep -E "^(REVEAL|UNSEEN|GOLD|CLAIMS|CLOUD_HAS_VAULT|AUDIT)="
p503b "Reveal all with the card's token reveals; pays nothing; never online" "$(val "$r" REVEAL)/$(val "$r" UNSEEN)/$(val "$r" GOLD)/$(val "$r" CLAIMS)/$(val "$r" CLOUD_HAS_VAULT)/$(val "$r" AUDIT)" "true/0/$g0/$c0/false/true"
r=$(hook --es test_p503b "waitline"); n=$(val "$r" ENTRIES)
adb shell am force-stop $PKG; sleep 2; timeout 60 adb shell am start -W -n $ACT > /dev/null; sleep 6
r=$(hook --es test_p503b "pause,token"); echo "$r" | grep -E "^(ENTRIES|UNSEEN)="
p503b "the vault survives a restart (lines kept; the screen may have shown the waiting one)" "$(val "$r" ENTRIES)" "$n"
r=$(hook --es test_p503b "waitline,backup"); echo "$r" | grep -E "^(BACKUP|FILE_VERSION|FILE_SAME|OLDER_APP_REFUSES)="
p503b "backup (format 19 or later, the current one) holds the vault; a format-18 app refuses it" "$(val "$r" BACKUP)/$(val "$r" FILE_VERSION)/$(val "$r" FILE_SAME)/$(val "$r" OLDER_APP_REFUSES)" "ok/$BACKUP_FORMAT_NOW/true/true"
u=$(hook --es test_p503b "token" | grep '^UNSEEN=' | cut -d= -f2)
r=$(hook --es test_p503b "touch,restore,reveal"); echo "$r" | grep -E "^(RESTORE|RESTORED_SAME|REVEAL|UNSEEN|AUDIT)="
p503b "restore brings the vault back exactly; a reveal from before the restore changes nothing" "$(val "$r" RESTORE)/$(val "$r" RESTORED_SAME)/$(val "$r" REVEAL)/$(val "$r" UNSEEN)/$(val "$r" AUDIT)" "Restored/true/false/$u/true"
hook --es test_p503b "quiet,resume" > /dev/null
echo "P5-03b device checks failed: $p503b_fail"
crashes=$((crashes + p503b_fail))
fi
if smoke_want "P5-04a"; then
step "P5-04a hero creator (D191-D195), Hobbies Test only"
# The universal hero: one hero id per save (a refused safety copy makes none; a double tap makes no second draft); mock
# pictures through the real queue and library (asking again never makes a second job); approve shows the hero's own
# figure; nothing else changes (class, looks, favourite, gold, claims, ledger). The identity text goes online, picture bytes
# never; the app's merge and the online replacement keep the phone's identity (another hero id is kept aside, never taken).
# Backup format 20 (a format-19 app refuses it) brings it back exactly; a restore of a save from before the hero offers
# "Bring back your hero": the same id comes back from the anchor and nothing is asked again. Made-up words only.
p504a_fail=0
p504a() { if [ "$2" = "$3" ]; then echo "P5-04a ok: $1"; else echo "P5-04a FAILED: $1 (got '$2', expected '$3')"; p504a_fail=$((p504a_fail + 1)); fi; }
if [ "$(hook --es test_p502a get | grep '^SHOWN=' | cut -d= -f2)" = "nohero" ]; then hook --es test_create_hero MONK | head -2; fi
r=$(hook --es test_p504a "reset,oldbackup"); echo "$r" | grep -E "^(BACKUP|HID|CLASS|LOOKS|FAV|GOLD|CLAIMS|AUDIT)="
k0=$(val "$r" SAFETY_N); g0=$(val "$r" GOLD); c0=$(val "$r" CLAIMS); cl0=$(val "$r" CLASS); lk0=$(val "$r" LOOKS); fv0=$(val "$r" FAV)
r=$(hook --es test_p504a "fault:copy,start"); echo "$r" | grep -E "^(START|HID|SAFETY_N)="
p504a "a refused safety copy makes no hero id" "$(val "$r" START)/$(val "$r" HID)/$(val "$r" SAFETY_N)" "NO_BACKUP/none/$k0"
r=$(hook --es test_p504a "start,start"); echo "$r" | grep -E "^(START|HID|VERSIONS|STATES|SAFETY_N)="
hid=$(val "$r" HID)
p504a "with its own checked copy one id and one draft are made (a double tap adds nothing)" "$([ "$(val "$r" SAFETY_N)" != "$k0" ] && echo new || echo old)/${hid%%:*}/$(val "$r" VERSIONS)/$(val "$r" STATES)" "new/ok/1/draft"
r=$(hook --es test_p504a "edit,make"); echo "$r" | grep -E "^(EDIT|MAKE|ROUND|CANDS|JOBS|KEYS)="
p504a "words saved; four mock candidates arrive through the queue and library" "$(val "$r" EDIT)/$(val "$r" MAKE)/$(val "$r" ROUND)/$(val "$r" CANDS)/$(val "$r" JOBS)/$(val "$r" KEYS)" "SAVED/SAVED/1/4/4/4"
r=$(hook --es test_p504a "pump,pump"); echo "$r" | grep -E "^(CANDS|JOBS|KEYS)="
p504a "running again asks nothing again and attaches nothing twice" "$(val "$r" CANDS)/$(val "$r" JOBS)/$(val "$r" KEYS)" "4/4/4"
r=$(hook --es test_p504a "choose"); echo "$r" | grep -E "^(CHOOSE|STATES|SHEET|JOBS)="
p504a "choosing a candidate makes the six-picture sheet" "$(val "$r" CHOOSE)/$(val "$r" STATES)/$(val "$r" SHEET)/$(val "$r" JOBS)" "SAVED/chosen/6/10"
r=$(hook --es test_p504a "choose"); echo "$r" | grep -E "^(CHOOSE|SHEET|JOBS)="
p504a "choosing the same candidate again changes and asks nothing" "$(val "$r" CHOOSE)/$(val "$r" SHEET)/$(val "$r" JOBS)" "UNCHANGED/6/10"
r=$(hook --es test_p504a "approve"); echo "$r" | grep -E "^(APPROVE|STATES|SHOWN|ANCHOR|FIGURE|CLOUD_TEXT|CLOUD_BYTES)="
p504a "approved and shown with its own figure; anchor kept outside the save" "$(val "$r" APPROVE)/$(val "$r" STATES)/$(val "$r" SHOWN)/$(val "$r" ANCHOR)/$(val "$r" FIGURE)" "SAVED/approved/1/same/true"
p504a "the identity text is online (D194), picture bytes never" "$(val "$r" CLOUD_TEXT)/$(val "$r" CLOUD_BYTES)" "true/false"
p504a "nothing else changed: class, looks, favourite, gold, claims, ledger" "$(val "$r" CLASS)/$(val "$r" LOOKS)/$(val "$r" FAV)/$(val "$r" GOLD)/$(val "$r" CLAIMS)/$(val "$r" AUDIT)" "$cl0/$lk0/$fv0/$g0/$c0/true"
r=$(hook --es test_p504a "fault:anchor,show:class"); echo "$r" | grep -E "^(SHOW|SHOWN|ANCHOR)="
p504a "an anchor that can't be written refuses the change (nothing saved)" "$(val "$r" SHOW)/$(val "$r" SHOWN)/$(val "$r" ANCHOR)" "FAILED/1/same"
r=$(hook --es test_p504a "show:class"); echo "$r" | grep -E "^(SHOW|SHOWN|CLASS|LOOKS|FIGURE)="
p504a "back to the class look is display only" "$(val "$r" SHOW)/$(val "$r" SHOWN)/$(val "$r" CLASS)/$(val "$r" LOOKS)/$(val "$r" FIGURE)" "SAVED/class/$cl0/$lk0/false"
r=$(hook --es test_p504a "show:1,backup"); echo "$r" | grep -E "^(SHOWN|BACKUP|FILE_VERSION|FILE_SAME|OLDER_APP_REFUSES)="
p504a "backup format 20 holds the identity; a format-19 app refuses it" "$(val "$r" SHOWN)/$(val "$r" BACKUP)/$(val "$r" FILE_VERSION)/$(val "$r" FILE_SAME)/$(val "$r" OLDER_APP_REFUSES)" "1/ok/$BACKUP_FORMAT_NOW/true/true"
r=$(hook --es test_p504a "merge"); echo "$r" | grep -E "^(MERGE_KEEPS|HID)="
p504a "an online copy without the identity never wipes it (merge)" "$(val "$r" MERGE_KEEPS)/$(val "$r" HID)" "true/$hid"
r=$(hook --es test_p504a "recover"); echo "$r" | grep -E "^(RECOVER|RECOVER_KEEPS|OTHER|HID)="
p504a "the online replacement keeps the phone's identity" "$(val "$r" RECOVER)/$(val "$r" RECOVER_KEEPS)/$(val "$r" OTHER)/$(val "$r" HID)" "true/true/false/$hid"
r=$(hook --es test_p504a "recover:other"); echo "$r" | grep -E "^(RECOVER|RECOVER_KEEPS|OTHER|HID)="
p504a "another online hero id is kept aside, never taken" "$(val "$r" RECOVER)/$(val "$r" RECOVER_KEEPS)/$(val "$r" OTHER)/$(val "$r" HID)" "true/true/true/$hid"
r=$(hook --es test_p504a "touch"); echo "$r" | grep -E "^(HID)="
p504a "the identity was emptied locally (so the restore must bring it back)" "$(val "$r" HID)" "none"
r=$(hook --es test_p504a "restore"); echo "$r" | grep -E "^(RESTORE|RESTORED_SAME|HID|SHOWN|AUDIT)="
p504a "restore brings the identity back exactly (and the whole hero)" "$(val "$r" RESTORE)/$(val "$r" RESTORED_SAME)/$(val "$r" HID)/$(val "$r" SHOWN)/$(val "$r" AUDIT)" "Restored/true/$hid/1/true"
adb shell am force-stop $PKG; sleep 2; timeout 60 adb shell am start -W -n $ACT > /dev/null; sleep 6
r=$(hook --es test_p504a "pump"); echo "$r" | grep -E "^(HID|SHOWN|FIGURE|JOBS)="
p504a "the hero survives a restart" "$(val "$r" HID)/$(val "$r" SHOWN)/$(val "$r" FIGURE)/$(val "$r" JOBS)" "$hid/1/true/10"
r=$(hook --es test_p504a "restoreold"); echo "$r" | grep -E "^(RESTORE|HID|ANCHOR)="
p504a "a save from before the hero has no identity; the anchor outside the save stays" "$(val "$r" RESTORE)/$(val "$r" HID)/$(val "$r" ANCHOR)" "Restored/none/other"
r=$(hook --es test_p504a "bring"); echo "$r" | grep -E "^(BRING|HID|SHOWN|STATES|JOBS|FIGURE|GOLD|CLAIMS|AUDIT|ANCHOR_HEROES|RECOVERABLE)="
p504a "Bring back your hero: the same id and approved version, nothing asked again" "$(val "$r" BRING)/$(val "$r" HID)/$(val "$r" SHOWN)/$(val "$r" STATES)/$(val "$r" JOBS)/$(val "$r" FIGURE)" "SAVED/$hid/1/approved/10/true"
p504a "bringing back pays and takes nothing" "$(val "$r" GOLD)/$(val "$r" CLAIMS)/$(val "$r" AUDIT)" "$g0/$c0/true"
p504a "the anchor keeps one hero and nothing is missing from the save" "$(val "$r" ANCHOR_HEROES)/$(val "$r" RECOVERABLE)" "1/0"
# Later sections (screenshots) see the class look again (the identity stays kept).
hook --es test_p504a "show:class" > /dev/null
echo "P5-04a device checks failed: $p504a_fail"
crashes=$((crashes + p504a_fail))
fi
if smoke_want "P5-04b"; then
step "P5-04b hero pack import (D192 route A, D196) + P5-04a entry conditions, Hobbies Test only"
# The lab's pictures arrive as a hero pack file: every picture is checked before anything is kept; the import makes a
# CHOSEN version (look + six sheet pictures READY in the library, nothing planned on the phone's queue, nothing paid) that
# still waits for "Use this hero". A changed picture is refused and changes nothing. An unreadable anchor is set aside
# and its numbers carried over (DEFERRED P5-04a (d)). Made-up words and generated plain pictures only.
p504b_fail=0
p504b() { if [ "$2" = "$3" ]; then echo "P5-04b ok: $1"; else echo "P5-04b FAILED: $1 (got '$2', expected '$3')"; p504b_fail=$((p504b_fail + 1)); fi; }
if [ "$(hook --es test_p502a get | grep '^SHOWN=' | cut -d= -f2)" = "nohero" ]; then hook --es test_create_hero MONK | head -2; fi
r=$(hook --es test_p504a "reset"); echo "$r" | grep -E "^(HID|CLASS|GOLD|CLAIMS)="
g0=$(val "$r" GOLD); c0=$(val "$r" CLAIMS); cl0=$(val "$r" CLASS)
r=$(hook --es test_p504a "pack:bad"); echo "$r" | grep -E "^(PACK|HID|VERSIONS)="
p504b "a pack with a changed picture is refused and nothing changes" "$(val "$r" PACK | cut -c1-27)/$(val "$r" HID)/$(val "$r" VERSIONS)" "A picture in this hero pack/none/0"
# Closeout F04: a picture whose checksums all match but whose data can't be decoded is refused too.
r=$(hook --es test_p504a "pack:damaged"); echo "$r" | grep -E "^(PACK|HID|VERSIONS)="
p504b "a pack with an undecodable picture (checksums matching) is refused" "$(val "$r" PACK | cut -c1-38)/$(val "$r" HID)/$(val "$r" VERSIONS)" "A picture in this hero pack is damaged/none/0"
# Closeout F02: an import that stops right after reserving its numbers changes nothing in the save and blocks nothing.
r=$(hook --es test_p504a "pack:stop-reserve"); echo "$r" | grep -E "^(PACK|HID|VERSIONS)="
p504b "an import stopped after its reservation changes nothing" "$(val "$r" PACK | cut -c1-7)/$(val "$r" HID)/$(val "$r" VERSIONS)" "Stopped/none/0"
# Review N3/N4: a hero replacement right after the reservation: nothing is registered for, or saved into, the new hero.
r=$(hook --es test_p504a "pack:replace-mid"); echo "$r" | grep -E "^(PACK|HID|VERSIONS)="
p504b "a replacement during an import: the import stops, nothing saved" "$(val "$r" PACK | cut -c1-15)/$(val "$r" HID)/$(val "$r" VERSIONS)" "Your hero chang/none/0"
r=$(hook --es test_p504a "pack"); echo "$r" | grep -E "^(PACK|HID|STATES|ROUTE|CANDS|SHEET|PACK_READY|JOBS|SHOWN)="
p504b "the pack makes one chosen version, pictures READY, nothing planned" "$(val "$r" PACK)/$(val "$r" STATES)/$(val "$r" ROUTE)/$(val "$r" CANDS)/$(val "$r" SHEET)/$(val "$r" PACK_READY)/$(val "$r" JOBS)/$(val "$r" SHOWN)" "ok/chosen/lab-p5-04b/1/6/7/0/class"
r=$(hook --es test_p504a "pack"); echo "$r" | grep -E "^(PACK|VERSIONS)="
p504b "a second import waits for the open one" "$(val "$r" PACK | cut -c1-16)/$(val "$r" VERSIONS)" "Finish or cancel/1"
r=$(hook --es test_p504a "pump,approve"); echo "$r" | grep -E "^(APPROVE|STATES|SHOWN|FIGURE|JOBS|ANCHOR)="
p504b "Use this hero shows the imported hero; still nothing asked" "$(val "$r" APPROVE)/$(val "$r" STATES)/$(val "$r" SHOWN)/$(val "$r" FIGURE)/$(val "$r" JOBS)/$(val "$r" ANCHOR)" "SAVED/approved/1/true/0/same"
p504b "nothing else changed" "$(val "$r" CLASS)/$(val "$r" GOLD)/$(val "$r" CLAIMS)" "$cl0/$g0/$c0"
r=$(hook --es test_p504a "anchor:garbage,show:class"); echo "$r" | grep -E "^(SHOW|ANCHOR|ANCHOR_ASIDE|ANCHOR_HEROES)="
# Three heroes: the two stopped imports' reserved ids and the imported hero.
p504b "an unreadable anchor is set aside and its hero carried over" "$(val "$r" SHOW)/$(val "$r" ANCHOR)/$(val "$r" ANCHOR_ASIDE)/$(val "$r" ANCHOR_HEROES)" "SAVED/same/1/3"
# Closeout F02: an import of the existing hero stopped after its first picture; the next import skips that version
# (fresh picture ids, no conflict with the stopped one's library rows).
r=$(hook --es test_p504a "pack:stop-register"); echo "$r" | grep -E "^(PACK|VERSIONS)="
p504b "an import stopped after one picture changes nothing" "$(val "$r" PACK | cut -c1-7)/$(val "$r" VERSIONS)" "Stopped/1"
r=$(hook --es test_p504a "pack"); echo "$r" | grep -E "^(PACK|VERSIONS|STATES|V|PACK_READY)="
p504b "importing the same pack again makes a new version past the stopped one, never a reused number" "$(val "$r" PACK)/$(val "$r" VERSIONS)/$(val "$r" STATES)/$(val "$r" V)/$(val "$r" PACK_READY)" "ok/2/approved|chosen/3/7"
hook --es test_p504a "cancel,show:class" > /dev/null
echo "P5-04b device checks failed: $p504b_fail"
crashes=$((crashes + p504b_fail))
fi
if smoke_want "P5-PIC"; then
step "P5-PICa picture route on the free mock: server copy kept until backed up, then acked; month raise (D303, D306)"
# Free mock only. Proves on the device: a delivered picture's server copy is NOT released before a folder backup holds
# a checked copy of it; after that backup the next queue pass acks it and the server copy goes; a gone copy is never
# bought again; the owner's raise works for this month only and only to an offered total.
p5pic_fail=0
p5pic() { if [ "$2" = "$3" ]; then echo "P5-PIC ok: $1"; else echo "P5-PIC FAILED: $1 (got '$2', expected '$3')"; p5pic_fail=$((p5pic_fail + 1)); fi; }
r=$(hook --es test_p413 get)
if [ "$(val "$r" HISTORY_SET)" != "true" ]; then hook --es test_create_hero MONK | head -3; fi
r=$(hook --es test_p413 "ceiling:1000,plan:hero:p5pic,run"); echo "$r" | grep -E "^(RUN_READY|RUN_ACKED|SENDS|SERVER_COPIES|BACKED_UP|MOCK_ACKED)="
p5pic_sends=$(val "$r" SENDS)
p5pic "the picture is delivered and ready in the library" "$(val "$r" RUN_READY)" "1"
p5pic "no ack before a backup: the server copy stays" "$(val "$r" RUN_ACKED)/$( [ "$(val "$r" SERVER_COPIES)" -ge 1 ] && echo kept)" "0/kept"
r=$(hook --es test_p413 run)
p5pic "still no ack on the next pass without a backup" "$(val "$r" RUN_ACKED)" "0"
r=$(hook --es test_p413 pic:backup); echo "$r" | grep -E "^(PIC_BACKUP|BACKED_UP)="
p5pic "the folder backup succeeded and recorded its picture copies" "$(val "$r" PIC_BACKUP)/$( [ "$(val "$r" BACKED_UP)" -ge 1 ] && echo some)" "ok/some"
r=$(hook --es test_p413 run); echo "$r" | grep -E "^(RUN_ACKED|SERVER_COPIES|MOCK_ACKED|LIB_GEN_FILES_OK|LIB_GEN_READY)="
p5pic "after the backup the server copy is acked and gone" "$( [ "$(val "$r" RUN_ACKED)" -ge 1 ] && echo acked)/$(val "$r" SERVER_COPIES)" "acked/0"
p5pic "the phone's own copy stays checked and ready" "$(val "$r" LIB_GEN_FILES_OK)" "$(val "$r" LIB_GEN_READY)"
r=$(hook --es test_p413 run)
p5pic "nothing is bought again" "$(val "$r" SENDS)" "$p5pic_sends"
r=$(hook --es test_p413 pic:budget); echo "$r" | grep -E "^PIC_"
p5pic "the Workshop sees this month with the offers above the cap" "$(val "$r" PIC_MONTH_OK)/$(val "$r" PIC_OFFERS)" "true/1200|1500|2000"
r=$(hook --es test_p413 pic:raise_old:1200)
p5pic "a raise tapped for last month is refused" "$(val "$r" PIC_RAISE | cut -d: -f1)/$(val "$r" CEILING)" "REFUSED/1000"
r=$(hook --es test_p413 pic:raise:1300)
p5pic "a total that is not offered is refused" "$(val "$r" PIC_RAISE | cut -d: -f1)/$(val "$r" CEILING)" "REFUSED/1000"
r=$(hook --es test_p413 pic:raise:1200)
p5pic "the owner's raise to 12 euro works for this month" "$(val "$r" PIC_RAISE)/$(val "$r" CEILING)" "RAISED/1200"
r=$(hook --es test_p413 pic:raise:1200)
p5pic "never lowered or repeated: a second 12 euro tap is refused" "$(val "$r" PIC_RAISE | cut -d: -f1)/$(val "$r" CEILING)" "REFUSED/1200"
echo "P5-PIC device checks failed: $p5pic_fail"
crashes=$((crashes + p5pic_fail))
fi

if smoke_want "P5-05a"; then
step "P5-05a wardrobe (D200-D203): owned / worn looks, home Undo, evolution looks, format 21, Hobbies Test only"
# The wardrobe starts only with its checked safety copy (a refused copy starts nothing). A home purchase can be undone for 2
# minutes (gold back, linked ledger correction, income unchanged); after that, or after other gold was spent, Undo is
# refused; a re-buy gets the next ref. Wearing an owned look changes only what is drawn; a locked tier can't be worn.
# Evolution looks: one mock job per trigger forever (a second pass asks nothing); a look the save lost is re-attached from
# its job, never asked again. Backup format 21 (a format-20 app refuses it) brings the wardrobe back exactly. Made-up words only.
p505a_fail=0
p505a() { if [ "$2" = "$3" ]; then echo "P5-05a ok: $1"; else echo "P5-05a FAILED: $1 (got '$2', expected '$3')"; p505a_fail=$((p505a_fail + 1)); fi; }
if [ "$(hook --es test_p502a get | grep '^SHOWN=' | cut -d= -f2)" = "nohero" ]; then hook --es test_create_hero MONK | head -2; fi
r=$(hook --es test_p504a "reset,start,edit,make,choose,approve"); echo "$r" | grep -E "^(APPROVE|SHOWN)="
p505a "a universal hero is approved and shown (P5-04, mock)" "$(val "$r" APPROVE)/$(val "$r" SHOWN)" "SAVED/1"
r=$(hook --es test_p505a "reset,fault:copy,round"); echo "$r" | grep -E "^(ACTIVE|SAFETY_N)="
n0=$(val "$r" SAFETY_N)
p505a "a refused safety copy starts no wardrobe" "$(val "$r" ACTIVE)" "false"
r=$(hook --es test_p505a "round"); echo "$r" | grep -E "^(ACTIVE|SAFETY_N|PEAK|AUDIT)="
p505a "with its own checked copy the wardrobe starts" "$(val "$r" ACTIVE)/$([ "$(val "$r" SAFETY_N)" -gt "$n0" ] && echo new || echo old)/$(val "$r" AUDIT)" "true/new/true"
r=$(hook --es test_p505a "gold"); g0=$(val "$r" GOLD); h0=$(val "$r" HOME); e0=$(val "$r" EARNED_GOLD); c0=$(val "$r" CLAIMS)
r=$(hook --es test_p505a "buy"); echo "$r" | grep -E "^(BUY|HOME|GOLD|LEDGER_LAST)="
h1=$((h0 + 1))
p505a "one purchase: the next home, one spend line" "$(val "$r" BUY)/$(val "$r" HOME)/$(val "$r" LEDGER_LAST)" "ok/$h1/spend:shop:home:$h1"
r=$(hook --es test_p505a "undo"); echo "$r" | grep -E "^(UNDO|HOME|GOLD|EARNED_GOLD|LEDGER_LAST|AUDIT)="
p505a "Undo within 2 minutes: exact gold back, income unchanged, linked correction" "$(val "$r" UNDO)/$(val "$r" HOME)/$(val "$r" GOLD)/$(val "$r" EARNED_GOLD)/$(val "$r" LEDGER_LAST)/$(val "$r" AUDIT)" "ok/$h0/$g0/$e0/correction:shop:home:$h1:undo>shop:home:$h1/true"
r=$(hook --es test_p505a "undo"); p505a "a second Undo is refused" "$(val "$r" UNDO)/$(val "$r" HOME)" "refused/$h0"
r=$(hook --es test_p505a "buy,age:buy,undo"); echo "$r" | grep -E "^(UNDO|HOME|LEDGER_LAST)="
p505a "a re-buy gets the next ref; Undo after 2 minutes is refused" "$(val "$r" UNDO)/$(val "$r" HOME)/$(val "$r" LEDGER_LAST)" "refused/$h1/spend:shop:home:$h1:b2"
r=$(hook --es test_p505a "gold,buy,pack,undo"); echo "$r" | grep -E "^(BUY|PACK|UNDO|HOME|AUDIT)="
p505a "Undo is refused once other gold was spent" "$(val "$r" BUY)/$(val "$r" PACK)/$(val "$r" UNDO)/$(val "$r" HOME)/$(val "$r" AUDIT)" "ok/ok/refused/$((h1 + 1))/true"
r=$(hook --es test_p505a "round"); g1=$(val "$r" GOLD); c1=$(val "$r" CLAIMS); e1=$(val "$r" EARNED_GOLD)
r=$(hook --es test_p505a "wear:home:0,wear:weapon:0,wear:armor:0"); echo "$r" | grep -E "^(WEAR|WORN|SHOWN)="
p505a "wearing the oldest owned looks changes only what is drawn" "$(val "$r" WEAR)/$(val "$r" WORN)/$(val "$r" GOLD)/$(val "$r" EARNED_GOLD)/$(val "$r" CLAIMS)/$(val "$r" AUDIT)" "SAVED/0/0/0/power/$g1/$e1/$c1/true"
r=$(hook --es test_p505a "wear:home:9"); p505a "a locked home can't be worn" "$(val "$r" WEAR)/$(val "$r" SHOWN)" "REFUSED/armor:0|home:0|weapon:0"
r=$(hook --es test_p505a "pump"); echo "$r" | grep -E "^(PUMP|TRIGGERS|READY|EVO_JOBS|EVO_KEYS)="
p505a "the starting look arrives once (mock, one job)" "$(val "$r" TRIGGERS)/$(val "$r" READY)/$(val "$r" EVO_JOBS)/$(val "$r" EVO_KEYS)" "base/1/1/1"
r=$(hook --es test_p505a "shards,round,pump"); echo "$r" | grep -E "^(PEAK|TRIGGERS|READY|EVO_JOBS|EVO_KEYS)="
nt=$(val "$r" TRIGGERS | tr '|' '\n' | grep -c .)
p505a "each new weapon tier gets one look and one job" "$([ "$nt" -gt 1 ] && echo more || echo none)/$(val "$r" READY)/$(val "$r" EVO_JOBS)/$(val "$r" EVO_KEYS)" "more/$nt/$nt/$nt"
r=$(hook --es test_p505a "pump"); p505a "a second pass asks and adds nothing" "$(val "$r" READY)/$(val "$r" LOOKS)/$(val "$r" EVO_JOBS)" "$nt/$nt/$nt"
r=$(hook --es test_p505a "look:first"); echo "$r" | grep -E "^(WEAR|WORN|FIGURE)="
p505a "an older look can be worn and is drawn" "$(val "$r" WEAR)/$(val "$r" FIGURE)" "SAVED/true"
p505a "online: worn tiers yes, nothing about fitness" "$(val "$r" CLOUD_WORN)/$(val "$r" CLOUD_FIT)" "true/false"
r=$(hook --es test_p505a "backup"); echo "$r" | grep -E "^(BACKUP|FILE_VERSION|FILE_SAME|OLDER_APP_REFUSES)="
p505a "backup format 21 holds the wardrobe; a format-20 app refuses it" "$(val "$r" BACKUP)/$(val "$r" FILE_VERSION)/$(val "$r" FILE_SAME)/$(val "$r" OLDER_APP_REFUSES)" "ok/$BACKUP_FORMAT_NOW/true/true"
r=$(hook --es test_p505a "merge"); p505a "an online copy without the wardrobe never wipes it (merge)" "$(val "$r" MERGE_KEEPS)" "true"
r=$(hook --es test_p505a "strip,pump"); echo "$r" | grep -E "^(READY|LOOKS|EVO_JOBS)="
p505a "looks the save lost are re-attached from their jobs, nothing asked again" "$(val "$r" READY)/$(val "$r" LOOKS)/$(val "$r" EVO_JOBS)" "$nt/$nt/$nt"
r=$(hook --es test_p505a "touch,restore"); echo "$r" | grep -E "^(RESTORE|RESTORED_SAME|ACTIVE|AUDIT)="
p505a "restore brings the wardrobe back exactly" "$(val "$r" RESTORE)/$(val "$r" RESTORED_SAME)/$(val "$r" ACTIVE)/$(val "$r" AUDIT)" "Restored/true/true/true"
# ChatGPT F02: a save without the wardrobe (as a format-20 restore leaves it) starts again at today's numbers; every look
# this hero already had comes back from its READY job, nothing is asked again.
r=$(hook --es test_p505a "touch,round,pump"); echo "$r" | grep -E "^(ACTIVE|READY|LOOKS|EVO_JOBS|TRIGGERS)="
p505a "a lost wardrobe gets its looks back from their jobs, nothing asked" "$(val "$r" ACTIVE)/$(val "$r" READY)/$(val "$r" LOOKS)/$(val "$r" EVO_JOBS)" "true/$nt/$nt/$nt"
# Fitness looks (AC 8, D202): with the private box and fitness on, a SYNTHETIC strength stage makes one look kept only in
# the box; every job has the same opaque trigger shape; the hero file and the online row hold no stage, token or key.
hook --es test_p412b "reset,on" > /dev/null
hook --es test_p416 "clock:0,on" > /dev/null
r=$(hook --es test_p505a "fit:stage:1,pump"); echo "$r" | grep -E "^(FIT_LOOKS|FIT_READY|FIT_KEY|EVO_OPAQUE|FIT_IN_HERO|CLOUD_FIT)="
p505a "a strength stage makes one look in the private box, jobs stay opaque" "$(val "$r" FIT_LOOKS)/$(val "$r" FIT_READY)/$(val "$r" FIT_KEY)/$(val "$r" EVO_OPAQUE)/$(val "$r" FIT_IN_HERO)/$(val "$r" CLOUD_FIT)" "1/1/true/true/false/false"
fj=$(val "$r" EVO_JOBS)
r=$(hook --es test_p505a "fit:wear"); echo "$r" | grep -E "^(WEAR|WORN|FIGURE)="
p505a "the stronger look is worn by its opaque id and drawn" "$(val "$r" WEAR)/$(val "$r" WORN | cut -d/ -f4)/$(val "$r" FIGURE)/$(val "$r" FIT_IN_HERO)/$(val "$r" CLOUD_FIT)" "SAVED/look/true/false/false"
r=$(hook --es test_p505a "pump"); p505a "a second pass makes no second fitness look or job" "$(val "$r" FIT_LOOKS)/$(val "$r" EVO_JOBS)" "1/$fj"
hook --es test_p505a "wear:look:follow" > /dev/null
hook --es test_p416 "off" > /dev/null
hook --es test_p412b reset > /dev/null
# Later sections (screenshots) see the power look and the class look again (everything stays kept).
hook --es test_p505a "wear:look:follow,wear:home:follow,wear:weapon:follow,wear:armor:follow" > /dev/null
hook --es test_p504a "show:class" > /dev/null
echo "P5-05a device checks failed: $p505a_fail"
crashes=$((crashes + p505a_fail))
fi
if smoke_want "P5-06a"; then
step "P5-06a encounters (D205-D208): rollout, catch-up win, new-season fight, frozen segment 1, format 22, Hobbies Test only"
# Since P5-06b the reward round switches encounters on itself (after its safety copy); `reset` clears them (TEST ONLY).
# One made-up running series (3 aired episodes): the rollout gives every non-Someday title a fight; catching up wins fight 1
# (no FINISH; the D209 win is checked in the P5-06b section); a new
# season opens fight 2 (own boss run and own drop ids) and freezes fight 1's drops; rounds are idempotent; backup format 22
# (a format-21 app refuses it) brings the fights back exactly. Made-up words only.
p506a_fail=0
p506a() { if [ "$2" = "$3" ]; then echo "P5-06a ok: $1"; else echo "P5-06a FAILED: $1 (got '$2', expected '$3')"; p506a_fail=$((p506a_fail + 1)); fi; }
# Rewards need a hero: a targeted run can reach this section without one (the reset round then puts it on the reward rules).
r=$(hook --es test_create_hero MONK); echo "$r" | head -1
r=$(hook --es test_p506a "reset,round"); p506a "switched on by the round (P5-06b), no fight for the series yet" "$(val "$r" ON)/$(val "$r" FIGHTS)" "true/none"
r=$(hook --es test_p506a "on,add,round"); echo "$r" | grep -E "^(ADD|ROUND|ON|DIAG|ROLLED|FIGHTS|STAGES|AUDIT)="
p506a "switched on: every title has a fight, the new series' fight 1 is open with a stage plan" "$(val "$r" ON)/$(val "$r" ROLLED)/$(val "$r" FIGHTS)/$(val "$r" STAGES)/$(val "$r" AUDIT)" "true/true/s1:ACTIVE:-/15/true"
r=$(hook --es test_p506a "ep:3,catchup,round"); echo "$r" | grep -E "^(FIGHTS|ENC_CLAIMS)="
p506a "catching up wins fight 1 (paid once, P5-06b)" "$(val "$r" FIGHTS)/$(val "$r" WIN_PAID)" "s1:WON:CATCH_UP/1"
r=$(hook --es test_p506a "again"); p506a "more rounds change nothing" "$(val "$r" SAME)" "true"
# Review F1: the new season is seen while the series waits on the Caught up shelf (as in real life); fight 1 freezes at
# the drops it had reached (at least 1 here), and after resuming exactly those are paid, never one past the cap.
r=$(hook --es test_p506a "season,round"); echo "$r" | grep -E "^(FIGHTS|FROZEN|S2_RUN)="
fz=$(val "$r" FROZEN)
p506a "a new season (title still caught up) opens fight 2 with its own boss run; fight 1 frozen at its reached drops" "$(val "$r" FIGHTS)/$([ "${fz:--1}" -ge 1 ] && echo frozen || echo "cap:$fz")/$(val "$r" S2_RUN)" "s1:WON:CATCH_UP|s2:ACTIVE:-/frozen/true"
r=$(hook --es test_p506a "resume,round,plus"); echo "$r" | grep -E "^(PLUS|S1_CLAIMS|S2_CLAIMS|S1_OVER_CAP|AUDIT)="
p506a "resumed: fight 1 pays exactly its reached drops, a +1 pays fight 2's own drops" "$(val "$r" PLUS)/$(val "$r" S1_CLAIMS)/$([ "$(val "$r" S2_CLAIMS)" -ge 1 ] && echo paid || echo none)/$(val "$r" S1_OVER_CAP)/$(val "$r" AUDIT)" "ok/$fz/paid/0/true"

r=$(hook --es test_p506a "backup"); echo "$r" | grep -E "^(BACKUP|FILE_VERSION|FILE_SAME|OLDER_APP_REFUSES)="
p506a "backup format 22 holds the fights; a format-21 app refuses it" "$(val "$r" BACKUP)/$(val "$r" FILE_VERSION)/$(val "$r" FILE_SAME)/$(val "$r" OLDER_APP_REFUSES)" "ok/$BACKUP_FORMAT_NOW/true/true"
r=$(hook --es test_p506a "touch,restore"); echo "$r" | grep -E "^(RESTORE|RESTORED_SAME|ON|FIGHTS)="
p506a "restore brings the fights back exactly" "$(val "$r" RESTORE)/$(val "$r" RESTORED_SAME)/$(val "$r" ON)/$(val "$r" FIGHTS)" "Restored/true/true/s1:WON:CATCH_UP|s2:ACTIVE:-"
r=$(hook --es test_p506a "reset,round"); p506a "cleaned up for later sections" "$(val "$r" FIGHTS)/$(val "$r" AUDIT)" "none/true"
echo "P5-06a device checks failed: $p506a_fail"
crashes=$((crashes + p506a_fail))
fi
if smoke_want "P5-08a"; then
step "P5-08a real companions (D215-D217): rollout with safety copy, forms, scene, clip, rename, format 23, Hobbies Test only"
# One made-up manga (100 chapters) as the quick pick. The rollout waits for its checked safety copy (fail closed); every
# started title then has one companion, all rollout forms baseline (no clip, nothing paid); progress past 33 % / 66 % reaches
# the next form with a waiting clip, never back; the clip plays in the Companions list (not at night) and is marked shown;
# finishing gives the final form; the real companions move around the hero in the living scene; backup format 23 (a
# format-22 app refuses it) brings them back exactly. Made-up words only.
p508a_fail=0
p508a() { if [ "$2" = "$3" ]; then echo "P5-08a ok: $1"; else echo "P5-08a FAILED: $1 (got '$2', expected '$3')"; p508a_fail=$((p508a_fail + 1)); fi; }
hero_route8a() { timeout 60 adb shell am start -W -n $ACT --es open_route "${2:-hero}" > /dev/null; sleep "${1:-5}"; }
for k in animator_duration_scale transition_animation_scale window_animation_scale; do adb shell settings put global $k 1; done
hook --es test_ui set: > /dev/null
r=$(hook --es test_create_hero MONK); echo "$r" | head -1
hook --es test_scene set:style=CINEMATIC,sky=dusk > /dev/null
hook --es test_p508p set:on=0 > /dev/null
r=$(hook --es test_p508a "reset,failcopy,add,round"); echo "$r" | grep -E "^(ADD|ROUND|ON|COUNT|COPY_TAG_FILES)="
copies0=$(val "$r" COPY_TAG_FILES)
p508a "the rollout waits when its safety copy fails (fail closed)" "$(val "$r" ON)/$(val "$r" COUNT)" "false/0"
r=$(hook --es test_p508a "round"); echo "$r" | grep -E "^(ROUND|ON|ROLLED|BASE_ONLY|MINE|COUNT|COPY_TAG_FILES|AUDIT)="
p508a "rolled out after a checked safety copy: every started title has a companion, all baseline" "$(val "$r" ON)/$(val "$r" ROLLED)/$(val "$r" BASE_ONLY)/$([ "$(val "$r" COPY_TAG_FILES)" -gt "${copies0:-0}" ] && echo copy || echo nocopy)/$(val "$r" AUDIT)" "true/true/true/copy/true"
p508a "the made-up manga's companion starts in form 1, no clip waiting" "$(val "$r" MINE | cut -d: -f1-2)/$(val "$r" MINE_ID | cut -d: -f1)" "0:0/cmp"
r=$(hook --es test_p508a "again"); p508a "more rounds change nothing" "$(val "$r" SAME)" "true"
r=$(hook --es test_p508a "ch:50,round"); p508a "50 %: form 2 with its clip waiting" "$(val "$r" MINE | cut -d: -f1-2)" "1:1"
r=$(hook --es test_p508a "ch:20,round"); p508a "back to 20 % (an Undo): the form stays" "$(val "$r" MINE | cut -d: -f1)" "1"
# Review r1 A-F1: the forms above came with real progress (its boss drops pay); companion writes alone pay nothing.
r=$(hook --es test_p508a get); gold0=$(val "$r" GOLD); claims0=$(val "$r" CLAIMS)
r=$(hook --es test_p508a "rename:Biscuit,again"); p508a "rename through the store" "$(val "$r" RENAME)/$(val "$r" MINE | cut -d: -f3)" "SAVED/7"
p508a "companion writes and rounds pay nothing (gold, claims, ledger)" "$(val "$r" GOLD)/$(val "$r" CLAIMS)/$(val "$r" AUDIT)" "$gold0/$claims0/true"
# The living scene: the real companions are drawn around the hero and move (sleep at night, D188).
adb shell am force-stop $PKG
hero_route8a 7
a=$(hook --es test_p508a get); sleep 3; b=$(hook --es test_p508a get)
night=$(val "$b" NIGHT)
p508a "real companions are painted while the Hero scene is shown" "$([ "$(val "$b" SCENE_FRAMES)" -gt $(( $(val "$a" SCENE_FRAMES) + 10 )) ] && echo yes || echo "first=$(val "$a" SCENE_FRAMES) second=$(val "$b" SCENE_FRAMES)")" "yes"
p508a "the made-up manga's companion stands in the scene (newest first, at most 3)" "$(val "$b" SCENE_MINE)/$([ "$(val "$b" SCENE_DRAWN)" -ge 1 ] && [ "$(val "$b" SCENE_DRAWN)" -le 3 ] && echo ok || echo "$(val "$b" SCENE_DRAWN)")" "true/ok"
p508a "it idles by day and sleeps at night (night=$night)" "$(val "$b" SCENE_ACTION)" "$([ "$night" = true ] && echo SLEEP || echo IDLE)"
p508a "its pieces move (pose a moment later differs)" "$([ "$(val "$a" SCENE_POSE)" != "$(val "$b" SCENE_POSE)" ] && echo yes || echo "same $(val "$a" SCENE_POSE)")" "yes"
p508a "the scene itself is built without an error" "$(val "$(hook --es test_scene get)" ERROR)" "none"
# ChatGPT F06: a clip cut off by leaving the app (Home key a second in) is not counted; it still waits.
if [ "$night" != true ]; then
  hero_route8a 1 hero/companions
  adb shell input keyevent KEYCODE_HOME; sleep 5
  p508a "F06: a clip cut off by leaving the app is not counted (still waiting)" "$(val "$(hook --es test_p508a get)" MINE | cut -d: -f2)" "1"
fi
# The Companions list: the waiting clip plays (about 3 s) and is marked shown; at night it keeps waiting (D188).
hero_route8a 8 hero/companions
r=$(hook --es test_p508a get)
if [ "$night" = true ]; then p508a "at night the clip keeps waiting" "$(val "$r" MINE | cut -d: -f2)" "1"; hook --es test_p508a "shown" > /dev/null
else p508a "the evolution clip played in the Companions list and is marked shown" "$(val "$r" MINE | cut -d: -f2)" "0"; fi
check p508a-list
# ChatGPT F07: a rename through the real dialog (Rename > type > Save) is saved; the dialog closes after the save.
# (P5-09+10 added lines to each row: scroll a little when the first row's buttons are below the fold.)
if tap_text "Rename" > /dev/null || { adb shell input swipe 540 1500 540 1000 500; sleep 2; tap_text "Rename" > /dev/null; }; then
  sleep 1; adb shell input keyevent KEYCODE_MOVE_END
  for k in 1 2 3 4 5 6 7 8 9 10; do adb shell input keyevent KEYCODE_DEL; done
  adb shell input text "Pip"; sleep 1
  tap_text "Save" > /dev/null; sleep 3
fi
p508a "F07: renamed through the dialog (name length 3)" "$(val "$(hook --es test_p508a get)" MINE | cut -d: -f3)" "3"
# Review r1 A-F5: leave the list first, so a clip can't save while the backup below is checked.
hero_route8a 3 hero/overview
r=$(hook --es test_p508a "finish,round"); echo "$r" | grep -E "^(FINISH|MINE|WITH_HERO)="
p508a "finished: the final form (4 of 4), its clip waiting, now in the sanctuary" "$(val "$r" FINISH)/$(val "$r" MINE | cut -d: -f1-2)" "ok/3:2"
r=$(hook --es test_p508a "backup"); echo "$r" | grep -E "^(BACKUP|FILE_VERSION|FILE_SAME|OLDER_APP_REFUSES)="
p508a "backup format 23 holds the companions; a format-22 app refuses it" "$(val "$r" BACKUP)/$(val "$r" FILE_VERSION)/$(val "$r" FILE_SAME)/$(val "$r" OLDER_APP_REFUSES)" "ok/$BACKUP_FORMAT_NOW/true/true"
r=$(hook --es test_p508a "touch,restore"); echo "$r" | grep -E "^(RESTORE|RESTORED_SAME|ON|MINE)="
p508a "restore brings the companions back exactly" "$(val "$r" RESTORE)/$(val "$r" RESTORED_SAME)/$(val "$r" ON)/$(val "$r" MINE | cut -d: -f1)" "Restored/true/true/3"
# AC12: a save from before the rollout (format 22) restores with no companions; the next round rolls out again, baseline
# only, paying nothing.
r=$(hook --es test_p508a "oldrestore"); echo "$r" | grep -E "^(OLD_RESTORE|ON|COUNT)="
g1=$(val "$r" GOLD); c1=$(val "$r" CLAIMS)
p508a "a pre-rollout save restores with no companions" "$(val "$r" OLD_RESTORE)/$(val "$r" ON)/$(val "$r" COUNT)" "Restored/false/0"
r=$(hook --es test_p508a "round"); p508a "then the rollout again: baseline only, nothing paid" "$(val "$r" ON)/$(val "$r" BASE_ONLY)/$(val "$r" MINE | cut -d: -f2)/$(val "$r" GOLD)/$(val "$r" CLAIMS)" "true/true/0/$g1/$c1"
hero_route8a 4
r=$(hook --es test_plus_one 1)
p508a "core: +1 with the companions on screen" "$(val "$r" PLUS)" "ok"
r=$(hook --es test_p508a "reset,round"); p508a "cleaned up: rolled out again, baseline only" "$(val "$r" ON)/$(val "$r" BASE_ONLY)/$(val "$r" AUDIT)" "true/true/true"
hook --es test_scene set:style=CINEMATIC,sky=now > /dev/null
for k in animator_duration_scale transition_animation_scale window_animation_scale; do adb shell settings put global $k 0; done
check p508a
echo "P5-08a device checks failed: $p508a_fail"
crashes=$((crashes + p508a_fail))
fi
if smoke_want "P5-09"; then
step "P5-09 companion lifecycle (D218): sync abandon waits, confirmed fall once, memorial, Undo window, revival, scenes, backup/restore, Hobbies Test only"
# One made-up manga as the quick pick with its companion. An Abandoned status without the phone's confirm (what a sync or
# the web does) only makes the companion wait; the confirm's path makes it fall once (a second confirm is refused), with a
# memorial row and one story scene; a resume inside the Undo window is the Undo (no memorial, scene withdrawn); a later
# resume revives the same companion (memorial stays). Nothing here pays or takes anything. Made-up words only.
p509_fail=0
W=$(adb shell wm size | grep -o '[0-9]*x[0-9]*' | tail -1 | cut -dx -f1)
p509() { if [ "$2" = "$3" ]; then echo "P5-09 ok: $1"; else echo "P5-09 FAILED: $1 (got '$2', expected '$3')"; p509_fail=$((p509_fail + 1)); fi; }
hook --es test_ui set: > /dev/null
r=$(hook --es test_create_hero MONK); echo "$r" | head -1
r=$(hook --es test_p50910 "reset,add,round,round,round"); echo "$r" | grep -E "^(ADD|LIFE|WHERE|AUDIT)="
p509 "the made-up manga's companion walks with the hero" "$(val "$r" WHERE)/$(val "$r" LIFE)" "HERO/-"
g0=$(val "$r" GOLD); c0=$(val "$r" CLAIMS)
r=$(hook --es test_p50910 "abandon,round,round")
p509 "abandoned without the confirm (sync / web): it waits, never falls" "$(val "$r" WHERE)/$(val "$r" LIFE)/$(val "$r" WAITING)" "WAITING/-/1"
r=$(hook --es test_p50910 "fall")
p509 "the confirm: one fall, memorial row, one story scene" "$(val "$r" FALL)/$(val "$r" LIFE)/$(val "$r" WHERE)/$(val "$r" MEMORIAL)/$(val "$r" SCENES)" "SAVED/f/MEMORIAL/1/F"
r=$(hook --es test_p50910 "fall,round")
p509 "a second confirm makes no second fall" "$(val "$r" FALL)/$(val "$r" LIFE)" "REFUSED/f"
# The look for the VDES-07 card: the Companions part with the memorial (and the sanctuary if any), printed as PNGs.
timeout 60 adb shell am start -W -n $ACT --es open_route hero/companions > /dev/null; sleep 6
# Swipes use the screen height (the emulator screen can be small) and start above the bottom +1 bar, so they scroll
# down to Waiting, Sanctuary and Memorial.
H=$(adb shell wm size | grep -o '[0-9]*x[0-9]*' | tail -1 | cut -dx -f2); [ -z "$H" ] && H=640
adb exec-out screencap -p > smoke/p509-companions-1.png
for n in 2 3 4 5; do
  adb shell input swipe $((W / 2)) $((H * 62 / 100)) $((W / 2)) $((H * 12 / 100)) 900; sleep 2
  adb exec-out screencap -p > smoke/p509-companions-$n.png
done
check p509-memorial
for n in 1 2 3 4 5; do show_png p509-companions-$n; done
r=$(hook --es test_p50910 "resume")
p509 "resumed inside the Undo window: the fall is undone, no memorial, scene withdrawn" "$(val "$r" LIFE)/$(val "$r" WHERE)/$(val "$r" MEMORIAL)/$(val "$r" SCENES)" "u/HERO/0/F-"
r=$(hook --es test_p50910 "abandon,fall,backdate,resume,round")
p509 "a later resume revives the same companion; the memorial stays" "$(val "$r" LIFE)/$(val "$r" WHERE)/$(val "$r" MEMORIAL)/$(val "$r" SCENES)" "ufr/HERO/1/FR"
p509 "the whole lifecycle paid and took nothing (gold, claims, ledger)" "$(val "$r" GOLD)/$(val "$r" CLAIMS)/$(val "$r" AUDIT)" "$g0/$c0/true"
r=$(hook --es test_p50910 "backup"); echo "$r" | grep -E "^(BACKUP|FILE_VERSION|FILE_SAME)="
p509 "backup holds the life events exactly (format $BACKUP_FORMAT_NOW)" "$(val "$r" BACKUP)/$(val "$r" FILE_VERSION)/$(val "$r" FILE_SAME)" "ok/$BACKUP_FORMAT_NOW/true"
r=$(hook --es test_p50910 "touch,restore"); echo "$r" | grep -E "^(RESTORE|RESTORED_SAME|LIFE)="
p509 "restore brings them back exactly" "$(val "$r" RESTORE)/$(val "$r" RESTORED_SAME)/$(val "$r" LIFE)" "Restored/true/ufr"
# ChatGPT F02/F06: the app's own Abandon confirm (LifeConfirm with the real ports). A token from before a restore started
# changes nothing at all; a fresh one moves the title and makes the one new fall.
r=$(hook --es test_p50910 "stalefall")
p509 "confirm on a save that changed since the dialog: nothing moves, no fall" "$(val "$r" FALL)/$(val "$r" PLACE)/$(val "$r" LIFE)" "STALE/NOW/ufr"
r=$(hook --es test_p50910 "confirm")
p509 "the app's Abandon confirm: title abandoned and one new fall" "$(val "$r" FALL)/$(val "$r" LIFE)/$(val "$r" WHERE)" "SAVED/ufrf/MEMORIAL"
check p509
echo "P5-09 device checks failed: $p509_fail"
crashes=$((crashes + p509_fail))
fi
if smoke_want "P5-10"; then
step "P5-10 companion expeditions (D219, D224 A): only genuine +1s, at most 2 gifts a game day, rounds alone pay nothing, ledger clean, Hobbies Test only"
p510_fail=0
p510() { if [ "$2" = "$3" ]; then echo "P5-10 ok: $1"; else echo "P5-10 FAILED: $1 (got '$2', expected '$3')"; p510_fail=$((p510_fail + 1)); fi; }
hook --es test_ui set: > /dev/null
r=$(hook --es test_create_hero MONK); echo "$r" | head -1
r=$(hook --es test_p50910 "reset,add,round,round,round,gifton"); echo "$r" | grep -E "^(GIFTS_ON|EXP|WHERE)="
p510 "gifts switched on for the test, companion with the hero" "$(val "$r" GIFTS_ON)/$(val "$r" WHERE)" "true/HERO"
e0=$(val "$r" EXP)
r=$(hook --es test_p50910 "round,round,round")
p510 "rounds and app opens alone bring nothing" "$(val "$r" EXP)" "$e0"
r=$(hook --es test_p50910 "plus:20"); echo "$r" | grep -E "^(PLUS|PLUS_LOGS|EXP|EXP_TODAY_MAX|AUDIT)="
p510 "20 separate +1 logs" "$(val "$r" PLUS_LOGS)" "20"
p510 "20 genuine +1s: some expedition gifts, at most 2 on a game day, ledger clean" "$([ "$(val "$r" EXP)" -gt "$e0" ] && echo some || echo none)/$([ "$(val "$r" EXP_TODAY_MAX)" -le 2 ] && echo capped || echo "$(val "$r" EXP_TODAY_MAX)")/$(val "$r" AUDIT)" "some/capped/true"
e1=$(val "$r" EXP); g1=$(val "$r" GOLD)
r=$(hook --es test_p50910 "round,round")
p510 "more rounds pay nothing more" "$(val "$r" EXP)/$(val "$r" GOLD)" "$e1/$g1"
hero_route510() { timeout 60 adb shell am start -W -n $ACT --es open_route "${2:-hero}" > /dev/null; sleep "${1:-5}"; }
hero_route510 4
r=$(hook --es test_plus_one 1)
p510 "core: +1 with expeditions on" "$(val "$r" PLUS)" "ok"
r=$(hook --es test_p50910 "reset,round"); p510 "cleaned up, ledger clean" "$(val "$r" AUDIT)" "true"
check p510
echo "P5-10 device checks failed: $p510_fail"
crashes=$((crashes + p510_fail))
fi
if smoke_want "P5-11"; then
step "P5-11 card migration (D225-D228): rollout after a checked safety copy, every id and count kept, records, format 24, Hobbies Test only"
# The card book rolls out only after a checked safety copy (fail closed); every sticker id and count stays exactly as it was
# (golden: the counts at reset), unfolded ledger payments become records and the rest is legacy (date unknown), so
# legacy + records - used = counts; more rounds change nothing; a real pack purchase gets its records in the same save;
# milestone cards start at the fixed D338 time (owner card Rule A) and a 25 % crossing grants once; backup format 24 (a format-23 app refuses it) brings the book back exactly;
# a pre-P5-11 save restores without a book and rolls out again, paying nothing. Made-up data only.
p511_fail=0
p511() { if [ "$2" = "$3" ]; then echo "P5-11 ok: $1"; else echo "P5-11 FAILED: $1 (got '$2', expected '$3')"; p511_fail=$((p511_fail + 1)); fi; }
r=$(hook --es test_create_hero MONK); echo "$r" | head -1
r=$(hook --es test_p511 "reset,failcopy,round"); echo "$r" | grep -E "^(ROUND|ON|COPY_TAG_FILES|PROBLEM)="
copies0=$(val "$r" COPY_TAG_FILES)
p511 "the rollout and the milestone start wait when the safety copy fails (fail closed)" "$(val "$r" ON)/$(val "$r" MS_ON)/$(val "$r" COUNTS_SAME)" "false/false/true"
r=$(hook --es test_p511 "round"); echo "$r" | grep -E "^(ROUND|ON|COUNTS_SAME|INV|LEGACY|ACQ|USED|MS_ON|ENTS|PROBLEM|AUDIT|COPY_TAG_FILES)="
p511 "rolled out after a checked safety copy: ids and counts kept, invariant, milestones started (D338) with nothing paid for the past" "$(val "$r" ON)/$(val "$r" COUNTS_SAME)/$(val "$r" INV)/$(val "$r" MS_ON)/$(val "$r" ENTS)/$(val "$r" PROBLEM)/$([ "$(val "$r" COPY_TAG_FILES)" -gt "${copies0:-0}" ] && echo copy || echo nocopy)/$(val "$r" AUDIT)" "true/true/true/true/0/none/copy/true"
g0=$(val "$r" GOLD); c0=$(val "$r" CLAIMS)
r=$(hook --es test_p511 "again"); p511 "more rounds change nothing and pay nothing" "$(val "$r" SAME)/$(val "$r" GOLD)/$(val "$r" CLAIMS)" "true/$g0/$c0"
a0=$(val "$r" ACQ)
r=$(hook --es test_p511 "pack"); echo "$r" | grep -E "^(PACK|ACQ|INV)="
p511 "a bought pack gets its records in the same save" "$(val "$r" PACK)/$([ "$(val "$r" ACQ)" -ge $(( ${a0:-0} + 3 )) ] && echo rec || echo "acq=$(val "$r" ACQ)")/$(val "$r" INV)/$(val "$r" AUDIT)" "Ok/rec/true/true"
r=$(hook --es test_p511 "backup"); echo "$r" | grep -E "^(BACKUP|FILE_VERSION|FILE_SAME|OLDER_APP_REFUSES)="
p511 "backup format 24 holds the card book; a format-23 app refuses it" "$(val "$r" BACKUP)/$(val "$r" FILE_VERSION)/$(val "$r" FILE_SAME)/$(val "$r" OLDER_APP_REFUSES)" "ok/$BACKUP_FORMAT_NOW/true/true"
r=$(hook --es test_p511 "touch,restore"); echo "$r" | grep -E "^(RESTORE|RESTORED_SAME|ON|INV)="
p511 "restore brings the card book back exactly" "$(val "$r" RESTORE)/$(val "$r" RESTORED_SAME)/$(val "$r" ON)/$(val "$r" INV)" "Restored/true/true/true"
r=$(hook --es test_p511 "oldrestore"); echo "$r" | grep -E "^(OLD_RESTORE|ON|COUNTS_SAME)="
g1=$(val "$r" GOLD); c1=$(val "$r" CLAIMS)
p511 "a pre-P5-11 save restores without a book, counts kept" "$(val "$r" OLD_RESTORE)/$(val "$r" ON)/$(val "$r" COUNTS_SAME)" "Restored/false/true"
r=$(hook --es test_p511 "round"); p511 "then the rollout again: same counts, invariant, nothing paid" "$(val "$r" ON)/$(val "$r" COUNTS_SAME)/$(val "$r" INV)/$(val "$r" GOLD)/$(val "$r" CLAIMS)/$(val "$r" AUDIT)" "true/true/true/$g1/$c1/true"
# D338: milestone cards switched on (owner card Rule A). A made-up manga: its progress at first sight pays nothing; crossing
# 25 % grants one Common milestone card with its vault line, once; backup + restore keep it and never grant it again.
r=$(hook --es test_p511 "msadd,round"); echo "$r" | grep -E "^(MSADD|MS_ON|ENTS|MS_VAULT)="
p511 "milestones started again after the old restore; a new title's start pays nothing" "$(val "$r" MSADD)/$(val "$r" MS_ON)/$(val "$r" ENTS)/$(val "$r" MS_VAULT)" "ok/true/0/0"
r=$(hook --es test_p511 "msch:30,round"); echo "$r" | grep -E "^(ENTS|MS_VAULT|INV|PROBLEM|AUDIT)="
p511 "crossing 25 % grants one milestone card with its vault line (record, ledger clean)" "$(val "$r" ENTS)/$(val "$r" MS_VAULT)/$(val "$r" INV)/$(val "$r" PROBLEM)/$(val "$r" AUDIT)" "1/1/true/none/true"
m0=$(val "$r" CLAIMS)
r=$(hook --es test_p511 "again"); p511 "more rounds grant nothing again" "$(val "$r" SAME)/$(val "$r" ENTS)/$(val "$r" CLAIMS)" "true/1/$m0"
r=$(hook --es test_p511 "backup,touch,restore,round"); echo "$r" | grep -E "^(BACKUP|RESTORE|RESTORED_SAME|ENTS|MS_VAULT)="
p511 "backup + restore keep the milestone card exactly; no second grant" "$(val "$r" BACKUP)/$(val "$r" RESTORE)/$(val "$r" ENTS)/$(val "$r" CLAIMS)/$(val "$r" INV)/$(val "$r" PROBLEM)" "ok/Restored/1/$m0/true/none"
r=$(hook --es test_p511 "msdone,round"); p511 "made-up title removed; the card stays owned" "$(val "$r" MSDONE)/$(val "$r" ENTS)/$(val "$r" INV)" "ok/1/true"
r=$(hook --es test_plus_one 1)
p511 "core: +1 after the card migration" "$(val "$r" PLUS)" "ok"
r=$(hook --es test_p511 "round"); p511 "the +1's round keeps the invariant" "$(val "$r" INV)/$(val "$r" PROBLEM)" "true/none"
echo "P5-11 device checks failed: $p511_fail"
crashes=$((crashes + p511_fail))
fi
if smoke_want "P5-12"; then
step "P5-12/13 card book (D346): Card book screen, cabinet of nine, spoiler mode, display writes only, backup round trip, Hobbies Test only"
# The card book shows on Hero (D231 tile); the cabinet takes owned cards up to nine and refuses the tenth and any missing
# card; reordering, spoiler mode and revealing change only the display fields (no gold, claim, count or ledger change);
# a backup carries cabinet, revealed cards and spoiler mode and a restore brings them back. Made-up data only.
p512_fail=0
p512() { if [ "$2" = "$3" ]; then echo "P5-12 ok: $1"; else echo "P5-12 FAILED: $1 (got '$2', expected '$3')"; p512_fail=$((p512_fail + 1)); fi; }
r=$(hook --es test_create_hero MONK); echo "$r" | head -1
r=$(hook --es test_p511 "round,pack,pack,pack,pack,pack,pack")
r=$(hook --es test_p512 "round"); echo "$r" | grep -E "^(FAV|INV|PROBLEM|AUDIT)="
g0=$(val "$r" GOLD); c0=$(val "$r" CLAIMS); n0=$(val "$r" COUNTS)
r=$(hook --es test_p512 "missing,fill,move,sticker,spoil"); echo "$r" | grep -E "^(FAV_ADDED|FAV_REFUSED_AT_MAX|MOVED|MISSING_REFUSED|REVEAL_STICKER_REFUSED|SPOIL|FAV)="
p512 "the cabinet holds nine owned cards and refuses the tenth" "$(val "$r" FAV)/$(val "$r" FAV_REFUSED_AT_MAX)" "9/true"
p512 "reorder, missing card refused, sticker has no spoiler, spoiler mode" "$(val "$r" MOVED)/$(val "$r" MISSING_REFUSED)/$(val "$r" REVEAL_STICKER_REFUSED)/$(val "$r" SPOIL)" "true/true/true/show>hide"
p512 "display writes change no gold, claim, count or ledger" "$(val "$r" GOLD)/$(val "$r" CLAIMS)/$(val "$r" COUNTS)/$(val "$r" INV)/$(val "$r" PROBLEM)/$(val "$r" AUDIT)" "$g0/$c0/$n0/true/none/true"
r=$(hook --es test_p512 "backup,touch,restore"); echo "$r" | grep -E "^(BACKUP|FILE_FAV_SAME|RESTORE|FAV_BACK|FAV)="
p512 "backup carries the cabinet and spoiler mode; restore brings them back" "$(val "$r" BACKUP)/$(val "$r" FILE_FAV_SAME)/$(val "$r" RESTORE)/$(val "$r" FAV_BACK)/$(val "$r" FAV)" "ok/true/Restored/true/9"
timeout 60 adb shell am start -W -n $ACT --es open_route hero/stickers > /dev/null; sleep 6
dump_ui p512-book > /dev/null
# The cabinet row sits under the book's info block; on a small emulator screen it starts below the fold.
p512_book=$(grep -c 'text="Card book: [0-9]* of [0-9]*"' smoke/p512-book-ui.xml | tr -d ' ')
grep -q 'text="⭐ Cabinet 9/9"' smoke/p512-book-ui.xml || { scroll_to "⭐ Cabinet 9/9" > /dev/null; dump_ui p512-cabinet > /dev/null; cp smoke/p512-cabinet-ui.xml smoke/p512-book-ui.xml; }
p512 "Hero opens the card book with the cabinet" "$p512_book/$(grep -c 'text="⭐ Cabinet 9/9"' smoke/p512-book-ui.xml | tr -d ' ')" "1/1"
adb exec-out screencap -p > smoke/p512-book.png
echo "P5-12 device checks failed: $p512_fail"
crashes=$((crashes + p512_fail))
fi
if smoke_want "P5-06b"; then
step "P5-06b boss fights switched on (D209): checked safety copy first (fail closed), a catch-up win pays once, survives backup/restore, Hobbies Test only"
# The reward round stamps encountersFrom only after a checked safety copy; a refused copy leaves fights off. A made-up
# running series caught up wins its fight: one enc:<id>:s1:win claim with its VICTORY ledger line, never twice, kept by a
# backup + restore. Made-up words only.
p506b_fail=0
p506b() { if [ "$2" = "$3" ]; then echo "P5-06b ok: $1"; else echo "P5-06b FAILED: $1 (got '$2', expected '$3')"; p506b_fail=$((p506b_fail + 1)); fi; }
r=$(hook --es test_create_hero MONK); echo "$r" | head -1
r=$(hook --es test_p506a "reset,failcopy"); c0=$(val "$r" COPY_AT)
r=$(hook --es test_p506a "round,round"); echo "$r" | grep -E "^(ON|COPY_AT|DIAG|AUDIT)="
p506b "a refused safety copy keeps fights off (fail closed, no copy written)" "$(val "$r" ON)/$(val "$r" COPY_AT)/$(val "$r" AUDIT)" "false/$c0/true"
r=$(hook --es test_p506a "okcopy,round"); echo "$r" | grep -E "^(ON|COPY_AT|DIAG)="
c1=$(val "$r" COPY_AT)
p506b "the next round makes a new checked copy and switches fights on" "$(val "$r" ON)/$([ "${c1:-0}" -gt "${c0:-0}" ] && echo new || echo "none:$c0>$c1")" "true/new"
r=$(hook --es test_p506a "add,round,ep:3,catchup,round"); echo "$r" | grep -E "^(FIGHTS|WIN_PAID|WIN_LEDGER|AUDIT)="
p506b "catching up wins the fight and pays it once (VICTORY line, ledger clean)" "$(val "$r" FIGHTS)/$(val "$r" WIN_PAID)/$(val "$r" WIN_LEDGER)/$(val "$r" AUDIT)" "s1:WON:CATCH_UP/1/1/true"
r=$(hook --es test_p506a "again")
p506b "more rounds pay nothing again" "$(val "$r" SAME)/$(val "$r" WIN_PAID)/$(val "$r" WIN_LEDGER)" "true/1/1"
r=$(hook --es test_p506a "backup,touch,restore"); echo "$r" | grep -E "^(BACKUP|RESTORE|RESTORED_SAME|WIN_PAID)="
p506b "backup + restore keep the win and its claim exactly" "$(val "$r" BACKUP)/$(val "$r" RESTORE)/$(val "$r" RESTORED_SAME)/$(val "$r" WIN_PAID)" "ok/Restored/true/1"
r=$(hook --es test_p506a "round"); p506b "after the restore the win is not paid again" "$(val "$r" WIN_PAID)/$(val "$r" WIN_LEDGER)/$(val "$r" AUDIT)" "1/1/true"
r=$(hook --es test_p506a "reset,round"); p506b "cleaned up for later sections" "$(val "$r" FIGHTS)/$(val "$r" AUDIT)" "none/true"
echo "P5-06b device checks failed: $p506b_fail"
crashes=$((crashes + p506b_fail))
fi
if smoke_want "P5-07a"; then
step "P5-07a boss on Home (D214 = A, D324): face-and-shoulders card with the locked stage plan, Hobbies Test only"
# Uses the P5-06a hook (TEST ONLY) to switch encounters on and add one made-up running series with a +1, then opens Home
# and reads the boss card's description: the boss, its HP and "Stage n of 7" from the fight's locked 15 % plan (no
# "(preview)" marker). Stages, ids and pictures are display only in P5-07a (nothing saved or paid); the stage rules, the
# gallery lock (B30-T03) and the hit trigger are unit-tested (P507aTest).
p507a_fail=0
p507a() { if [ "$2" = "$3" ]; then echo "P5-07a ok: $1"; else echo "P5-07a FAILED: $1 (got '$2', expected '$3')"; p507a_fail=$((p507a_fail + 1)); fi; }
r=$(hook --es test_create_hero MONK); echo "$r" | head -1
r=$(hook --es test_p506a "reset,on,add,ep:1,round,plus"); echo "$r" | grep -E "^(ON|FIGHTS|STAGES|PLUS)="
p507a "a fight with a locked stage plan exists" "$(val "$r" ON)/$(val "$r" STAGES)" "true/15"
adb shell am force-stop $PKG; timeout 60 adb shell am start -W -n $ACT > /dev/null; sleep 6
dump_ui p507a-home
p507a "Home shows the boss card with its stage line" "$(grep -c 'content-desc="Boss [^"]*Stage [0-9]* of 7' smoke/p507a-home-ui.xml)" "1"
p507a "the stage line is the fight's locked plan, not the switched-off preview" "$(grep -c 'content-desc="Boss [^"]*(preview)' smoke/p507a-home-ui.xml)" "0"
r=$(hook --es test_p506a "reset,round"); p507a "cleaned up for later sections (fights are on since P5-06b)" "$(val "$r" FIGHTS)" "none"
echo "P5-07a device checks failed: $p507a_fail"
crashes=$((crashes + p507a_fail))
fi
if smoke_want "P7-07"; then
step "P7-07 widget looks proof (D282/D283): four looks, two sizes, the hero-only scene by time of day, Hobbies Test only"
# The app hosts its own lab widgets (Settings > Widgets > Widget lab) the way a launcher does, so the real Glance output is
# checked and screenshotted. The live widgets are unchanged; nothing is saved by the app, synced, paid or sent.
# Checks: twelve previews bound, every look and every time of day drawn, picture payload under the cap without fallback,
# the look chip changes only its own widget (per-instance state, D282), the set-up survives a restart, no busy redraws.
p707_fail=0
p707() { if [ "$2" = "$3" ]; then echo "P7-07 ok: $1"; else echo "P7-07 FAILED: $1 (got '$2', expected '$3')"; p707_fail=$((p707_fail + 1)); fi; }
# Hosting widgets needs Android's bind permission (on the phone: a one-time "Always allow"; here adb gives it).
adb shell appwidget grantbind --package $PKG --user 0 > /dev/null 2>&1 || adb shell appwidget grantbind --package $PKG > /dev/null 2>&1
r=$(hook --es test_create_hero MONK); echo "$r" | head -1
hook --es test_p707 reset > /dev/null
# Bigger, sharper screen for the owner's screenshots (reset afterwards).
adb shell wm size 1080x2280; adb shell wm density 360; sleep 3
timeout 60 adb shell am start -W -n $ACT --es open_route settings/widgetlab > /dev/null; sleep 10
r=$(hook --es test_p707 get); echo "$r" | grep -E "^(READY|BOUND|CONSENT|RENDERS|PAYLOAD|HERO_SKIES|ERROR|HOST_ERROR)="
p707 "the lab exists in Hobbies Test" "$(val "$r" ALLOWED)" "true"
p707 "the page was shown" "$(val "$r" SHOWN)" "true"
p707 "twelve previews are bound (no permission dialog needed)" "$(val "$r" BOUND)/$(val "$r" CONSENT)/$(val "$r" READY)" "12/false/true"
st=$(val "$r" STYLES)
p707 "each preview keeps its own look or time of day" "$(echo "$st" | tr ',' '\n' | grep -cE '^(wide|small)-(cozy|glass|minimal|cover):(cozy|glass|minimal|cover)$|^hero-(dawn|day|dusk|night):(dawn|day|dusk|night)$')" "12"
p707 "a wide preview's look matches its slot" "$(echo "$st" | tr ',' '\n' | grep -c '^wide-glass:glass$')" "1"
# Every look is drawn (Glance session per preview), and every time of day of the hero scene.
for i in 1 2 3 4 5 6; do r=$(hook --es test_p707 get); [ "$(val "$r" HERO_SKIES)" = "dawn,day,dusk,night" ] && [ "$(val "$r" RENDERS | tr ',' '\n' | grep -c ':')" = 4 ] && break; sleep 3; done
p707 "all four looks were drawn ($(val "$r" RENDERS))" "$(val "$r" RENDERS | tr ',' '\n' | cut -d: -f1 | tr '\n' ' ')" "cover cozy glass minimal "
p707 "the hero scene was drawn at dawn, day, dusk and night" "$(val "$r" HERO_SKIES)" "dawn,day,dusk,night"
p707 "picture payload of every look stays under the cap ($(val "$r" PAYLOAD_MAX) <= $(val "$r" CAP))" "$([ "$(val "$r" PAYLOAD_MAX)" -le "$(val "$r" CAP)" ] && echo yes || echo no)" "yes"
p707 "the hero scene picture stays under the cap ($(val "$r" HERO_PAYLOAD))" "$([ "$(val "$r" HERO_PAYLOAD)" -gt 0 ] && [ "$(val "$r" HERO_PAYLOAD)" -le "$(val "$r" CAP)" ] && echo yes || echo no)" "yes"
p707 "no flat fallback was needed" "$(val "$r" FALLBACKS)" "0"
p707 "no error while drawing or hosting" "$(val "$r" ERROR)/$(val "$r" HOST_ERROR)" "none/none"
echo "P7-07 info: a Hobbies Test stand-in cover was used for a title without a cover: $(val "$r" SAMPLE_COVER)"
p707 "the Cover look really sends a cover picture (real or stand-in, $(val "$r" PAYLOAD))" "$([ "$(val "$r" PAYLOAD | tr ',' '\n' | grep '^cover:' | cut -d: -f2)" -ge 135000 ] 2>/dev/null && echo yes || echo no)" "yes"
p707 "+1 is offered on the lab widgets (not driving)" "$([ "$(val "$r" PLUS_SHOWN)" -gt 0 ] 2>/dev/null && echo yes || echo no)" "yes"
# Screenshots for the owner's look card (D283): wide, small, hero scene.
for g in 0 1 2; do
  hook --es test_p707 group:$g > /dev/null
  timeout 60 adb shell am start -W -n $ACT --es open_route settings/widgetlab > /dev/null; sleep 6
  adb exec-out screencap -p > smoke/p707-group-$g.png; show_png p707-group-$g
done
check p707-looks
# Per instance (D282): the look chip's own action changes only that preview, and the hosted preview really repaints.
hook --es test_p707 group:0 > /dev/null
timeout 60 adb shell am start -W -n $ACT --es open_route settings/widgetlab > /dev/null; sleep 6
u0=$(val "$(hook --es test_p707 get)" HOST_UPDATES | tr ',' '\n' | grep '^wide-cozy:' | cut -d: -f2)
r=$(hook --es test_p707 cycle:wide-cozy); p707 "the look chip's action ran" "$(val "$r" CYCLE)" "ok"
st=$(val "$r" STYLES)
p707 "the tapped preview moved to the next look" "$(echo "$st" | tr ',' '\n' | grep -c '^wide-cozy:glass$')" "1"
p707 "the other previews kept theirs" "$(echo "$st" | tr ',' '\n' | grep -cE '^small-cozy:cozy$|^wide-glass:glass$|^hero-night:night$')" "3"
sleep 5; u1=$(val "$(hook --es test_p707 get)" HOST_UPDATES | tr ',' '\n' | grep '^wide-cozy:' | cut -d: -f2)
p707 "the hosted preview received the new look ($u0 -> $u1 updates)" "$([ "${u1:-0}" -gt "${u0:-0}" ] && echo yes || echo no)" "yes"
# Flat fallback (design §3): with a tiny cap the picture looks fall back to the flat card; then the normal cap again.
f0=$(val "$(hook --es test_p707 cap:1000)" FALLBACKS)
hook --es test_p707 setup > /dev/null; sleep 8
r=$(hook --es test_p707 cap:off)
p707 "over the cap the looks fall back to the flat card ($f0 -> $(val "$r" FALLBACKS))" "$([ "$(val "$r" FALLBACKS)" -gt "${f0:-0}" ] && echo yes || echo no)" "yes"
hook --es test_p707 setup > /dev/null; sleep 5
# Restart: the previews are reused (not bound again), and the set-up puts every look back.
adb shell am force-stop $PKG
timeout 60 adb shell am start -W -n $ACT --es open_route settings/widgetlab > /dev/null; sleep 10
r=$(hook --es test_p707 get)
p707 "after a restart the twelve previews are still bound" "$(val "$r" BOUND)/$(val "$r" READY)" "12/true"
p707 "the set-up put the tapped preview back to its own look" "$(val "$r" STYLES | tr ',' '\n' | grep -c '^wide-cozy:cozy$')" "1"
# Update budget (C09 slice): nothing redraws on its own while nothing changes (20 s idle on the page).
sleep 6; a=$(val "$(hook --es test_p707 get)" RENDER_TOTAL); sleep 20; b=$(val "$(hook --es test_p707 get)" RENDER_TOTAL)
p707 "no redraws while idle ($a -> $b)" "$b" "$a"
# Shared wording table (fixed sample titles).
r=$(hook --es test_p707 wording)
p707 "wording: chapters of a total" "$(val "$r" WORD_MANGA)" "12 of 40 chapters"
p707 "wording: an estimate says so" "$(val "$r" WORD_ESTIMATE)" "about 3 h left (estimated)"
p707 "wording: measured playtime says by whom" "$(val "$r" WORD_GAME)" "12 h played · measured by Steam"
p707 "wording: a streak tier from newer rules shows the plain day count" "$(val "$r" WORD_STREAK_NEWER)" "🔥 40 days"
adb shell wm size reset; adb shell wm density reset; sleep 3
# Core: +1 still works after the lab.
r=$(hook --es test_plus_one 1)
p707 "core: +1 still works" "$(val "$r" PLUS)" "ok"
check p707
echo "P7-07 device checks failed: $p707_fail"
crashes=$((crashes + p707_fail))
fi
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
if smoke_want "P7-02"; then
step "P7-02 proof: rituals, gentle nudges, minimum adventure (Hobbies Test only, debug page, read only)"
# The page reads the owner's titles, logs and settings READ ONLY and shows what the ritual rules WOULD do. Rituals made
# there live in memory only: nothing is saved, synced, scheduled or posted. Checks: off until one is made (D274 A), the
# car and bedtime refused, a nudge inside the window with the owner's own reason, quiet hours / bedtime / driving /
# "already nudged" hold it, notifications off = in-app card only, "Not today", the practice fortnight's limits, no
# notification posted, the owner's titles and logs untouched. Screenshots (=====PNG) are for the owner.
p702_fail=0
p702() { if [ "$2" = "$3" ]; then echo "P7-02 ok: $1"; else echo "P7-02 FAILED: $1 (got '$2', expected '$3')"; p702_fail=$((p702_fail + 1)); fi; }
rituals_route() { timeout 60 adb shell am start -W -n $ACT --es open_route settings/rituals > /dev/null; sleep "${1:-6}"; }
r=$(hook --es test_p702 "reset,load,get"); echo "$r" | grep -E "^(ALLOWED|RITUALS|IDEAS|DECISION|HOLD|ALARMS|POSTED|MOMENT_|SIM_)"
lib0=$(val "$r" LIB); hero0=$(val "$r" HERO); posted0=$(val "$r" POSTED)
p702 "the proof page is allowed in Hobbies Test" "$(val "$r" ALLOWED)" "true"
p702 "no ritual made: quiet, nothing armed (D274 A)" "$(val "$r" DECISION)/$(val "$r" HOLD)/$(val "$r" ALARMS)" "QUIET/NONE_MADE/0"
p702 "practice fortnight: at most one nudge a day, none at night, paused on day 10, calm words" "$(val "$r" SIM_MAX_PER_DAY)/$(val "$r" SIM_AT_NIGHT)/$(val "$r" SIM_PAUSED_DAY)/$(val "$r" SIM_WORDS_OK)" "1/0/10/true"
r=$(hook --es test_p702 "add:CAR:all:1140:1230"); p702 "the car can't have a ritual" "$([ "$(val "$r" REFUSED)" != none ] && echo refused || echo made)/$(val "$r" RITUALS)" "refused/none"
r=$(hook --es test_p702 "add:BEDTIME:all:1140:1230"); p702 "bedtime can't have a ritual" "$([ "$(val "$r" REFUSED)" != none ] && echo refused || echo made)/$(val "$r" RITUALS)" "refused/none"
r=$(hook --es test_p702 "add:QUICK:all:1230:1290"); p702 "a window in quiet hours is refused" "$([ "$(val "$r" REFUSED)" != none ] && echo refused || echo made)" "refused"
# Review A4/B4: the nudge checks run on the page's SAMPLE titles (no logs), so they always run (never skipped because the
# core set's +1 already logged a moment today). The owner's list is still read and must stay untouched (LIB below).
r=$(hook --es test_p702 "sample,add:QUICK:all:1140:1230,clock:19:05"); echo "$r" | grep -E "^(SAMPLE|RITUALS|KEYS_OK|DECISION|HOLD|TITLE|TEXT|WHY|ALARMS)="
p702 "sample titles, the ritual is made with a local rit_ key" "$(val "$r" SAMPLE)/$(val "$r" REFUSED)/$(val "$r" KEYS_OK)" "true/none/true"
p702 "19:05, inside the window: a nudge with the owner's own reason" "$(val "$r" DECISION)/$(val "$r" WHY)" "NUDGE/You chose: manga after dinner."
p702 "the plan lists the alarms the real build would set (7 days)" "$(val "$r" ALARMS)" "6"
adb shell wm size 720x1440; adb shell wm density 300; sleep 3
hook --es test_p702 "open:nosim" > /dev/null; rituals_route 8
adb exec-out screencap -p > smoke/p702-nudge.png; show_png p702-nudge
r=$(hook --es test_p702 "clock:18:30"); p702 "18:30, before the window: quiet" "$(val "$r" HOLD)" "BEFORE_WINDOW"
r=$(hook --es test_p702 "clock:21:30"); p702 "21:30: quiet hours" "$(val "$r" HOLD)" "QUIET_HOURS"
r=$(hook --es test_p702 "clock:19:05,drive:1"); p702 "driving: held, the window stays open" "$(val "$r" HOLD)" "DRIVING"
r=$(hook --es test_p702 "drive:0,notify:0"); p702 "notifications off: an in-app card only" "$(val "$r" DECISION)" "IN_APP"
rituals_route 8; r=$(hook --es test_p702 "get"); p702 "opening the page keeps the what-if switches" "$(val "$r" DECISION)" "IN_APP"
adb exec-out screencap -p > smoke/p702-inapp.png; show_png p702-inapp
r=$(hook --es test_p702 "notify:1,fire"); p702 "Send marks today first, then a second one is quiet" "$(val "$r" FIRED)/$(val "$r" NUDGED_TODAY)/$(val "$r" HOLD)" "NUDGE/true/ALREADY_NUDGED"
r=$(hook --es test_p702 "fire"); p702 "a duplicate alarm the same day does nothing" "$(val "$r" FIRED)" "ALREADY_NUDGED"
r=$(hook --es test_p702 "reset,sample,add:QUICK:all:1140:1230,clock:19:05,nottoday"); p702 "Not today: quiet for the rest of the day" "$(val "$r" HOLD)" "SKIPPED_TODAY"
# The full page, scrolled through, for the owner.
hook --es test_p702 "reset,sample,add:QUICK:all:1140:1230,clock:19:05,open:sim" > /dev/null; rituals_route 8
adb exec-out screencap -p > smoke/p702-page-0.png; show_png p702-page-0
for i in 1 2 3 4 5 6; do adb shell input swipe 360 1200 360 300 600; sleep 2; adb exec-out screencap -p > "smoke/p702-page-$i.png"; show_png "p702-page-$i"; done
adb shell wm size reset; adb shell wm density reset; sleep 3
r=$(hook --es test_p702 "reset,load,get")
p702 "nothing was posted (C09: the proof never notifies)" "$(val "$r" POSTED)" "$posted0"
p702 "the owner's titles and logs are untouched (read only)" "$(val "$r" LIB)" "$lib0"
p702 "the hero is untouched" "$(val "$r" HERO)" "$hero0"
p702 "cleaned up for later sections" "$(val "$r" RITUALS)/$(val "$r" DECISION)/$(val "$r" SAMPLE)" "none/QUIET/false"
check p702
echo "P7-02 device checks failed: $p702_fail"
crashes=$((crashes + p702_fail))
fi
if smoke_want "P4-SAFE"; then
step "P4 safety closeout (ChatGPT Phase 4 audit items 2-6), Hobbies Test only"
# (3) A restore on a phone without number floors (a fresh install) sets them at once past every title/session number the
#     restored hero was already paid for. (5) Private prayer marks change nothing in the public channels (online-profile
#     sync rows, status row, widget data, queued AI jobs); the NEGATIVE CONTROL plants a private-looking needle in a public
#     setting and the same check must see it, then puts the setting back. Synthetic public sample place only.
psafe_fail=0
psafe() { if [ "$2" = "$3" ]; then echo "P4-SAFE ok: $1"; else echo "P4-SAFE FAILED: $1 (got '$2', expected '$3')"; psafe_fail=$((psafe_fail + 1)); fi; }
r=$(hook --es test_p406 claimfloors); echo "$r" | grep -E "^(FLOORS_CLEARED|CF_)"
psafe "fixture restore on a phone without floors (rewarded-then-deleted title and session)" "$(val "$r" FLOORS_CLEARED)/$(val "$r" CF_RESTORE)/$(val "$r" CF_SET_AT_RESTORE)" "true/Restored/true"
psafe "a new title and a new session get numbers above the rewarded ones; original save back" "$(val "$r" CF_NEW_ITEM_ABOVE)/$(val "$r" CF_NEW_LOG_ABOVE)/$(val "$r" CF_BACK)" "true/true/Restored"
r=$(hook --es test_p412b "reset,on"); psafe "the private box is on" "$(val "$r" BOX_ON)" "true"
r=$(hook --es test_p415 "setup,channels"); a_sync=$(val "$r" CHANNEL_SYNC); a_status=$(val "$r" CHANNEL_STATUS); a_widget=$(val "$r" CHANNEL_WIDGET); a_ai=$(val "$r" CHANNEL_AI)
psafe "before: no private needle in any public channel" "$(val "$r" CHANNEL_LEAKS)" "0"
r=$(hook --es test_p415 "mark:0:dhuhr,mark:0:asr,mark:1:isha,unmark:1:isha,channels"); echo "$r" | grep -E "^(MARK|UNMARK|CHANNEL_)"
psafe "prayer marks and an unmark: sync rows unchanged" "$(val "$r" CHANNEL_SYNC)" "$a_sync"
psafe "prayer marks and an unmark: status row unchanged" "$(val "$r" CHANNEL_STATUS)" "$a_status"
psafe "prayer marks and an unmark: widget data unchanged" "$(val "$r" CHANNEL_WIDGET)" "$a_widget"
psafe "prayer marks and an unmark: queued AI jobs unchanged" "$(val "$r" CHANNEL_AI)" "$a_ai"
psafe "after: no private needle in any public channel" "$(val "$r" CHANNEL_LEAKS)/$(val "$r" PRIVATE_XP)" "0/16"
r=$(hook --es test_p415 "plant,channels")
psafe "negative control: a planted needle IS seen (sync, status, widget changed; leaks found)" "$([ "$(val "$r" CHANNEL_SYNC)" != "$a_sync" ] && [ "$(val "$r" CHANNEL_STATUS)" != "$a_status" ] && [ "$(val "$r" CHANNEL_WIDGET)" != "$a_widget" ] && echo seen || echo missed)/$([ "$(val "$r" CHANNEL_LEAKS)" -ge 3 ] 2>/dev/null && echo leaks || echo none)" "seen/leaks"
r=$(hook --es test_p415 "unplant,channels")
psafe "the control is undone: channels back as before" "$(val "$r" CHANNEL_SYNC)/$(val "$r" CHANNEL_STATUS)/$(val "$r" CHANNEL_WIDGET)/$(val "$r" CHANNEL_LEAKS)" "$a_sync/$a_status/$a_widget/0"
hook --es test_p415 delete > /dev/null
hook --es test_p412b reset > /dev/null
check psafe
echo "P4-SAFE device checks failed: $psafe_fail"
crashes=$((crashes + psafe_fail))
fi
if smoke_want "P7-09"; then
step "P7-09 save-free hardening (shortcut token, +1 path, gym battery), Hobbies Test only"
# S-2: the invisible shortcut screen only acts for this install's own shortcuts (a random token, never printed). A start
# without it, from inside the app or from adb (a real outside caller), adds nothing; the app's own shortcut still adds one.
# S-3: the boot receiver ignores a broadcast with another action (no crash). A made-up manga only; titles never printed.
p709_fail=0
p709() { if [ "$2" = "$3" ]; then echo "P7-09 ok: $1"; else echo "P7-09 FAILED: $1 (got '$2', expected '$3')"; p709_fail=$((p709_fail + 1)); fi; }
r=$(hook --es test_p709 "reset,add"); p709 "a made-up quick pick" "$(val "$r" ADD)" "ok"
r=$(hook --es test_p709 "own"); p709 "the app's own +1 shortcut still adds one" "$(val "$r" OWN_LOGS)" "1"
r=$(hook --es test_p709 "foreign"); p709 "a shortcut start without the token adds nothing" "$(val "$r" FOREIGN_LOGS)" "0"
before=$(val "$(hook --es test_p709 count)" LOGS)
a=$(timeout 20 adb shell am start -n $PKG/com.hobbies.tracker.system.QuickActionActivity -a com.hobbies.tracker.QUICK_PLUS --es moment QUICK 2>&1); sleep 5
p709 "the outside start really reached the shortcut screen" "$(echo "$a" | grep -ciE 'Error|does not exist|not found')" "0"
r=$(hook --es test_p709 count); p709 "an outside caller (adb) gets no +1" "$(val "$r" LOGS)" "$before"
timeout 20 adb shell am broadcast -n $PKG/com.hobbies.tracker.system.BootReceiver -a com.hobbies.tracker.test.NOT_A_BOOT > /dev/null 2>&1; sleep 2
# Home with the new +1 buttons (48 dp, TalkBack labels) renders.
timeout 60 adb shell am start -W -n $ACT > /dev/null; sleep 5
hook --es test_p709 reset > /dev/null
check p709
echo "P7-09 device checks failed: $p709_fail"
crashes=$((crashes + p709_fail))
fi
if smoke_want "P6-11"; then
step "P6-11 endgame ranks display (D269 A, looks only, save-free), Hobbies Test only"
# Ranks follow the saved hero's level (30/40/50/65/80, never below the highest level reached); the Settings switch is
# off by default and stays on this phone; showing ranks never changes the saved hero, claims or gold. The badge is
# checked on the real Hero screen through a memory-only preview level (the test hero is far below level 30).
p611_fail=0
p611() { if [ "$2" = "$3" ]; then echo "P6-11 ok: $1"; else echo "P6-11 FAILED: $1 (got '$2', expected '$3')"; p611_fail=$((p611_fail + 1)); fi; }
r=$(hook --es test_p611 get)
if [ "$(val "$r" RANK)" = "nohero" ]; then hook --es test_create_hero MONK | head -2; r=$(hook --es test_p611 get); fi
echo "$r" | grep -E "^(RANKS_ON|PREVIEW|LEVEL|PEAK|RANK|NEXT_LEVEL|BADGE_SHOWN)="
p611 "switch off by default, no badge" "$(val "$r" RANKS_ON)/$(val "$r" BADGE_SHOWN)" "false/none"
lvl=$(val "$r" LEVEL); want=0; for t in 30 40 50 65 80; do [ "${lvl:-0}" -ge $t ] && want=$((want + 1)); done
p611 "the real hero's rank matches its level" "$(val "$r" RANK)" "$want"
r=$(hook --es test_p611 "calc:29/0,calc:30/0,calc:49/50,calc:200/200")
p611 "level starts and the highest level reached" "$(echo "$r" | grep '^RANK_CALC=' | cut -d= -f2 | tr '\n' ' ')" "0 1 3 5 "
r=$(hook --es test_p611 "on,preview:52")
p611 "switch on with a preview level shows rank 3" "$(val "$r" RANKS_ON)/$(val "$r" BADGE_SHOWN)" "true/3"
p611 "ranks never change the saved hero, claims or gold" "$(val "$r" HERO_HASH)/$(val "$r" CLAIMS)/$(val "$r" GOLD)" "$(val "$r" HERO_HASH_BEFORE)/$(val "$r" CLAIMS_BEFORE)/$(val "$r" GOLD_BEFORE)"
timeout 60 adb shell am start -W -n $ACT --es open_route hero > /dev/null; sleep 6
dump_ui p611-hero > /dev/null
for i in 1 2 3; do
  grep -q 'rank 3 of 5' smoke/p611-hero-ui.xml && break
  swipe_down_once 600 edge; sleep 2; dump_ui p611-hero > /dev/null
done
p611 "Hero shows the rank badge" "$(grep -c 'rank 3 of 5' smoke/p611-hero-ui.xml | awk '{print ($1>0)?"yes":"no"}')" "yes"
adb exec-out screencap -p > smoke/p611-hero.png
r=$(hook --es test_p611 "off,preview:")
p611 "switch off again, preview cleared" "$(val "$r" RANKS_ON)/$(val "$r" PREVIEW)/$(val "$r" BADGE_SHOWN)" "false/none/none"
timeout 60 adb shell am start -W -n $ACT --es open_route hero > /dev/null; sleep 5
dump_ui p611-hero-off > /dev/null
# The dump must show the hero card's level line (the right part of the screen), then no rank text at all.
for i in 1 2 3; do grep -q 'text="[^"]*Level [0-9]' smoke/p611-hero-off-ui.xml && break; adb shell input swipe 300 400 300 1200 600; sleep 2; dump_ui p611-hero-off > /dev/null; done
p611 "with the switch off Hero shows the level line but no badge" "$(grep -c 'text="[^"]*Level [0-9]' smoke/p611-hero-off-ui.xml | awk '{print ($1>0)?"yes":"no"}')/$(grep -cE 'rank [0-9] of 5|Ascension' smoke/p611-hero-off-ui.xml)" "yes/0"
check p611
echo "P6-11 device checks failed: $p611_fail"
crashes=$((crashes + p611_fail))
fi
if smoke_want "P6-05p"; then
step "P6-05p village proof: the illustrated village map and the walking village (D258 = A) (D255/D256), Hobbies Test only"
# A Hobbies Test-only page (Settings > About > Village test), in memory only: nothing saved, paid, synced or sent.
# Checks: the map (default view, D258 = A) is built from existing painted art (east gate = P4-10 lab picture), it draws while
# on screen and stops off screen, a tap on a place selects it and the camera zooms in, a tap on the sky clears it,
# locked places show no name, every entity is a row in "Who is here" and the search finds one, the walking strip still
# works (walk, camera, 500 spirits culled), Motion Off and calm hours (Reduced) give a still frame, +1 still works.
# Frame times are printed (info). Recordings go into the log as base64 ("=====MP4 <name>" ... "=====END").
p605p_fail=0
p605p() { if [ "$2" = "$3" ]; then echo "P6-05p ok: $1"; else echo "P6-05p FAILED: $1 (got '$2', expected '$3')"; p605p_fail=$((p605p_fail + 1)); fi; }
village_route() { timeout 60 adb shell am start -W -n $ACT --es open_route settings/village > /dev/null; sleep "${1:-6}"; }
for k in animator_duration_scale transition_animation_scale window_animation_scale; do adb shell settings put global $k 1; done
hook --es test_ui set: > /dev/null
# Restart so the app reads the animation setting switched on above (it reads it at start).
adb shell am force-stop $PKG
village_route 8
# The page state lives in the app process: set it after the restart (review), then let it rebuild.
# motion=FULL: the emulator runs at any hour, and quiet hours (21:00-04:00) rightly give a still frame (checked below).
hook --es test_p605p set:mode=MAP,crowd=0,sky=dusk,weather=CLEAR,tour=0,companions=1,gate=1,tier=5,style=CINEMATIC,motion=FULL > /dev/null
hook --es test_p605p select:none > /dev/null; sleep 5
r=$(hook --es test_p605p get); echo "$r" | grep -E "^(MODE|SHOWN|ERROR|BUILDS|GATE_PAINTED|HERO_PAINTED)="
p605p "the Hobbies Test may show the village" "$(val "$r" ALLOWED)" "true"
p605p "the map is the default view" "$(val "$r" MODE)" "MAP"
p605p "the map is built without an error" "$(val "$r" ERROR)" "none"
p605p "the map picture is on screen" "$([ "$(val "$r" SHOWN)" != none ] && echo yes || echo no)" "yes"
p605p "the map hero is the painted monk" "$(val "$r" HERO_PAINTED)" "true"
a=$(val "$r" FRAMES); t1=$(val "$r" LOOP_TICKS); sleep 3; r=$(hook --es test_p605p get); b=$(val "$r" FRAMES); t2=$(val "$r" LOOP_TICKS)
p605p "the map draws frames while on screen" "$([ "$b" -gt $(( a + 20 )) ] && echo yes || echo "$a -> $b")" "yes"
p605p "the frame loop runs while on screen" "$([ "$t2" -gt $(( t1 + 20 )) ] && echo yes || echo "$t1 -> $t2")" "yes"
p605p "hero, 2 companions and 6 places are rows in Who is here" "$(val "$r" ENTITIES)/$(val "$r" LISTED)/$(val "$r" ALL_REACHABLE)" "9/9/true"
# A tap on a place selects it and the camera zooms in; a tap on the sky clears it.
r=$(hook --es test_p605p tap:0.5,0.61); p605p "a tap on your home selects it" "$(val "$r" TAP_HIT)/$(val "$r" SELECTED_ROW)" "bld:home/Your home"
sleep 3; r=$(hook --es test_p605p get)
p605p "the camera zoomed in on it (zoom $(val "$r" MAP_ZOOM))" "$(awk -v z="$(val "$r" MAP_ZOOM)" 'BEGIN{print (z >= 1.18) ? "yes" : "no"}')" "yes"
r=$(hook --es test_p605p tap:0.5,0.04); p605p "a tap on the sky clears the selection" "$(val "$r" TAP_HIT)/$(val "$r" SELECTED)" "none/none"
sleep 3; r=$(hook --es test_p605p get)
p605p "the camera returns to the whole map (zoom $(val "$r" MAP_ZOOM))" "$(awk -v z="$(val "$r" MAP_ZOOM)" 'BEGIN{print (z < 1.03) ? "yes" : "no"}')" "yes"
# The spoiler wall: locked places have no name anywhere; opening the gate shows its name and the lab picture.
r=$(hook --es test_p605p select:rgn:reading-hill); p605p "a locked region's row shows no name" "$(val "$r" SELECTED_ROW)" "Locked place"
p605p "the locked shrine path's row shows no name" "$(val "$r" GATE_ROW)" "Locked place"
hook --es test_p605p set:gate=0 > /dev/null; sleep 4; r=$(hook --es test_p605p get)
p605p "the open shrine path shows its name, built without an error" "$(val "$r" GATE_ROW)/$(val "$r" ERROR)" "Shrine path/none"
p605p "the open shrine path uses the lab region picture" "$(val "$r" GATE_PAINTED)" "true"
hook --es test_p605p set:gate=1 > /dev/null; hook --es test_p605p select:none > /dev/null
# The search in Who is here finds one spirit among 500 (the list is the real way in, not a copy of itself).
hook --es test_p605p set:crowd=500,query=Lantern_spirit_500 > /dev/null; sleep 3; r=$(hook --es test_p605p get)
p605p "500 spirits on the map: all 509 entities are rows" "$(val "$r" ENTITIES)/$(val "$r" LISTED)/$(val "$r" ALL_REACHABLE)" "509/509/true"
p605p "the search finds exactly that spirit" "$(val "$r" FILTERED)" "Lantern spirit 500"
hook --es test_p605p set:query=,crowd=100 > /dev/null
# Every sky and weather builds and draws on the map.
for sk in dawn day night dusk; do
  hook --es test_p605p set:sky=$sk > /dev/null; sleep 3; r=$(hook --es test_p605p get)
  p605p "map sky $sk is built and drawn" "$(val "$r" SKY)/$(val "$r" ERROR)/$([ "$(val "$r" SHOWN)" != none ] && echo shown)" "$sk/none/shown"
done
for w in PETALS MIST RAIN CLEAR; do
  hook --es test_p605p set:weather=$w > /dev/null; sleep 1; r=$(hook --es test_p605p get)
  p605p "map weather $w draws" "$(val "$r" WEATHER)/$(val "$r" ERROR)" "$w/none"
done
# The walking strip (kept as the comparison view): tap to walk, the camera follows, 500 spirits culled.
hook --es test_p605p set:mode=STRIP,crowd=0 > /dev/null; sleep 5
r=$(hook --es test_p605p get); p605p "the strip is built and on screen" "$(val "$r" MODE)/$(val "$r" ERROR)/$([ "$(val "$r" SHOWN)" != none ] && echo shown)" "STRIP/none/shown"
p605p "the strip gate uses the lab picture; the hero the painted monk" "$(val "$r" GATE_PAINTED)/$(val "$r" HERO_PAINTED)" "true/true"
r=$(hook --es test_p605p walk:1700); p605p "a tap sets where the hero walks" "$(val "$r" TARGET)" "1700.0"
r=$(hook --es test_p605p probe); p605p "the hero is walking 1.5 s later (moved $(val "$r" MOVED_BY))" "$(awk -v m="$(val "$r" MOVED_BY)" 'BEGIN{print (m + 0 > 50) ? "yes" : "no"}')" "yes"
sleep 9; r=$(hook --es test_p605p get)
p605p "the hero arrives exactly" "$(val "$r" HERO_X)/$(val "$r" WALKING)" "1700.0/false"
p605p "the camera followed him (cam $(val "$r" CAM), expected 1340)" "$(awk -v c="$(val "$r" CAM)" 'BEGIN{print (c > 1330 && c <= 1340.01) ? "yes" : "no"}')" "yes"
hook --es test_p605p set:crowd=500,stats=reset > /dev/null; sleep 6
r=$(hook --es test_p605p get); echo "$r" | grep -E "^(ENTITIES|LISTED|DRAWN|CULLED|AVG_MS|P95_MS|MAX_MS|STAT_FRAMES)="
echo "P6-05p info: strip draw-call time with 500 spirits: avg $(val "$r" AVG_MS) ms, p95 $(val "$r" P95_MS) ms, worst $(val "$r" MAX_MS) ms over $(val "$r" STAT_FRAMES) frames"
p605p "strip: all 513 entities are rows in Who is here" "$(val "$r" ENTITIES)/$(val "$r" LISTED)/$(val "$r" ALL_REACHABLE)" "513/513/true"
p605p "strip: spirits outside the view are skipped (culled $(val "$r" CULLED), drawn $(val "$r" DRAWN))" "$([ "$(val "$r" CULLED)" -gt 150 ] && [ "$(val "$r" DRAWN)" -lt 400 ] && [ "$(val "$r" DRAWN)" -gt 1 ] && echo yes || echo no)" "yes"
p605p "strip: frames keep coming with 500 spirits" "$([ "$(val "$r" STAT_FRAMES)" -gt 30 ] && echo yes || echo "$(val "$r" STAT_FRAMES)")" "yes"
hook --es test_p605p set:mode=MAP,crowd=500,stats=reset > /dev/null; sleep 6
r=$(hook --es test_p605p get)
echo "P6-05p info: map draw-call time with 500 spirits: avg $(val "$r" AVG_MS) ms, p95 $(val "$r" P95_MS) ms, worst $(val "$r" MAX_MS) ms over $(val "$r" STAT_FRAMES) frames"
# Real frame timing from Android (info only; the numbers above are the draw-call record time).
adb shell dumpsys gfxinfo $PKG reset > /dev/null; sleep 5
adb shell dumpsys gfxinfo $PKG | grep -E "Total frames rendered|Janky frames|50th percentile|90th percentile|99th percentile" | sed 's/^/P6-05p info: gfxinfo (map, 500 spirits) /'
hook --es test_p605p set:crowd=100 > /dev/null
# Demo recordings of the map (bigger, sharper screen; reset afterwards): visit home, the locked gate, the lantern house.
adb shell wm size 720x1440; adb shell wm density 300; sleep 3
for combo in dusk:PETALS night:CLEAR day:CLEAR; do
  sk=${combo%%:*}; w=${combo#*:}; name="p605p-map-$sk-$(echo "$w" | tr 'A-Z' 'a-z')"
  hook --es test_p605p set:mode=MAP,sky=$sk,weather=$w,style=CINEMATIC,crowd=14 > /dev/null
  hook --es test_p605p select:none > /dev/null
  village_route 6
  adb shell screenrecord --time-limit 15 --bit-rate 3000000 /sdcard/p605p.mp4 > /dev/null 2>&1 &
  rec=$!
  sleep 2; hook --es test_p605p select:bld:home > /dev/null
  sleep 4; hook --es test_p605p select:rgn:east-gate > /dev/null
  sleep 4; hook --es test_p605p select:bld:neighbour-east > /dev/null
  sleep 3; hook --es test_p605p select:none > /dev/null
  wait $rec
  if adb pull /sdcard/p605p.mp4 "smoke/$name.mp4" > /dev/null 2>&1; then
    echo "=====MP4 $name"; base64 -w 4000 "smoke/$name.mp4"; echo "=====END $name"
  else echo "P6-05p info: no recording for $combo"; fi
done
adb shell wm size reset; adb shell wm density reset; sleep 3
hook --es test_p605p set:sky=dusk,weather=CLEAR,style=CINEMATIC,crowd=100 > /dev/null
village_route 5
check p605p-looks
# Motion Off: one still frame; a tap selects at once (still reachable, no animation). The app's own level from here.
hook --es test_p605p set:motion=auto > /dev/null
hook --es test_ui set:motion=OFF > /dev/null
village_route 6
r=$(hook --es test_p605p select:bld:home); p605p "Motion Off: the map is a still frame" "$(val "$r" STILL)" "true"
p605p "Motion Off: a selection zooms at once" "$(awk -v z="$(val "$r" MAP_ZOOM)" 'BEGIN{print (z >= 1.18) ? "yes" : "no"}')" "yes"
a=$(val "$(hook --es test_p605p get)" FRAMES); sleep 4; b=$(val "$(hook --es test_p605p get)" FRAMES)
p605p "Motion Off: no new frames beyond a redraw or two" "$([ "$b" -le $(( a + 3 )) ] && echo yes || echo "$a -> $b")" "yes"
# Calm hours, car and bedtime give Reduced motion: also a still frame (review).
hook --es test_ui set:motion=REDUCED > /dev/null
village_route 6
r=$(hook --es test_p605p get); p605p "Reduced motion (calm hours): a still frame" "$(val "$r" STILL)" "true"
hook --es test_ui set: > /dev/null
hook --es test_p605p select:none > /dev/null
# Quiet hours (21:00-04:00 device time) are calm hours too: the app's level gives a still frame then (info only).
r=$(hook --es test_p605p get); echo "P6-05p info: device hour $(adb shell date +%H | tr -d '\r'), app motion level gives STILL=$(val "$r" STILL)"
hook --es test_p605p set:motion=FULL > /dev/null
# Off screen: another screen open, no frames and no loop ticks (the frame loop stops with the page).
village_route 5
timeout 60 adb shell am start -W -n $ACT --es open_route settings > /dev/null; sleep 4
r=$(hook --es test_p605p get); a=$(val "$r" FRAMES); t1=$(val "$r" LOOP_TICKS); sleep 3
r=$(hook --es test_p605p get); b=$(val "$r" FRAMES); t2=$(val "$r" LOOP_TICKS)
p605p "off screen: no village frames" "$([ "$b" -le $(( a + 1 )) ] && echo yes || echo "$a -> $b")" "yes"
p605p "off screen: the frame loop is stopped" "$([ "$t2" -le $(( t1 + 1 )) ] && echo yes || echo "$t1 -> $t2")" "yes"
r=$(hook --es test_plus_one 1)
p605p "core: +1 after the village" "$(val "$r" PLUS)" "ok"
hook --es test_p605p set:motion=auto > /dev/null
for k in animator_duration_scale transition_animation_scale window_animation_scale; do adb shell settings put global $k 0; done
# End on another screen, not on the village (review).
timeout 60 adb shell am start -W -n $ACT --es open_route settings > /dev/null; sleep 3
check p605p
echo "P6-05p device checks failed: $p605p_fail"
crashes=$((crashes + p605p_fail))
fi
if smoke_want "P6-05"; then
step "P6-05 living world: the village from the save (map + walking village, D258 A), locked places, restore, calm frames, Home preview (Hobbies Test only, G06/G22 open)"
# Route `world` (Hero > Visit your village). The village is derived from the save (read only) and the static catalog;
# made-up facts (set:ach=...) live in memory only. Checks: built from the save (home = the save's worn home), locked
# places nameless with no entry, places open only from achievements / bosses / story (D260 A), every entity is a row
# (500 synthetic spirits, culled), tap and walk, the same world after a backup + restore round trip (derived, nothing
# stored), Motion Off and Reduced give a still frame, the loop stops off screen, the Home preview (off by default), +1.
p605_fail=0
p605() { if [ "$2" = "$3" ]; then echo "P6-05 ok: $1"; else echo "P6-05 FAILED: $1 (got '$2', expected '$3')"; p605_fail=$((p605_fail + 1)); fi; }
world_route() { timeout 60 adb shell am start -W -n $ACT --es open_route world > /dev/null; sleep "${1:-6}"; }
for k in animator_duration_scale transition_animation_scale window_animation_scale; do adb shell settings put global $k 1; done
hook --es test_ui set: > /dev/null
adb shell am force-stop $PKG
world_route 8
# Read before anything is set: a fresh Hobbies Test has the Home preview off (D257).
r=$(hook --es test_p605 get); p605 "the Home preview is off by default" "$(val "$r" PREVIEW)" "false"
hook --es test_p605 set:mode=MAP,crowd=0,motion=FULL,sky=dusk,facts=save,query= > /dev/null; sleep 5
r=$(hook --es test_p605 get); echo "$r" | grep -E "^(LIVE|MODE|SHOWN|ERROR|CATALOG_ERROR|FACTS|HOME_TIER|SAVE_HOME|KILLS|OPEN|CREW|MANIFEST)="
p605 "the Hobbies Test shows the village" "$(val "$r" LIVE)" "true"
p605 "the map opens first, built without an error" "$(val "$r" MODE)/$(val "$r" ERROR)/$(val "$r" CATALOG_ERROR)" "MAP/none/none"
p605 "the map is on screen" "$([ "$(val "$r" SHOWN)" != none ] && echo yes || echo no)" "yes"
p605 "the village home is the save's home (B27-T04)" "$(val "$r" FACTS)/$(val "$r" HOME_TIER)" "save/$(val "$r" SAVE_HOME)"
p605 "your home is always open" "$(val "$r" OPEN | tr '|' '\n' | grep -c '^bld:home$')" "1"
p605 "locked places: no name, no entry" "$(val "$r" LOCKED_NAMED)/$(val "$r" LOCKED_ENTRY)" "0/0"
p605 "every entity is a row" "$(val "$r" ALL_REACHABLE)" "true"
a=$(val "$r" FRAMES); t1=$(val "$r" LOOP_TICKS); sleep 3; r=$(hook --es test_p605 get); b=$(val "$r" FRAMES); t2=$(val "$r" LOOP_TICKS)
p605 "the map draws while on screen" "$([ "$b" -gt $(( a + 20 )) ] && echo yes || echo "$a -> $b")" "yes"
p605 "the frame loop runs while on screen" "$([ "$t2" -gt $(( t1 + 20 )) ] && echo yes || echo "$t1 -> $t2")" "yes"
# D260 A: places open only from real achievements, bosses and story (made-up facts, in memory).
r=$(hook --es test_p605 set:ach=,kills=0,story=0,tier=2)
p605 "nothing earned: only the home is open, 6 silhouettes" "$(val "$r" OPEN)/$(val "$r" LOCKED)/$(val "$r" LOCKED_NAMED)" "bld:home/6/0"
p605 "an old home tier is the village home" "$(val "$r" HOME_TIER)" "2"
r=$(hook --es test_p605 set:ach=first+finish1); p605 "first log + first finish: lanterns and the library" "$(val "$r" OPEN)" "bld:home|bld:library|dec:lantern-1|dec:lantern-2"
r=$(hook --es test_p605 set:kills=1); p605 "a beaten boss opens the treasure vault" "$(val "$r" OPEN | tr '|' '\n' | grep -c '^bld:vault$')" "1"
r=$(hook --es test_p605 set:story=1); p605 "a validated story chapter opens the shrine path" "$(val "$r" OPEN | tr '|' '\n' | grep -c '^rgn:shrine-path$')" "1"
p605 "still no locked name or entry" "$(val "$r" LOCKED_NAMED)/$(val "$r" LOCKED_ENTRY)" "0/0"
sleep 4
# A tap on the home selects it and the camera pushes in; a locked place's row says only "Locked place".
r=$(hook --es test_p605 tap:0.5,0.61); p605 "a tap on your home selects it" "$(val "$r" TAP_HIT)/$(val "$r" SELECTED_ROW)" "bld:home/Your home"
sleep 3; r=$(hook --es test_p605 get)
p605 "the camera zoomed in (zoom $(val "$r" MAP_ZOOM))" "$(awk -v z="$(val "$r" MAP_ZOOM)" 'BEGIN{print (z >= 1.18) ? "yes" : "no"}')" "yes"
r=$(hook --es test_p605 select:bld:observatory); p605 "a locked building's row shows no name" "$(val "$r" SELECTED_ROW)" "Locked place"
hook --es test_p605 select:none > /dev/null
# 500 synthetic spirits: every entity a row, the search finds one.
r=$(hook --es test_p605 set:crowd=500,query=Lantern_spirit_500); sleep 3; r=$(hook --es test_p605 get)
p605 "500 spirits: every entity is a row" "$(val "$r" ALL_REACHABLE)/$([ "$(val "$r" LISTED)" = "$(val "$r" ENTITIES)" ] && echo same)" "true/same"
p605 "the search finds exactly that spirit" "$(val "$r" FILTERED)" "spirit:500"
# The walking village: tap to walk, the camera follows, spirits off screen are skipped.
hook --es test_p605 set:mode=STRIP,query=,stats=reset > /dev/null; sleep 6
r=$(hook --es test_p605 get); p605 "the walking village is built and on screen" "$(val "$r" MODE)/$(val "$r" ERROR)/$([ "$(val "$r" SHOWN)" != none ] && echo shown)" "STRIP/none/shown"
p605 "strip: spirits outside the view are skipped (culled $(val "$r" CULLED), drawn $(val "$r" DRAWN))" "$([ "$(val "$r" CULLED)" -gt 150 ] && [ "$(val "$r" DRAWN)" -lt 400 ] && echo yes || echo no)" "yes"
echo "P6-05 info: strip draw-call time with 500 spirits: avg $(val "$r" AVG_MS) ms, p95 $(val "$r" P95_MS) ms, worst $(val "$r" MAX_MS) ms over $(val "$r" STAT_FRAMES) frames"
hook --es test_p605 set:crowd=0 > /dev/null
r=$(hook --es test_p605 walk:1700); p605 "a tap sets where the hero walks" "$(val "$r" TARGET)" "1700.0"
r=$(hook --es test_p605 probe); p605 "the hero is walking 1.5 s later (moved $(val "$r" MOVED_BY))" "$(awk -v m="$(val "$r" MOVED_BY)" 'BEGIN{print (m + 0 > 50) ? "yes" : "no"}')" "yes"
sleep 9; r=$(hook --es test_p605 get); p605 "the hero arrives exactly" "$(val "$r" HERO_X)/$(val "$r" WALKING)" "1700.0/false"
hook --es test_p605 set:mode=MAP > /dev/null
check p605-world
# AC4: restore rebuilds the identical world (derived from the save; nothing about the world is stored).
hook --es test_p605 set:facts=save > /dev/null; sleep 2
before=$(val "$(hook --es test_p605 get)" WORLD_IDS)
r=$(hook --es test_backup_now 1); p605 "a backup is made" "$(val "$r" BACKUP)" "ok"
newest=$(adb shell "run-as $PKG sh -c 'ls files/backups/'" | tr -d '\r' | grep '^hobbies-.*\.json$' | sort | tail -1)
adb shell "run-as $PKG sh -c 'cp files/backups/$newest files/p605.json'"
r=$(hook --es test_restore_file p605.json); p605 "the backup restores" "$(val "$r" RESTORE)" "Restored"
world_route 6
r=$(hook --es test_p605 get)
p605 "after restore: the same world (same places, same open/locked)" "$(val "$r" WORLD_IDS)" "$before"
p605 "after restore: the village home is still the save's home" "$(val "$r" HOME_TIER)" "$(val "$r" SAVE_HOME)"
# Calm: Motion Off and Reduced (calm hours, car, bedtime) give a still frame; a tap still acts at once.
hook --es test_p605 set:motion=auto > /dev/null
hook --es test_ui set:motion=OFF > /dev/null
world_route 6
r=$(hook --es test_p605 select:bld:home); p605 "Motion Off: a still frame, the selection zooms at once" "$(val "$r" STILL)/$(awk -v z="$(val "$r" MAP_ZOOM)" 'BEGIN{print (z >= 1.18) ? "zoomed" : "no"}')" "true/zoomed"
a=$(val "$(hook --es test_p605 get)" FRAMES); sleep 4; b=$(val "$(hook --es test_p605 get)" FRAMES)
p605 "Motion Off: no new frames beyond a redraw or two" "$([ "$b" -le $(( a + 3 )) ] && echo yes || echo "$a -> $b")" "yes"
hook --es test_ui set:motion=REDUCED > /dev/null
world_route 6
r=$(hook --es test_p605 get); p605 "Reduced motion (calm hours, car, bedtime): a still frame" "$(val "$r" STILL)" "true"
hook --es test_ui set: > /dev/null
hook --es test_p605 select:none > /dev/null; hook --es test_p605 set:motion=FULL > /dev/null
# Off screen: the loop stops with the page.
world_route 5
timeout 60 adb shell am start -W -n $ACT --es open_route settings > /dev/null; sleep 4
r=$(hook --es test_p605 get); a=$(val "$r" FRAMES); t1=$(val "$r" LOOP_TICKS); sleep 3
r=$(hook --es test_p605 get); b=$(val "$r" FRAMES); t2=$(val "$r" LOOP_TICKS)
p605 "off screen: no village frames and the loop is stopped" "$([ "$b" -le $(( a + 1 )) ] && [ "$t2" -le $(( t1 + 1 )) ] && echo yes || echo "$a -> $b, $t1 -> $t2")" "yes"
# The Home preview (off by default, checked above): switched on it shows one still picture on Home. A fresh start opens
# on the Home tab (`open_route home` is not a route); the counter starts again at 0 with the new process.
hook --es test_p605 set:preview=1 > /dev/null
adb shell am force-stop $PKG
timeout 60 adb shell am start -W -n $ACT > /dev/null; sleep 8
r=$(hook --es test_p605 get); p605 "switched on, Home shows the small village (built without an error)" "$([ "$(val "$r" PREVIEW_BUILDS)" -ge 1 ] && echo yes || echo "$(val "$r" PREVIEW_BUILDS)")/$(val "$r" PREVIEW)/$(val "$r" ERROR)" "yes/true/none"
check p605-home-preview
hook --es test_p605 set:preview=0,motion=auto > /dev/null
r=$(hook --es test_plus_one 1); p605 "core: +1 after the village" "$(val "$r" PLUS)" "ok"
for k in animator_duration_scale transition_animation_scale window_animation_scale; do adb shell settings put global $k 0; done
timeout 60 adb shell am start -W -n $ACT --es open_route settings > /dev/null; sleep 3
check p605
echo "P6-05 device checks failed: $p605_fail"
crashes=$((crashes + p605_fail))
fi
if smoke_want "P6-07p"; then
step "P6-07p sanctuary proof: sanctuary, memorial and expedition grounds on the village renderer, Hobbies Test only"
# A Hobbies Test-only page (Settings > About > Sanctuary test), synthetic companions in memory only: nothing saved, paid,
# synced or sent. Checks: each place is built (painted puppet pieces present) and draws while on screen, hundreds of
# companions are counted, placed by their lifecycle state (finished in the sanctuary, fallen in the memorial, revived
# back with the hero and still remembered), listed once each and searchable/filterable, the picture rotates and culls
# instead of drawing all of them, a stone tap opens its memorial panel, a tap walks the hero, Motion Off is a still
# frame, viewing every place leaves the hero save file byte-identical, +1 still works. Recordings for the VDES-07 taste
# card go into the log as base64 ("=====MP4 <name>" ... "=====END").
p607p_fail=0
p607p() { if [ "$2" = "$3" ]; then echo "P6-07p ok: $1"; else echo "P6-07p FAILED: $1 (got '$2', expected '$3')"; p607p_fail=$((p607p_fail + 1)); fi; }
sanctuary_route() { timeout 60 adb shell am start -W -n $ACT --es open_route settings/sanctuary > /dev/null; sleep "${1:-6}"; }
for k in animator_duration_scale transition_animation_scale window_animation_scale; do adb shell settings put global $k 1; done
hook --es test_ui set: > /dev/null
# p607p_built <view> <sky> <size>: waits (max ~30 s) until the last successful build is exactly that one; prints the answer.
p607p_built() { local r i; for i in $(seq 1 10); do r=$(hook --es test_p607p get); [ "$(val "$r" SHOWN_VIEW)/$(val "$r" BUILT_SKY)/$(val "$r" BUILT_SIZE)" = "$1/$2/$3" ] && break; sleep 1; done; echo "$r"; }
# Restart so the app reads the animation setting switched on above (the proof's settings live in memory, so set them after).
adb shell am force-stop $PKG
sanctuary_route 8
hook --es test_p607p set:view=SANCTUARY,sky=default,size=600,painted=1,tour=0,style=CINEMATIC,query=,family=all,state=all > /dev/null
# The hero file after start-up has settled: viewing every place below must leave it byte-identical.
sleep 4; sha0=$(val "$(hook --es test_p607p get)" SAVE_SHA)
r=$(p607p_built SANCTUARY dusk 600); echo "$r" | grep -E "^(SHOWN|ERROR|BUILDS|SIZE|IN_SANCTUARY|WITH_HERO|REMEMBERED|FALLEN|REVIVED|TRIPS|PAINTED_READY)="
p607p "the Hobbies Test may show the sanctuary" "$(val "$r" ALLOWED)" "true"
p607p "the sanctuary is built without an error" "$(val "$r" ERROR)/$(val "$r" SHOWN_VIEW)/$(val "$r" BUILT_SIZE)" "none/SANCTUARY/600"
p607p "the painted puppet pieces are loaded" "$(val "$r" PAINTED_READY)" "true"
p607p "600 synthetic companions" "$(val "$r" SIZE)" "600"
p607p "every lifecycle state is placed right (finished/fallen/revived/others)" "$(val "$r" STATES_OK)" "true"
p607p "every companion is one row in the list (reachable without the picture)" "$(val "$r" ROWS)/$(val "$r" ALL_LISTED)" "600/true"
p607p "most companions are not drawn at once (drawn $(val "$r" DRAWN), not in picture $(val "$r" CULLED))" "$([ "$(val "$r" DRAWN)" -ge 2 ] && [ "$(val "$r" DRAWN)" -le 40 ] && [ "$(val "$r" CULLED)" -ge 280 ] && echo yes || echo no)" "yes"
a=$(val "$r" FRAMES); sleep 3; b=$(val "$(hook --es test_p607p get)" FRAMES)
p607p "the sanctuary draws frames while on screen" "$([ "$b" -gt $(( a + 20 )) ] && echo yes || echo "$a -> $b")" "yes"
hook --es test_p607p set:stats=reset > /dev/null; sleep 5
r=$(hook --es test_p607p get)
echo "P6-07p info: sanctuary frame draw time with 600 companions: avg $(val "$r" AVG_MS) ms, p95 $(val "$r" P95_MS) ms, worst $(val "$r" MAX_MS) ms over $(val "$r" STAT_FRAMES) frames"
# Search and filters.
r=$(hook --es test_p607p set:family=MANGA,state=FINISHED); n1=$(val "$r" ROWS)
p607p "family + status filter narrows the list ($n1 rows)" "$([ "$n1" -gt 0 ] && [ "$n1" -lt 600 ] && echo yes || echo no)" "yes"
r=$(hook --es test_p607p set:family=all,state=all,query=title_17); p607p "search 'title 17' finds titles 17 and 170-179" "$(val "$r" ROWS)" "11"
hook --es test_p607p set:query= > /dev/null
# Tap to walk, the camera follows.
r=$(hook --es test_p607p walk:1500); p607p "a tap sets where the hero walks" "$(val "$r" TARGET)" "1500.0"
r=$(hook --es test_p607p probe); p607p "the hero is walking 1.5 s later (moved $(val "$r" MOVED_BY))" "$(awk -v m="$(val "$r" MOVED_BY)" 'BEGIN{print (m + 0 > 50) ? "yes" : "no"}')" "yes"
# The memorial: remembered falls (fallen + revived) are listed, a stone tap opens its panel.
hook --es test_p607p set:view=MEMORIAL > /dev/null; r=$(p607p_built MEMORIAL night 600)
p607p "the memorial is built" "$(val "$r" ERROR)/$(val "$r" SHOWN_VIEW)/$(val "$r" BUILT_SKY)" "none/MEMORIAL/night"
p607p "every remembered fall is a row" "$(val "$r" ROWS)/$(val "$r" ALL_LISTED)" "$(val "$r" REMEMBERED)/true"
r=$(hook --es test_p607p tap:262); p607p "a stone tap opens its memorial panel" "$([ "$(val "$r" SELECTED)" != none ] && echo "$(val "$r" PANEL)")" "3"
# The expedition grounds: read-only history, walkers drawn.
hook --es test_p607p set:view=GROUNDS > /dev/null; r=$(p607p_built GROUNDS day 600)
p607p "the expedition grounds are built" "$(val "$r" ERROR)/$(val "$r" SHOWN_VIEW)/$(val "$r" BUILT_SKY)" "none/GROUNDS/day"
p607p "every expedition is a history row" "$(val "$r" ROWS)/$(val "$r" ALL_LISTED)" "40/true"
# Every sky builds in every place.
for v in SANCTUARY MEMORIAL GROUNDS; do for sk in dawn day dusk night; do
  hook --es test_p607p set:view=$v,sky=$sk > /dev/null; r=$(p607p_built "$v" "$sk" 600)
  p607p "$v at $sk is built" "$(val "$r" ERROR)/$(val "$r" SHOWN_VIEW)/$(val "$r" BUILT_SKY)" "none/$v/$sk"
done; done
hook --es test_p607p set:sky=default,size=120 > /dev/null
# Demo recordings (bigger, sharper screen; reset afterwards).
adb shell wm size 720x1440; adb shell wm density 300; sleep 3
for combo in SANCTUARY:dusk:300 SANCTUARY:day:300 MEMORIAL:night:300 GROUNDS:day:120 GROUNDS:dusk:120; do
  v=${combo%%:*}; rest=${combo#*:}; sk=${rest%%:*}; n=${rest#*:}; name="p607p-$(echo "$v" | tr 'A-Z' 'a-z')-$sk"
  hook --es test_p607p set:view=$v,sky=$sk,size=$n,tour=0,style=CINEMATIC > /dev/null
  hook --es test_p607p walk:300 > /dev/null
  sanctuary_route 5
  for _ in $(seq 1 12); do [ "$(val "$(hook --es test_p607p get)" WALKING)" = false ] && break; sleep 2; done
  hook --es test_p607p set:tour=1 > /dev/null
  adb shell screenrecord --time-limit 16 --bit-rate 3000000 /sdcard/p607p.mp4 > /dev/null 2>&1
  hook --es test_p607p set:tour=0 > /dev/null
  if adb pull /sdcard/p607p.mp4 "smoke/$name.mp4" > /dev/null 2>&1; then
    echo "=====MP4 $name"; base64 -w 4000 "smoke/$name.mp4"; echo "=====END $name"
  else echo "P6-07p info: no recording for $combo"; fi
done
adb shell wm size reset; adb shell wm density reset; sleep 3
hook --es test_p607p set:view=SANCTUARY,sky=default,size=120 > /dev/null
check p607p-looks
# Motion Off: one still frame; a tap moves the hero at once.
hook --es test_ui set:motion=OFF > /dev/null
sanctuary_route 6
r=$(hook --es test_p607p walk:900); p607p "Motion Off: the picture is a still frame" "$(val "$r" STILL)" "true"
p607p "Motion Off: a tap moves the hero at once" "$(val "$r" HERO_X)/$(val "$r" WALKING)" "900.0/false"
a=$(val "$(hook --es test_p607p get)" FRAMES); sleep 4; b=$(val "$(hook --es test_p607p get)" FRAMES)
p607p "Motion Off: no new frames beyond a redraw or two" "$([ "$b" -le $(( a + 3 )) ] && echo yes || echo "$a -> $b")" "yes"
hook --es test_ui set: > /dev/null
# Off screen: another screen open, no frames.
sanctuary_route 5
timeout 60 adb shell am start -W -n $ACT --es open_route settings > /dev/null; sleep 4
a=$(val "$(hook --es test_p607p get)" FRAMES); sleep 3; b=$(val "$(hook --es test_p607p get)" FRAMES)
p607p "off screen: no sanctuary frames" "$([ "$b" -le $(( a + 1 )) ] && echo yes || echo "$a -> $b")" "yes"
# Viewing gave nothing: the hero save file is byte-identical after visiting every place.
p607p "the hero save is unchanged after visiting every place (no grant, no regrant)" "$(val "$(hook --es test_p607p get)" SAVE_SHA)" "$sha0"
sanctuary_route 4
r=$(hook --es test_plus_one 1)
p607p "core: +1 after the sanctuary" "$(val "$r" PLUS)" "ok"
for k in animator_duration_scale transition_animation_scale window_animation_scale; do adb shell settings put global $k 0; done
check p607p
echo "P6-07p device checks failed: $p607p_fail"
crashes=$((crashes + p607p_fail))
fi
if smoke_want "SIGNIN"; then
step "SIGNIN sign-in link check (D340): an unrequested sign-in link is refused and stores nothing, Hobbies Test only"
# Hobbies Test has no online profile, so this proves the device side only: a made-up link sent to the app's own login
# scheme (as any web page or app could) reaches the link handler, is refused at the first step (no request on this
# phone; Hobbies Test logs a fixed code, never a value), the app keeps running and the cloud store holds no session.
# The rules (no request, too old, already signed in, other email, restarted request, damaged link, incomplete server
# answer) are unit-tested (LoginLinkTest).
signin_fail=0
signin() { if [ "$2" = "$3" ]; then echo "SIGNIN ok: $1"; else echo "SIGNIN FAILED: $1 (got '$2', expected '$3')"; signin_fail=$((signin_fail + 1)); fi; }
# The cloud store: ABSENT (never written), CLEAN (written, no session keys), SESSION (has one) or READFAIL (unreadable).
signin_store() {
  adb shell "run-as $PKG sh -c 'f=files/datastore/cloud.preferences_pb; if [ ! -e \$f ]; then echo ABSENT; elif cat \$f > /dev/null 2>&1; then grep -q -a -E \"user_id|access|refresh\" \$f; rc=\$?; if [ \$rc = 0 ]; then echo SESSION; elif [ \$rc = 1 ]; then echo CLEAN; else echo READFAIL; fi; else echo READFAIL; fi'" 2>&1 | tr -d '\r' | tail -1
}
signin_refusals() { adb logcat -d -s HobbiesLink:I 2>/dev/null | grep -c 'refused NOT_REQUESTED'; }
timeout 60 adb shell am start -W -n $ACT > /dev/null; sleep 3
signin "the test app's files can be read (so the store check below is real)" "$(adb shell "run-as $PKG ls files > /dev/null 2>&1 && echo yes || echo no" | tr -d '\r')" "yes"
before_store=$(signin_store); echo "cloud store before: $before_store"
signin "the cloud store is readable before the link" "$(case "$before_store" in ABSENT|CLEAN) echo ok ;; *) echo "$before_store" ;; esac)" "ok"
before_refused=$(signin_refusals)
# An unsigned token that names an account: a handler that trusted the link's own token would save it; D340 never does.
fake_jwt="eyJhbGciOiJub25lIn0.eyJzdWIiOiIwMDAwMDAwMC0wMDAwLTAwMDAtMDAwMC0wMDAwMDAwMDAwMDEiLCJlbWFpbCI6InNvbWVvbmVAZXhhbXBsZS5jb20ifQ.x"
out=$(timeout 30 adb shell "am start -W -a android.intent.action.VIEW -d 'hobbies-test://login#access_token=$fake_jwt&refresh_token=made-up&expires_in=3600' $PKG" 2>&1 | tr -d '\r')
echo "$out" | head -3
signin "the link reached the app" "$(echo "$out" | grep -q 'Starting: Intent' && ! echo "$out" | grep -q -E 'Error|unable to resolve' && echo yes || echo no)" "yes"
sleep 5
signin "the link handler ran and refused it at the first step (no request on this phone)" "$(( $(signin_refusals) - before_refused ))" "1"
signin "the app is still running after the link" "$([ -n "$(timeout 15 adb shell pidof $PKG | tr -d '\r')" ] && echo yes || echo no)" "yes"
after_store=$(signin_store); echo "cloud store after: $after_store"
signin "no session was stored from the link (store absent or clean, and readable)" "$(case "$after_store" in ABSENT|CLEAN) echo ok ;; *) echo "$after_store" ;; esac)" "ok"
check signin
echo "SIGNIN device checks failed: $signin_fail"
crashes=$((crashes + signin_fail))
fi
if smoke_want "Screenshots"; then
step "Screenshots"
# Screenshots of the Backup & recovery screen and the restore preview, printed into the log (base64) for the report.
# B11: Backup & recovery is its own Settings page.
timeout 60 adb shell am start -W -n $ACT --es open_route settings/backup > /dev/null
sleep 6
scroll_to "Backup & recovery"
adb exec-out screencap -p > smoke/b02b-backup-screen.png
scroll_to "Backup history"
adb exec-out screencap -p > smoke/b02b-backup-history.png
dump_ui b02b-backup-history
tap_text "Restore" && sleep 3
adb exec-out screencap -p > smoke/b02b-restore-preview.png
dump_ui b02b-restore-preview
tap_text "Cancel"
sleep 2
check b02b-screens
for n in b02b-backup-screen b02b-backup-history b02b-restore-preview b03a-hero b03b-hero b04a-home b04b-sync-paused; do show_png $n; done
fi
echo "B02b device checks failed: $b02b_fail"
crashes=$((crashes + b02b_fail))

echo "--- errors the app wrote down ---"
adb shell "run-as $PKG sh -c 'cat files/last_crash.txt files/last_error.txt 2>/dev/null'" | head -60

echo "Crashes: $crashes"
exit $crashes
