# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "P6-01b"; then
step "P6-01b: the queued story writer on the free mock route (D695-D699), Hobbies Test"
# D696: a beat's text job is in the queue before its ticket, sent only with an open ticket (its try counted first), stored
# through the validator; one mock send per delivered beat. D598: a restore that rewinds story.db and a new phone (queue
# file gone) ask the same keys and get the delivered texts back without a new send. Numbers only (no story text, no ids).
p601c_fail=0
p601c() { if [ "$2" = "$3" ]; then echo "P6-01b ok: $1"; else echo "P6-01b FAILED: $1 (got '$2', expected '$3')"; p601c_fail=$((p601c_fail + 1)); fi; }
p601c_settle() {
  settled=no; prev=""
  for _ in $(seq 1 24); do  # D1054: page beats need up to 24 passes
    r=$(hook --es test_p601a store:run)
    cur="$(val "$r" S_PLANNED):$(val "$r" S_PREPARED):$(val "$r" S_SRC):$(val "$r" S_OPEN):$(val "$r" P_READY):$(val "$r" P_SENDS)"
    if [ "$cur" = "$prev" ]; then settled=yes; break; fi; prev=$cur
  done
}
# The queue keys every request to this save's history, which starts with the hero (as in P5-PICB2): make one first
# (a hero that already exists is kept).
r=$(hook --es test_create_hero MONK); p601c "a hero exists (the queue's save history)" "$([ "$(val "$r" CREATE)" != "none" ] && [ -n "$(val "$r" CREATE)" ] && echo yes || echo no)" "yes"
r=$(hook --es test_p601a store:on:all)
p601c "the stored engine is on" "$(val "$r" S_ON):$(val "$r" S_ERROR)" "true:none"
r=$(hook --es test_p601a store:paid:on)
p601c "the queued writer is on (mock route), the save has its history" "$(val "$r" P_ON):$(val "$r" P_HISTORY)" "true:true"
p601c_settle
p601c "passes settle with the queued writer" "$settled:$(val "$r" P_ON):$(val "$r" S_VALID):$(val "$r" S_OPEN)" "yes:true:ok:0"
r=$(hook --es test_p601a store:orphan)
p601c "a new planned beat with an open request this phone never counted (as an older backup brings back)" "$(val "$r" ORPHAN):$(val "$r" S_VALID)" "true:ok"
r=$(hook --es test_p501 backup); p601c "backup made (the beat planned, no text yet)" "$(val "$r" BACKUP)" "ok"
r=$(hook --es test_p601a store:get)
src0=$(val "$r" S_SRC); ready0=$(val "$r" P_READY); sends0=$(val "$r" P_SENDS)
p601c_settle
src1=$(val "$r" S_SRC); ready1=$(val "$r" P_READY); sends1=$(val "$r" P_SENDS)
p601c "the stale request is closed (D597) and the beat is written through the queue: one send per delivered job, nothing open, valid" \
  "$([ "$src1" -gt "$src0" ] && echo yes || echo no):$([ "$((sends1 - sends0))" -ge 1 ] && echo yes || echo no):$((sends1 - sends0)):$(val "$r" S_OPEN):$(val "$r" S_VALID):$(val "$r" S_ERROR):$([ "$(val "$r" TRY_MAX)" -le 2 ] && echo yes || echo no):$(val "$r" P_ON)" \
  "yes:yes:$((ready1 - ready0)):0:ok:none:yes:true"
hook --es test_p501 touch > /dev/null
r=$(hook --es test_p501 restore); p601c "exact restore of the backup (story rewound)" "$(val "$r" RESTORE)" "Restored"
p601c_settle
p601c "after the restore the text comes back from the queue: same beats written, no new send, valid, writer still on" \
  "$(val "$r" S_SRC):$(val "$r" P_SENDS):$(val "$r" S_OPEN):$(val "$r" S_VALID):$(val "$r" P_ON)" "$src1:$sends1:0:ok:true"
r=$(hook --es test_p601a store:paid:forget)
hook --es test_p501 touch > /dev/null
r=$(hook --es test_p501 restore); p601c "restore again, now with the queue file gone (a new phone)" "$(val "$r" RESTORE)" "Restored"
p601c_settle
p601c "a new phone asks the same keys: same beats written, no new send, valid, the queue holds the job again" \
  "$(val "$r" S_SRC):$(val "$r" P_SENDS):$(val "$r" S_OPEN):$(val "$r" S_VALID):$(val "$r" S_ERROR):$(val "$r" P_ON):$([ "$(val "$r" P_JOBS)" -ge 1 ] && echo yes || echo no)" "$src1:$sends1:0:ok:none:true:yes"
r=$(hook --es test_p601a store:paid:off); p601c "the queued writer is off again" "$(val "$r" P_ON)" "false"
r=$(hook --es test_plus_one 1); p601c "core: +1 after the queued writer" "$(val "$r" PLUS)" "ok"
check p601c
echo "P6-01b device checks failed: $p601c_fail"
crashes=$((crashes + p601c_fail))
fi
