# Source baseline and evidence
Inputs: Hobbies ideas to add .docx (28 numbered proposals, exact text retained in REQUIREMENTS); hobbies-source-code.zip (Android Kotlin/Compose, web JS/CSS, Supabase migrations/functions and tests); screenshots of Home, Hero, Library, Stats and Settings (v1.0.77/build 77); earlier APK and two ChatGPT audits in conversation. The archive is a snapshot, not the current branch. No app execution, build, server deployment or tests occurred during kit creation. Existing artwork/screenshots are not redistributed; the PDF uses conceptual wireframes without personal data.

Selected source rechecks (line numbers in supplied ZIP, may drift in live branch):
- Repository.kt:80–94 multiplies per-unit duration by units; e-book +5% uses defaultMinutes/5. web/app.js:128–143 logs 5 units but only rounded perUnit duration (DEFAULT_MINUTES.EBOOK=20 at line 28); B05 regression target.
- Repository.kt:387–409 BackupData v2 contains items, logs, optional RPG JSON, not complete non-secret preferences; B02. The surrounding backup orchestration must be checked before modifying.
- RpgStore.kt:266–284 applyRemote copies remote state with selected local fields and union of claimed IDs; B04, B02 distinguish merge and exact restore.
- Repository.kt:97–109 undo restores prior item and deletes log; 129–136 recordSync updates then inserts log separately; B05/B06 verify transaction and reward consistency.
- Weekly.kt:25–28 scrollMinutesSaved is caught × 10; B24 label as estimate rather than measured saving.
- RpgEngine.kt:90 XP threshold is 50 × (level−1) × level; B26 simulate economy with actual rules; Suggest.kt:10,27 uses historical 60-day window; B22 extend rather than duplicate.
- Source contains Gradle build, .github/workflows/build.yml and smoke.yml, tests such as FairPenaltyTest, SurprisesTest, StickerMigrationTest, ProgressStepTest, ContinueBarTest, MotionTest and SyncMergeTest. B01/B10 determine actual current test status.
- Screenshots show Continue overlay visually overlapping content, contextual cover cards, horizontal Hero tabs with sticker book not visible, long Settings page, and older numeric casting error. B04/B14/B15 investigate current behavior; old error is not proof of active defect.
- Earlier audit also proposed further checks on date boundaries, historical quests, XP recalculation, cap/pity, ID collisions, widget bitmap limits and security. These are carried as verification tasks, not newly reproduced bugs. B01 must confirm exact source paths and correct any stale claims.
