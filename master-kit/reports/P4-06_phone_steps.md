# P4-06 owner phone check (Hobbies Test 266, about 5 minutes)
Install: https://github.com/enmaar/hobbies-app/releases/tag/hobbies-test-266. Install it over your Hobbies Test, never over the real app.
P4-06 changes how numbers are given to new titles and sessions, and how online rows are read. Hobbies Test doesn't sync with your real online profile, so these steps check that nothing visible changed and that your save survives the update.

1. **Update:** install over Hobbies Test 262. Home, Library, Hero and your progress look exactly as before (same titles, same counts).
2. **New title:** add a title with Quick add (Someday is fine). It appears normally and opens normally.
3. **+1:** tap +1 once on any current pick. It counts once; the session shows in its history.
4. **Delete and add again:** delete the title from step 2, then add another one. Both work, with nothing odd and no error.
5. **Core:** go to Settings › Backup, back up now, then restore that backup. Nothing changes, and the title and +1 from steps 3–4 are still there.
6. Say "phone test ok" (or what looked wrong).
