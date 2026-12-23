#!/usr/bin/env bash
# CI speed-up (owner 2026-12-16, thread "Speed up the emulator checks"): run a Gradle compile in the background so it
# overlaps with work that doesn't need it (the script/database checks in build.yml, the emulator download and boot in
# smoke.yml). The later step waits for it and fails exactly as a foreground run would. Nothing is skipped: a failed or
# unfinished background run is simply redone in the foreground by the step that needs it, or stops the job.
#
#   ci-gradle-bg.sh start <name> <gradle tasks...>   start ./gradlew in the background (log: <name>.log)
#   ci-gradle-bg.sh wait <name> [strict]             wait for it; print its log tail and errors.
#                                                    strict: a failure stops here (exit 1); otherwise exit 0 and the
#                                                    caller's own Gradle run repeats the work and reports it.
set -uo pipefail
cmd=${1:?start|wait}; name=${2:?name}; shift 2
log="$name.log"; status="$name.exit"

case "$cmd" in
  start)
    chmod +x gradlew
    rm -f "$status"
    # setsid: the background build keeps running after this step ends (the runner cleans it up at the end of the job).
    # nice (D872): the compile now overlaps the older build's update test on the emulator; the emulator and its test
    # hooks get the CPU first, so the compile can't starve them into hook timeouts.
    setsid nice -n 10 bash -c 'l=$1; s=$2; shift 2; ./gradlew "$@" > "$l" 2>&1; echo $? > "$s"' _ "$log" "$status" "$@" < /dev/null > /dev/null 2>&1 &
    echo "Started in the background: ./gradlew $* (log: $log)"
    ;;
  wait)
    mode=${1:-}
    start=$(date +%s)
    # The jobs' own timeouts bound this too; 40 minutes is far above any normal compile.
    until [ -f "$status" ]; do
      if [ $(( $(date +%s) - start )) -gt 2400 ]; then echo "::error::The background Gradle run ($log) did not finish"; tail -50 "$log"; exit 1; fi
      sleep 3
    done
    code=$(cat "$status")
    echo "Background Gradle run finished with exit code $code (waited $(( $(date +%s) - start )) s)."
    tail -5 "$log"
    if [ "$code" != 0 ]; then
      echo "===== ERRORS ($log) ====="
      grep -E "^e: |error:|What went wrong|FAILED|Exception" -A3 "$log" | head -120
      [ "$mode" = strict ] && exit 1
      echo "The next Gradle run repeats this work in the foreground and reports the result."
    fi
    exit 0
    ;;
  *) echo "usage: $0 start|wait <name> ..."; exit 2 ;;
esac
