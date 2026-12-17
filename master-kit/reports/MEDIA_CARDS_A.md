# Media cards A: saving the cards (RISKY, backup format 30, HERO_FORMAT 3)

Status: **READY FOR REVIEW** (internal reviewers done; ChatGPT review next, owner approved D630 at 08:15 UTC).
Design: [MEDIA_CARDS_A_design.md](MEDIA_CARDS_A_design.md). Decisions D630 (owner card, built on the recommended option) and D631–D634 (picked under D198). Stacked on media cards B (PR #209).

## What changed
- `rpg/MediaCards.kt` (new): the phone-only `cards.media` block (lists, baselines, grants), the step round (earned cards, one random drop per step, Undo take-back inside the window, same card on a redo), the shop (one card at a time, craft gold, final), the online-replace alignment, the shelf feed, and strict checks.
- `rpg/Cards.kt`: `CardBook.media`; sources `media` / `buy`; `problem` calls the media checks. `Cards.forCloud` is unchanged and so never sends the block.
- `rpg/Ledger.kt` + `data/YearReview.kt`: ledger class `media-card` (a reward payment).
- `rpg/HeroSections.kt`: HERO_FORMAT 3; `cards` replace also runs `MediaCards.align`.
- `rpg/RpgStore.kt`: the media round after milestone cards in the same guarded round (`cardRound`); `buyMediaCard` (token, offer re-checked under the lock); shelves fed after a round or a buy.
- `backup/BackupFormat.kt`: CURRENT 30 with its history note; a `media` key in a file older than 30 is refused.
- `ui/screens/Hero.kt`: the shop row sells a title's next card when switched on (B's text otherwise). `rpg/MediaShelf.kt`: a not-started title unlocks nothing.
- Hobbies Test: hook `test_mediaa` (`MediaAHooks.kt`), smoke section `0745-MEDIA-A`; `0740-P7-04` now reads the hero format from the code.
- Tests: `MediaCardsTest` (16 tests), and the format-29 assertions moved to 30 (comments name the change; no test weakened), the v29 relabel in `LegacyRestoreMatrixTest`, `hero-formats.tsv` line 3.

## Switched off (D634)
The real app installs, grants and sells nothing (`APPROVED = false`) and refuses a backup holding a media block. Hobbies Test has it on; only its hook installs made-up lists. Part C (AI lists, money) lifts it with an owner card.

## Evidence
- Unit tests (local, on 9c948cfc): 2555 run, 0 failed. CI `Build APK` on the head: see the PR checks.
- Targeted emulator run `[smoke-only:MEDIA-A,MEDIA-B,P7-04]` on 9c948cfc (core set included): see the PR checks.
- Reviews (fresh context, high effort): reviewer A 8.6, reviewer B 8.7; fix round 9c948cfc; fix check 9.3 (all findings fixed or deferred).
- `node scripts/ids-check.mjs` passes (reviewers ran it).

## Residual risks and deferred
DEFERRED "Media cards A" A-1 to A-6: lists only from the hook until C; no confirm before a purchase (taste, with C); the shelf can lag one round; a deleted title keeps its last grants; a passed Deity is out of reach and an Undo never lowers a baseline; a re-drawn drop vs. an online replace to re-check when C switches it on.

## Owner steps
No phone test needed (D310; nothing visible changes in the real app while switched off). ChatGPT pack: `/mnt/project-files/media-cards-a/`.
