# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "P4-12"; then
step "P4-12a pictures in backups and exact restore (D153), Hobbies Test only"
# The lab pictures (P4-11 path) are backed up into a stand-in backup folder on the phone through the real FolderBackup /
# picture-copy code; "a new phone" moves the library's files aside (never deleted) and empties its rows; the restore must
# bring every picture back from the folder only (network off), exactly, or change nothing. Faults: missing, damaged and
# cut picture copies, full disk; the app killed mid-restore before and after the commit point. Nothing is paid or sent.
p412_fail=0
p412() { if [ "$2" = "$3" ]; then echo "P4-12 ok: $1"; else echo "P4-12 FAILED: $1 (got '$2', expected '$3')"; p412_fail=$((p412_fail + 1)); fi; }
p412_kill() {
  # Starts a restore that halts the app at step $1 (Runtime.halt, like a power cut) and waits until the process is gone.
  adb shell "run-as $PKG rm -f files/test_hook_result.txt"
  timeout 20 adb shell am start -n $ACT > /dev/null; sleep 3
  timeout 30 adb shell am broadcast -n $PKG/com.hobbies.tracker.backup.TestHookReceiver --es test_p412 "crash_at:$1,restore_folder" > /dev/null
  local gone=no
  for i in $(seq 1 30); do sleep 2; if [ -z "$(adb shell pidof $PKG | tr -d '\r')" ]; then gone=yes; break; fi; done
  p412 "the app was killed during the restore at '$1'" "$gone" "yes"
}
r=$(hook --es test_p412 "free:off,import,folder_backup")
echo "$r" | grep -E "^(IMPORT_|FOLDER_|ROWS|READY|BLOBS)="
ROWS0=$(val "$r" ROWS); READY0=$(val "$r" READY); BLOBS0=$(val "$r" BLOBS); FP0=$(val "$r" FINGERPRINT); M0=$(val "$r" MANIFEST)
p412 "pictures to back up (at least the 36 lab pictures ready)" "$([ "${READY0:-0}" -ge 36 ] && echo yes || echo "$READY0")" "yes"
p412 "the backup with pictures was made" "$(val "$r" FOLDER_BACKUP)" "ok"
p412 "one checked copy per picture file in the folder" "$(val "$r" FOLDER_PICTURES)" "$BLOBS0"
r=$(hook --es test_p412 folder_backup)
p412 "a second backup reuses every copy" "$(val "$r" FOLDER_BACKUP)/$(val "$r" FOLDER_PICTURES)/$(val "$r" FOLDER_JSON)" "ok/$BLOBS0/2"
r=$(hook --es test_p412 newphone)
p412 "a new phone: no picture rows, no picture files, no library folder" "$(val "$r" ROWS)/$(val "$r" BLOBS)/$(val "$r" LIBRARY_DIR)" "0/0/no"
adb shell svc wifi disable; adb shell svc data disable; sleep 4
for fault in missing damage cut; do
  r=$(hook --es test_p412 "fault:$fault,restore_folder")
  p412 "restore with a $fault picture copy is refused" "$(val "$r" RESTORE)" "NotStarted"
  p412 "after the refused restore ($fault): nothing changed" "$(val "$r" ROWS)/$(val "$r" FINGERPRINT)/$(val "$r" RESTORE_PENDING)/$(val "$r" STAGING)" "0/$FP0/false/0"
  echo "P4-12 info: why ($fault): $(val "$r" RESTORE_WHY)"
  hook --es test_p412 "fault:none" > /dev/null
done
r=$(hook --es test_p412 "free:1000,restore_folder,free:off")
p412 "restore with a full disk is refused, nothing changed" "$(val "$r" RESTORE)/$(val "$r" ROWS)/$(val "$r" FINGERPRINT)" "NotStarted/0/$FP0"
# Closeout F07: the phone's save is made different from the backup's first (a +1), so "old" and "new" can't look alike.
hook --es test_plus_one 1 > /dev/null
# D437 (P5-15 full run): the +1's big moments and vault lines are taken by the open screen a moment later (a hero write
# that is part of the phone's own save before the restore starts). Read the save only once it is quiet (two equal reads).
r=$(hook --es test_p412 get); FPX=$(val "$r" FINGERPRINT)
for i in $(seq 1 8); do sleep 2; r=$(hook --es test_p412 get); [ "$(val "$r" FINGERPRINT)" = "$FPX" ] && break; FPX=$(val "$r" FINGERPRINT); done
PARTSX=$(val "$r" PARTS)
p412 "the phone's save now differs from the backup's" "$([ -n "$FPX" ] && [ "$FPX" != "$FP0" ] && echo yes || echo "$FPX")" "yes"
p412_kill stores-written
r=$(hook --es test_p412 get)
[ "$(val "$r" FINGERPRINT)" = "$FPX" ] || echo "P4-12 info: parts before the kill [$PARTSX], after [$(val "$r" PARTS)]"
p412 "killed before the commit: the phone's own (different) save is put back at start, no pictures" "$(val "$r" RESTORE_PENDING)/$(val "$r" ROWS)/$(val "$r" FINGERPRINT)/$(val "$r" GUARD)" "false/0/$FPX/false"
p412_kill committed
r=$(hook --es test_p412 save_is_backup)
p412 "killed after the commit: the restored save is kept at start (every picture back, the backup's save)" "$(val "$r" RESTORE_PENDING)/$(val "$r" ROWS)/$(val "$r" READY)/$(val "$r" MANIFEST)/$([ "$(val "$r" FINGERPRINT)" != "$FPX" ] && echo not-old || echo old)" "false/$ROWS0/$READY0/$M0/not-old"
p412 "killed after the commit: the phone's titles and history are exactly the backup's (DEFERRED B-5)" "$(val "$r" SAVE_IS_BACKUP)" "true"
r=$(hook --es test_p412 "newphone,restore_folder,compare")
echo "$r" | grep -E "^(RESTORE|PREVIEW_|MANIFEST_|SAVE_|COMPARE_|ROWS|READY|BLOBS)"
p412 "network off, new phone: the restore succeeds" "$(val "$r" RESTORE)" "Restored"
p412 "the pictures are exactly the backup's (manifest) and the save is the file's" "$(val "$r" MANIFEST_IS_FILE)/$(val "$r" SAVE_IS_FILE)/$(val "$r" MANIFEST)" "true/true/$M0"
p412 "every picture back, checksum compared one by one" "$(val "$r" ROWS)/$(val "$r" READY)/$(val "$r" COMPARE_OK)/$(val "$r" COMPARE_BAD)/$(val "$r" BLOBS)" "$ROWS0/$READY0/$READY0/0/$BLOBS0"
r=$(hook --es test_p411 open_all)
p412 "network off: every restored picture opens" "$(val "$r" OPENED)/$(val "$r" OPEN_FAILED)" "$READY0/0"
adb shell svc wifi enable; adb shell svc data enable; sleep 2
r=$(hook --es test_p412 restore_old13)
p412 "an older (format 13) backup restores and leaves the pictures exactly as they are" "$(val "$r" RESTORE)/$(val "$r" MANIFEST_IS_FILE)/$(val "$r" ROWS)/$(val "$r" MANIFEST)" "Restored/old/$ROWS0/$M0"
r=$(hook --es test_plus_one 1)
p412 "core: +1 after the picture restore" "$(val "$r" PLUS)" "ok"
check p412
echo "P4-12 device checks failed: $p412_fail"
crashes=$((crashes + p412_fail))

fi
