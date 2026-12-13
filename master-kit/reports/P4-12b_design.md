# P4-12b design: the private locked box (encrypted container) and its key recovery

Status: **APPROVED** = **D159** (card 2026-12-13 ~00:28 UTC, option A "Recovery code", decided by Claude under the owner's standing night approval of 00:17 UTC; the owner can still change it before building). Corrected after the fresh design check (§10). Paper only: no app code, fixtures,
builds, tests or spending. Building waits until **P4-14b is merged** (both batches change the backup code and its
restore path; rule 18 allows only one persistence change at a time). Decision number **D159** (reserved by the
coordinator).
Branch `claude/project-thread-azotnv` from `integration` `fea7634` (includes P4-14a, #23).
Kit files read (read-only, to `/tmp` only, all hashes match `v1.1/MANIFEST.tsv`): `prompts/P4-12.md`, `prompts/P4-15.md`,
`specs/AUDIT_CORRECTIVE_CONTRACTS.md` (C03, C04), `specs/ARCHITECTURE_AND_DATA.md` §§1–6, `DECISIONS_AND_GATES.md`
(G08, G09, FQ05), `TESTING_AND_ACCEPTANCE.md`, `registers/ORIGINAL_ACCEPTANCE_CASES.md`,
`registers/ORIGINAL_BATCH_CROSSWALK.md` (B37, B45, B47, B49).
Binding here: D25 (seven checked daily copies), D32, D71, D110, D139 (claimed IDs in the ledger), D144, D145, D152,
D153 (the split), D158 (P4-14b, backup format 15); gates **G09** (this design) and G08; contracts C03 (R01–R06), C04, C08,
C11; rules 4–9, 15, 16, 20, 24.

## 1. Goal and scope
P4-12b builds the **mechanism** that keeps private records apart from everything ordinary, before any private feature
exists (private habit tracking arrives in P4-15, which depends on this batch):

1. A **private box** on the phone: a separate store for private records and their private reward provenance, never read
   by sync, the web, the Claude connector, AI prompts, exports, diagnostics or Android's own backup.
2. **Encrypted copies of the box** next to the ordinary backups (the chosen backup folder, e.g. Google Drive), readable
   only with the box key. The ordinary backup file never contains private records, only an opaque pointer.
3. **Key handling and recovery** (the owner's G09 choice, §5): how the key is made, kept, checked, rotated and recovered
   after losing the phone, and what is lost if both the phone and the recovery code are lost.
4. **Restore** that keeps the private box and the game save as two explicit recoveries that can never pay a private
   reward twice or take one away (C03; rule 5).

**Not in this batch:** any real private feature, record schema or reward (P4-15); the aggregate-XP inference proof and
any sync of private-derived numbers (C04 / FQ05, P4-15 and P7-04..06); a readable private export (P7-08, with explicit
owner controls); any server, Supabase, web or connector change; any new library. **G09 stays OPEN** after this batch
(its inference proof belongs to P4-15).

Nothing private exists yet, so in the **real app** the box stays dormant (no screen, no file, no key, no pointer) until
P4-15 switches on its first private feature. **Hobbies Test** gets a test page with synthetic records so the whole chain
(write, back up, "new phone", recover with the code, wrong code, game-only restore, rotation) is tested now.

## 2. What the code does today (checked)
- One backup = one sealed JSON file (`BackupFormat.make`, `BackupFormat.kt:91`), `CURRENT = 14` on `integration`
  (P4-14b makes it 15). Older apps refuse newer formats; a Hobbies Test file is refused by the real app
  (`BackupFormat.kt:350`), while Hobbies Test accepts production files.
- Values in `extras` that older apps may safely ignore are added **without** a format bump (`EXTRA_UI`, `dayRuleAt`,
  `BackupFormat.kt:122–140`): older builds keep `extras` as is, so the seal still matches.
- `Backups.backupNowLocked` (`Backups.kt:187`): a checked daily copy on the phone (`files/backups`, 7 kept, D25), then a
  new dated file in the chosen folder, read back and checked; picture copies are written and hash-checked into
  `hobbies-pictures/` (Test: `hobbies-TEST-pictures/`) **before** the backup file that needs them (P4-12a). One backup at
  a time (`backupLock`, `Backups.kt:185`); restores run under `saveGate` (`Backups.kt:116`, `:432`).
- `SafFolder.create` gives every non-picture file the MIME type `application/json` (`Backups.kt:308`).
- Safety copies before restores and sign-ins: `Backups.safetyCopy` (`Backups.kt:220`), in `files/backups`.
- **Android's own backup and device transfer include every database (`database path="."`) and `files/backups/`**
  (`res/xml/backup_rules.xml`, `res/xml/data_extraction_rules.xml`); only `secrets`, `cloud` and `library.db*` are excluded.
- `RestoreGuard.active` is one flag (`Backups.kt:25–39`), reset by the game restore and at start-up.
- `CrashLog.lastCrash` / `lastError` are sent with the phone status to the online profile (`CloudSync.kt:145–146`).
- No encryption code exists; `minSdk 26`, so AES-GCM, HMAC-SHA256 and the Android Keystore are available without a
  new dependency (HKDF is not built in; it is a few lines of HMAC, checked against the RFC 5869 test vectors).

## 3. Design

### 3.1 The box on the phone
- **Everything private lives under `noBackupFilesDir/private/`** (Android never backs up or transfers that folder):
  the Room database `box.db` (opened by absolute path; v1, schema exported to `app/schemas/`), its staging, the key file,
  the intent marker, safety copies, phone copies of containers and the local error file. Nothing private is ever placed
  in `databases/`, `files/` or `files/backups/`. The XML exclusions are added as a second layer, and a unit test parses
  both XML files and the code paths and fails if anything private could land in a backed-up folder.
- Package `com.hobbies.tracker.privatebox`. Generic tables only:
  - `private_record(id TEXT PK, kind TEXT, createdAt, updatedAt, deleted, body TEXT)`: one private record; `kind` and the
    JSON `body` belong to the feature that owns it (P4-15). IDs: new scheme `prv_<32 hex>` (new kind of record; rule 4).
    Deleted rows stay as tombstones (D40 style).
  - `private_claim(eventId TEXT PK, at, amount, note)`: private reward provenance (which private event paid, how much).
  - `box_meta(k PK, v)`: box id, key ids, run counter, pointers written to backup files (§3.4), last verified copy.
- **Reward invariant (amends how rule 5 / D139 apply to private rewards; part of D159):** private claims live in the box,
  never in the hero's `claimed` set or ledger, and the hero file never stores private XP. Whatever P4-15 shows as the
  hero's total is computed on the phone as *hero XP + the sum of the box's private claims*. A box restore **merges**
  claims (union by `eventId`, never removing one); records themselves are restored exactly. So a game-only restore can't
  lose a private reward, a box restore can't make one pay twice, and both are still "paid once per stable event ID".
  Any later change to this (for example for FQ05 aggregate sync) needs its own owner decision.
- At rest the box relies on Android's file-based encryption like every app file; no extra on-phone encryption (§8).
- **Boundary checks:** `scripts/check-private-boundary.sh` (no Android SDK needed, run in CI) uses an **allowlist**: only
  `privatebox/`, the backup/restore code and the Hobbies Test test page may reference the package. Errors inside the box
  are caught at its boundary and logged only as a fixed code (e.g. `BOX-E07`) to `private/errors.txt`; nothing with a box
  stack trace, value or class name reaches `CrashLog` (which goes online). Unit tests use marker strings to prove that
  ordinary backup JSON, phone daily copies, cloud rows, `CrashLog` texts and `Redact` output carry no private content.

### 3.2 Keys
- **Box key K:** 256 random bits (`SecureRandom`), made when the box is first switched on. Never stored in plain form.
- **On the phone:** `private/key.bin` holds, per key id: K wrapped by a non-exportable AES-256-GCM Keystore key (alias
  `hobbies.box.v1`; Hobbies Test `hobbies.test.box.v1`; no user-authentication requirement, so the nightly backup runs
  without prompts) **and** `Wrap_R(K)`, the copy of K wrapped by the recovery key, plus the SHA-256 of that wrapped copy
  as it was verified with the typed code at setup or rotation. Every container write compares this hash, so a damaged
  wrap is noticed at once, not when the phone is lost.
- **Recovery code (option A, §5):** 160 random bits shown once as 8 groups of 4 characters (Crockford Base32, no
  look-alikes) plus a 4-character check group computed from the code itself (never from K). The app shows it once on a
  screen with `FLAG_SECURE` (no screenshots, recents thumbnail, clipboard or autofill), asks for two random groups back,
  then unwraps `Wrap_R(K)` with the typed code before the box is used; it never stores the code.
  R = HKDF-SHA256(code bytes, salt = box id, info = "hobbies-box-recovery-v1"). The code is random and long, so a slow
  password hash isn't needed. **Key id** = a random 16-byte id made with K (not derived from K).
- **Wrong code:** the check group catches typing mistakes; a wrong code that passes it fails the AES-GCM tag. Nothing
  changes ("This code doesn't open this box"). No lockout (guessing 160 random bits offline is not feasible).
- **"Check my code"** in Settings: type the code, the app unwraps `Wrap_R(K)` and says yes/no. Suggested once after
  setup and then every few months (one gentle line in Backup & recovery, never a notification).
- **Code lost, phone kept:** the phone still opens the box; **"Make a new recovery code"** (rotation).
- **Rotation:** makes a **new K** and a new code, writes a new container generation, reads it back and opens it with the
  newly typed code **before** anything old is dropped. The old K stays on the phone (Keystore-wrapped) as long as any
  kept backup, phone copy or safety copy still needs it; local safety copies are re-encrypted with the new K at once.
  Old-key containers in the folder are pruned as soon as no kept backup points to them (§3.4), which limits what a
  leaked old code can open. A new K means a leaked old code can't open anything written after rotation.
- **Phone and code both lost:** nobody can recover the box; the game save is unaffected. The setup screen says this in
  one sentence and suggests a password manager or a paper copy.
- **No accidental second box:** "Switch on" (and later P4-15) first looks for a box pointer in the restored save, phone
  copies and the folder; if one exists it offers **"Recover my private box"** before it would create a new box id and K.
  Pruning never touches containers of a box id or key id this phone has no record of.

### 3.3 The encrypted copy (container file)
- File `box-<boxId8>-<run>.hbox` in the backup folder's subfolder `hobbies-private/` (Hobbies Test
  `hobbies-TEST-private/`), created as `application/octet-stream` and read with `readBytes`; plus the newest 3 in
  `noBackupFilesDir/private/copies/`.
- Layout: plain header (magic `HBOX`, container format 1, environment `production`/`test`, box id, key id, run counter,
  padded length) + `Wrap_R(K)` + content encrypted with K (AES-256-GCM, fresh random 96-bit nonce per file and per wrap).
  The header is the additional authenticated data for the content **and** both wraps, so any change fails decryption.
- Content: canonical JSON of all box rows, **padded** to the next power of two with a 64 KiB minimum, so sizes say very
  little about activity.
- **Written on every backup run**, changed or not; the **run counter counts backup runs, not changes**. File times and
  names show the backup schedule only.

### 3.4 Backup run (no format bump: stays format 15)
Locks always in the same order everywhere: `backupLock` → `saveGate` → box lock.
1. Read the game snapshot and the box rows under one pause (EditGate + box lock), so no private write lands between them.
2. Write the container: phone copy (write, fsync, read back, decrypt with K, compare hash), then folder copy (new
   document, read back **by id**, never by listing (Drive listing lags), decrypt with K, compare hash; compare the stored
   `Wrap_R(K)` hash).
3. Then write the game backup with `extras.privateBox = {boxId, keyId, run, sha256}` (no length, no count, no date), and
   record that pointer in `box_meta`.
4. If the container fails, the game backup is still written and carries **the previous verified pointer** (or none if
   there was none); Backup & recovery shows a separate amber line "Private box copy failed". Backups never depend on the
   private copy.
5. **Pruning** is decided from the pointers recorded in `box_meta` (never from the folder listing alone), only when
   `listComplete()` succeeds, and only for containers older than every kept root (7 daily, manual, pre-operation and
   safety copies). Never the newest verified copy under any key still on record, never the last recoverable copy (C03 R04).
- **No format bump:** like `EXTRA_UI`, `extras.privateBox` is safe for an older app to ignore: a format-15 app keeps the
  seal and simply does a game-only restore, which is the default anyway. The `.hbox` file has its own format number;
  an app that doesn't know it refuses it. (The pointer also sits in the phone's daily copies, which Android backs up:
  it reveals only that a box exists, §8.)

### 3.5 Restore: two explicit recoveries
- **Game restore (existing flow):** the preview gains one line when the file has a pointer: "This backup also has a
  private box copy", with **"Restore game only"** (default; the box on this phone stays exactly as it is) and
  **"Restore game and private box"**. In Hobbies Test the second choice is hidden for a production pointer. For the
  combined choice the code is checked and the box decrypted to staging **before** the game restore commits. The result
  line names which parts were restored; a skipped or failed box part is never called a full restore.
- **Private box restore** (also on its own: Settings › Backup & recovery › Private box › "Restore private box"):
  1. Find the container the pointer names (any copy whose SHA-256 matches), or let the owner pick one.
  2. Check environment (Test ⇄ real refused), header, size limit, container format (older and newer handled explicitly).
  3. Get K: from this phone if the key id is known, otherwise ask for the recovery code.
  4. Decrypt into staging (in `private/`), check every row; check free space incl. staging first.
  5. Encrypted safety copy of the current box (`private/safety/`, 3 kept) **before** anything changes.
  6. Write the intent marker (target container hash + key material to install), fsync. Under the guard and locks:
     **one Room transaction** replaces the records (exactly) and merges the claims (union); in the same step the key
     material is installed from the marker. Then verify the record hash against the container, delete the marker.
     Start-up reads the marker **before** anything opens the box and finishes or rolls back from the safety copy (R01).
  7. A box restored with the code on a new phone wraps K with this phone's Keystore key, so later backups need no code.
- **Guard:** `RestoreGuard` gets per-part holders (game, box) so neither restore, nor start-up recovery, lifts the
  other's hold.
- Any failure (missing, damaged or truncated file, wrong code, no space, wrong environment, unknown format, revoked
  folder permission) leaves the box unchanged with a plain message; nothing is called success. Neither restore touches
  the finance journal (C02).

### 3.6 Owner controls
Settings › Backup & recovery › Private box (only once a private feature exists; always in Hobbies Test): status line,
"Check my code", "Make a new recovery code", "Restore private box", and "Delete private box" (two-step confirm; makes an
encrypted safety copy first). A readable private export is left to P7-08 (DEFERRED).

### 3.7 Hobbies Test test page and hooks
"Private box (test)": *Switch on box*, *Add 5 fake private records* (synthetic marker text), *Back up now*, *Simulate a
new phone* (moves `private/` aside and deletes the Keystore alias, keeping the test backup folder in
`files/test-backup-folder`), *Restore private box*, *Wipe box*. Matching hooks for `scripts/smoke.sh` section `P4-12b`.

## 4. Acceptance criteria (executed evidence for each)
| # | Check | Covers |
|---|---|---|
| 1 | Synthetic box → backup → *Simulate a new phone* → restore with the code → rows hash-identical; game save exact | C03 R05/R06, G09 recovery drill |
| 2 | Wrong code, mistyped code, missing, damaged, truncated, older- and newer-format container, other environment, revoked folder, no space incl. staging → refused, box unchanged | R02, R06 |
| 3 | Crash at: container written/unverified; game file written; staging decrypted; after safety copy; inside the transaction; after commit before verify; with the marker present at start-up → one consistent box | R01 |
| 4 | Game-only restore leaves the box identical; box-only restore leaves game, hero and finance journal identical; combined restore with a wrong code changes nothing; a game backup succeeds when the container fails (keeps the previous pointer) | R03, R06 |
| 5 | Claims: game restore to an older save keeps every private claim; box restore of an older copy pays nothing twice (union) | rule 5 invariant |
| 6 | Rotation: new code opens new copies, old code only old ones; old K kept while needed; safety copies re-encrypted; pruning from recorded pointers with a lagging listing never removes a needed copy across 7 daily, manual and pre-operation roots | R04 |
| 7 | No leaks: nothing private in `databases/`, `files/`, `files/backups/`; both XML rules; ordinary backups, cloud rows, CrashLog, Redact; allowlist boundary script green in CI; the box code makes no network call (static check) | G09 data-flow inventory, least privilege, C04 (this batch's part) |
| 8 | Real app dormant: no box files, key, container or pointer while no private feature is on; "Switch on" offers recovery when a pointer exists | M7 |
| 9 | v1–v15 restore exactly and leave the box alone; a file with a pointer restores game-only on a format-15 app | C08 |
| 10 | Unit tests green; HKDF RFC 5869 vectors; targeted emulator run `[smoke][smoke-only:P4-12b]` with the core set; owner phone test (§7) with a real Drive test folder (physical readback) | D32, D145 |

A **data-flow inventory** (what private data exists, where it may go, who may read it) goes into the batch report.
Network/LLM-prompt inspection for real private records belongs to P4-15 (no private feature exists yet).

## 5. The owner's choice (G09: key recovery)
| Option | How you get your private box back after losing the phone | Trade-off |
|---|---|---|
| **A. Recovery code (recommended)** | Type the code you saved (paper or password manager) | Nobody else holds the key; "Check my code" catches a lost code early. Phone **and** code lost = private box gone (game save fine). No new library. |
| B. Code + Google's backup (Block Store) | Automatic on a new phone with the same Google account | New Google Play services library (rule 20 scan); Google's backup then holds the key. |
| C. Own passphrase | Type a passphrase you remember | Easier to remember, but guessable; needs a slow password hash (built-in PBKDF2 is weaker; Argon2 needs a library). |
| D. No recovery | Not possible; Drive copies open only on the same phone | Simplest; losing the phone loses the private box. |

## 6. Label, review and order
- **RISKY** (a new backup format: the encrypted container, plus keys; D144). Reviews: 2 internal reviewers at high effort
  + one ChatGPT review (save format) + targeted emulator run + owner phone test (recovery drill).
- **Order:** build only after P4-14b is accepted and merged; P4-15 starts only after P4-12b (and P4-14b) are accepted.
- No spending, no server or Supabase change, no new library, no `main`.

## 7. Owner phone test (after the build; Hobbies Test only; a Drive **test** folder)
1. Settings › Backup & recovery › Private box (test): switch on, save the code, type the two groups back.
2. Add 5 fake private records; Back up now; the Drive test folder has `hobbies-TEST-private/` with one `.hbox`.
3. *Simulate a new phone*, then "Restore private box": a wrong code is refused; the right code brings the 5 records back.
4. Restore an earlier backup with "Restore game only": the private records stay as they are.
5. "Make a new recovery code"; back up; "Check my code" says yes for the new code and no for the old one.

## 8. Risks and residual risks
- **Phone and code both lost** = private box unrecoverable (option A's accepted consequence).
- **An unlocked phone in someone's hands** can read the box like the rest of the app (no extra on-phone encryption).
- **Metadata:** anyone who can read the backup folder sees that a box exists, its backup-run schedule and its size in
  power-of-two steps (min 64 KiB); the pointer in the phone's daily copies (in Android's own backup) shows only that a box
  exists. Contents and activity are not visible.
- **Aggregate-XP inference** (C04) is not solved here; P4-15 keeps private numbers local-only until that proof.
- Keystore keys can disappear on a factory reset or on rare device faults; then the code is needed (as on a new phone).
- Tombstones of deleted private records stay in every copy; a purge option is deferred (DEFERRED).

## 9. Data flow (summary for the G09 inventory)
Private records and claims: written only by the phone, stored only in `noBackupFilesDir/private/`, copied only as
encrypted containers into the owner-chosen backup folder. Never: Room main/library db, DataStore, hero file, cloud rows,
web, Claude connector, AI prompts, notifications, widgets, CrashLog, Android backup or device transfer.

## 10. Fresh design check (one fresh-context reviewer, high effort)
Result: 0 critical, 4 high, 7 medium, 10 low. All applied:
- **H1** private claims vs rule 5 → reward invariant (§3.1): claims only in the box, union-merged on restore, hero never
  stores private XP. **H2** file swap risk → one Room transaction + intent marker with key material (§3.5).
  **H3** `Wrap_R(K)` unverifiable → stored with a verified hash, checked every write, "Check my code" (§3.2).
  **H4** `databases/` is backed up → everything under `noBackupFilesDir/private/` (§3.1).
- **M1** per-part guard + one lock order. **M2** run counter, power-of-two padding, no length in the pointer, §8.
  **M3** old K kept while needed, safety copies re-encrypted. **M4** pruning from recorded pointers + `listComplete()`.
  **M5** acceptance table mapped to R01–R06 and G09; "new phone" hook keeps the test folder. **M6** fixed error codes,
  nothing private in CrashLog. **M7** no accidental second box.
- **L1** octet-stream + `readBytes`. **L2** no format bump (pointer is safe to ignore, like `EXTRA_UI`). **L3** header as
  AAD for both wraps, random key id, check group from the code, HKDF vectors. **L4** previous pointer kept. **L5**
  `FLAG_SECURE`. **L6** owner controls + purge deferred. **L7** combined choice hidden for production pointers in
  Hobbies Test. **L8** code checked before the game restore commits. **L9** allowlist. **L10** reworded (§8).
