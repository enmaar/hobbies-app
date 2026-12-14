# P5-01 ChatGPT implementation review (save format; one round)

Paste into a fresh ChatGPT chat in the "Hobbies APK" project, with the PR diff link: https://github.com/enmaar/hobbies-app/pull/51/files

> Please review PR 51 of the public repo enmaar/hobbies-app (branch `claude/project-thread-gwewty`). It adds the Phase 5 story rails, batch P5-01: a new local database `story.db` (phone only, never synced), and backup format 16 with a new `extras.story` section. Design: `master-kit/reports/P5-01_design.md` (decisions D170–D174); report: `master-kit/reports/P5-01.md`.
> Please focus on the save format only: (1) can a format-16 backup and restore lose, change or duplicate anything (story section, older formats 1–15, a save without a story, the rollback and recovery path in `backup/RestoreEngine.kt`)? (2) Do older app versions refuse the new file before changing anything? (3) Are the new ids (`story/StoryRules.kt`, D128 kinds) stable and never re-used? (4) Can a story write land in a restored save from before the restore (`story/Story.kt` reconcile)?
> Evidence: 1377+ unit tests green, a targeted emulator run green (core set: install, update, start, +1, backup/restore, plus the P5-01 device checks), two internal reviews 9.1 / 9.2.
> Score 0–10 (9.0+ = accept). List only findings that are a data-loss, corruption, update, restore or ID risk as blocking; put the rest as "deferred".
