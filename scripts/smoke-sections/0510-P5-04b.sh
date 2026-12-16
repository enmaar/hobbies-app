# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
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
