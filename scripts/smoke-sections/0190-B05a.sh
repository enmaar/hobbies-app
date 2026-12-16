# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "B05a"; then
step "B05a secrets and logs"
# 9. B05a (made-up secrets only): a RAWG key saved the old way (in the settings that Google's device backup copies)
#    moves into the secrets store on the next start; error texts, the phone status that is sent online and a new
#    backup never hold a key or token.
b05a_fail=0
r=$(hook --es test_security plant); echo "$r"
b05a "an old-style RAWG key and an error with secrets were planted" "$(val "$r" SECURITY)" "planted"
b05a "the error file on disk holds no key or token" "$(adb shell "run-as $PKG cat files/last_error.txt" | grep -a -c 'KEY123\|TOKEN123')" "0"
adb shell am force-stop $PKG
timeout 60 adb shell am start -W -n $ACT > /dev/null
sleep 8
r=$(hook --es test_security check); echo "$r"
b05a "the RAWG key left the backed-up settings" "$(val "$r" LEGACY_RAWG)" "gone"
b05a "the RAWG key is kept in the secrets store" "$(val "$r" SECRET_RAWG)" "kept"
b05a "the settings file on disk holds no RAWG key" "$(adb shell "run-as $PKG cat files/datastore/settings.preferences_pb" | grep -a -c 'KEY123')" "0"
b05a "error text shown and sent: keys and tokens hidden" "$(val "$r" LAST_ERROR)" "clean"
b05a "phone status sent online: no secrets" "$(val "$r" STATUS)" "clean"
b05a "a new backup: no secrets" "$(val "$r" BACKUP)" "clean"
check b05a
echo "B05a device checks failed: $b05a_fail"
crashes=$((crashes + b05a_fail))

fi
