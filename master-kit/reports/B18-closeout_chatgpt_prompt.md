# ChatGPT review prompt: B18 closeout (RISKY)

Please review the B18 closeout as the independent reviewer. Your previous review scored B18 8.8/10 and asked for B18-F01 to B18-F04 only.

Read: `master-kit/reports/B18-closeout.md` on branch `claude/project-thread-hzsijf` (final commit `9237b0f` = Hobbies Test build 178; app code `36ec68c`; on top of the reviewed build 175 `b0a7ed2`).

Please check:
1. **F01:** `PlaceRules.changeMoment` + `Repository.changeMoment` (inside `ops.exclusive`): Someday / Paused / Abandoned keep their place in the new moment, with and without a current pick there.
2. **F02:** `Repository.toggleFavorite` inside `ops.exclusive`; the concurrency test with +1, finish and shelf moves.
3. **F03:** `web/places.js` + web `makeActive`; connector `withShelf`, `update_item` (end of Up next), `set_current_pick` (not deployed); the documented older-client limits.
4. **F04:** `ProgressOps.plus` refuses `SET_ASIDE` titles inside the lock; `Timer.start` refuses them while Stop still works; Detail hides +1 / timer / Open in; corrections and deliberate finish kept; no promotion or suggestion from these shelves.
5. **D32 gate:** 427 unit tests, connector-db / sync-db, and the targeted emulator run 47071197838 (PASS, 0 failures, update from build 175). Please confirm the three hardened older smoke checks (B03a D29 count, B04a round trip without the hero's display queue, B18 Library dump behind a recap).
6. Nothing else changed: Room v5, backup format 8, D60, rewards, B17 behaviour, D62 design.

Return: score, any remaining defects, and accept or not.
