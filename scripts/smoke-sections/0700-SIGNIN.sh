# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "SIGNIN"; then
step "SIGNIN sign-in link check (D340): an unrequested sign-in link is refused and stores nothing, Hobbies Test only"
# Hobbies Test has no online profile, so this proves the device side only: a made-up link sent to the app's own login
# scheme (as any web page or app could) reaches the link handler, is refused at the first step (no request on this
# phone; Hobbies Test logs a fixed code, never a value), the app keeps running and the cloud store holds no session.
# The rules (no request, too old, already signed in, other email, restarted request, damaged link, incomplete server
# answer) are unit-tested (LoginLinkTest).
signin_fail=0
signin() { if [ "$2" = "$3" ]; then echo "SIGNIN ok: $1"; else echo "SIGNIN FAILED: $1 (got '$2', expected '$3')"; signin_fail=$((signin_fail + 1)); fi; }
# The cloud store: ABSENT (never written), CLEAN (written, no session keys), SESSION (has one) or READFAIL (unreadable).
signin_store() {
  adb shell "run-as $PKG sh -c 'f=files/datastore/cloud.preferences_pb; if [ ! -e \$f ]; then echo ABSENT; elif cat \$f > /dev/null 2>&1; then grep -q -a -E \"user_id|access|refresh\" \$f; rc=\$?; if [ \$rc = 0 ]; then echo SESSION; elif [ \$rc = 1 ]; then echo CLEAN; else echo READFAIL; fi; else echo READFAIL; fi'" 2>&1 | tr -d '\r' | tail -1
}
signin_refusals() { adb logcat -d -s HobbiesLink:I 2>/dev/null | grep -c 'refused NOT_REQUESTED'; }
timeout 60 adb shell am start -W -n $ACT > /dev/null; sleep 3
signin "the test app's files can be read (so the store check below is real)" "$(adb shell "run-as $PKG ls files > /dev/null 2>&1 && echo yes || echo no" | tr -d '\r')" "yes"
before_store=$(signin_store); echo "cloud store before: $before_store"
signin "the cloud store is readable before the link" "$(case "$before_store" in ABSENT|CLEAN) echo ok ;; *) echo "$before_store" ;; esac)" "ok"
before_refused=$(signin_refusals)
# An unsigned token that names an account: a handler that trusted the link's own token would save it; D340 never does.
fake_jwt="eyJhbGciOiJub25lIn0.eyJzdWIiOiIwMDAwMDAwMC0wMDAwLTAwMDAtMDAwMC0wMDAwMDAwMDAwMDEiLCJlbWFpbCI6InNvbWVvbmVAZXhhbXBsZS5jb20ifQ.x"
out=$(timeout 30 adb shell "am start -W -a android.intent.action.VIEW -d 'hobbies-test://login#access_token=$fake_jwt&refresh_token=made-up&expires_in=3600' $PKG" 2>&1 | tr -d '\r')
echo "$out" | head -3
signin "the link reached the app" "$(echo "$out" | grep -q 'Starting: Intent' && ! echo "$out" | grep -q -E 'Error|unable to resolve' && echo yes || echo no)" "yes"
sleep 5
signin "the link handler ran and refused it at the first step (no request on this phone)" "$(( $(signin_refusals) - before_refused ))" "1"
signin "the app is still running after the link" "$([ -n "$(timeout 15 adb shell pidof $PKG | tr -d '\r')" ] && echo yes || echo no)" "yes"
after_store=$(signin_store); echo "cloud store after: $after_store"
signin "no session was stored from the link (store absent or clean, and readable)" "$(case "$after_store" in ABSENT|CLEAN) echo ok ;; *) echo "$after_store" ;; esac)" "ok"
check signin
echo "SIGNIN device checks failed: $signin_fail"
crashes=$((crashes + signin_fail))
fi
