# ChatGPT review prompt: B19 closeout (F01–F04)

Please do a focused review of the B19 closeout. Only the four findings from your 8.8/10 review were fixed; the rest of B19 (architecture, queue placement, backup compatibility, D32 evidence of build 183) was already found satisfactory.

Read: `master-kit/reports/B19-closeout.md` on branch `claude/project-thread-2u5nsl` (diff `8cea9ca..649ff63`, app code `0f092ff`; Hobbies Test build 185), `reports/B19-closeout_phone_steps.md` and any phone screenshots the owner attaches.

Please check:
1. **F01** `QuickAddRules.editTitle / pick / startLookup / applyLookup` (`lookId`, state `CHOOSE`): obsolete info is never saved after a title edit; keeping it needs a tap; no draft can stay LOADING; only the newest search lands.
2. **F02** `DupAck`, `ackFor / acked / blocked / saveOf / saveProblem` and `Repository.quickAdd`: the confirmation is bound to the draft and its exact matches, clears when they change, and the transaction rechecks library and in-batch duplicates before any write (all or nothing).
3. **F03** `HttpFetch.allowed / redirectTarget / readCapped` and `Metadata.search(..., net)`: every Quick add look-up (links and the search by name) uses the safe transport; ports and user info refused in redirects; the normal Add search keeps its old transport (`LegacyFetch`).
4. **F04** `QuickSaveGate` and `QuickAddScreen.save / cancel`: one save, no cancel / back / edits while saving, save on the app scope with the outcome kept across a turned phone, failure recovers with the drafts kept, no duplicate submission.
5. Evidence: 473 unit tests (14 new), the targeted emulator run (update from build 180, core set, B19 checks incl. the new F01 UI check and F02 device checks), and the one unreproduced B04b hero read-back mismatch in the run before (report §3): is recording it as not reproduced acceptable?
6. Room v5, backup format 8, D60, D62 and rewards unchanged.

Return: score, any remaining defects, and accept or a short fix list.
