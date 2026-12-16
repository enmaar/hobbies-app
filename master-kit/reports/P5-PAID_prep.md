# Paid picture import — save-free preparation (LOW-RISK, D375)

**Batch:** preparation for P5-05b (wardrobe looks), P5-07b (boss stages) and P5-08b (companion pictures).
**Risk:** LOW-RISK (rule 21): no backup format, no migration, no signing, no release. **Sync / IDs / save format: no.**
**Branch:** `claude/project-thread-teg9dr` from `integration` 9e089fe.
The real import (P5-05a F05 wardrobe key change + pack import into the picture library) is RISKY and waits for P5-11 (PR #99).

## Goal
Turn the owner-approved paid lab pictures (D204 wardrobe, D330/D332 bosses, D331 companions) into checked, cut-out
packs the app can read, with a repeatable script, and show them in Hobbies Test without touching the save.

## What was built
1. **`scripts/paid-pack.py`** (private-machine tool, like `hero-pack.py`):
   - **Approved set, fixed in code:** 3 wardrobe looks (`p5-05b-r1`), 6 bosses x stage 1 (`p5-07b`) + stage 2 from the
     D332 repaint (`p5-07b-r2`; the first stage-2 set is never packed), 6 companions x (look + 4 piece sheets).
     45 pictures. Companions are named only by slot (`c1`..`c6`); the slot-to-title map stays private.
   - **Provenance first:** every raw file's SHA-256 must equal its run's provenance record (file hash = journal hash);
     a key recorded twice with different bytes, a missing record or an edited file is refused.
   - **Cut-out per kind (D318):** profile `grey` (flat lab grey, soft ramp 12..26) or `green` (key #00B140, ramp
     30..80 + despill along the edge). The profile comes from the set table; the background actually found must match it
     (a mixed-up key colour is refused, never guessed — this caught that the D332 basilisk repaint is green-keyed).
     Border-connected background fades out; an enclosed pocket is cleared only when the whole pocket sits on the key
     colour, so pale fur is never punched out.
   - **Checks after the cut:** see-through corners and border ring, 2–90 % figure kept, piece sheets yield 3–12 pieces
     (bounding boxes in the manifest, display only).
   - **Packs:** `paid-wardrobe.zip`, `paid-boss.zip`, `paid-companion.zip`: `manifest.json` (format 1, kind
     `hobbies-paid-pack`, route `lab-p5-paid`, set, per picture: slot, file, sha256, bytes, size, mime, source
     {variant, run, key, logicalKey, paid sha256, profile}, pieces) + flat PNGs. Deterministic (byte-identical rebuilds).
   - `--self-test` (synthetic pictures; every refusal above), `--fixture` (tiny made-up pack for tests and the preview).
2. **`generation/PaidPack.kt`** — read and check only (nothing stored): zip random access (packs reach 50+ MB), one set
   per real pack, whole sets (both boss stages, look + 4 sheets per companion), exact length + SHA-256, PNG header size,
   whole-picture decode (`HeroPack.decodeProblem`), alpha channel, phone decode with see-through corners; `Pack.bytes`
   re-checks a picture every time it is read. A synthetic pack is accepted only where the caller allows it (preview).
3. **Hobbies Test preview** — Settings › About › *Paid pictures preview* (test-only route, refused in the real app):
   "Show the sample" (built-in made-up pack, debug asset) or "Open a pack file". Bosses side by side (stage 1 / 2),
   companions (look, then each piece sheet with piece outlines), wardrobe looks, on a checkered tile so the cut-out shows.
   Only a cache copy is made (deleted on Clear or the next pack); nothing goes into the save, picture library, backups,
   sync or the generation queue.

## Real packs (private, not in the repository)
All 51 decrypted lab outputs were recovered from the encrypted run logs (age key in the owner's private project files);
every hash matches its provenance record. The three packs were built from them (45 pictures, 4m13s, all checks green):
private project files `p5-paid/packs/`, contact sheets `p5-paid/sheets/6-pack-*.jpg`.

## Privacy (rule 16, D376)
No lab picture, pack, provenance record or slot-to-title map is committed. The repository holds only the script, the
reader, the preview and a made-up fixture (coloured shapes). Whether the boss/companion pictures may ever ship inside
the public app is the owner's card D376 (recommended: keep private, import a pack file, like the hero, D317).

## Evidence
- `python3 scripts/paid-pack.py --self-test`: ok (45 approved slots, 13 green-keyed; refusals: edited raw, missing
  record, journal ≠ file, key twice, wrong key colour, cut-off file, figure on the edge, gradient background, figure in
  the key colour, other provenance kind; old stage-2 set never packed; byte-identical rebuild).
- Real build: 3 + 12 + 30 pictures, every piece sheet 5 pieces.
- Unit tests (local, `./gradlew testDebugUnitTest`): 1716 tests, 0 failures (new: `PaidPackTest` 6, `PaidPreviewRouteTest` 1).
- Emulator: targeted run `[smoke-only:P5-PAID]` (core set + the new section) — see the PR checks.

## Reviews
Two fresh-context reviewers (rule 19, R1–R6 checklist D319), one round (LOW-RISK, D199): **A 9.3, B 9.3** (both ACCEPT
WITH MINOR FOLLOW-UP; no data-loss, restore, privacy or security finding). Fix list applied without a second round:
D376 cited as pending (not decided); D375 names the green-keyed basilisk repaint; provenance hashes must be real
SHA-256 values (self-test case added); preview Clear waits for a running check and resets the error; two labels.
**For the RISKY import batch:** pin the exact approved slot list in `PaidPack.problem` for real packs (today only the
private builder pins it).

## Owner phone steps (optional, Hobbies Test)
Settings › About & diagnostics › Paid pictures preview › Open a pack file › pick `paid-boss.zip` (then
`paid-companion.zip`). Look: clean edges, no grey or green fringe, both boss stages, companion pieces outlined.
