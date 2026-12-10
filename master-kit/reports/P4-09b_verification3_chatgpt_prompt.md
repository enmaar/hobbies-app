# ChatGPT verification prompt: P4-09b, third verification (paste into the Hobbies APK project chat)

You verified the P4-09b closeout a second time at 8.8/10, BLOCK (correction 1 closed), with three remaining changes:
late free refusal after a gateway timeout; the unresolved-provider block in `mark_sending`; explicit owner resolution
of unkeyed recovered charges counted once on the chosen approval and account/window. Verify only those three, on the
corrected commit, against the executed evidence. Under D73 9.0+ accepts, never with an open critical financial,
privacy or security failure.

- Repository enmaar/hobbies-app, branch `claude/project-thread-ttzlme`, corrected commit `90b55df` (later commits are
  docs only). Report: `master-kit/reports/P4-09b_closeout.md` §9.
- Read: `finance/gateway.mjs` (timeout path), `finance/journal.sql` (`release`, `mark_sending`, `_provider_blocked`,
  `reserve`, `resolve_charge`, `committed_of`), `finance/verify.mjs` (RESOLVE in the rebuild),
  `finance/tests/closeout.test.mjs` (37 cases; the newest are at the end).
- Your required tests: timeout → invoice settles 4¢ → delayed free refusal (4¢ kept, one contradiction, frozen, one
  call); a reservation made before an unidentified charge sends nothing after an ordinary unfreeze, before attribution;
  a null-job resolution and a provider shared by LAB and CREATION with child and parent balances and the call count.
- Also: a reservation of the very job the owner names never sends; "unrelated" is refused for an app-keyed line; a
  resolution that passes an account ceiling freezes.
- Executed: all finance test files green (12, 6, 10, 15, 7, 9, 9, 37, 4, restart 1+1), hooks 97/97, checker 58/58;
  failing first on the previous code. Internal: 9.3/8.9 -> one fix -> 9.3/9.3. No app code, no emulator run. Owner AC4
  pending, G07 OPEN.

Output: score, verdict (ACCEPT / ACCEPT WITH FOLLOW-UP / BLOCK), per-change table with evidence, and only bounded
corrective instructions if something is not fixed.
