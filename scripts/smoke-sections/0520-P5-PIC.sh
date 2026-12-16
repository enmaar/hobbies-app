# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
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
