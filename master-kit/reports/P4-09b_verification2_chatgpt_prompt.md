# ChatGPT verification prompt: P4-09b closeout, second verification (paste into the Hobbies APK project chat)

You verified the P4-09b closeout at 8.6/10, BLOCK, with three bounded corrections (zero/partial invoice lines,
invoice-first free refusal, import binding + post-export spending). Verify only those three, on the corrected commit,
against the executed evidence. Do not re-review the rest. Under D73 9.0+ accepts, never with an open critical financial,
privacy or security failure.

- Repository enmaar/hobbies-app, branch `claude/project-thread-ttzlme`, corrected commit = the branch head (`7e0f0b1` or
  a later docs-only commit). Report: `master-kit/reports/P4-09b_closeout.md` §8.
- Read: `finance/journal.sql` (`recon_line`, `v_money`, `settle_from_usage`, `dispose`, `release`, `reserve`,
  `resolve_charge`, `finish_import`), `finance/gateway.mjs`, `finance/reconcile.mjs`, `finance/verify.mjs`,
  `finance/tests/closeout.test.mjs` (33 cases; the new ones are at the end).
- Your required tests: 5¢ settled + zero line + replay + complete invoice with exact spent/available after each step
  (plus the same for attempts in flight or held); invoice-first refusal through the gateway with one provider call, and
  refusal-first still green; approval allowance used after the export, a line without idempotency key, a valid shorter
  export against the kept head.
- Design choices to check: a line is "final" only when the provider marks it; until then a pending line counts at once
  (and freezes above the worst case) but never lowers a liability. Unidentified post-export charges block every send to
  that provider until the owner attributes them to a live approval (`fin.resolve_charge`).
- Executed: all finance test files green (12, 6, 10, 15, 7, 9, 9, 33, 4, restart 1+1), hooks 97/97, checker 58/58;
  failing first on the previous code. Internal: 8.4/8.3 -> 8.5/8.4 -> owner-approved bounded fix 9.3/9.3. No app code,
  so no emulator run (owner's choice). Owner AC4 pending, G07 OPEN.

Output: score, verdict (ACCEPT / ACCEPT WITH FOLLOW-UP / BLOCK), per-correction table with evidence, and only bounded
corrective instructions if something is not fixed.
