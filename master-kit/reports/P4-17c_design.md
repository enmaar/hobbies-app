# P4-17c design: key age in the private box copies (RISKY child of P4-17a)

**Status:** DESIGN **APPROVED by the owner 2026-12-13 23:29 UTC (option A) = D168**. BUILT 2026-12-14 (report `reports/P4-17c.md`). Authorized as part of P4-17a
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
- **Key age = a key generation number** `keyGen` (1, 2, 3 …) per box. It means "made after", not "newest in time".
  Setting up the box makes generation 1; every new recovery code makes `maxKeyGenSeen + 1`, where `maxKeyGenSeen` is a
  never-decreasing number kept in the box settings (an existing meta row, no new column, no Room change). It is raised
  from every copy header a restore reads (`prepareBest`, `commit`) and from every generation handed out at a rotation,
  also when that rotation is later rolled back, so one phone can never hand out the same generation twice.
  **Amended by the ChatGPT closeout (F01, 2026-12-14):** only copies a restore actually OPENS raise it (the restored copy and
  an adopted one); labels that were only listed, never decrypted, don't. Once the ages are used up a new code gets no age
  (0, the earlier rules), never a repeated one. Effect: a phone's next code is newer than every code it has opened, not every
  label it has seen; nothing is lost (the run still picks the data) and no switch is silent.
- Every copy written from now on carries `keyGen` in its plain header (the last field; left out when 0). The header is
  already in the copy's authenticated data. `writeSafety` and `reencryptSafety` pass it too.
- The phone's key list (`key.json`, never in a backup) stores `keyGen` per key (named `keyGen` everywhere: the box
  settings already have an unrelated `gen` counter). **A key's generation is fixed once learnt:** the first non-zero value
  is kept; a later header of the same key with another non-zero value never switches keys (the restore still uses the
  data, and says so). A new phone learns a key's generation from the copies' headers `prepareBest` already collects.
- **The backup run still chooses which copy and which data are restored** (unchanged). The generation decides only
  **which key becomes current** at `commit` (and the pending key / `Adopt` flow carries it): the copy's key becomes
  current only when its generation is **higher** than the current key's; lower or equal never replaces it. A retired key
  never comes back (unchanged).
- **A rotation made on this phone is never undone silently:** when a restore would switch away from a key this phone
  made, the switch happens only for a higher generation and the result says plainly "Another phone made a newer recovery
  code; that code is now the one in use. The code you made here no longer opens new copies." Ties (two phones each made a
  new code from the same generation) never switch; the existing "Make a new recovery code here" message is shown.
- **Old keys and old copies** have no age (`keyGen` 0 = unknown). Whenever either side is unknown, today's rules and
  today's message apply exactly as now. (Considered and not chosen: "unknown counts as older than any generation".
  Simpler, but wrong for a key an older Hobbies Test build makes after this ships.) Full protection starts with the next
  "Make a new recovery code" (the owner can do that once after this ships).

## 3. Format and compatibility
- Container stays **format 1**: `keyGen` is an extra header field, written only when not 0. Every current reader of the
  header ignores unknown fields (`BoxContainer.kt:30`), so older Hobbies Test builds still open new copies and ignore the
  age; new Hobbies reads old copies as age 0. No copy is rewritten and no file is renamed. Headers of keys without an age
  stay byte-for-byte as today.
- `key.json` gets `keyGen` with default 0; existing entries stay (no re-keying, rule 4). An older build that rewrites
  `key.json` drops the field; `maxKeyGenSeen` in the box settings and the copies' headers keep the information.
- The game backup (`BackupFormat` 15), the box pointer in backups, item/log/reward IDs: unchanged. The real app on
  `main` has no private box yet, so only Hobbies Test / `integration` builds are affected.
- The automatic safety copy before every restore and rotation is unchanged.

## 4. Acceptance criteria
1. New copies carry `keyGen`; old copies (made by today's code, kept as fixtures) still open and restore as today.
2. Today's header reader (kept as a frozen copy in the unit tests) opens a new copy and ignores the age.
3. Gap 1: phone A on generation 2, given the generation-1 code while phone B keeps backing up under generation 1 → the
   **newest data (B's higher run) is restored** and A keeps generation 2, every time. Gap 2: after pruning, typing the
   generation-2 code on a phone on generation 1 makes generation 2 current. Gap 3: three keys over time → the highest
   generation wins without "Make a new recovery code".
4. Unknown ages behave as today: every existing private-box and P4-15 closeout test keeps an "old copies (age 0)"
   version with its assertions unchanged (including `knownLimitAnOldCodeWithNewerRunsLosesNothing` in
   `habit/P415CloseoutTest.kt`); the generation versions are new tests. The report lists every existing assertion whose
   result changes for known ages (expected: only the known-limit cases).
5. A rolled-back rotation never lets the next rotation reuse its generation; a lagging phone that made a code is told
   when another phone's newer code replaces it; a key's generation never changes once learnt; a retired key never comes
   back; an interrupted rotation still finishes or rolls back as today; no record or claim is lost or doubled.
6. Emulator (smoke section `P4-12b`, extended; `P412bHooks` prints the current key's generation and `maxKeyGenSeen`): a
   rotation writes generation 2; a generation-1 copy with a higher run restores its data and keeps generation 2; a
   generation-2 copy on "a new phone" restores with the new code; the existing E44 step still holds; core set green.
7. Two internal reviewers ≥ 9.0 (high effort), then one external ChatGPT review (rule 19: the box copy is a save
   format); a short owner phone test (D165): make a new recovery code, back up to the real Drive folder, restore once.

## 5. Files (expected)
`privatebox/BoxContainer.kt` (header field), `privatebox/BoxKeys.kt` (`keyGen`), `privatebox/BoxEngine.kt` (setup,
rotation and rollback, `maxKeyGenSeen`, `writeSafety` / `reencryptSafety`, the `commit` key rule, `Adopt` / pending key,
generations learnt in `prepareBest`; copy choice by run unchanged), `PrivateBoxTest`, `P415CloseoutTest`, `P412bHooks` +
smoke section `P4-12b`, report `reports/P4-17c.md`, DEFERRED rows closed.

## 6. Risks and how they are handled
- *A wrong rule could keep an old code or restore old data:* the run still picks the data; the generation only ever
  moves the key to a **higher** generation; unknown ages fall back to today's tested rules; every case in §4 is a unit
  test plus one emulator path.
- *Two phones making a new code at once, or a lagging phone:* a tie never switches; a switch away from this phone's own
  code is always announced (§2).
- *A copy whose header claims another generation for a known key:* the first learnt value is fixed; a disagreeing header
  never switches keys.
- *Downgrade (an older Hobbies Test build):* it ignores the age and may drop it from `key.json`; `maxKeyGenSeen` and the
  copies' headers keep it.

## 7. Owner choice (card)
- **A (recommended):** build P4-17c as above after the P4-17a slice is accepted: two internal reviewers, one external
  ChatGPT review (required by rule 19 for a save format), and a short owner phone test.
- **B:** don't build it now; keep the known limit and today's message (re-target to the Ultimate Bug Check).

## 8. Design check before this card (INDEPENDENT_REVIEW.md)
One fresh-context reviewer checked the first draft against the code. All findings are taken into this version: run
still chooses the data (high); `maxKeyGenSeen` so one phone never hands out a generation twice and a lagging phone's own
code is never replaced silently (high); a key's generation is fixed once learnt and learnt from headers on a new phone
(medium); existing tests kept as age-0 versions, the known-limit test lives in `P415CloseoutTest` (medium); ChatGPT
review is required, not optional (medium); field left out when 0 and passed by the safety-copy writers (low); older
builds may drop `keyGen` from `key.json` (low); named `keyGen` (low); hooks print the generation (low).
