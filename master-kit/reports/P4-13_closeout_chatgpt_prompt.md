# P4-13a closeout: prompt for the ChatGPT verification

Paste this into the same ChatGPT chat that gave the 7.6 review, with the attached diff (`P4-13a_closeout.diff` =
`git diff dc28c0a 70596d8`) and the report section `reports/P4-13.md` §9.

---

P4-13a closeout of your review (7.6, CLOSEOUT REQUIRED, F01–F08). Final code `70596d8` = Hobbies Test 359.
Please verify ONLY that F01–F08 are closed on this code and that the fixes broke nothing. D154, backup format 14 and the
additive Room migration are unchanged. Mock providers only; no spending, no Neon operation; G07, G08, G10 stay open.

What changed (details and the proof for each item in §9):
- F01: `fin.reserve` is a wrapper; a `gen:` try whose attempt was SENT (or is still open) never reserves again, inside the
  journal lock, also after DISPOSED or RELEASED; lab intents keep their retry. One deliberate narrowing, found by our
  internal verification: an attempt released WITHOUT ever being sent (lease ran out after a crash, refused before sending)
  reached no provider and cost nothing, so it does not use up the try. Please judge this.
- F02: strict, never-NULL field check; the key is rebuilt in SQL including the entitlement hash; a job id is bound to its
  request across batches (its own try 2 and a second phone's new job id still work).
- F03: a late answer after a disposal is kept (no money moves) and delivered; try 2 waits while try 1's declared bytes are
  missing; `fin.cancel_job` is one locked step that never cancels a try whose picture has arrived and reports sent, held
  and spent cents exactly.
- F04: registration and download are bound to the pass's restore generation and save history under the library lock
  (`registerIf` / `fetchIf`); network waits stay outside; stale results keep their charge and come back in their own save.
- F05: pending or under-owned rows of READY jobs are repaired without a new request; the version search keeps its place.
- F06: batches of at most 500 in priority order, each recorded before sending.
- F07: `already` only for a verifying chain and an exact installed contract (all function bodies, security modes, grants).
- F08: exact costs of the damaged try and its second try; before/after fingerprint of every picture row and owner ref.

Evidence: failing-first (finance 8 failed on the old code, CI 48960184238; phone 5 failed on the old queue code,
CI 48961565069; round-1 internal tests 5 failed before their fix). Final CI 48962713737: 1144 JVM tests, 0 failed; finance all
green (p4-13 42/42). Targeted emulator 48962713732 from Hobbies Test 346: v1 → v2 kept 36 rows, fingerprint identical,
costs 4/0 + 4/0, P4-13 checks 0 failed, core set OK. Internal verification: 8.4/8.4 → fixes → 9.3/9.3 ACCEPT.

Answer with: a score, ACCEPT / ACCEPT WITH FOLLOW-UP / CLOSEOUT REQUIRED, and per finding closed or not (with the sequence
if not).
