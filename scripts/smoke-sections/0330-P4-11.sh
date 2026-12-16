# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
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
