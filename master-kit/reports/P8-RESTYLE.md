# P8 restyle: the remaining old screens (D905-D911)

**Owner 2026-12-23 23:25 UTC:** "yes, i want you to use the night too … you can do it on full auto". This night job brings the screens the audit still found in the old layout into the new style in all three skins, in the audit's order. Claude took the recommended pick on every small choice (owner 23:30 UTC: "You have all of my approvals, i dont need cards").
**Risk: LOW-RISK** (look and layout only; no save, sync, ID, reward, Room or art change). **Sync/IDs/save format: no.**
Branch `claude/project-thread-y67qdv` from `integration` 6b041f8 (includes PR 297, the five screen fixes). The owner has not seen these looks yet: the PR stays unmerged and has no auto-merge label.

## What changed (new skins Arena / Archipelago / Orbit only; CLASSIC is unchanged)
1. **Add a title (D905, `MythicAdd.kt`).**
   - The search line comes first, and every kind is searched at once (anime, manga, series, books, games).
   - Kind chips narrow the search.
   - Each hit says where it goes ("Goes to Quick moments · change") and has one big +.
   - After adding, a banner offers Start it now, Someday and Undo (Undo only while the title has no logs).
   - "Add … by hand" and "Paste a list" stay at the bottom.
   - Attaching to an existing title keeps the old page.
2. **Finishing a title (D906, `MythicFinish.kt`).** One full screen:
   - the beaten boss on the skin's stage, else the title's panorama, banner, or its cover as a framed poster on the skin's sky;
   - "BOSS DEFEATED", the title, and every reward line as tiles;
   - the stars, "Add a line to remember it", the moment's next title with the same choices as before, and one Done.
   - It uses the same `RecapFlow` answers, so nothing is saved, paid or marked differently.
3. **Settings texts (D907, `Ds.kt` `FoldText`).** Long help texts on the shared frame's pages show two lines and "More". Rows that are a button or switch stop at three lines. Connected apps cards start folded with a "Connect" hint. The fork package names fold behind one link.
4. **Recaps (D908, `MythicRecap.kt`).** Week, Month and Year are one "Recap" page with a switch at the top. Each part keeps its route, so links and test hooks are unchanged.
5. **Discover and Museum (D909).**
   - Discover: the categories are one chip row, with a status line and Refresh above the titles. Its settings fold into one row.
   - Museum: it wears the skin page with "Walk in" at the top right. The trophy sort and filters fold behind one chip.
6. **Home without a boss picture (D910).** It shows the title's panorama or cover instead of a grey card. A small "No boss picture yet" label stays.
7. **Gold coin (D911).** A drawn gold coin replaces the ring in the gold badge (Hero and Hero tools) and in the finish screen's gold tile. TalkBack still says "<n> gold". It is drawn rather than an emoji, so no phone font can turn it into an empty box.
8. **Small fixes:** the Stats week columns' minutes stay on one line (bug-hunt item 1). Finish texts name the moment as written ("Steam Deck", not "steam deck").

## Reviews (rule 19, two fresh-context reviewers, one LOW-RISK round)
- Both reviewers scored **8.8** on `bc673ba`. Neither found a data, sync, ID, reward, restore, signing, privacy or money risk. The finish screen keeps the same close path.
- Fixed in the review-fix commit:
  - **Touch targets:** the Add kind chips, the "change" link and the Discover chips are 48 dp.
  - **TalkBack:** chips and finish stars use `selectable` in a `selectableGroup`, so TalkBack says which is selected.
  - **Add banner:** it says what was really saved (current pick / up next / Someday). It offers only the steps that can still change something. Toasts appear only when the change happened.
  - **Undo:** it is one locked step (`Repository.undoFreshAdd`: same title, no log, no restore in between). A +1 that lands first keeps the title.
  - **No duplicate adds:** search hits are de-duplicated by key, so the list can't crash. The hit just added shows a check.
  - **Museum (CLASSIC):** the totals indent is back to exactly what it was.
  - **Test build:** the `add?moment=` route accepts only real moments.
  - **Emulator section:** it adds Museum and the Back-after-switch check.
- Both reviewers expected 9.3 with these fixes. LOW-RISK gets one round (rule 29), so there is no re-score.
- Deferred, noted by the reviewers:
  - Discover's "nothing joins your lists" line and the network note now sit behind the settings row.
  - Long switch-row texts stop at three lines (TalkBack reads them whole).
  - The finish screen has no separate Skip: Done with nothing touched saves nothing.
  - The finish screen is not driven on the emulator (local captures only).

## Polish after the owner's 1430 screenshots (2026-12-24)
Enmaar approved the look on 2026-12-24 at 11:02 UTC ("1 yes (but we'll change things to them later)"). The finish screen and the search results count as approved without screenshots. The coordinator's notes on the screenshots were fixed:
- **Shop:** the card no longer repeats the gold total (the page badge shows it), and the price buttons use the same drawn coin.
- **Recap:** "This week" / "Last week" use the skin's chip (`MythicChip`), and there is more room under "BEST MOMENT OF THE WEEK".
- **Museum:** "Walk in" is centred on the title line in the skin's accent colour. The totals line, the chips and the texts all start at the page's 16 dp edge. Its chips are the skin chip.
- **Empty pages** (`MythicEmpty`):
  - Add a title shows a "Find a title" panel and the last four titles added.
  - Discover shows a panel with "Refresh now".
  - The empty trophy room is a lit panel.
- `P708SaveTest` lists the new read-only "Recently added" reader (every title, imported ones too, so nothing is added twice).

**Fix check (rule 19, two fresh-context reviewers on 2a16225): 9.2 / 9.3, accept.** They confirmed all eight round-1 fixes on the final code. Their low findings were applied:
- The Add page's list refreshes only after an add or Undo has finished saving.
- A hit added on this page keeps its check, so it can't be added twice.
- The Undo refusal text is neutral.
- A misplaced KDoc was moved.

Still open, low (deferred):
- No unit test calls `Repository.undoFreshAdd`. It was read by both reviewers, but not run.
- Museum's "Sort and filters" chip is announced as a choice, not as a button. The CLASSIC look announced it as a checkbox.

## Not changed (deferred)
- The card pop-ups that follow a finish are still separate: they are a shown/marked queue in `MainActivity`. Folding them in touches reward-shown marking, so they need their own small batch.
- Releases, Habits, the old Village, old full lists and the first-start class picker keep the shared frame (PR 297) and were not redrawn.

## Evidence
- Unit tests: local `testDebugUnitTest` **3002 run, 0 failed, 20 skipped** after the polish (2991 after the review fixes) (CI repeats them). New: `ScreenRestyleTest` (11). `P404Test` stays green: the ServiceCard source line is kept as it was.
- `test_hooks.py` 97/97, `check-test-hooks.sh` ok, `check-private-boundary.sh` ok, `smoke-select.sh --self-test` 0 failures.
- Emulator: the new section `0876-MYTHIC-RESTYLE` (Add, Recap switch, Discover, Connected apps, gold badge in every skin) plus `MYTHIC-FIX`, `MYTHIC`, `P1-SKIN` and the core set on the head (`[smoke-only:MYTHIC-RESTYLE,MYTHIC-FIX|MYTHIC|P1-SKIN]`, three parts: MYTHIC and P1-SKIN together ran past the part time limit).
- Local Robolectric captures (S26 size, synthetic titles) were checked for every changed screen. They are not committed.

## Owner phone steps (short, D165)
Pick a skin in Settings > Appearance, then screenshot:
1. Home > + (Add) > type a title.
2. A title > ⋮ > Mark as finished (the finish screen).
3. Settings > Connected apps, and one long settings page.
4. Stats > Week recap, then tap Month and Year.
5. Discover, and Hero > ⋯ > Museum.
6. The gold badge on the Hero page.

The emulator covers the rest: routes, the switch, the folds, crashes in each skin.
