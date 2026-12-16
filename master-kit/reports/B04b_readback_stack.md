# B04b hero read-back on a throwaway Supabase stack (D505–D509)

**Owner, 2026-12-16 12:56 UTC:** "the hero read back test can use a throwaway". Hosted staging (D280) waits for a free
Supabase slot, so this builds the read-back and release rehearsal on a disposable **local** Supabase stack instead.

**Risk:** LOW-RISK (test tooling only: no app code, no save format, no migration, no hosted change). It exercises sync,
so it gets a ChatGPT pack (coordinator). `.github/workflows/stack.yml` makes the PR owner-merged.

## What was added
| File | What |
|---|---|
| `scripts/supabase-stack.sh` | `start <env-file>` / `stop`. Supabase CLI 3.6.0 (pinned) in a new empty temp folder; real Supabase Postgres image, GoTrue, PostgREST, Kong on 127.0.0.1; unused containers excluded; never linked; hosted-login variables removed from its environment; local demo keys written to a mode-600 file, never printed. |
| `app/src/test/java/com/hobbies/tracker/cloud/StackRehearsalTest.kt` | Ordered steps s1–s8 on one stack (below). Skipped without a stack; fails when `HOBBIES_STACK_REQUIRED=1` and there is none. |
| `.github/workflows/stack.yml` | "Hero read-back rehearsal": runs on `claude/**` pushes that change migrations, deploy-later SQL, `cloud/`, `rpg/` or this tooling. Requires 8 tests, 0 skipped, 0 failed; always stops and deletes the stack. |

## The rehearsal (release order of RELEASE_GATE "B04b closeout")
1. **s1** Fresh stack guard (D509), the 3 original migrations, two made-up users created and signed in through GoTrue (real JWTs).
2. **s2** An old client writes a legacy profile straight into `records` (hero with seed 2^53+1). User B sees none of A's rows and can't write into A; the anon key alone sees and writes nothing.
3. **s3** B04b migration (rows unchanged) → rollback script (allowed: no B04b client wrote; rows unchanged; old direct writes still work) → migration again → P4-06 (`wire` 1).
4. **s4** The **real phone code** (SyncEngine + HttpRemote + Http) meets the legacy profile (`Needs(recovery)`), restores a synthetic save and runs "Replace my online profile" with a ~140 KB today-shaped hero (format-20 fixture decoded by today's code + wardrobe + card book + 2,000 claimed + 1,400 multi-byte log lines). Read-back: `CloudRows.same`, raw seed digit for digit, no U+FFFD, no `replace-check-` copy, today's decoder returns exactly `Ledger.forCloud(hero)`; legacy rows archived.
5. **s5** A second phone recovers the same hero; the first phone reconnects read-only and never writes it.
6. **s6** Direct hero write with the owner's own JWT ignored; all six `hobbies_*` functions refused to B for A's id and to anon (401/403 + 42501), A's own head answers; B can't read A's archive; every owner-rights function pins `search_path`.
7. **s7** Strict step last: the same direct write accepted just before is refused after (401/403 + 42501); a third device recovers and becomes the writer; the hero writer's change reads back exactly, seed kept.
8. **s8** The rollback script now refuses ("roll forward") and leaves the trigger; the replaced legacy profile (hero included) is in `records_archive`, readable by its owner.

## Evidence (this session, local Docker; CI run of record on the PR)
- Positive: fresh stack, `tests="8" skipped="0" failures="0" errors="0"`, all eight `STACK-REHEARSAL ok` lines.
- Failing-first: a temporary database trigger (not committed) that turns one `·` into `��` in the hero made s4 fail with
  `The online profile was replaced, but checking it found a difference (rpg:hero: log[699] (text vs text))` — the B19
  symptom shape; s5 failed after it. Comparison not weakened.
- Guard: a second run on the used stack refuses ("the stack already has users (not fresh); … Hobbies tables");
  `HOBBIES_STACK_REQUIRED=1` without a stack fails ("must run here"); without both it is skipped.

## What it does not prove (stays open)
- The B19/B04b **real-save** replace in the Ultimate Bug Check: synthetic evidence only. Whether this replaces it is the
  owner's decision at the Ultimate Bug Check; the RELEASE_GATE box stays open.
- Hosted staging (D280): e-mail-link sign-in, Realtime, the real website and connector, hosted grants. Not covered.
- Local dev only: in the cloud session the CLI's PostgREST image (ECR/GHCR blobs) was blocked by the network policy and
  was pulled from Docker Hub instead; CI pulls normally.

## Reviewer checklist (R1–R6, INDEPENDENT_REVIEW.md)
R1 older data wins: no app logic changed; s4/s5 assert the phone's hero wins online and the old phone stays read-only.
R2 crash mid-save: not in scope (existing `SyncEngineDbTest` closeout tests). R3 paid twice: no rewards logic touched.
R4 loose import: the read-back is compared with `CloudRows.same` (exact strings and arrays), then decoded by today's `RpgState` serializer and compared with the hero sent.
R5 ID stability: no IDs changed; P4-06 wire applied in order. R6 privacy: made-up users (`example.invalid`), no keys in the repo or log.

## Fidelity limits
- The phone's LocalSave is the in-memory test double (`MemLocalSave`): its hero summary is a stub (`{"level":3}`), not
  `RpgStore.cloudJson`'s full summary. The hero body is today's serializer + `Ledger.forCloud`, as in the app.
- The workflow is not a required merge check (changing that is a merge-rule change for the owner) and has no manual
  trigger (rule 12); a release-candidate run needs a push that touches its paths, or the owner's explicit dispatch request.

## Reviews (rule 19, LOW-RISK = one round)
Two fresh-context reviewers: **A 9.2, B 9.3** (accept with a short fix list, no blocker). Applied: refusals now need
401/403 + 42501 with positive controls (s2, s7), all six functions checked for another account and anon (s6), owner-rights
`search_path` check over every function with a non-zero count, `Needs(recovery)` asserted, rollback refusal after B04b
writes (s8), more workflow paths (Http.kt, data/, build.gradle.kts, the fixture, FakeProgressStore), script hardening
(status piped not on the command line, all hosted variables stripped for `init`, delete only a `hobbies-stack` folder),
wording. Re-run on a fresh stack: 8/8 green. CI run of record on the PR head.
