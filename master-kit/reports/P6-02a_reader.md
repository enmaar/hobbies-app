# P6-02a report: same-scene reader prototype (G14)

**Risk:** LOW-RISK (D144: no backup format, migration, signing or release). **Sync/IDs/save format:** no (no new ID kind;
fixed minted-format ids for an in-memory chapter; nothing written to story.db, the hero, backups or the online row).
**Money:** none. Uses the six panels already paid under D515 (lab run 49821761652). **GO:** coordinator 2026-12-18 16:14 UTC
(owner "moto"). **Decisions:** D516 (prototype scope), D517 (panel script in the readers), D518 (paid chapter pictures later).
**Gates:** G14 stays OPEN until the owner's look on the phone; G16 untouched.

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
| Nothing saved or synced | in-memory view only; smoke `CANON_DB` unchanged; real app: `StorySample.allowed` false, card not added |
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
4. Top bar **Watch**: the scene moves slowly; Skip works.
5. Tell Claude "manga ok" (or what to change). Then **Back to my own story**.

## Not in this batch
- Paid chapter pictures (G16): D518, after P6-01b, own money card.
