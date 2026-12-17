# P7-04b server drafts (D600-D604)

**Date:** 2026-12-17 · **Risk:** LOW-RISK (D144: function-only SQL drafts, no data migration, nothing deployed) · sync →
two internal reviewers + one ChatGPT review (rule 19) · **Owner-merged** (touches `supabase/` and `build.yml`).
**Scope:** only the server drafts of P7-04b (design `reports/P7-04_design.md` §4.2, §4.3, §4.5; DEFERRED P7-04a-2..-4,
-6, -7; P4-06 review round 1). The staging Supabase project and the staging app variant (D280, AC13-AC15) are **not**
part of this and stay unauthorized; the hosted staging waits for the free Supabase slot.
**Rule 8:** the live Supabase project was not touched. Everything ran on a throwaway local PostgreSQL 16 with made-up
users (the `disposable-db.mjs` positive check: opt-in, local host, superuser, no Supabase schemas).

## What was drafted

| File | What |
|---|---|
| `supabase/deploy-later/20261217120000_p704b_hero_guards.sql` | D600-D604 below. Functions and one trigger only; no table, column, row or id changes; safe to run twice. |
| `supabase/deploy-later/20261217120100_p704b_wire2.sql` | Server wire version 2 (`wire` and `wireMin`), never lowers a higher value. The **last** server step. |
| `supabase/tests/p704b-db.test.mjs` | 21 checks on a throwaway database (applies every migration, then both drafts twice). |
| `.github/workflows/build.yml` | Runs that test in the existing isolated-database step. |

- **D600 no rpg deletes.** `hobbies_write` answers `invalid` for any `rpg` delete (the writer too; no tombstone is made
  for a missing row). Trigger `records_keep_rpg` (runs before `records_rev`) refuses an `rpg` row becoming deleted by
  any path: a signed-in user's direct write, the service role, a deleted insert. Undelete stays possible.
  Closes P7-04a-4 and the cause of P7-04a-3.
- **D601 per-row `invalid` numbers.** The checks of `records_check_ids` (unsafe new number, own `id` disagreeing,
  unsafe `itemId`) now give a per-row `invalid` (nothing written) instead of an error for the whole call. `merge` keeps
  the trigger as its backstop (its written fields are known only later); a create onto an existing number stays
  `conflict` (D127). The phone already drops an `invalid` outbox entry with a note (`SyncEngine.kt:691`).
- **D602 `heroFormat`.** `hobbies_hero_format` reads exactly like `HeroSections.formatOf` (missing = 1; null, fraction,
  sign, 0, >6 digits, non-number = unreadable). `hobbies_write`: a hero row of unreadable format, or older than a live
  online hero (or any write over an unreadable online hero) → `invalid`. `hobbies_restore_commit`: a staged hero of
  unreadable or older format → `invalid`, nothing replaced, epoch kept; an unreadable online hero does **not** block the
  deliberate replacement (that is its way out; the phone refuses it anyway while `heroNewer`). `hero_view` is not
  checked (design: hero only).
- **D603 bound claim.** `hobbies_claim_hero(p_device, p_expected_gen, p_user, p_hero_rev, p_epoch, p_hero_format)`:
  the three new arguments are optional and checked under the profile lock; another hero rev (0 = no hero row) or save
  history → `changed`; an online hero newer than `p_hero_format` or unreadable → `newer` (checked first, also for the
  current writer). Without them it is the B04b claim, so today's phones keep working. The old three-argument function
  is dropped so PostgREST sees one candidate. **Open:** the phone must send the new arguments (next sync batch).
- **D604 readers.** `hobbies_head`'s hero becomes an allow-list (`heroClass`, `name`, `heroFormat` each only when
  present, so a missing format never turns into an unreadable null; summary keys of `HeroView.SUMMARY_KEYS`); the
  phone's recovery preview line keeps its fields; a classless hero stays a non-null `{}` (first-contact check).
  `hobbies_hero_read`: head + the hero's public part with `zones` + the display row + `fresh`, from **one stable SQL
  statement** (one snapshot); fresh = both live, `view.rev > hero.rev`, `v` = 1, same `heroGen` and epoch. No reader
  calls it before G09 (P7-06). Wire 2 in its own file.

## Evidence (local throwaway PostgreSQL 16, 2026-12-17)

- `HOBBIES_DISPOSABLE_DB=1 node supabase/tests/p704b-db.test.mjs` → **21 passed, 0 failed** (CI step added; CI on the
  PR head is the evidence of record).
- Existing suites with the drafts copied into `migrations/` (local only, not committed): `p705a3-closeout-db` 64/0,
  `p705b-db` 39/0, `p406-closeout-db` 16/0, `connector-db` PASS, `hero-readback` PASS 20. `sync-db` loads its own fixed
  file list (unaffected, 56/0).
- `p406-ids-db` with the guards applied after P4-06: 13/4. The 4 differences are exactly D601's intended answer change
  (an error became a per-row `invalid`, nothing written; in a non-atomic call the good row is now written). **Deploy
  precondition:** update those 4 checks when the draft moves into `migrations/`.
- Baseline without the drafts: every suite green as before.

## Not in this batch
- Staging project, staging app variant, C10 old/new matrix on staging, B45-T03 on staging (AC13-AC15; D280).
- Phone: sending the bound-claim arguments, P7-04a-8/-9 (DEFERRED).
- Deploy: P7-13 order, rule-8 owner card (D281): P4-06 migration → hero guards → (phones/web/connector at WIRE 2 live) →
  wire 2. B04b real-save blocker stays OPEN.

## Rule 16 / privacy
Synthetic data only; no secrets, project refs or owner data in code, tests or this report.
