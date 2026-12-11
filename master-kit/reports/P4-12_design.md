# P4-12: design (pictures in backups, exact restore)

Status: **APPROVED** by the owner (card 2026-12-11 20:11 UTC, "Approve as proposed") = **D153** (split P4-12a now / P4-12b later).
Branch `claude/project-thread-i9cutb` from `integration` `1dab2f7` (includes P4-11, PR #20).
Kit files read (read-only, to `/tmp` only, all hashes match `v1.1/MANIFEST.tsv`): `prompts/P4-12.md`,
`specs/AUDIT_CORRECTIVE_CONTRACTS.md` (C01, C02, C03, C04, C08, C11), `specs/ARCHITECTURE_AND_DATA.md` §§1–6,
`specs/AI_GENERATION_AND_BUDGET.md`, `specs/ANDROID_UX_AND_QUALITY.md`, `DECISIONS_AND_GATES.md` (G08, G09, FQ05, FQ11),
`TESTING_AND_ACCEPTANCE.md`, `registers/ORIGINAL_BATCH_CROSSWALK.md` (B37, B45, B47, B49), `registers/ORIGINAL_ACCEPTANCE_CASES.md`.

## 1. Authorization, split and label
- Owner: "Go p4-12" (project thread, 2026-12-11 18:04 UTC). Dependency P4-11 accepted and integrated (#20). Nothing
  else is running. Gates: G08 (storage/recovery) and G09 (privacy, encrypted container) both need the owner's design
  approval **before** work.
- **Split (C11/A16).** The kit's P4-12 mixes two things that can't be reviewed well together:
  - **P4-12a: pictures in backups and exact restore (G08)**, this batch. Carries entry condition **A-L3** (restore pauses
    the picture library).
  - **P4-12b: the private locked box (encrypted container) and its key recovery (G09)**, a separate child batch with its
    own design card. Nothing private exists yet (prayer tracking is P4-15), and how the owner gets the key back after
    losing a phone is a real owner choice. P4-12b must be accepted before P4-15 starts (P4-15 depends on P4-12).
- Label: **RISKY** (D144: new backup format). Route: 2 fresh internal reviewers (both ≥ 9.0) + **one ChatGPT review**
  (save format) + one owner phone test + one targeted emulator run (core set + `P4-12` + `P4-11` sections).
- Spending: none. No provider account, server, Supabase or journal change.

## 2. What P4-12a builds
| Part | What it does |
|---|---|
| Backup format **14** | New optional `library` section: the picture manifest. One entry per asset version: ID, version, SHA-256, bytes, type, pixel size, kind, source ref, provenance (provider, model, prompt version, job ref, created), spoiler, revealed, canonical, ownership refs, and **`need`**: `BYTES` (it was READY: its bytes must come along) or `PENDING` (it was queued / waiting / failed / broken: recorded as pending on purpose). The library's event log is device-only and not included (like the outbox). The seal covers the manifest. A save without pictures writes no section. Format-13 apps refuse format 14 ("made by a newer version"); v1–v13 files restore exactly as today and **leave the current pictures as they are** (the preview says so, like a backup without a hero). |
| Picture copies in the backup folder | When a backup folder is chosen (e.g. Google Drive), each picture is copied **once** into a subfolder `hobbies-pictures/` (Hobbies Test: `hobbies-TEST-pictures/`) under its SHA-256 name, read back and hash-checked. Only after every needed picture is there and checked is the dated backup file written. So a backup file never points to pictures that aren't there. Pictures already there (same name and size) are not copied again. Never renamed or overwritten; a damaged copy gets a new file beside it. |
| Copies on the phone | The 7 daily copies and the safety copies are JSON files that point to the phone's own picture store, which never deletes anything (D152). |
| "Save a copy to a file…" | Stays one file without the picture bytes; its preview says how many pictures it needs. Restoring it works when those pictures are on the phone or in the chosen backup folder. |
| Restore preview | Checks format/seal as today, then finds **every** `BYTES` picture: on the phone (hash-checked) or in the backup folder's picture subfolder. Shows "N pictures: all found" or exactly what is missing, and the free space needed. |
| Exact restore (multi-store) | 1. Missing pictures are copied from the folder into the library's staging area, checked (length, SHA-256, type, pixel size) and moved into the picture store **before** anything in the save changes (content-addressed and immutable, so adding them is harmless if the restore stops). Free-space check first (missing bytes + 1 GB reserve, D152). Any missing, damaged or truncated picture, no space, or no folder permission: **nothing is changed**, plain message. 2. **The picture library is paused (A-L3)**: the restore takes the library's lock and the restore generation goes up, so no download runs during the restore and a late delivery is set aside (quarantine), never attached. 3. Safety copy (format 14, includes the current picture manifest), restore notes (journal). 4. Titles + history, settings, hero **and the picture rows** (one `library.db` transaction) are replaced. 5. Read back: the save fingerprint now includes the picture manifest, and every `BYTES` picture's file is hash-checked again. 6. Commit marker, notes removed, library resumes. Any failure in 4–5 puts **all** stores back from the safety copy (pictures rows included); a crash is finished on the next start (rolled back, or rolled forward if the commit marker was written). The online-profile hold works as today. |
| Pictures not in the restored save | Rows of the current save that the backup doesn't have are replaced like everything else, but their **files stay** on the phone (listed as unreferenced, never deleted) and the rows stay in the safety copy. |
| Pruning | Phone pictures: never deleted (D152). Folder picture copies: removed only when **no kept backup** needs them (the 7 dated folder backups and every phone copy), every kept backup was read and passed its check (one unreadable file = no pruning at all), and the picture is still on the phone, checked. Otherwise kept. |
| Android's own backup | The library stays **excluded** (it has a 25 MB limit and would bring rows without files). The independent copy is the Hobbies backup folder. |
| Money, keys, private data | The spending journal lives on the lab server, never in a game backup; a restore never touches it (C02). Keys/tokens stay in the secret store, left out of every backup; a test checks that no backup holds them. |
| Small P4-11 carry-overs | N1 (a source sending more bytes than declared counts as wrong bytes), N2 (clean-up on cancel cannot be cancelled), B-F7 (an unknown download state from a newer build reads as QUEUED). |
| Hobbies Test | "Picture library" page gets: Back up with pictures, **Simulate a new phone** (test only: moves the test library aside, never deletes it), restore + "compare checksums", and hooks for crash points, damaged/missing/truncated picture, full disk, newer format. |
| Real app | Same backup/restore code; with no pictures it writes no `library` section. Nothing new is visible. |

## 3. Acceptance criteria (C03 R01–R06, kit "Prove")
1. **R01** crash at every step (pictures staged, journal written, each store written, read back, committed, clean-up): each restart gives one consistent save, old or new, never mixed.
2. **R02** full disk (incl. staging), no folder permission, missing / damaged / truncated picture: restore refused, original save untouched.
3. **R03** a download that finishes after a restore of another save is quarantined, not attached; ownership refs follow the restored save.
4. **R04** 7 daily + manual + safety copies with shared pictures: pruning removes only unneeded folder copies; never the only copy; unreadable backup = no pruning.
5. **R05** "new phone" (Hobbies Test: library moved aside, network off for the phone store): restore from the folder brings back every picture; every checksum compared.
6. **R06** older formats still restore; format 15 refused; a partial restore is never reported as success; the finance journal and keys are never in a backup. The private container part of R06 moves to P4-12b.
7. Core set (install, update over previous build, startup, +1, backup/restore round trip) green; real Google Drive readback by the owner on the phone (Hobbies Test, a test folder).
Original clauses (B37/B45/B47/B49): only their backup/restore parts apply; each gets a line in the report (proved here, or left to the batch the crosswalk names).

## 4. Owner choices on the card
| # | Question | Proposal |
|---|---|---|
| a | Split | P4-12a now (pictures in backups); P4-12b (private locked box + key recovery) later with its own card, before P4-15 |
| b | Where picture copies go | The backup folder you already choose (Google Drive), in a `hobbies-pictures` subfolder; no new online service |
| c | Old picture copies in the folder | Removed only when no kept backup needs them and the picture is still safe on the phone |
| d | Label and checks | RISKY, 2 internal reviewers + 1 ChatGPT review + your phone test |

## 5. Out of scope
The encrypted private box (P4-12b), any online storage provider or server change, real-app picture screens, generation (P4-13).
