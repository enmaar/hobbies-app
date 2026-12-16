# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "P4-12b"; then
step "P4-12b private box and its recovery code (D159), Hobbies Test only"
# Synthetic records only. Through the real box, backup and restore code: copies on the phone and in the stand-in folder,
# nothing private in any backed-up or shared place, a "new phone" recovers only with the right code, a game-only restore
# leaves the box alone, a combined restore with a wrong code changes nothing, crashes at restore steps leave one consistent
# box, rotation, no space, a cut-off copy.
p412b_fail=0
p412b() { if [ "$2" = "$3" ]; then echo "P4-12b ok: $1"; else echo "P4-12b FAILED: $1 (got '$2', expected '$3')"; p412b_fail=$((p412b_fail + 1)); fi; }
r=$(hook --es test_p412b "reset,on,add:5,claim:e1"); echo "$r" | grep -E "^(RESET|ON_|ADD|CLAIM|BOX_ON|RECORDS)"
p412b "box switched on with 5 fake records and a claim" "$(val "$r" ON_RESULT)/$(val "$r" BOX_ON)/$(val "$r" RECORDS)/$(val "$r" CLAIMS)" "OK/true/5/1"
r=$(hook --es test_p412b backup); echo "$r" | grep -E "^(BACKUP|DAILY|FOLDER|PHONE|COPY)"
p412b "a backup carries a pointer; checked copies on the phone and in the folder" "$(val "$r" BACKUP)/$(val "$r" DAILY_HAS_POINTER)/$(val "$r" PHONE_HAS_COPY)/$(val "$r" FOLDER_HAS_COPY)/$(val "$r" COPY_ERROR)" "ok/true/true/true/none"
r=$(hook --es test_p412b leakcheck); echo "$r" | grep -E "^(LEAK|BOX_UNDER|NO_BOX)"
p412b "nothing private in backups, settings, crash files, hero or databases" "$(val "$r" LEAKS)" "0"
p412b "the box lives under no_backup, not in databases/" "$(val "$r" BOX_UNDER_NO_BACKUP)/$(val "$r" NO_BOX_IN_DATABASES)" "true/true"
r=$(hook --es test_p412b checkcode:right); p412b "Check my code: the right code" "$(val "$r" CHECK_CODE)" "OK"
h1=$(val "$r" BOX_HASH)
r=$(hook --es test_p412b "newphone"); p412b "a new phone has no box" "$(val "$r" BOX_ON)" "false"
r=$(hook --es test_p412b "restore:none,restore:wrong,restore:mistyped"); echo "$r" | grep -E "^RESTORE_CODE"
p412b "no code / wrong code / mistyped code are refused" "$(echo "$r" | grep '^RESTORE_CODE=' | cut -d= -f2 | tr '\n' '/')" "BOX-E34/BOX-E36/BOX-E35/"
p412b "nothing was restored by a refused code" "$(val "$r" BOX_ON)" "false"
r=$(hook --es test_p412b "restore:right"); echo "$r" | grep -E "^(RESTORE|BOX_ON|RECORDS|KEY)"
p412b "the right code restores the box exactly" "$(val "$r" RESTORE_CODE)/$(val "$r" BOX_HASH)" "OK/$h1"
p412b "the new phone opens its box without the code afterwards" "$(val "$r" KEY_READABLE)" "true"
adb shell am force-stop $PKG; sleep 2
timeout 60 adb shell am start -W -n $ACT > /dev/null; sleep 8
r=$(hook --es test_p412b get); [ -z "$r" ] && { sleep 10; r=$(hook --es test_p412b get); }
p412b "the box survives a restart" "$(val "$r" BOX_ON)/$(val "$r" BOX_HASH)" "true/$h1"
r=$(hook --es test_p412b gamerestore); echo "$r" | grep -E "^(GAME|BOX_UN)"
p412b "a game-only restore leaves the box exactly as it was" "$(val "$r" GAME_RESTORE)/$(val "$r" BOX_UNCHANGED)" "Restored/true"
# A phone that still knows the box key never needs the code, so the wrong-code case runs on a "new phone".
r=$(hook --es test_p412b get); rec_before=$(val "$r" RECORDS)
r=$(hook --es test_p412b "newphone,combined:wrong"); echo "$r" | grep -E "^(COMBINED|GAME_UN|BOX_ON)"
p412b "game + box with a wrong code on a new phone: refused before anything changes" "$(val "$r" COMBINED)/$(val "$r" GAME_UNCHANGED)/$(val "$r" BOX_ON)" "box-refused:BOX-E36/true/false"
r=$(hook --es test_p412b "combined:right"); echo "$r" | grep -E "^(COMBINED|BOX_ON|RECORDS)"
p412b "game + box with the right code on a new phone: both restored" "$(val "$r" COMBINED_GAME)/$(val "$r" COMBINED)/$(val "$r" BOX_ON)/$(val "$r" RECORDS)" "Restored/OK/true/$rec_before"
r=$(hook --es test_p412b "add:2"); h2=$(val "$r" BOX_HASH)
# Crash at a box restore step: the app is killed there; on the next start the box is settled (before or after, never mixed).
p412b_crash() {
  timeout 30 adb shell am broadcast -n $PKG/com.hobbies.tracker.backup.TestHookReceiver --es test_p412b "crash_at:$1,restore:right" > /dev/null
  sleep 3; adb shell am force-stop $PKG; sleep 2
  timeout 60 adb shell am start -W -n $ACT > /dev/null; sleep 8
  r=$(hook --es test_p412b get); [ -z "$r" ] && { sleep 10; r=$(hook --es test_p412b get); }
  p412b "crash at $1: one consistent box after the restart" "$(val "$r" BOX_HASH)" "$2"
  p412b "crash at $1: no restore marker left" "$(adb shell "run-as $PKG sh -c 'ls no_backup/private/restore.intent 2>/dev/null'" | tr -d '\r' | wc -l | tr -d ' ')" "0"
}
p412b_crash restore-intent "$h2"
p412b_crash restore-committed "$h1"
# Closeout F03: a new recovery code cut off before it became current. After the restart the previous code still opens the
# box, the half-made key is gone and no rotation marker is left.
timeout 30 adb shell am broadcast -n $PKG/com.hobbies.tracker.backup.TestHookReceiver --es test_p412b "crash_at:rotate-copy-written,rotate" > /dev/null
sleep 3; adb shell am force-stop $PKG; sleep 2
timeout 60 adb shell am start -W -n $ACT > /dev/null; sleep 8
r=$(hook --es test_p412b "checkcode:right"); [ -z "$r" ] && { sleep 10; r=$(hook --es test_p412b "checkcode:right"); }
p412b "a new code cut off before it became current: the previous code still works" "$(val "$r" CHECK_CODE)/$(val "$r" OLD_KEYS)/$(val "$r" BOX_HASH)/$(val "$r" BLOCKED)" "OK/0/$h1/false"
p412b "a new code cut off: no rotation marker left" "$(adb shell "run-as $PKG sh -c 'ls no_backup/private/rotation.intent 2>/dev/null'" | tr -d '\r' | wc -l | tr -d ' ')" "0"
r=$(hook --es test_p412b "rotate,checkcode:right"); echo "$r" | grep -E "^(ROTATE|CHECK|OLD)"
p412b "a new recovery code: the new code opens the box" "$(val "$r" ROTATE_RESULT)/$(val "$r" CHECK_CODE)" "OK/OK"
# P4-17c (D168): setup was generation 1; the cut-off code above used generation 2 up, so the new code is generation 3.
p412b "key age: the new code is generation 3 (the cut-off code's 2 is never reused)" "$(val "$r" KEY_GEN)/$(val "$r" MAX_KEY_GEN)" "3/3"
r=$(hook --es test_p412b "checkcode:old"); p412b "the old code no longer opens the current key" "$(val "$r" CHECK_CODE)" "BOX-E36"
p412b "the old key is kept for older copies" "$(val "$r" OLD_KEYS)" "1"
r=$(hook --es test_p412b "backup,free:1000,restore:right,free:off"); echo "$r" | grep -E "^(BACKUP|RESTORE|FREE)"
p412b "no space: the restore changes nothing" "$(val "$r" RESTORE_CODE)/$(val "$r" BOX_HASH)" "BOX-E38/$h1"
# A Keystore reset (the box files stay): copies stop with BOX-E20 until the code is typed in "Check my code"; then they work again.
r=$(hook --es test_p412b "forgetkey,backup"); echo "$r" | grep -E "^(FORGOT|COPY|KEY)"
p412b "a lost phone key stops the copies" "$(val "$r" COPY_ERROR)/$(val "$r" KEY_READABLE)" "BOX-E20/false"
r=$(hook --es test_p412b "checkcode:right,backup"); echo "$r" | grep -E "^(CHECK|COPY|KEY)"
p412b "the code renews the phone key and copies work again" "$(val "$r" CHECK_CODE)/$(val "$r" KEY_READABLE)/$(val "$r" COPY_ERROR)/$(val "$r" BOX_HASH)" "OK/true/none/$h1"
# The newest folder copy is cut off: on a new phone the next valid copy (same key, older run) is restored instead.
r=$(hook --es test_p412b "foldercut,newphone,restore:right"); echo "$r" | grep -E "^(FOLDER_CUT|RESTORE|BOX_ON)"
p412b "a cut-off newest copy is skipped on a new phone" "$(val "$r" RESTORE_CODE)/$(val "$r" BOX_ON)/$(val "$r" BOX_HASH)" "OK/true/$h1"
# P4-17c (D168) key age: the new phone learnt generation 3 from the copy. Then a "phone" on the OLD code (generation 1)
# makes newer backups; a phone on the new code that restores them gets the newest data and keeps the new code.
p412b "key age: a new phone learns the copy's generation" "$(val "$r" KEY_GEN)/$(val "$r" MAX_KEY_GEN)" "3/3"
r=$(hook --es test_p412b "newphone,restoreolder:old"); echo "$r" | grep -E "^(RESTORE|KEY_GEN|MAX_KEY)"
p412b "key age: a phone given only the old code restores an older copy, generation 1 (unopened newer labels don't count)" "$(val "$r" RESTORE_CODE)/$(val "$r" KEY_GEN)/$(val "$r" MAX_KEY_GEN)" "OK/1/1"
r=$(hook --es test_p412b "add:1,backup"); echo "$r" | grep -E "^(BACKUP|FOLDER_KEY|COPY)"; h3=$(val "$r" BOX_HASH)
p412b "key age: its newer backup carries generation 1" "$(val "$r" BACKUP)/$(val "$r" FOLDER_KEY_GEN)/$(val "$r" COPY_ERROR)" "ok/1/none"
r=$(hook --es test_p412b "newphone,restore:right"); echo "$r" | grep -E "^(RESTORE|BOX_ON)"
p412b "key age: the newest copy needs the old code, so the new code alone still gets BOX-E44" "$(val "$r" RESTORE_CODE)/$(val "$r" BOX_ON)" "BOX-E44/false"
r=$(hook --es test_p412b "restoreolder:right"); echo "$r" | grep -E "^(RESTORE|KEY_GEN)"
p412b "key age: the new code restores its copy (generation 3)" "$(val "$r" RESTORE_CODE)/$(val "$r" KEY_GEN)" "OK/3"
r=$(hook --es test_p412b "restore:old,checkcode:right"); echo "$r" | grep -E "^(RESTORE|KEY_GEN|CHECK)"
p412b "key age: the old code's newer copy restores the newest data and the new code stays in use" "$(val "$r" RESTORE_CODE)/$(val "$r" BOX_HASH)/$(val "$r" KEY_GEN)/$(val "$r" CHECK_CODE)/$(val "$r" RESTORE_KEEPS_CODE)" "OK/$h3/3/OK/true"
hook --es test_p412b reset > /dev/null
check p412b
echo "P4-12b device checks failed: $p412b_fail"
crashes=$((crashes + p412b_fail))
fi
