# P6-02a report: same-scene reader prototype (G14)

**Risk:** LOW-RISK (D144: no backup format, migration, signing or release). **Sync/IDs/save format:** no (no new ID kind;
fixed minted-format ids for an in-memory chapter; nothing written to story.db, the hero, backups or the online row).
**Money:** none. Uses the six panels already paid under D515 (lab run 49821761652). **GO:** coordinator 2026-12-18 16:14 UTC
(owner "moto"). **Decisions:** D516 (prototype scope), D517 (panel script in the readers), D518 (paid chapter pictures later).
**Gates:** G14 same-scene prototype approved by the owner (D519, 2026-12-18 17:21 UTC); G16 untouched.

## What changed
- `story/StoryRules.kt`: `VisibleNode.panels` carries the node's D241 panel script through the spoiler wall (unlocked
  nodes only; default empty).
- `story/Reader.kt`: a chapter with a panel script reads as that script (`Reader.scripted`): one panel per entry, words =
  caption + spoken lines in quotes (no speaker names or ids, alt text never shown), a panel with no picture yet =
  "picture on its way" (`Panel.waiting`). Without a script the P6-02b pairing is unchanged.
- `ui/screens/StoryReader.kt`: waiting panels draw the "on its way" frame; the Story page adds the sample card (Hobbies Test).
- `story/SameScene.kt` (new, pure): the in-memory chapter (scene M1 prose + panel script, through the real plan /
  prepare / unlock rules) and the sample-file check: exactly `manifest.json` + `p1..p6.png`, format/kind/scene/style
  fixed, each panel's bytes = stated hash = the pinned hash of its place (paid list or, Hobbies Test asset only, the
  fixture list), PNG signature, size limits.
- `ui/screens/StorySample.kt` (new, Hobbies Test only): Settings › About › Story › Manga sample › "Open the sample file":
  check, phone decode at the stated size, keep as local "story test" library pictures (same bytes again = nothing new),
  show the chapter; "Back to my own story" forgets it.
- `scripts/story-sample-pack.py` (new, private machine): builds the sample file from the decrypted lab panels after
  checking each against its lab journal; `--fixture` builds the made-up smoke pack; `--self-test`.
- Hobbies Test: hook `test_p602a` (`P602aHooks`, own small function in `TestHooks`), smoke section `P6-02a` (shard 2),
  fixture asset `lab/p6-02a/story-sample-fixture.zip` (six coloured squares, no art).

## Acceptance criteria (design `P6-02_P6-03_design.md` §3.1, AC2)
| AC | Evidence |
|---|---|
| Same scene as novel and manga in the real readers | `SameSceneTest.oneReadableChapterTheSameSceneAsTextAndAsPanels`; smoke "the fixture loads", "the same chapter as text" |
| Reading order and words match the script | panels 1..6 in script order, captions/lines exact (`SameSceneTest`); no speaker id or art description in words (smoke `SPEAKER_SHOWN=0`) |
| Only the approved pictures can enter | pinned hashes; changed byte, swapped panels, extra/missing file, other scene, fixture claimed as paid: all refused (`SameSceneTest.anyChangeToThePackIsRefused`; smoke tamper) |
| Pictures appear in place; Watch | smoke `ART_READY=6`, Watch 6 shots moving |
| Story not saved, nothing synced | in-memory view only; smoke `CANON_DB` unchanged; the six pictures stay as Hobbies Test library pictures (a Hobbies Test backup carries them); real app: `StorySample.allowed` false, card not added |
| Three styles side by side (AC2, first half) | done off-phone with the private D515 mockups; the owner picked D251 (vertical manhwa) from them, so this prototype shows the picked style only |
| Owner's visual approval (G14) | owner phone steps below (taste/look: the emulator can't judge it) |

## Evidence
- Local: `./gradlew testDebugUnitTest assembleDebug` (see the PR for counts), `SameSceneTest` 6/6, `ReaderTest` 14/14,
  `python3 scripts/story-sample-pack.py --self-test`, `bash scripts/check-test-hooks.sh`, `bash scripts/smoke-select.sh --self-test`.
- CI on the head commit: Build APK + targeted run `[smoke-only:P6-02a]` (evidence of record).
- The real sample file was built from the decrypted D515 panels; every panel hash matched its journal and file hash.
  The file and pictures stay in the owner's private files, never in this repository.

## Owner phone steps (Hobbies Test only, short, D165)
1. Put `story-sample-manhwa.zip` on the phone (it is in your Drive "Hobbies" folder).
2. Hobbies Test › Settings › About › Story › Manga sample › **Open the sample file** › pick it.
3. Tap **Chapter 1** › top bar **Panels**: scroll the six pictures; the words sit under each picture and read well.
   Panel 5 has two lines with no names (manga style): is it clear who says what?
4. Top bar **Watch**: the scene moves slowly; Skip works.
5. Tell Claude "manga ok" (or what to change). Then **Back to my own story**.

## Not in this batch
- Paid chapter pictures (G16): D518, after P6-01b, own money card.

## Review (rule 19, LOW-RISK: one round, fixes applied without a second round)
Two fresh-context reviewers on 57566fd5: **9.2 / 9.1**, no blocker. Fixes applied in the next commit:
- A1 (M) leaving the page during a load no longer leaves the card stuck: cancellation is rethrown, the card is reset in a `NonCancellable` finally.
- B-M1 (M) TalkBack reads the script's alt text with the picture (`Panel.pictureLabel`; never drawn); the sample has short alt texts; tests check it.
- A2/B-L2 the newest library version always holds the loaded panel (a re-load after another pack makes a new version); fixture rows say `synthetic`, not the paid model.
- A4 `shown` is Compose state; A5 bounded manifest read; A6 library writes tied to the restore generation like the paid import.
- B-L1 AC2 row for the three-style comparison (closed off-phone by D251) and a phone question about panel 5's speakers; B-L3 wording ("the pictures stay in this test app's library").
- B-L4 the pack script checks the provenance kind/format and hash format, the app's pinned list, and refuses to write the real file inside the repository; B-L5 more refusal tests (consistent rewritten pack, size lie, unknown key); B-L6 wider speaker check in the hook.
- A7 the exact lab account figure was taken out of D518.
- R1–R6 (both): no older-data path, no save written, nothing paid, strict whole-file import with pinned hashes, no new or re-keyed ids, nothing private committed.
