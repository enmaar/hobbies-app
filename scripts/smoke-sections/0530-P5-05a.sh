# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "P5-05a"; then
step "P5-05a wardrobe (D200-D203): owned / worn looks, home Undo, evolution looks, format 21, Hobbies Test only"
# The wardrobe starts only with its checked safety copy (a refused copy starts nothing). A home purchase can be undone for 2
# minutes (gold back, linked ledger correction, income unchanged); after that, or after other gold was spent, Undo is
# refused; a re-buy gets the next ref. Wearing an owned look changes only what is drawn; a locked tier can't be worn.
# Evolution looks: one mock job per trigger forever (a second pass asks nothing); a look the save lost is re-attached from
# its job, never asked again. Backup format 21 (a format-20 app refuses it) brings the wardrobe back exactly. Made-up words only.
p505a_fail=0
p505a() { if [ "$2" = "$3" ]; then echo "P5-05a ok: $1"; else echo "P5-05a FAILED: $1 (got '$2', expected '$3')"; p505a_fail=$((p505a_fail + 1)); fi; }
# Start from no wardrobe (an earlier section may leave one started; the Hero page's own pass would then give the new
# hero its due looks before the checks below count them).
hook --es test_p505a reset > /dev/null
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
r=$(hook --es test_p505a "pump"); echo "$r" | grep -E "^(PUMP|TRIGGERS|READY|EVO_JOBS|EVO_KEYS|LOOK_LIST|EVO_JOB_LIST)="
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
r=$(hook --es test_p505a "merge"); p505a "an online copy without the wardrobe never wipes it (online replacement, P7-04a)" "$(val "$r" MERGE_KEEPS)" "true"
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
