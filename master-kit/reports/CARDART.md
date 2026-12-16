# Sticker card pictures in the app (D565-D567)

**Risk:** LOW-RISK (D144: no backup format, migration, signing or release). **Sync/IDs/save format:** no (pictures and
their list live outside the hero file, backups, sync and the online copy). **GO:** owner "Add stickers", 2026-12-16
20:37 UTC, after approving the 164 painted cards (D512, "I love it." 20:36 UTC). **Picks:** D565-D567 (under D198).

## What changed
- `generation/CardArt.kt` (new): reads and checks a card pack (manifest, every picture's length, SHA-256, WebP header and
  RIFF container, a real decode on the phone, each card bound to a built-in sticker's asset and rarity, the pinned seal for
  the real pack), keeps it all or nothing in `card-art/` + `card-art.json` (journal, commit, rollback), and answers which
  cards show a painted picture (`shows`: owned, visible, built-in only).
- `ui/screens/CardBookUi.kt`: `CardFrame` draws an imported painted card whole (`PaintedCard`: picture, tier glow, copy
  count); every other card keeps the D232 template.
- `ui/screens/PaidPicturesUi.kt`: Hero › Overview › Painted pictures shows how many card pictures are kept and an
  "Import card pictures" button (hidden in the car, at bedtime and in quiet hours, like the other import).
- `scripts/card-pack.py` (new): builds the private pack from the decrypted lab pictures, their provenance records, the lab
  job lists and the app's sticker lists; prints the seal to pin.
- Hobbies Test hook `test_cardart` (`CardArtHooks`, a made-up pack from the app's own sticker pictures), smoke section
  `CARDART` (shard 5).

## Review (D110/D199, LOW-RISK, 1 round)
Two fresh reviewers on 131bef82: 8.6 / 8.6, same must-fix: the device check couldn't see a painted card (the book is
sorted by rarity, the hook's cards sat below the fold). Fixed in 95e2738d: the smoke fills the cabinet (display fields
only) and the hook paints the cabinet's cards, then scrolls to the cabinet; plus load under the commit lock with one
compare-and-set, a golden vector shared by `card-pack.py --self-test` (exits non-zero on drift) and `CardArtTest`, tamper and
fault on the last of always three cards (`FAILAT` proves the fault fired), the builder stops on ties or unknown redo
suffixes, utf-8 reads. Fix check on the final code: 9.3 (accept). Small leftovers fixed after it: the staged-pack clean-up
moved into the import guard (no race with a starting import).

## Evidence
- Unit tests: `CardArtTest` 8 tests (incl. the builder's golden vector) (made-up pack only where allowed; stickers, rarity, duplicates, file names and type;
  the seal; changed, extra and undecodable files; all-or-nothing keep with faults, replace, rollback, truncated file;
  what the card book shows; the owner's real pack against the seal with `CARD_PACK=<zip>`: passed locally on the
  164-card pack). Full suite green locally.
- CI: Build APK + targeted emulator run `[smoke][smoke-only:CARDART]` on the head commit (PR checks).
- Not measured here: scrolling the full 164-card book on a real phone (owner's phone check after importing the pack).
