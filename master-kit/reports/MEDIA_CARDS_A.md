# Media cards A: saving the cards (RISKY, backup format 30, HERO_FORMAT 3)

Status: **ChatGPT closeout done (review 7.6, F01–F10 fixed)**; internal check of the fixes next. Owner approved D630 at 08:15 UTC.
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
- Tests: `MediaCardsTest` (15 tests), `MediaCardsCloseoutTest` (12, ChatGPT closeout), and the format-29 assertions moved to 30 (comments name the change; no test weakened), the v29 relabel in `LegacyRestoreMatrixTest`, `hero-formats.tsv` line 3.

## Switched off (D634)
The real app installs, grants and sells nothing (`APPROVED = false`) and refuses a backup holding a media block. Hobbies Test has it on; only its hook installs made-up lists. Part C (AI lists, money) lifts it with an owner card.

## Evidence
- Unit tests (local, on 9c948cfc): 2555 run, 0 failed. CI `Build APK` on the head: see the PR checks.
- Targeted emulator run `[smoke-only:MEDIA-A,MEDIA-B,P7-04]` on 9c948cfc (core set included): see the PR checks.
- Reviews (fresh context, high effort): reviewer A 8.6, reviewer B 8.7; fix round 9c948cfc; fix check 9.3 (all findings fixed or deferred).
- `node scripts/ids-check.mjs` passes (reviewers ran it).

## Residual risks and deferred
DEFERRED "Media cards A" A-1 to A-6 and A-8: lists only from the hook until C; no confirm before a purchase (taste, with C); the shelf can lag one round; a deleted title keeps its last grants; a passed Deity is out of reach and an Undo never lowers a baseline; a card bound to a taken-back drop is kept for that drop (A-8). A-7 (re-drawn drop vs. online replace) is fixed by the closeout (F01).

## ChatGPT closeout (review 7.6, 2026-12-17)
Production stays switched off (`APPROVED = false`). New tests: `MediaCardsCloseoutTest` (12). "Failing first": with the old rules put back for one run, the F01, F02, F04, F05, F06 and F09 tests fail (the others test new mechanisms: the F03 write check, the F07 gate, the F10 wipe, the stricter F08 checks). Every kept state in these tests passes the hero check, the D139 audit with no over-paid / unclaimed id and no new ledger issue, and a sealed backup round trip.

| # | Finding | Fix | Evidence |
|---|---|---|---|
| F01 | a re-drawn drop vs. an online replace | No redraw: a drop keeps its first card for good; a redo gives it back only while nothing else holds it; other drops never take a card a taken-back drop is bound to. `align` (online replace) follows the claims, rebuilds a claimed earn/buy the phone's list proves, releases a claim it can't prove (a drop), keeps one live record per card and sets counts from the records | `f01_aDropKeepsItsCard…` (X → sync → Undo → another title starts → replace with the original copy → Undo → redo), `f01_replaceRebuilds…` |
| F02 | weak semantic checks | `problem`: counts = live records per card (no other path gives or spends a media card; crafting only uses sticker cards), one live record per card, claims ↔ records both ways, earn/drop only for a step that pays (judged, start or past the baseline), buy only of a card the pack sells at its price, lists in story order, `reached`/`dry` only for titles with a list, start ≥ 2026-12-01, list not older than the start | `f02_semanticDamage_isRefusedWhole_resealed` (17 damaged heroes, each refused by the hero check and as a sealed backup) |
| F03 | self-unbackuppable heroes | at most 200 titles (= 6 000 cards, at most ~18 000 fold lines at the very worst; card book bound 20 000); `MAX_ENTS` bound; install, round and buy keep their result only if the hero as the store would save it (ledger guard, card records, folds) passes its own backup check, else nothing is written or spent | `f03_capacity…` (200 full titles: valid, folds < 10 000, sealed backup accepted), `f03_aWriteTheBackupCheckWouldRefuse…` |
| F04 | shop step read before the lock | the round saves each title's step (`reached`) under the lock; `buy` sells from the lower of that and the screen's step | `f04_anUndoJudgedBetween…` |
| F05 | empty draws retried every round | `dry`: a step whose draw found nothing is judged once (also after Undo/redo) | `f05_anEmptyDrawIsJudgedOnce…` |
| F06 | negative Undo ages, start times | take-back only for 0 ≤ age < window; no start before 2026-12-01; no list or purchase before the start | `f06_clockRollback…` (rollback, window − 1 ms, exact window) |
| F07 | stale judgments | every round takes its token before it reads the history; `MediaCards.mayJudge` (restore generation + online-hero generation) is checked under the lock, also without a mark | `f07_aRoundJudgesOnly…` (real `MarkGuard`, replace and restore, source check) |
| F08 | audit too weak | tests and the emulator `AUDIT` line require balanced books, no over-paid / unclaimed id and no new ledger issue or drift; the redo test is deterministic | `f08_theRedoOfADrop…`, smoke `ma_ok` on every step |
| F09 | stale shelves | `publish` clears the saved shelves when the book has no lists; also run after a restore and an online replace | `f09_publishing…` |
| F10 | debug fixtures by prefix | the hook remembers the ids it made; `reset` takes back only their cards (`MediaCards.wipe`: copy, claim and a ledger correction) and deletes only those titles; `touch` uses the same | `f10_wipe…`, smoke `decoy` survives `reset` |

Internal fix check (2 fresh reviewers): 9.0 / 8.8. Their gap M1 (online recovery onto a phone without the lists left unexplained media copies, so the title could never be installed again) is fixed: a released earn/buy takes its copy with it and `install` releases leftover copies of its own cards (`f01_recoveryOntoAPhoneWithoutTheLists…`); L1 title cap set to 200 to match the fold bound. Accepted as known (DEFERRED A-9, A-10): a purchase between a saved Undo and its round still goes through (as if bought just before the Undo; final, valid); a round refused by the write check (book at its limit) also skips its bookkeeping.

Flagged for the owner (no new decision needed now, both follow D630's "phone decides" design): (1) the cloud-recovery rule above; (2) "no redraw": a drop whose card is held another way after an online replace stays empty rather than giving a different card; (3) the lists never go online, so after recovering on a new phone the media history can't be rebuilt: earned cards are paid again by progress, but the title is then judged from its current step: earned cards of steps already passed become shop-only (gold again), a passed Deity can't be had, and a shop purchase made on the old phone is not refunded. Fix re-check: 9.2.

## Owner steps
No phone test needed (D310; nothing visible changes in the real app while switched off). ChatGPT pack: `/mnt/project-files/media-cards-a/`.
