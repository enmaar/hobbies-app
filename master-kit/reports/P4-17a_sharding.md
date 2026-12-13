# P4-17a (part): full emulator run in three shards (D164)

**Status:** built early; technically ACCEPTED 2026-12-13 (D110: reviewers A 9.4 / B 9.3, fix list applied); full run 49161869445 green; PR #37 waits for the owner's fold-in. Authorized by the owner 2026-12-13 20:03 UTC ("Yes", thread "Build the 3-part
full test run"), as the tooling part of P4-17a under D164 (plan `reports/P4-17_prep.md` §5). The C06 slice and P4-17b
stay NOT AUTHORIZED. **Risk: LOW-RISK** (D144: CI and test script only, no app code, no backup format, migration,
signing or release). Review: two internal reviewers (D110); no ChatGPT review (no sync, IDs or save format).

## What changed
| File | Change |
|---|---|
| `.github/workflows/smoke.yml` | A FULL run (`[smoke]` without `[smoke-only:…]`, or a manual run) starts three emulator jobs side by side (matrix `shard: 1, 2, 3`, `fail-fast: false`); a targeted run stays one job (`shard: 0`). Each job gets `SMOKE_SHARD`; logs are uploaded per shard. New job "Full run result (all shards)" is green only when every shard of that commit is green. |
| `scripts/smoke-select.sh` | Shard lists `SMOKE_SHARD_1..3`; `smoke_shard_of` (a section named in no list runs in the last shard, so a new batch's section is never lost); `smoke_shard_check` (lists name only real sections, each once); `smoke_runs` (quiet) and `smoke_want` (logs which shard runs a skipped section). Self-test: union of the three shards = exactly every section, in order; no section twice or missing; P4-02's counted sections share a shard; shard/targeted mistakes stop the run. |
| `scripts/smoke.sh` (run fixes) | The first sharded full run (§Run) found stale checks no targeted run reaches: 12 "backup is the current format" checks still expected **13** (the app writes 15 since P4-14b). They now compare with the app's own `BackupFormat.CURRENT` (read from the source at the start of the run; P4-14b's own check still pins 15). The B25 release scenario on the older build is no longer started a second time when its first answer is late (`hook_late`): on Hobbies Test 228 the retry ran it twice over itself, and the release update check then read the wrong titles. |
| `scripts/smoke.sh` | Log line `SMOKE MODE: FULL (shard n/3): core set + sections …`. Shard 1 always starts its update test from **Hobbies Test 228** (Phase 3) and FAILS if that build can't be downloaded (never a quiet "not run"). "Core +1" runs in every job that doesn't run B03b (targeted runs as before, shards 2 and 3). |
| Docs | RELEASE_GATE item 2 (what counts as a FULL run), TESTING.md, root CLAUDE.md rule 22 (one clause), DEFERRED (33-minute row Done), EXECUTION_ORDER, DEVELOPMENT_LOG. |

## Shards (balanced by measured section times)
Times from run 48349326404 (last full run, 2026-12-09) and the newest targeted run of each later section. Core set
(update test + startup + backup round trip) ≈ 7.5 min in every shard.

| Shard | Sections | Sections ≈ | Job script ≈ |
|---|---|---|---|
| 1 (from Hobbies Test 228) | B03a B03b B04a B17 B18 B19 B20 B21 B22 B23 B24 B25 B04b B05a P4-02 Screenshots | 14.5 min | 22 min |
| 2 | P4-03 P4-04 P4-05 P4-07 P4-09b B12-B14 B15-B16 P4-10 P4-14b | 12.5 min | 20 min |
| 3 (+ unlisted, e.g. P4-15) | P4-10m P4-11 P4-12 P4-13 P4-12b P4-13b | 12.5 min (+1.5 P4-15) | 21.5 min |

Why this split: P4-02's totals (`p402_exact` ≥ 7, `p402_source` ≥ 6) count checks in B02b (core), B04a, B19, B20, B21 and
B04b, and B20 hands `p402_prev_backup` to P4-02 (the only cross-section variable found by a scan of `smoke.sh`), so they all
stay in shard 1. The old Phase 1–3 sections stay together and keep their order, and shard 1's update test from 228 sends
them the same older-build data they were written for. Each shard keeps the `smoke.sh` order. The `timeout 33m` script limit
and the 45-minute job limit stay; each shard uses about two-thirds of it.

## Evidence
- `bash scripts/smoke-select.sh --self-test`: 32 checks, 0 failures (a whole-name check added after review; mutating it to substring matching turns it red) (also against the P4-15a branch's `smoke.sh`: P4-15
  goes to shard 3, union still exact).
- `python3 .claude/hooks/test_hooks.py` 97/97; `bash scripts/check-test-hooks.sh --self-test` ok; `bash -n scripts/smoke.sh`.
- Real sharded FULL run: see §Run below (filled in after the run).

## Notes from the review (D110: A 9.4, B 9.3, accepted with a short fix list)
- **Shard 1 margin:** about 22 min normally, 27 min when the old 228 build is slow to answer its first hooks; still inside 33 min. If it grows, move one or two B sections to shard 2.
- **B20's older-build checks** run from 228 in a full run (before: from the newest test build); the newest-build update is still checked in the core set of shards 2 and 3 and in any targeted B20 run.
- **Shards 2 and 3** start from the newest Hobbies Test of another commit, which may come from another branch (run 49161869445: 408, P4-15a). Pre-existing behaviour; DEFERRED row added.
- **`hook_late`** was not needed in the final run (B25 on 228 answered first time); checked by reading. If it ever gets no answer, the release upgrade checks fail loudly.
- Fixes applied after review (no app code, script comments and self-test only, so run 49161869445 stays the evidence): whole-name self-test, stale "format 13" comments, this report, the DEFERRED row.

## Cost
`enmaar/hobbies-app` is public, so GitHub-hosted runners cost nothing. Runner time for one sharded full run: about
3 × 30 min ≈ 90 runner-minutes (the same as one long job would need), plus one minute for the result job.

## Run
| Run | Commit | Result |
|---|---|---|
| 49157727053 | `6120445` | All 3 shards stopped at the selector self-test: CI sets `SMOKE_SHARD`, and the self-test's targeted-run checks ran sharded. Fixed in `78e07c9` (the self-test starts unsharded). |
| 49157903748 | `78e07c9` | Shard 3 **green** (script 20:22–20:40, 0 failures). Shard 2: 2 failures, shard 1: 13 failures, all in the test script, none in the app: 12 stale "format 13" checks (P4-03, P4-07, B03b, B18–B25, B04b) and 3 release-update checks from 228 after the doubled B25 scenario (all other 228 → now update checks passed: P4-07 first-ledger checkpoint, release file v1 → v3, data kept). Shard script times: 1 ≈ 27 min (from 228, 4 hook time-outs on the cold old build), 2 ≈ 16 min, 3 ≈ 23 min (20:17–20:40). |
| **49161869445** | **`1a38780`** | **All 3 shards green, "Full run result (all shards)" green = the evidence of record.** Shard 1 from 228: 19/19 release-file upgrade checks OK, P4-07 first-ledger checkpoint OK, B20 older backup format 11 restored exactly, P4-02 summary 7 exact / 6 source checks, 0 failed. Script times 21.7 / 21.3 / 21.0 min; jobs ≈ 27–28 min (limits 33 / 45 min). Build APK + unit tests on the same commit: run 49161869433 green. |
