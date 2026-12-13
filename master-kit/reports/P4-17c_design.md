# P4-17c design: key age in the private box copies (RISKY child of P4-17a)

**Status:** DESIGN, waiting for the owner's card. No code until approved. Authorized as part of P4-17a
(owner 2026-12-13 23:10 UTC, D164: "a RISKY child with its own design card"). Branch `claude/project-thread-ttfjru`.
**Risk: RISKY** under D144: it changes the encrypted private-box copy (a backup format) and the phone's key list.
Not sync, not item/log IDs, not the game save format (`BackupFormat` stays at 15); the box copy *is* a backup format, so
rule 19's external ChatGPT review applies (owner decides on the card whether it is needed, see §7).

## 1. The problem (DEFERRED "P4-15a closeout" B M1 / A S2, A S1 / B S10–S11, A R2 / P3)
Each private-box copy (`.hbox`) says which key opened it (`keyId`) and which backup run it is (`run`), but not **how old
its key is**. When a phone restores a copy made under another key, it has to guess which recovery code is the newest
from backup runs and from the copies still in the folder. Three known gaps follow (nothing is lost in any of them; the
owner accepted them as known limits on 2026-12-13 and P4-16 added a clear message):
1. A phone on the new code that is given the **old** code, while another phone keeps backing up under the old code, can
   take the old code back (its runs are newer).
2. After old copies are pruned, a typed **new** code may not become current, or an old key can look newer.
3. With three keys over time, a phone whose key is unknown to the newest copies must use "Make a new recovery code".

## 2. The fix
- **Key age = a key generation number** `keyGen` (1, 2, 3 …) per box. Setting up the box makes generation 1; every new
  recovery code ("Make a new recovery code") makes `highest generation this phone knows + 1`.
- Every copy written from now on carries `keyGen` in its plain header (next to `keyId`). The header is already part of the
  copy's authenticated data, so changing it breaks the copy (nothing new to protect).
- The phone's key list (`key.json`, never in a backup) stores `gen` for each key. A key learnt from a restored copy takes
  the copy's `keyGen`.
- **One rule replaces the guesses:** when a restored copy's key has a **higher** generation than the phone's current key,
  that key becomes current; lower or equal never replaces it. A key the phone already left (retired) never comes back
  (unchanged). Ties (two phones each made a new code from the same generation): the phone keeps its own and shows the
  existing message "tap Make a new recovery code here so every copy opens with one code".
- **Old keys and old copies** have no age (`gen` 0 = unknown). Whenever either side is unknown, today's rules and today's
  message apply exactly as now. So nothing changes for existing copies; full protection starts with the next
  "Make a new recovery code" (the owner can do that once after this ships).

## 3. Format and compatibility
- Container stays **format 1**: `keyGen` is an extra header field with default 0. Older Hobbies (which reads headers with
  "ignore unknown fields") still opens new copies and simply ignores the age. New Hobbies reads old copies as age 0. No
  copy is rewritten and no file is renamed.
- `key.json` gets `gen` with default 0; existing entries stay as they are (no migration of keys, no re-keying).
- The game backup (`BackupFormat` 15), the box pointer in backups, item/log/reward IDs: unchanged.
- An automatic safety copy of the box is already made before every restore and rotation (unchanged).

## 4. Acceptance criteria
1. New copies carry `keyGen`; old copies (fixtures written by the current code) still open and restore exactly as today.
2. An older build's reader (current `BoxContainer.read` code kept as a frozen fixture copy in the unit tests) opens a new
   copy and ignores the age.
3. Gap 1: phone A on generation 2, given the generation-1 code while phone B keeps backing up under generation 1 → A
   keeps generation 2, every time, whatever the runs. Gap 2: after pruning, typing the generation-2 code on a phone on
   generation 1 makes generation 2 current. Gap 3: three keys over time → the newest generation wins without
   "Make a new recovery code".
4. Unknown age (old copies) behaves byte-for-byte like today (existing `PrivateBoxTest` cases unchanged and green,
   including `knownLimitAnOldCodeWithNewerRunsLosesNothing`, which becomes "old copies only").
5. A retired key never comes back; an interrupted rotation still finishes or rolls back as today; no record or claim is
   ever lost or doubled in any case (union of claims unchanged).
6. Emulator (smoke section `P4-12b`, extended): a rotation writes generation 2, a restore of a generation-1 copy keeps
   generation 2, a generation-2 copy on "a new phone" restores with the new code; core set green.
7. Two internal reviewers ≥ 9.0 (high effort), then the owner decides on the ChatGPT review (§7); owner phone test
   (D165, short): make a new recovery code, back up to the real Drive folder, restore it once.

## 5. Files (expected)
`privatebox/BoxContainer.kt` (header field), `privatebox/BoxKeys.kt` (`gen`), `privatebox/BoxEngine.kt` (setup,
rotation, `commit` key rule, `adoptPending` / `prepareBest` ordering by generation when known), `PrivateBoxTest`,
`P412bHooks` + smoke section `P4-12b`, report `reports/P4-17c.md`, DEFERRED rows closed.

## 6. Risks and how they are handled
- *A wrong rule could keep an old code:* the rule only ever moves to a **higher** generation; unknown ages fall back to
  today's tested rules; every case in §4.3–4.5 is a unit test plus one emulator path.
- *Two phones making a new code at once:* tie → no switch + the existing message (owner settles with one tap).
- *Downgrade (an older Hobbies on another phone):* it ignores the age and writes age-0 copies under the newer key;
  the newer app treats those as "age of the key it already knows" (taken from `key.json` by `keyId`), so a known key's
  age is never lost.

## 7. Owner choices (card)
- **A (recommended):** build P4-17c as above after the P4-17a slice is accepted, with two internal reviewers and one
  external ChatGPT review (the box copy is a backup format, rule 19), and a short owner phone test.
- **B:** build it, but skip the ChatGPT review (internal reviewers only), because the game save, sync and IDs don't change.
- **C:** don't build it now; keep the known limit and the message (re-target to the Ultimate Bug Check).
