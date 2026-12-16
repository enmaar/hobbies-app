# D540: emulator update step broken by lab builds (2026-12-16)

**Risk:** LOW-RISK (CI script only; no app code, save format, sync or IDs).

## Symptom
Every targeted emulator run since about 14:50 UTC failed in the core set: on the older build, `test_p411 register` gave no
answer (the first `test_create_hero` timeout is the known cold-start retry), then "P4-13 update: the older build's library.db could not be copied" (for example
job 153535772486, PR #154).

## Cause
`scripts/smoke.sh` picked "the newest `hobbies-test-*` release" as the build to update from. Since about 14:45 UTC the
newest releases came from the paid-art lab branches (hobbies-test-954, 955, 958, 960: `claude/project-thread-2i1twx`,
`claude/media-cards-lab-*`). Those branches split off at P4-10 (2026-12-11) and still carry that old app: it has no
`test_p411` hook (P4-11) or later hooks, so the number-gated checks (`>= 333` etc.) waited for answers that never came.
Nothing merged into `integration` caused it; hobbies-test-957 (integration line) still worked.

## Fix
The update test now takes the newest release whose commit contains the P4-11 commit `33aabfe` (GitHub compare status
`ahead` or `identical`); `behind`/`diverged` (lab line) is skipped with a log line. `[smoke-from:hobbies-test-N]` and the
D164 Phase 3 baseline shard are unchanged. If the API can't answer, the old behaviour (newest release) stays.

Local check against the live release list: hobbies-test-960 (lab) skipped, hobbies-test-959 (P7-01+02 branch) picked.

## Review (two internal reviewers, one round)
Reviewer A 9.2, reviewer B 9.3, both ACCEPT WITH MINOR FOLLOW-UP. Applied: release list read with `per_page=100`; a
candidate tag must look like `hobbies-test-N`; only `ahead`/`identical` accepts, an API error accepts with a log line
(old behaviour), and when every recent release is a lab build the update test counts as FAILED instead of a silent
NOT RUN. Deferred (DEFERRED.md): the number gates (`>= 333` etc.) still assume one app line; a future lab branch cut
after P4-11 would need a later anchor or an ancestor-of-integration rule.

Also checked: hobbies-test-915 (thought to be a flaky case) is a lab build too (`diverged`).

## Evidence
Targeted emulator run on the head commit (core set + P4-11): see the PR checks.
