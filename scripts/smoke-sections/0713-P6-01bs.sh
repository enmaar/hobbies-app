# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "P6-01bs"; then
step "P6-01b safety: the story writer's try limit outside every backup (D596) and orphan requests closed (D597), Hobbies Test"
# D596: every writer request is counted first in this phone's try list (no-backup storage); a restore rewinds story.db's
# tickets but never that list, and no beat is ever asked more than twice. D597: an OPEN request no job answers (as a
# restore of an older backup brings back) is closed as CANCELLED by the next reconcile, kept, never sent again blindly.
# Free mock writer only. Numbers only (no titles, no story text, no ids).
p601b_fail=0
p601b() { if [ "$2" = "$3" ]; then echo "P6-01bs ok: $1"; else echo "P6-01bs FAILED: $1 (got '$2', expected '$3')"; p601b_fail=$((p601b_fail + 1)); fi; }
r=$(hook --es test_p601a store:on:all)
p601b "the stored engine is on" "$(val "$r" S_ON):$(val "$r" S_ERROR)" "true:none"
settled=no; prev=""
for _ in $(seq 1 24); do  # D1054: page beats need up to 24 passes
  r=$(hook --es test_p601a store:run)
  cur="$(val "$r" S_PLANNED):$(val "$r" S_PREPARED):$(val "$r" S_READ):$(val "$r" S_TICKETS)"
  if [ "$cur" = "$prev" ]; then settled=yes; break; fi; prev=$cur
done
p601b "stored passes settle" "$settled" "yes"
tickets0=$(val "$r" S_TICKETS); lines0=$(val "$r" TRY_LINES); cancelled0=$(val "$r" S_CANCELLED)
p601b "every request is in the try list, at most two per beat, valid, nothing open" \
  "$([ "$lines0" -ge "$tickets0" ] && echo yes || echo no):$([ "$(val "$r" TRY_MAX)" -le 2 ] && echo yes || echo no):$(val "$r" S_VALID):$(val "$r" S_OPEN)" "yes:yes:ok:0"
r=$(hook --es test_p501 backup); p601b "backup made" "$(val "$r" BACKUP)" "ok"
r=$(hook --es test_p601a store:orphan)
p601b "an orphan request is on the phone (one open ticket, canon valid)" "$(val "$r" ORPHAN):$(val "$r" S_OPEN):$(val "$r" S_VALID)" "true:1:ok"
r=$(hook --es test_p601a store:run)
p601b "the next reconcile closes it as cancelled, keeps it, canon valid" \
  "$(val "$r" S_OPEN):$(val "$r" S_CANCELLED):$(val "$r" S_VALID):$(val "$r" S_ERROR)" "0:$((cancelled0 + 1)):ok:none"
# Review M1: the beat freed by the close is asked again in that pass; let the passes settle before counting.
settled=no; prev=""
for _ in $(seq 1 24); do  # D1054: page beats need up to 24 passes
  r=$(hook --es test_p601a store:run)
  cur="$(val "$r" S_PLANNED):$(val "$r" S_PREPARED):$(val "$r" S_READ):$(val "$r" S_TICKETS)"
  if [ "$cur" = "$prev" ]; then settled=yes; break; fi; prev=$cur
done
p601b "passes settle again after the close" "$settled:$(val "$r" S_OPEN):$(val "$r" S_VALID)" "yes:0:ok"
lines1=$(val "$r" TRY_LINES)
p601b "the try list only grows" "$([ "$lines1" -ge "$lines0" ] && echo yes || echo no)" "yes"
adb shell am force-stop $PKG; sleep 2; timeout 60 adb shell am start -W -n $ACT > /dev/null; sleep 6
r=$(hook --es test_p601a store:get)
p601b "a restart keeps the try list and the closed request" "$(val "$r" TRY_LINES):$(val "$r" S_OPEN):$(val "$r" S_VALID)" "$lines1:0:ok"
hook --es test_p501 touch > /dev/null
r=$(hook --es test_p501 restore); p601b "exact restore of the earlier backup" "$(val "$r" RESTORE)" "Restored"
r=$(hook --es test_p601a store:get)
p601b "the restore rewinds the tickets but not the try list" "$(val "$r" S_TICKETS):$(val "$r" TRY_LINES)" "$tickets0:$lines1"
for _ in 1 2 3; do r=$(hook --es test_p601a store:run); done
p601b "after the restore: still at most two tries per beat, valid, nothing open, no error" \
  "$([ "$(val "$r" TRY_MAX)" -le 2 ] && echo yes || echo no):$(val "$r" S_VALID):$(val "$r" S_OPEN):$(val "$r" S_ERROR)" "yes:ok:0:none"
r=$(hook --es test_plus_one 1); p601b "core: +1 with the stored engine on" "$(val "$r" PLUS)" "ok"
check p601b
echo "P6-01bs device checks failed: $p601b_fail"
crashes=$((crashes + p601b_fail))
fi
