# Media cards B: card book and shop screens (LOW-RISK, save-free)

Owner GO "go cards" 2026-12-16 21:29 UTC. Design `MEDIA_CARDS_design.md` (D535–D539, D547). Build picks D570–D574.
Risk: **LOW-RISK**. Sync/IDs/save format: **no** (display only, no new stored field, no new ID scheme).

## What it does
- `rpg/MediaShelf.kt` (pure): one shelf per title, cards in story order (D537). Each card is one of three states:
  - **Owned:** lit, with copies.
  - **Ready:** unlocked by progress but not owned yet. It shows its name and where it waits (D536): "Earned by progress", "In this title's shop pack" or "Can drop from any pack".
  - **Locked:** still ahead. It shows "Unlocks at N %".
- A title's header shows owned/total and "next 5 at N %".
- Locked look (**D570**, owner card 21:33 UTC "A: tier frame, name hidden"): the tier frame is shown and the name stays hidden. A spoiler card ahead always shows the plain back with no tier and no name. A screen reader never says a hidden name.
- Card book: a "From your media" section under the filters (`ui/screens/MediaCardsUi.kt`). `CardFrame` gets three optional parameters: name shown, centre glyph and spoken text. Existing callers are unchanged.
- Shop (Hero > Shop): a row per title pack with cards waiting, without a buy button. Buying changes the save, so it arrives with media cards A (**D573**).

## Switched off (D571)
Nothing fills `MediaShelf.sets` in the app. The real source is the frozen per-title list in the save, which arrives with media cards A, so the real app shows nothing new.

Hobbies Test fills the shelves only through the `test_mediacards` hook, and only with made-up titles. No title or card names of real media are in this repository (design §3).

## Picks (D572, D574)
- **D572:** a Ready card shows its name and tier, because you have reached that part of the story. Only cards ahead hide.
- **D574:** owned cards stay owned whatever the progress. An Undo that steps back (A) never hides a card you own. Until media cards C paints them, cards have no picture: a ✦ or ? glyph stands in.

## Evidence
- Unit tests: `MediaShelfTest` (11). Full suite executed locally: 2366 tests, 0 failures. CI evidence of record is on the PR.
- Emulator: new section `MEDIA-B` (`scripts/smoke-sections/0740-MEDIA-B.sh`), targeted run `[smoke-only:MEDIA-B]` on the head commit.
- No phone test needed: the app shows nothing new while it is switched off.

## Known limits (for A)
- The shelves read a plain field, so a change shows when the card book is next drawn. A can turn it into a state flow when it fills the source.
- No buy button and no shop logic: both belong to A.

## Review (one round, LOW-RISK)
Reviewer A scored 9.2 and reviewer B 9.3, with no blockers. Fixes applied:
- Ready and owned spoiler cards now follow the spoiler switch (D234/D479) and show the plain back until revealed.
- Lazy-list keys can no longer collide.
- The caption is no longer read twice by a screen reader.
- An owned card shows its copy count once.

The rest is in DEFERRED "Media cards B".
