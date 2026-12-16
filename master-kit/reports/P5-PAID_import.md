# Paid picture import — wardrobe look key + pack import (RISKY, format 25, D382–D384)

**Batch:** P5-05b (wardrobe looks) + P5-07b (boss stages) + P5-08b (companion pieces) import, with the P5-05a ChatGPT
F05 key change. **Risk:** RISKY (rule 21): new backup format 25. **Sync / IDs / save format: yes** (save field, a new
look-id key; old `wlk_` ids are never re-keyed). ChatGPT review needed (rule 19).
**Branch:** `claude/project-thread-tveeyv`, stacked on the prep (PR #134, merged), integration merged in.
**Privacy:** the owner's card D376 (keep paid pictures private, import a pack file) is still open; this build is the
recommended private-pack route and must not merge before D376 is answered.

## Goal
Get the owner-approved paid pictures (D204 wardrobe, D330/D332 bosses, D331 companions) into the app from the private
packs (D375), without the phone ever downloading or paying, and close P5-05a F05 before any wardrobe job could reach a
gateway.

## What was built
1. **Look key (P5-05a F05, D382 (1)).** `WardrobeState.key`: a random 64-hex key made once per wardrobe on the phone
   (`Wardrobe.newKey`, SecureRandom). New look ids and job triggers are HMACs with `wardrobe-k:<key>`; the old
   reproducible key `wardrobe:<hero id>` is only used to *find* looks and jobs made before (rule 4: no `wlk_` id is
   re-keyed; existing attached looks stay as they are).
   - **Never online:** `Ledger.forCloud` → `Wardrobe.forCloud` strips the key; an online copy replace keeps this
     phone's key (`forReplace`).
   - **Crash-safe, write-ahead:** the key is first written to `wardrobe-keys.json` outside the save
     (`WardrobeKeys`, atomic part file + fsync + rename + read-back; an unreadable file is set aside, never
     overwritten), then put in the save (`WardrobeJobs.ensureKey`). A crash between the two finds the same key again.
     After a restore of an older save (or a backup from another phone) the kept keys are tried too, so jobs and looks
     made with an earlier key are still recognised (`WardrobeJobs.recover(kept)`).
   - **Backup format 25:** a key field in a backup older than 25, or a malformed key, is refused ("The hero looks in
     this backup are damaged: a wrong look key."). Formats ≤ 24 restore unchanged (key made at the next pump).
2. **Pinned approved set (D382 (2)).** `PaidPack.APPROVED` = the 45 owner-approved slots, each with the SHA-256 of
   the exact paid lab file it was cut from. A real pack must hold exactly the approved slots of its set, each from its
   approved file; anything else is refused. The synthetic route (made-up fixture) is accepted only in Hobbies Test.
3. **Hero binding (D382 (3)).** A wardrobe pack names the hero it was painted for: `hero` = SHA-256 of the hero pack's
   description (`paid-pack.py --hero-pack`). Looks attach only while the shown hero version comes from the pack route
   and matches; other heroes keep the free mock art and a calm note says why.
4. **Import (`generation/PaidImport.kt`).** One import at a time; the file is staged in the cache within
   `PaidPack.MAX_TOTAL`, fully checked (`PaidPack.read` + phone decode of every picture), every picture copied into
   app-private `hero-packs/<sha256>` (`HeroPack.keep`, same store as the hero pack), and a small stash
   (`paid-pictures.json`, outside the save) records which slots are kept. Nothing in the pack is trusted after that
   without the sha check on read.
5. **Wardrobe looks (D382 (4)).** On the Hero page refresh, each *due* trigger of the shown version (base, w4, a2 from
   the approved set) that has no READY look gets its paid picture as a library version of the look's own target, with
   the same entitlement/target scheme as a mock job (new key), attached append-only like a job result (a READY look is
   never overwritten). Guarded by the library generation and the save token (`registerIf/fetchIf`, `MarkGuard`).
6. **Bosses and companions, save-free (D383).** Library ids `boss.paid.<slug>.s<n>` and `cmp.paid.<item>.f<n>`
   (refs `paid:boss:<slug>:<n>`, `paid:cmp:<item>:<n>`); a re-import with other bytes becomes the next version (at most
   8). Boss art is keyed by the creature kind (unknown kind = free art). Stage picture 1 for the first half of the
   stages, 2 for the second half and a defeated boss. Companion pieces: the 5 piece boxes of a form sheet are matched to
   the rig (top row body, head, tail by x; bottom row front/back leg, or wing/leg for birds), scaled to the rig's body
   width with feet on the ground; the slot-to-item map lives only in the private pack (`companions`), never in the repo.
7. **UI.** Hero › overview: *Painted pictures* card (counts, "Import a picture pack"), only where `HeroCreator.enabled`
   (Hobbies Test now, real app at release, C06), hidden in calm moments and read-only heroes. Boss pictures and the
   companion scene/detail draw the paid art when present, else the free art as before.
8. **Hobbies Test hook `test_p5paidi`** and smoke section **P5-PAIDIMP**: tampered pack refused; sample import; boss
   files, companion rows and pieces; base look attached and paid; key saved, kept outside the save, not online; a second
   refresh changes nothing; a dropped save key comes back the same with the same look id; pieces drawn on the Hero
   scene; cleanup.

## Decisions
- **D382** look key + approved pin + hero binding + look attach (above, 1–5).
- **D383** bosses/companions stay out of the save (library ids, stage halves, rig fit).
- **D384** small picks: the import lives on the Hero overview (not Settings); the pack file is the only route
  (no download); max 8 re-import versions per picture.

## Known limits (DEFERRED)
- Companion piece boxes and the wardrobe stash live outside the save: on a new phone (restore) the pack must be imported
  again to see paid art (the backup's picture list keeps the library rows; looks already attached stay attached).
- Hobbies Test only: a pending mock look job made with the old key may be planned again with the new key (nothing paid,
  mock route).
- The library spoiler flag is not set for boss stage-2 rows (the gallery hides stage 2 until reached).
- The in-memory companion pieces cache is not cleared by a restore (display only; refreshed on the next import/start).

## Privacy (rule 16, D376)
No lab picture, pack, provenance, hero description or slot-to-title map is committed. The repository holds the code,
the 45 approved file hashes (hashes only) and a made-up fixture (coloured shapes, `test-fixtures/p5-paid/`).

## Evidence
- `python3 scripts/paid-pack.py --self-test`: ok (incl. refusals without `--hero-pack` / `--companion-map`).
- Real packs rebuilt privately with hero binding + companion map: accepted by `PaidImportTest` (`PAID_PACKS_DIR`,
  local only; skipped on CI).
- Unit tests (local, `./gradlew testDebugUnitTest`, after merging integration): **1,797 tests, 0 failures**
  (new `PaidImportTest`; format-number updates in 19 test classes).
- `scripts/check-test-hooks.sh`, `scripts/check-private-boundary.sh`, `.claude/hooks/test_hooks.py`: ok.
- Emulator: targeted run `[smoke-only:P5-PAIDIMP,P5-05a,P5-PAID]` — see the PR checks.

## Reviews
Two fresh-context reviewers (rule 19, R1–R6, high effort), round 1: **A 9.1, B 9.0** (both ACCEPT WITH MINOR
FOLLOW-UP; no data-loss, corruption, update, restore or signing finding). Fixes (verified by the round-2 check):
- The format-25 key refusal test now reseals each changed file, so the D382 rule itself refuses it (exact message;
  format 24 with a key, short, uppercase and padded keys; a format-24 file without a key still restores).
- One key mint at a time (`WardrobeJobs.ensureKey` behind a mutex); `WardrobeKeys.latest` (the key a save named most
  recently, moved to the end each time a save names it) replaces "oldest".
- A trigger whose look was made before D382 (pending) keeps that look's key for its job and picture
  (`Wardrobe.keyFor`), so it is never asked twice and its id stays.
- The approved cut-outs themselves are pinned too (`PaidPack.APPROVED_PICTURES`), not only the paid files.
- A re-import refreshes the boss and companion picture caches at once (`PaidImport.imports`).
- An unreadable `paid-pictures.json` is set aside, never overwritten.
- Smoke: the Hero page's own pass must load the pieces and the scene draws paid ones (`PAID_DRAWN`); a key that can't
  be kept outside the save never reaches the save (`fault:key`).
- Evidence: `PaidImportTest` with the owner's real packs (local `PAID_PACKS_DIR`): 12 tests, 0 skipped, 0 failures.
Deferred: the online hero copy still lists ready gear looks' job targets (needed by a phone replaced from the online
copy); P5-05b's gateway must not read the hero row, or strip them then (DEFERRED).
Round 2 (each reviewer checked its fixes and every touched file): **A 9.3, B 9.3** (ACCEPT); their doc nits applied.
Then the owner's ChatGPT review (pack in the private project files).
