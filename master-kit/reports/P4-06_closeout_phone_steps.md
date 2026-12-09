# P4-06 closeout owner phone check (Hobbies Test 271, about 5 minutes)
Install: https://github.com/enmaar/hobbies-app/releases/tag/hobbies-test-271. Install it over your Hobbies Test, never over the real app.
The closeout changes how sync treats unusual online rows and how the first new number after an update is chosen. Hobbies Test doesn't sync with your real online profile, so these steps check that nothing visible changed and that your save survives the update.

1. **Update:** install over Hobbies Test 266. Home, Library, Hero and your progress look exactly as before (same titles, same counts).
2. **Straight after opening:** add a title with Quick add (Someday is fine) as the very first thing. It appears and opens normally.
3. **+1:** tap +1 once on any current pick. It counts once, and the session shows in its history.
4. **Finish:** finish a current pick that has something in Up next. The next title becomes the current pick, and there is only one current pick in that moment.
5. **Core:** go to Settings › Backup, back up now, then restore that backup. Nothing changes, and the title, +1 and finish from steps 2–4 are still there.
6. Say "phone test ok" (or what looked wrong).
