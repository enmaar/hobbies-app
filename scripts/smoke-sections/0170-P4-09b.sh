# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "P4-09b"; then
step "P4-09b the money journal stays off the phone"
# P4-09b (D136-D138): the financial journal lives only in its own database; the app holds no journal code, no
# connection details and no provider key, and no backup ever carries journal records (apr_/fint_/fatt_/frec_ ids).
p409b_fail=0
r=$(hook --es test_backup_now 1); [ -z "$r" ] && { sleep 10; r=$(hook --es test_backup_now 1); }
nb=$(adb shell "run-as $PKG sh -c 'ls files/backups/'" | tr -d '\r' | grep '^hobbies-.*\.json$' | sort | tail -1)
[ -n "$nb" ] && adb exec-out "run-as $PKG cat files/backups/$nb" > smoke/p409b-backup.json
p409b "a fresh backup was made" "$( [ -s smoke/p409b-backup.json ] && echo yes || echo no)" "yes"
p409b "the backup holds no journal ids" "$(grep -cE '"(apr|fint|fatt|frec)_[0-9a-f]{32}"' smoke/p409b-backup.json 2>/dev/null || true)" "0"
p409b "the backup holds no journal or provider fields" "$(grep -ciE 'fin_gateway|neon\.tech|ledger_seq|journal_hash|provider_key' smoke/p409b-backup.json 2>/dev/null || true)" "0"
apk=$(adb shell pm path $PKG | tr -d '\r' | head -1 | cut -d: -f2)
[ -n "$apk" ] && adb pull "$apk" smoke/p409b-installed.apk > /dev/null 2>&1
p409b "the installed app could be read" "$( [ -s smoke/p409b-installed.apk ] && echo yes || echo no)" "yes"
p409b "the app contains no journal functions or connection details" "$(unzip -p smoke/p409b-installed.apk 'classes*.dex' 2>/dev/null | grep -caE 'fin\.reserve|fin\.mark_sending|neon\.tech|FIN_GATEWAY_PASSWORD' || true)" "0"
rm -f smoke/p409b-installed.apk
check p409b
echo "P4-09b device checks failed: $p409b_fail"
crashes=$((crashes + p409b_fail))

fi
