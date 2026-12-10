# ChatGPT review prompt — P4-09b (paste into the Hobbies ChatGPT project chat)

Please review batch **P4-09b — durable financial journal, mock providers only** of the Hobbies app (public repo
enmaar/hobbies-app, branch `claude/project-thread-ttzlme`, pull request into `integration`).

Why you: under D144 this LOW-RISK batch gets one external review because it adds the ID kinds `apr`, `fint`, `fatt`,
`frec` (wire version stays 1). Approved design: `master-kit/reports/P4-09a_design.md` (D131–D138); build plan:
`master-kit/reports/P4-09b_plan.md`; report with all evidence: `master-kit/reports/P4-09b.md` (attached).

Please check, against C02 (F01–F06) and P4-09a §9/§13:
1. Can money be over-reserved, sent twice, forgotten, released while uncertain, or rewound by a save restore? (`finance/journal.sql`, `finance/gateway.mjs`, `finance/reconcile.mjs`)
2. Is "every state is a view over the hash-chained ledger" an acceptable reading of "rows are rebuildable caches", and is the chain/export/recovery sound? (`finance/verify.mjs`, `journal.sql`)
3. The two mandatory §13 preconditions: Claude can't open/approve the owner-only `lab` branch or its environments (`.claude/hooks/guard.py`, `scripts/lab-workflow-check.mjs`, `.github/workflows/lab.yml`); INTENT / INTENT_STATUS / LATE_ANSWER are chained events.
4. The new ID kinds and their shared fixture (`web/ids.js`, `supabase/functions/hobbies-mcp/ids.ts`, `app/.../data/Ids.kt`, `test-fixtures/p4-06/ids-golden.json`, `master-kit/WIRE_CONTRACT.md` §6): any clash with D125–D130?
5. Anything in the deferred list (report, last section) that you think must be fixed now rather than before P4-13.

Rules: score out of 10; ≥ 9.0 accepts unless a finding is a financial, data-loss, security or privacy risk; other
findings go to `DEFERRED.md`. Not yet executed by design: the owner's Neon install and multi-day re-check (acceptance
criterion 4). G07 stays OPEN; no spending is authorized by this batch.
