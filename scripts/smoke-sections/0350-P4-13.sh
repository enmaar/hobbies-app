# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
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
# P5-15 (D437): in a full-run shard, earlier sections leave their own mock jobs (hero creator, wardrobe looks). Deliver
# them first (the hook counts only this section's lab.* jobs and pictures, and the sends below are counted from here),
# then put the month's cap back, so they never run in the middle of these checks.
r=$(hook --es test_p413 get); p413cap=$(val "$r" CEILING)
r=$(hook --es test_p413 "ceiling:2000,run,run,run,ceiling:${p413cap:-2000}"); echo "$r" | grep -E "^(OTHER_JOBS|OTHER_WAITING|OTHER_WAITING_STATES|JOBS|SENDS|CEILING)="
p413 "no other section's job is left to send before these checks" "$(val "$r" OTHER_WAITING)" "0"
r=$(hook --es test_p413 plan_private); echo "$r" | grep -E "^(PRIVATE|PRIVATE_WRITTEN|HISTORY_SET|LIB_DB_VERSION)="
p413s0=$(val "$r" SENDS); p413s0=${p413s0:-0}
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
p413 "asking again sends nothing" "$(val "$r" SENDS)/$(val "$r" STATE_READY)" "$((p413s0 + 3))/3"
r=$(hook --es test_p413 "plan:hero:2,script:bad_output,run")
p413 "a damaged picture: billed, retried once under its own key" "$(val "$r" RUN_RETRY)/$(val "$r" STATE_RETRYABLE_FAILURE)" "1/1"
r=$(hook --es test_p413 run)
p413 "the second try delivers" "$(val "$r" RUN_READY)/$(val "$r" SENDS)" "1/$((p413s0 + 5))"
# External review F08: the exact booking of both tries (mock route: 4 cents billed per picture, worst case 5).
r=$(hook --es test_p413 cost:lab.p4-13.hero-2); echo "$r" | grep -E "^COST_"
p413 "the damaged try booked exactly 4 cents (billed, nothing held)" "$(val "$r" COST_T1)" "4/0/failed_charged"
p413 "the second try booked exactly 4 cents for its picture" "$(val "$r" COST_T2)" "4/0/settled"
r=$(hook --es test_p413 "plan:boss:2,offline:on,run")
p413 "gateway unreachable: the job stays asked (recorded before sending)" "$(val "$r" RUN_UNREACHABLE)/$(val "$r" STATE_DISPATCHED)" "true/1"
adb shell am force-stop $PKG; sleep 2
timeout 60 adb shell am start -W -n $ACT > /dev/null; sleep 8
r=$(hook --es test_p413 "offline:off,run")
p413 "after the app was killed: asked again, delivered once" "$(val "$r" RUN_READY)/$(val "$r" SENDS)" "1/$((p413s0 + 6))"
r=$(hook --es test_p413 "ceiling:100,plan:companion:2,run")
p413 "a full month: the job waits, nothing sent" "$(val "$r" RUN_DEFERRED)/$(val "$r" STATE_DEFERRED_BUDGET)/$(val "$r" SENDS)" "1/1/$((p413s0 + 6))"
r=$(hook --es test_p413 "ceiling:1000,run")
p413 "budget back: the waiting job is delivered" "$(val "$r" RUN_READY)/$(val "$r" STATE_DEFERRED_BUDGET)" "1/0"
r=$(hook --es test_p413 "plan:hero:3,script:timeout,run,run")
p413 "no answer: held, asked again without resending" "$(val "$r" STATE_NEEDS_REVIEW)/$(val "$r" SENDS)" "1/$((p413s0 + 8))"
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
