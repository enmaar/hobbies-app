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
| `supabase/tests/p704b-db.test.mjs` | 26 checks on a throwaway database (applies every migration, then both drafts twice), incl. two-connection race tests. |
| `.github/workflows/build.yml` | Runs that test in the existing isolated-database step. |

- **D600 no rpg deletes.** `hobbies_write` answers `invalid` for any `rpg` delete (the writer too; no tombstone is made
  for a missing row). Trigger `records_keep_rpg` (runs before `records_rev`) ignores, the B04b way (no error), an `rpg`
  row becoming deleted by a direct path (signed-in user, service role, a deleted insert), so the rest of an old client's
  statement still writes; it also ignores a direct write that lowers the hero's format. Undelete stays possible.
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
  the three new arguments are optional and checked under the profile lock; another hero rev (0 = no live hero row) or save
  history → `changed`; an online hero newer than `p_hero_format` or unreadable → `newer` (checked first, also for the
  current writer). Without them it is the B04b claim, so today's phones keep working. The old three-argument function
  is dropped so PostgREST sees one candidate. **Open:** the phone must send the new arguments (next sync batch).
- **D604 readers.** `hobbies_head`'s hero becomes an allow-list (`heroClass`, `name`, `heroFormat` each only when
  present, so a missing format never turns into an unreadable null; summary keys of `HeroView.SUMMARY_KEYS`); the
  phone's recovery preview line keeps its fields; a classless hero stays a non-null `{}` (first-contact check).
  `hobbies_hero_read`: head + the hero's public part with `zones` + the display row + `fresh`, from **one stable SQL
  statement** (one snapshot); fresh exactly as `HeroView.shown`: both live, `v` = 1, same `heroGen` and epoch, and
  `view.heroRev == hero.rev` for a view sent alone, else `view.rev > hero.rev`; the view's data only when fresh. A
  display row is never written in a call whose hero is refused (also non-atomic). Hero part: text-only name/class,
  whole numbers beyond 2^53 as digits, zones as `{from, zone}`. No reader calls it before G09 (P7-06). Wire 2 in its own file.

## Evidence (local throwaway PostgreSQL 16, 2026-12-17)

- `HOBBIES_DISPOSABLE_DB=1 node supabase/tests/p704b-db.test.mjs` → **26 passed, 0 failed** on the final code (21 before review round 1) (CI step added; CI on the
  PR head is the evidence of record).
- Existing suites with the drafts copied into `migrations/` (local only, not committed): `p705a3-closeout-db` 64/0,
  `p705b-db` 39/0, `p406-closeout-db` 16/0, `connector-db` PASS (199 calls), `hero-readback` PASS 20 (re-run on the final code). `sync-db` loads its own fixed
  file list (unaffected, 56/0).
- `p406-ids-db` with the guards applied after P4-06: 13/4. The 4 differences are exactly D601's intended answer change
  (an error became a per-row `invalid`, nothing written; in a non-atomic call the good row is now written). **Deploy
  precondition:** update those 4 checks when the draft moves into `migrations/`.
- Baseline without the drafts: every suite green as before.

## Review (rule 19, two fresh-context reviewers, high effort)
- Round 1: 8.9 / 8.8 (no critical/high; no data-loss, corruption, update, restore, signing, privacy or money risk).
  Required fix F1: the server's `fresh` ignored the view's `heroRev` (a view of an older hero could read as fresh) →
  fixed + tests; also a view in a call whose hero is refused is no longer written. Smaller fixes applied: direct-path
  deletes ignored instead of raising (B04b way), direct format-lowering backstop, `p_hero_rev` 0 = no live hero row,
  stricter public hero part, view data only when fresh, ASCII-only trim, helper grants, rollback notes, race tests.
  Phone-side and deploy-time items went to DEFERRED (P7-04b review r1 rows).
- Round 2 (fix check, fresh reviewer): **9.3 ACCEPT**; every round-1 finding fixed or deferred. Its lows applied without another round (LOW-RISK, D199): the D600 test now uses a profile without a writer (it failed with the trigger off before), a kind change of an `rpg` row is ignored too, a plain SQL `DELETE` is documented as left to the strict step (an account removal cascades through it), zones/number parity with the phone, comment fixes.

## Not in this batch
- Staging project, staging app variant, C10 old/new matrix on staging, B45-T03 on staging (AC13-AC15; D280).
- Phone: sending the bound-claim arguments, P7-04a-8/-9 (DEFERRED).
- Deploy: P7-13 order, rule-8 owner card (D281): P4-06 migration → hero guards → (phones/web/connector at WIRE 2 live) →
  wire 2. B04b real-save blocker stays OPEN.

## Rule 16 / privacy
Synthetic data only; no secrets, project refs or owner data in code, tests or this report.
