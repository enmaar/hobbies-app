# B03a — correction round (independent review relayed by the owner, 2026-11-30 23:11 UTC)

Summary of the review "ChatGPT Independent Review — B03a Final Corrections" (assessment 9.0/10, approach approved, not yet
accepted; RISKY under D32). Full text is in the project chat; the required items:

1. Owner decisions: **D29 option B** (give back, once, the freezes the old system spent on past missed days, using the
   migration note; keep the past protection; new forward-only tokens; claim `comp:freeze:b03a`; no gold; never twice through
   migration, restart, sync, repeated rounds or restore; distinguish restoring an older save from duplicate compensation;
   document that some returned freezes may have been spent correctly) and **D30 level floor** (levels and milestones
   protected, corrections may lower XP, new activity closes the gap first, gear and rewards kept, penalties and comeback
   coherent, short explanation when XP stops moving because of a correction). Update DECISIONS.md and the log.
2. Close the undo/redo surprise reroll loophole (no repeated chances by undoing and re-adding; new activity still eligible;
   Undo kept; gold, stickers, gear, freeze tokens, day slots, pity and claimed IDs correct; a redo of an undone pity chest
   neither loses nor duplicates the guarantee). Regression test with repeated undo/redo, including a pity chest.
3. Backup format and downgrade protection: recommended **v4** so older readers reject it; keep v1–v3 restore; exact round
   trip; verify with the actual pre-B03a reader; fail safely before changes; define downgrade risks for files and local
   hero state; correct the "downgrading is lossless" wording; keep B02b safeguards; no destructive downgrade, no real save.
4. Migration and pending rewards: a legacy save captured between progress and reward processing; owed boss rewards kept;
   unprocessed quest/surprise rewards handled safely; nothing manufactured; nothing claimed paid again; predictable result.
5. Quest and golden-day boundaries (game day unchanged): no retroactive payouts after inactive days; stable selection;
   closed days never reopen by restore, processing or late sync; expired golden records can't change rolled outcomes;
   35-day window and 8-week retention safe.
6. Prospective XP and late activity: tests combining corrections + new activity, class/perk change between them, estimate
   edits and moving titles, level floor with missed-day penalties and recovery, delayed/backdated logs, deletion and replay.
   Say which rate a late log gets. Review the 7-day surprise window for delayed imports and sync.
7. Cloud: remote hero state can't replace or drop the stable records; track StableRewards sync, conflicts, claims,
   compensation, new-device restore and web RPG in B04b; keep the post-restore hold; no production publish before then.
8. Notes: screenshots approved; track the Continue bar overlap in the UI/UX roadmap; correct the report about the
   production-signed APK artifact; track the flaky Monk-selection emulator step without weakening checks.
9. Testing: unit tests every change; keep all 123 tests unless an approved behaviour change justifies it; full emulator
   smoke on the final code; upgrade compatibility; report actual results.
10. Follow-up report (11 points), registers updated; no merge, no production release, no production data, no B03b.
