# P7-04b hosted staging rehearsal (D280, AC13–AC15) — 2026-12-19

**Result: 20 of 20 checks passed on a real hosted Supabase project.** Synthetic data only; the live project was never
touched (rule 8). Decision record: **D780**. Owner OK: "You have my final ok" (2026-12-19 14:36 UTC, thread "Run the
Hobbies server test (sakura pause)").

## What ran where
- **Staging:** a temporary free Supabase project (eu-central-1, $0) made for this run only, then paused and left for the
  owner to delete (the Supabase connector has no delete). To free the free-plan slot, the owner's other project was paused
  for the run and restored right after.
- **Release order on staging = the P7-13 launch order:** L2.1–L2.2 the five `supabase/migrations/` files → **base**
  checks → L2.3 `deploy-later/20261217120000_p704b_hero_guards.sql` → **guards** checks → connector-shape probe (a
  throwaway Edge Function, `scripts/staging-probe/`) → **probe** check → L4b `deploy-later/20261217120100_p704b_wire2.sql`
  → **wire2** check → L6 `deploy-later/20261201130000_b04b_strict.sql` → **strict** checks.
- **The SQL applied is byte-for-byte the repository's:** staging fetched each file from `raw.githubusercontent.com` at
  commit `8440135e` and its SHA-256 matched the local file before it ran (8 of 8).
- **How the checks talk to staging:** `scripts/staging-rehearsal.mjs` over HTTPS only: real GoTrue password sign-ins of two
  made-up users (made by SQL on staging, no mail sent), real JWTs, the real PostgREST API, real hosted grants and
  row-level security. No service key leaves the server (the connector shape runs inside the probe function). The script
  refuses the live project ref and any URL that isn't `https://<ref>.supabase.co` or a local stack.
- **Dry run first:** the same sequence passed 19/19 on a throwaway local Supabase stack (`scripts/supabase-stack.sh`)
  before the hosted run, so the hosted part took about 15 minutes.

## Checks (all `STAGING ok`)
| Step | Check | AC |
|---|---|---|
| base | real sign-in: both users get a real GoTrue JWT (role authenticated, own `sub`) | 13 |
| base | anon can't call `hobbies_head` or read records | 13 |
| base | wire 1 before the drafts (L2.2 check) | 14 |
| base | old phone 1.0.77 shape: a direct table write still works before the strict step | 14 |
| base | new phone: `hobbies_write` creates a title and the first hero (no `heroFormat` = 1) | 14 |
| base | no cross-profile access: B reads none of A's rows, can't name A's profile, can't insert or patch into it | 13 |
| guards | concurrency: two edits from one base at once → exactly one applied, the other a conflict | 13 |
| guards | lost connection: the same operation again (same op id) → `duplicate`, nothing written twice | 13 |
| guards | conflict: an edit from an old base after a newer change is refused | 13 |
| guards | remote delete: a deleted title stays deleted against a stale edit; the hero can't be deleted, not even by a direct write (D600) | 13 |
| guards | stale backup / older app: an older or unreadable `heroFormat` never replaces a newer hero (D602) | 13, 14 |
| guards | an old save history (epoch) → `epoch`, nothing written | 13 |
| guards | another phone isn't the hero writer → `not_writer` | 14 |
| guards | hero read-back over HTTPS: the 64-bit seed comes back as the same digits (R4); the head shows the allow-list only (D604) | 14 |
| guards | `hobbies_hero_read`: own profile only; B can't read A's; anon refused | 13 |
| probe | connector shape (service role + `p_user`, source claude): writes for that user only; refused without a user | 14 |
| wire2 | head answers wire 2 / wireMin 2; wire-2 phone writes still apply | 14 |
| strict | a direct table write is refused (42501); `hobbies_write` still applies; reads still work | 14 |
| strict | a new current pick moves the old one to Up next: one current pick per moment | 14 |
| strict | after every step the hero still reads back exactly (seed digits, format 2, own profile only) | 13, 14 |

**AC15:** the script and the probe refuse the live ref; synthetic users and data only; nothing deployed to the live
project; the B04b real-save release blocker stays **OPEN** (this run uses made-up saves; the owner decides at the
Ultimate Bug Check).

## Hosted Security Advisor (after all steps)
- WARN "signed-in users can execute SECURITY DEFINER functions" for the eight `hobbies_*` functions: **by design**
  (every one resolves the caller through `hobbies_caller` and refuses other profiles; proven above). Note:
  `hobbies_caller` itself is callable over `/rest/v1/rpc/` and only returns the caller's own id or refuses; a later
  tidy-up may revoke it from `authenticated` (DEFERRED, low).
- INFO "RLS enabled, no policy" on `hobbies_wire`, `pair_codes`, `restore_stage`: by design (reached only through the
  functions). `zz_staging_files` was the run's own helper table.
- WARN leaked-password protection off: a project setting; the apps use e-mail links, not passwords. Optional switch-on
  for the live project at L3 (owner settings).

## Not covered here (unchanged)
E-mail-link sign-in mail delivery, Realtime delivery, the real web page and the real `hobbies-mcp` / `hobbies-pair`
deployments (their request shapes are covered by the Node/DB CI jobs and by the L3 live checks), and the real phone app
build against staging (the staging-only Hobbies Test variant was not needed: the phone's request shapes are replayed).

## Clean-up
Staging project paused right after the run (no data of value, synthetic only); the owner deletes it in the Supabase
dashboard (one tap). The owner's other project was restored and checked `ACTIVE_HEALTHY`. The temporary network
allowance for the staging host can be removed afterwards.
