# ChatGPT implementation review: P4 safety closeout (short)

You reviewed the Phase 4 audit and asked for one safety closeout. This batch does your items 2-6 (item 1 answered by the owner, item 7 moved to P5-02b). Please check the implementation only, as an independent reviewer: score /10 (9.0+ accepts unless a data-loss, restore, sync or ID risk stays open), ranked findings with file and line, and say plainly if nothing blocks.

Attached: `reports/P4-SAFE.md` (what changed and the evidence), the diff in two parts (part 1: sync + restore + IDs; part 2: private box texts, habit id check, test hooks and smoke steps), and `DEFERRED.md` (the rows it closes and the follow-ups).

Focus questions:
1. Sync writes now wait on the same save gate as backups and restores (lock order: edits pause, progress lock, save gate, database transaction). Do you see any path that takes these in another order?
2. After a restore, the phone's number floors are raised past every title and session number in the hero's claimed reward ids. Is any claimed id spelling missed or misread, and is the timing (inside the restore guard, also after a start-up recovery) right?
3. The new "another box" refusal (BOX-E47) and the clearer texts: can a normal restore be refused by mistake?
4. Is the device privacy check with its negative control enough evidence for the sync, status and widget channels?
