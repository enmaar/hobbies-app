# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "PAGES"; then
step "PAGES: story pages along the way (D1050-D1052, Hobbies Test engine, free mock writer)"
# A title's first session after the engine's clock earns its opening page; the stored engine plans the pages, writes
# them free and unlocks the earned ones; the canon stays valid, leaks nothing and keeps its pages over a restart.
# Numbers only (no titles, no story text). Runs after P6-01a2 (that section switches the stored engine on): list both.
pg_fail=0
pg() { if [ "$2" = "$3" ]; then echo "PAGES ok: $1"; else echo "PAGES FAILED: $1 (got '$2', expected '$3')"; pg_fail=$((pg_fail + 1)); fi; }
r=$(hook --es test_p601a store:on); pg "the stored engine is on" "$(val "$r" S_ON)" "true"
pages0=$(val "$r" S_PAGES)
r=$(hook --es test_plus_one 1); pg "+1 after the engine's clock" "$(val "$r" PLUS)" "ok"
sleep 3
settled=no; prev=""
for _ in $(seq 1 24); do
  r=$(hook --es test_p601a store:run)
  cur="$(val "$r" S_PLANNED):$(val "$r" S_PREPARED):$(val "$r" S_READ):$(val "$r" S_PAGES):$(val "$r" S_PAGES_READ)"
  if [ "$cur" = "$prev" ]; then settled=yes; break; fi; prev=$cur
done
pg "stored passes settle with the pages" "$settled" "yes"
pages=$(val "$r" S_PAGES); read=$(val "$r" S_PAGES_READ)
echo "PAGES info: $(val "$r" S_PG)"
# The opening page of the title just logged (earned now, or already earlier when the engine was on before).
pg "the logged title has its opening page" "$([ "${pages:-0}" -ge 1 ] && [ "${pages:-0}" -ge "${pages0:-0}" ] && echo yes || echo no)" "yes"
pg "every earned page is written and readable" "$read" "$pages"
pg "canon valid, no leak, no open request, no error" "$(val "$r" S_VALID):$(val "$r" S_LEAK):$(val "$r" S_OPEN):$(val "$r" S_ERROR)" "ok:false:0:none"
r=$(hook --es test_plus_one 1); sleep 3
r=$(hook --es test_p601a store:run)
pg "a second +1 never takes a page back" "$([ "$(val "$r" S_PAGES_READ)" -ge "$read" ] && echo yes || echo no)" "yes"
read=$(val "$r" S_PAGES_READ)
adb shell am force-stop $PKG; sleep 2; timeout 60 adb shell am start -W -n $ACT > /dev/null; sleep 6
r=$(hook --es test_p601a store:get)
pg "a restart keeps the pages and a valid canon" "$(val "$r" S_PAGES_READ):$(val "$r" S_VALID)" "$read:ok"
check pg
echo "PAGES device checks failed: $pg_fail"
crashes=$((crashes + pg_fail))
fi
