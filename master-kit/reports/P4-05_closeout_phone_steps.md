# P4-05 closeout: owner phone check (Hobbies Test 259, about 6 minutes)
Install: https://github.com/enmaar/hobbies-app/releases/tag/hobbies-test-259 (install it over your Hobbies Test, never over the real app). This only covers what changed since build 256. The restore race, season revisions and unknown game dates are proven on the emulator, because a phone can't make them happen on purpose. Hobbies Test has no background check, so use "Check now".

1. **Update keeps everything.** Install over your Hobbies Test. Home, Library and progress look as before. Open **Releases**: the same titles are followed, with the same links and switches.
2. **Restore during a check.** On the Releases screen tap **Check now**, and right away go to Settings › Backup and restore your latest backup. Afterwards open Releases again: your release links, per-title switches and snoozes are still there (they live on this phone only, never in a backup, so restoring the same save keeps them). No notification appears.
3. **Leave and come back.** Move a followed show from Up next to Someday (or switch its release alerts off), tap Check now, then move it back (or switch it on) and tap Check now again. No notification for anything from the pause.
4. **Game without a date.** A linked game that has no release date yet shows under "No date yet", not "Out now".
5. **Core.** Tap +1 once: it counts once. Settings › Backup: back up now, then restore. Nothing changes.
