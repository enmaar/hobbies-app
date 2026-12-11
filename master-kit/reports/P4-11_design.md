# P4-11: design (permanent picture library on the phone)

Status: **APPROVED** by the owner (card 2026-12-11 15:22 UTC, "Approve as proposed") = **D152**.
Branch `claude/project-thread-kxhrds` from `integration` `1efcdaf` (includes P4-10, PR #19).
Kit files read (read-only, all hashes match `v1.1/MANIFEST.tsv`): `prompts/P4-11.md`,
`specs/ARCHITECTURE_AND_DATA.md` §§1–6, `specs/AUDIT_CORRECTIVE_CONTRACTS.md` C01/C03/C08/C11,
`specs/AI_GENERATION_AND_BUDGET.md` §§1–6, `DECISIONS_AND_GATES.md` (G08, FQ11), `TESTING_AND_ACCEPTANCE.md`,
`registers/ORIGINAL_BATCH_CROSSWALK.md`, `registers/ORIGINAL_ACCEPTANCE_CASES.md`, `registers/INTEGRATION_ACTIVATION.md` (I11).

## 1. Authorization and label
- Owner: "go P4-11" (project thread, 2026-12-11 15:07 UTC). Scope of that GO: the P4-11 batch; G08 needs the owner's
  approval of the manifest/download protocol and the free-space headroom **before** implementation (this card).
- Dependencies: P4-07 accepted + integrated (#9), P4-10 accepted + integrated (#19). No other batch is running.
- Label proposal: **LOW-RISK under D144** (the kit said RISKY). Reason: no backup format change, no migration of
  existing data (the library gets its **own new database**, the main database stays at version 7), no signing, no release.
  **But** it creates a new kind of permanent ID (asset IDs and their ownership links), so under rule 21 it gets **one
  external ChatGPT review** besides the two internal reviewers (same route as P4-09b). Risk reclassification is an
  owner stop, so it is on the card.
- Spending: none. No AI call, no provider account, no server or Supabase change.

## 2. What the batch builds (phone side only)
P4-11 builds the **place where every earned picture will live**, before anything is generated for real (P4-13).
It is a library of pictures that are fully downloaded, checked and kept forever on the phone.

| Part | What it does |
|---|---|
| Library database (`library.db`, Room, own schema v1 exported in `app/schemas/`) | One row per **asset version**: stable asset ID + version, SHA-256, byte size, MIME, width/height, provenance (provider, model, prompt version, job/attempt ref, created at), ownership refs (entitlement / ledger entry IDs, as strings), spoiler frontier, reveal state, canonical flag, and the **download state**. Ownership, reveal and download are separate fields: losing bytes never removes ownership. |
| Blob store (`files/library/blobs/<sha256>`, app-private) | Content-addressed: the file name is its SHA-256, so the same picture is stored once even if two assets own it (dedup without mixing up ownership). Files are never changed after acceptance; new bytes = new version. |
| Downloader | Checks free space first, writes to `library/staging/<job>.part`, counts bytes and hashes while streaming, checks length, SHA-256, real file type (magic bytes, PNG/WebP/JPEG only), size limits (≤ 25 MB, ≤ 4096 px per side, decoded bounds only), fsyncs, renames atomically into the blob store, and only **then** marks the row READY in one database transaction. |
| Restart recovery | On start: delete leftover `.part` files, re-queue rows stuck in DOWNLOADING, re-check READY rows whose file is missing or the wrong size (they become BROKEN = owned, needs re-download; never removed). Blobs without a row are kept and only listed. |
| Low space | Before each download: free space after the download must stay above the **reserve** (card). Below it: the download waits (state WAITING_SPACE), a calm one-line notice in the library, nothing is deleted, ownership stays. A disk-full error during the write behaves the same. |
| No eviction | There is no code path that deletes a READY blob or a row. Thumbnails are a separate, re-creatable cache (`cacheDir`), and a locked (spoiler) asset only ever gets a plain placeholder thumbnail. |
| Stale deliveries | Every download job carries the restore generation (`RestoreEpoch`) and the asset version it was made for. A late result for an older generation, a different version, or bytes for an already-READY version with a different hash are **quarantined** (kept in `library/quarantine/`, logged, never attached). |
| Source interface | Provider-neutral `AssetSource` (`HTTPS only`, no redirect to http, timeouts). The real private storage provider is **not chosen in this batch** (see §4). Tests use a fake source; Hobbies Test uses a local source that reads the 36 P4-10 lab pictures. |
| Hobbies Test page "Picture library" (Settings, test-only like Art lab) | Imports the 36 lab pictures through the real download path, shows count, space used, free space, states, opens every picture offline. Test hooks for: interrupted download, full disk, corrupt checksum, duplicate, restart recovery, stale delivery. |
| Real app | Gets the code and an empty library. Nothing new is visible. |

Device backups: `library.db` and the blob folder are **left out of Android's own backup** for now (otherwise a
phone transfer could bring rows back without their files). Putting the library into the Hobbies backup with exact
restore is P4-12. The Hobbies backup format stays at 13.

## 3. Acceptance criteria (proofs)
1. Interrupted download (exception, process kill mid-stream): no READY row, no blob, staging cleaned on restart, job re-queued.
2. Full disk (reserve check and a real write failure): download waits, nothing deleted, ownership kept, warning shown.
3. Corrupt checksum, truncated file, wrong type, oversize: rejected, nothing attached, existing data untouched.
4. Duplicate: two assets with the same bytes → one blob, two rows, both open; removing nothing.
5. Reinstall: an update over the previous build keeps the library and it verifies clean. (Restore after a full
   uninstall/new phone needs the backup and is proven in P4-12, as the kit says.)
6. No orphan entitlement or silent delete: a missing file turns into BROKEN (owned, re-download), never a lost row;
   a static test checks that nothing deletes blobs or rows.
7. All available owned pictures open with the network off (emulator in airplane mode, all 36).
8. Provenance stored per version; thumbnails safe (bounded decode, spoiler placeholder); files app-private only.
9. Stale-delivery isolation (old restore generation, wrong version, hash change) → quarantine.
10. C03 R02/R03 slice: disk-full incl. staging overhead, corrupt/truncated blobs abort with the original intact; a late
    result after a restore is not attached. (Full R01–R06 are P4-12.)

Tests: JVM unit tests on the pure logic (downloader, recovery, dedup, quarantine, rules) with a fake file system and
fake store; device checks in a new `P4-11` smoke section (D145 targeted run with the core set). Original cases
(B33/B37/B40/B41/B45/B47/B48): only their asset-storage clauses apply here; each gets a line in the report (proved here,
or left to the batch the crosswalk names), no acceptance by mapping alone.

## 4. Decisions for the owner (one card)
| # | Question | Proposal |
|---|---|---|
| a | Free-space reserve | Keep at least **1 GB free** after any download; below that, downloads wait and the library shows a calm notice. Measured P4-10 sizes: 0.1–0.4 MB per WebP, 1.2–3.4 MB per raw PNG, so even 430 pictures a month (the €10 cap's maximum) is at most ~1.5 GB a year as PNG. |
| b | Where the pictures live online (G08 provider) | **Decide later** (P4-12/P4-13), when real generation needs it; existing infrastructure first (a private Supabase Storage bucket is the likely candidate, a live change that needs its own OK). P4-11 only builds the phone side. |
| c | Label and review | LOW-RISK (D144) + two internal reviewers + **one ChatGPT review** (new asset IDs), one targeted emulator run, owner phone test of the Hobbies Test build (the "Picture library" page). |
| d | Lab pictures | The 36 P4-10 pictures stay Hobbies Test-only; they are imported into the test library as the proof set. Nothing generated is deleted. |

New decision number on approval: **D152**. G08 stays OPEN (this is its design stage; P4-12 restore tests and the
owner's final approval close it).

## 5. Out of scope
Generation queue and AI Workshop (P4-13), backup/restore of the library and pruning (P4-12), online storage provider
and any server change, web/connector access to assets (I11 later), real-app UI for the library.
