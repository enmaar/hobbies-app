# B04b closeout — ChatGPT independent review (sent by the owner, 2026-12-01)

Batch: B04b — Reliable, recoverable sync. Risk classification: RISKY. Assessment: 9.2/10.
Verdict: accept with targeted fixes and verification before formal acceptance.

Approved: the general synchronization architecture, durable operation records, transactional outbox, server-side
operations, revision cursors, tombstones, whole-hero synchronization, writer ownership, recovery choices, backup format 6
and isolated PostgreSQL testing approach. Existing evidence accepted: 257 unit tests, 31 database checks, 20 connector
checks, 23 phone sync-engine tests, the final targeted emulator run and the owner phone test on build 127.
Do not redesign successful components.

## 1. Owner decisions
Approve D36–D43 and D45 subject to the safeguards below (the owner sending this prompt records that approval).
- D36 No automatic merge of different save histories.
- D37 Recovering the online profile transfers hero ownership, with clear confirmation.
- D38 Latest absolute correction to arrive wins for progress fields only. Verify stale offline corrections and preserve recoverable data where appropriate.
- D39 Deletion wins, with a genuinely recoverable copy of conflicting unsent changes.
- D40 Retain operation records and tombstones indefinitely for the current personal-use scope.
- D41 Use hero timezone history and the documented fallbacks.
- D42 Backup format 6 approved.
- D43 Higher numeric ID blocks approved, provided concurrent allocation, collisions, references and JavaScript safe-integer limits are handled correctly.
- D45 Using the online profile may replace unsent local changes only after clear confirmation and creation of a verified, recoverable safety copy.

**Revise D44.** Do not allow a successful online progress update to permanently omit its associated activity log. If an
offline activity conflicts with a deleted or colliding session ID: preserve the operation, progress and associated activity
history together; do not silently resurrect a deleted log; do not apply half of an activity and discard the other half; use a
safe conflict policy and a recoverable record where automatic resolution is impossible; preserve stable reward identities and
prevent duplicate payouts; explain the outcome clearly. Smallest safe implementation; no global re-keying.

## 2. Investigate the intermittent backup fingerprint mismatch (run 78)
Investigate the actual cause; prefer deterministic concurrency tests and fault injection: startup overlapping restoration,
reward processing in progress, incoming cloud sync, pending operations, restore verification before/after legitimate reward
settlement, recovery after process termination. Distinguish exact persisted-state restoration from later legitimate derived
reward processing. Smallest reliable correction if real. Do not weaken the assertion or rerun until it passes.

## 3. Failed-restore outbox preservation
Verify: a failed or interrupted local restore cannot silently erase unsent operations; rolling back recovers the previous save
and its pending sync state; a successful save-history replacement prevents replay of abandoned operations; restoring or
recovering online data never silently discards unsent changes without the D45 confirmation; failure/cancellation at each stage
leaves a coherent recoverable state. The internal rollback copy may keep device-local metadata that never appears in portable
exports. Add targeted regression tests.

## 4. Operation identities across save histories
Test: success with lost response then retry; profile replacement before that retry; restoring an older backup whose operation
records differ from online; a new legitimate operation after replacement; reusing an id with different parameters; stale
devices retrying from an abandoned epoch. A cached success must not acknowledge an operation whose effect is absent from the
current history; validate the epoch before accepting or acknowledging writes. Document the exact idempotency scope.

## 5. Distributed concurrency and pending changes
Verify: incoming changes can't silently overwrite pending local progress; pending increments not counted twice on ack; a stale
offline absolute correction follows D38 without destroying unrelated newer activity; conflicting numeric ids can't overwrite
unrelated records or break references; concurrent queue changes keep one current title per moment; cursor paging can't skip
rows when a multi-row transaction crosses a page boundary; failed page persistence can't advance the cursor; explicit undelete
preserves or safely reconstructs related records. Real isolated database tests where the server is involved.

## 6. Hero ownership and coherence
Verify: every authoritative hero write checked against the current writer and ownership generation; an in-flight write from an
old device refused after transfer; a transfer while another phone settles rewards can't create an inconsistent hero; recovery
obtains coherent hero + history; claimed rewards can't suppress missing inventory and unclaimed ones can't pay twice; the
recovered phone doesn't generate or publish a replacement hero before recovery and ownership are established; the previous phone
can't keep making uncommunicated purchases/payouts once its ownership loss is known. Test with the isolated database.

## 7. Recovery copies and staged replacement
Prove recovery copies are useful: documented and tested recovery procedure; integrity validation; recoverability of the previous
online profile and unsent local changes; consistent snapshot for preview and copy; staged replacement checks unique records,
completeness, account ownership and expected revision; failure leaves the old or the fully committed new profile; retrying an
interrupted replacement can't create extra epochs or duplicates; the hold is lifted only after verification. No new recovery UI
unless necessary.

## 8. Production migration and staging safeguards
Keep the additive migration. Strengthen the plan for the interval when older clients still write directly to tables; verify or
gate: older clients bypassing op ids or epochs; older clients overwriting a newer hero; legacy direct writes bypassing
concurrency protections; ordering and compatibility; the strict migration and disabling unsafe legacy writes; rollback without
reopening resurrection, lost updates or hero corruption (prefer tested rollback or forward repair); access controls, RPC
authorization, account isolation. Add a mandatory staging checklist to RELEASE_GATE.md (real Supabase Auth and PostgREST, real
JWT identity and isolation, RPC permissions/grants/security definer, real website and connector, Realtime disconnect/reconnect,
concurrent writes and lost responses, migration with representative legacy synthetic data, new/old client compatibility, backup,
restore and new-device recovery, safe handling of production secrets). No paid staging, no account changes, no deploys without
owner approval. Staging may stay deferred to the release gate and must not be reported as passed.

## 9. Testing policy
Amended D32, RISKY: unit tests on every change; keep all 257 tests unless an approved behaviour correction requires an update;
targeted regression tests; real isolated database tests for transactions, concurrency and authorization; if application logic
changes, one targeted emulator check on the final code plus the core checks; otherwise keep the build-127 evidence. Don't rerun
unrelated historical checks. Keep test-only endpoint isolation and all B02a–B04a safeguards.

## 10. Closeout report
Concise confirmation: (1) results of each targeted verification, (2) defects found and corrected, (3) D44's final policy,
(4) root cause/evidence for the restore mismatch, (5) updated unit and isolated-database test counts, (6) targeted emulator
results if required, (7) updated test APK info, (8) remaining limitations and release blockers, (9) any necessary owner phone
checks, (10) final acceptance recommendation. Update ROADMAP, REQUIREMENTS, DECISIONS, DEVELOPMENT_LOG, RELEASE_GATE. Don't
repeat the whole report. Don't begin B05a, merge, deploy, touch production Supabase or the real save, or release. Wait for owner
approval.
