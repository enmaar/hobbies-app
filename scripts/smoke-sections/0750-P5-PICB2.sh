# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "P5-PICB2"; then
step "P5-PICB2 paid AI text wire (D660-D668): a card list and its second check through the phone's text queue and the free mock gateway, Hobbies Test only"
# Made-up titles only (PicB2Hooks); no title or list entry is printed. Proves on the device what the unit tests prove on
# the desk: asked once and paid once, a crash before the consumer's save or a lost queue file never buys again, a try
# without an answer is held and never sent again, and the queue file lives outside every backup.
pb2_fail=0
pb2() { if [ "$2" = "$3" ]; then echo "P5-PICB2 ok: $1"; else echo "P5-PICB2 FAILED: $1 (got '$2', expected '$3')"; pb2_fail=$((pb2_fail + 1)); fi; }
r=$(hook --es test_create_hero MONK); echo "$r" | head -1
r=$(hook --es test_picb2 "reset,plan,run")
pb2 "a planned list is asked once, delivered and saved by the consumer" "$(val "$r" ENABLED)/$(val "$r" PLAN)/$(val "$r" STATES)/$(val "$r" SENDS)/$(val "$r" SAVED)" "true/added/READY:t1/1/1"
pb2 "the saved list has entries, the queue keeps no text of a finished job" "$([ "$(val "$r" ENTRIES)" -ge 5 ] && echo yes || echo no)/$(val "$r" KEPT_BODIES)" "yes/0"
pb2 "the queue file is in the no-backup folder only" "$(val "$r" FILE)" "nobackup"
c1=$(val "$r" CENTS)
r=$(hook --es test_picb2 "plan,run,run")
pb2 "planning and running again: nothing is sent or booked again" "$(val "$r" PLAN)/$(val "$r" SENDS)/$(val "$r" CENTS)" "existing/1/$c1"
r=$(hook --es test_picb2 "check,run")
pb2 "the second check reads the delivered list" "$(val "$r" PLAN)/$(val "$r" STATES)/$(val "$r" SENDS)/$([ "$(val "$r" VERDICTS)" -ge 5 ] && echo yes || echo no)" "added/READY:t1+READY:t1/2/yes"
r=$(hook --es test_picb2 "redeliver,run")
pb2 "a list the consumer lost comes again for free" "$(val "$r" PLAN)/$(val "$r" SAVED)/$(val "$r" SENDS)" "existing/1/2"
r=$(hook --es test_picb2 "reset,plan,nosave,run")
pb2 "a crash before the consumer's save: the text waits in the queue" "$(val "$r" STATES)/$(val "$r" SAVED)/$(val "$r" SENDS)" "RECEIVED:t1/0/1"
r=$(hook --es test_picb2 "kill,run")
pb2 "after a restart it is offered again and saved, never bought again" "$(val "$r" STATES)/$(val "$r" SAVED)/$(val "$r" SENDS)/$(val "$r" ASKED)" "READY:t1/1/1/0"
r=$(hook --es test_picb2 "lose,plan,run")
pb2 "a lost queue file: the same request gets the journal's answer for free" "$(val "$r" PLAN)/$(val "$r" STATES)/$(val "$r" SAVED)/$(val "$r" SENDS)" "added/READY:t1/1/1"
r=$(hook --es test_picb2 "reset,plan,script:timeout,run")
pb2 "no answer: the try is held" "$(val "$r" STATES)/$(val "$r" SENDS)" "NEEDS_REVIEW:t1/1"
h1=$(val "$r" CENTS)
r=$(hook --es test_picb2 "run,kill,run")
pb2 "a held try is asked again and never sent again" "$(val "$r" STATES)/$(val "$r" SENDS)/$(val "$r" CENTS)" "NEEDS_REVIEW:t1/1/$h1"
r=$(hook --es test_picb2 "reset,plan,script:bad_output,run,run")
pb2 "a billed failure uses the second try, which delivers" "$(val "$r" STATES)/$(val "$r" SENDS)/$(val "$r" SAVED)" "READY:t2/2/1"
r=$(hook --es test_picb2 "done")
check p5-picb2
echo "P5-PICB2 device checks failed: $pb2_fail"
crashes=$((crashes + pb2_fail))
fi
