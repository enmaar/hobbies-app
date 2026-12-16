# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "Screenshots"; then
step "Screenshots"
# Screenshots of the Backup & recovery screen and the restore preview, printed into the log (base64) for the report.
# B11: Backup & recovery is its own Settings page.
timeout 60 adb shell am start -W -n $ACT --es open_route settings/backup > /dev/null
sleep 6
scroll_to "Backup & recovery"
adb exec-out screencap -p > smoke/b02b-backup-screen.png
scroll_to "Backup history"
adb exec-out screencap -p > smoke/b02b-backup-history.png
dump_ui b02b-backup-history
tap_text "Restore" && sleep 3
adb exec-out screencap -p > smoke/b02b-restore-preview.png
dump_ui b02b-restore-preview
tap_text "Cancel"
sleep 2
check b02b-screens
for n in b02b-backup-screen b02b-backup-history b02b-restore-preview b03a-hero b03b-hero b04a-home b04b-sync-paused; do show_png $n; done
fi
